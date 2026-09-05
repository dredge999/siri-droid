package com.siridroid.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.siridroid.MainActivity
import com.siridroid.R
import com.siridroid.ai.AiProviderFactory
import com.siridroid.commands.CommandEngine
import com.siridroid.core.AppSettings
import com.siridroid.core.AssistantBridge
import com.siridroid.core.Phase
import com.siridroid.core.Settings
import com.siridroid.audio.AudioEngine
import com.siridroid.models.ModelManager
import com.siridroid.sounds.SiriSound
import com.siridroid.sounds.SoundPlayer
import com.siridroid.speech.TtsEngine
import com.siridroid.speech.VoskEngine
import com.siridroid.speech.VoskEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AssistantService : Service() {

    companion object {
        private const val ACTION_START = "com.siridroid.action.START"
        private const val ACTION_STOP = "com.siridroid.action.STOP"
        private const val ACTION_CAPTURE = "com.siridroid.action.CAPTURE"
        private const val ACTION_TEST_GEMINI = "com.siridroid.action.TEST_GEMINI"
        private const val CHANNEL_ID = "assistant"
        private const val NOTIF_ID = 1
        private const val CAPTURE_TIMEOUT_MS = 10_000L
        private const val SYSTEM_PROMPT =
            "You are a helpful voice assistant named Siri running entirely on the user's Android phone. " +
                "Keep replies short and conversational, since they are spoken aloud. " +
                "Use plain text only, no markdown, no emojis, no bullet points."

        @Volatile
        private var instance: AssistantService? = null

        fun start(context: Context) {
            context.startForegroundService(Intent(context, AssistantService::class.java).setAction(ACTION_START))
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, AssistantService::class.java).setAction(ACTION_STOP))
            }
        }

        fun capture(context: Context) {
            runCatching {
                context.startService(Intent(context, AssistantService::class.java).setAction(ACTION_CAPTURE))
            }
        }

        fun isRunning(): Boolean = instance != null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var engineJob: Job? = null
    private var settingsJob: Job? = null
    private var pendingCapture = false
    private var captureToken = 0L

    private var initialized = false
    private lateinit var tts: TtsEngine
    private lateinit var sounds: SoundPlayer
    private lateinit var audio: AudioEngine
    private lateinit var vosk: VoskEngine
    private lateinit var commands: CommandEngine
    private var currentSettings = AppSettings()

    override fun onCreate() {
        super.onCreate()
        instance = this
        AssistantBridge.setRunning(true)
        if (!initialized) {
            initialized = true
            tts = TtsEngine(this)
            sounds = SoundPlayer(this)
            audio = AudioEngine()
            vosk = VoskEngine()
            commands = CommandEngine(this)
            createNotificationChannel()
        }
        settingsJob?.cancel()
        settingsJob = scope.launch {
            Settings.settingsFlow.collect { s ->
                val phraseChanged = s.wakePhrase != currentSettings.wakePhrase
                currentSettings = s
                if (phraseChanged) vosk.setWakePhrase(s.wakePhrase)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopEngine()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CAPTURE -> pendingCapture = true
            ACTION_TEST_GEMINI -> {
                startForeground()
                testGemini()
                return START_NOT_STICKY
            }
            else -> Unit
        }
        startForeground()
        startEngine()
        return START_STICKY
    }

    override fun onDestroy() {
        stopEngine()
        settingsJob?.cancel()
        scope.cancel()
        if (initialized) {
            tts.shutdown()
            sounds.release()
            vosk.release()
        }
        AssistantBridge.setRunning(false)
        AssistantBridge.setPhase(Phase.IDLE)
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------------------------------------------------------- engine

    private fun startEngine() {
        if (engineJob?.isActive == true) return
        engineJob = scope.launch {
            try {
                if (!hasRecordPermission()) {
                    AssistantBridge.setError("Microphone permission is required.")
                    AssistantBridge.setPhase(Phase.ERROR)
                    return@launch
                }

                AssistantBridge.setPhase(Phase.LOADING_MODEL)
                if (!ModelManager.isInstalled(this@AssistantService)) {
                    ModelManager.ensureInstalled(this@AssistantService)
                }
                vosk.loadModel(ModelManager.modelDir(this@AssistantService).absolutePath)
                vosk.setWakePhrase(currentSettings.wakePhrase)

                if (!audio.start()) {
                    AssistantBridge.setError("Could not open the microphone.")
                    AssistantBridge.setPhase(Phase.ERROR)
                    return@launch
                }
                vosk.start()
                AssistantBridge.setPhase(Phase.LISTENING)
                AssistantBridge.setError(null)

                val chunk = ByteArray(AudioEngine.CHUNK_BYTES)
                while (audio.running && isActive) {
                    // Manual capture (Talk button, side button / assistant gesture)
                    // may arrive after the engine is already listening.
                    if (pendingCapture) {
                        pendingCapture = false
                        onWake(manual = true)
                    }
                    val n = audio.read(chunk)
                    if (n <= 0) continue
                    when (val ev = vosk.feed(chunk, n)) {
                        is VoskEvent.Partial -> handlePartial(ev.text)
                        is VoskEvent.Final -> handleFinal(ev.text)
                        null -> Unit
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AssistantBridge.setError(e.message ?: "Assistant error: ${e.javaClass.simpleName}")
                AssistantBridge.setPhase(Phase.ERROR)
            }
        }
    }

    private fun stopEngine() {
        engineJob?.cancel()
        engineJob = null
        audio.stop()
        vosk.stop()
        tts.stop()
        AssistantBridge.setPhase(Phase.IDLE)
    }

    // ----------------------------------------------------------- event handling

    private fun handlePartial(text: String) {
        if (text.isBlank()) return
        when (AssistantBridge.phase.value) {
            Phase.LISTENING -> if (isWakePhrase(text)) onWake(manual = false)
            Phase.CAPTURING -> AssistantBridge.setTranscript(text)
            else -> Unit
        }
    }

    private fun handleFinal(text: String) {
        when (AssistantBridge.phase.value) {
            Phase.LISTENING -> {
                if (isWakePhrase(text)) onWake(manual = false)
                vosk.reset()
            }
            Phase.CAPTURING -> {
                if (text.isNotBlank()) onQuery(text.trim()) else vosk.reset()
            }
            else -> Unit
        }
    }

    private fun isWakePhrase(text: String): Boolean {
        val phrase = currentSettings.wakePhrase.lowercase()
        val t = text.lowercase()
        if (phrase.isBlank() || phrase == "hey siri") return t.contains("siri") || t.contains("hey siri")
        return phrase.split(',').any { p -> t.contains(p.trim()) }
    }

    private fun onWake(manual: Boolean) {
        if (AssistantBridge.phase.value != Phase.LISTENING &&
            AssistantBridge.phase.value != Phase.CAPTURING
        ) return

        if (currentSettings.listeningSounds) {
            sounds.play(
                if (currentSettings.aiProvider != com.siridroid.core.AiProviderType.NONE)
                    SiriSound.AI_LISTENING_START else SiriSound.LISTENING_START
            )
        }
        captureToken++
        val token = captureToken
        AssistantBridge.setTranscript("")
        vosk.setMode(VoskEngine.Mode.CAPTURE)
        AssistantBridge.setPhase(Phase.CAPTURING)

        scope.launch {
            delay(CAPTURE_TIMEOUT_MS)
            if (captureToken == token && AssistantBridge.phase.value == Phase.CAPTURING) {
                cancelCapture()
            }
        }
    }

    private fun cancelCapture() {
        captureToken++
        if (currentSettings.listeningSounds) sounds.play(SiriSound.CANCELLED)
        vosk.setMode(VoskEngine.Mode.WAKE)
        vosk.reset()
        AssistantBridge.setTranscript("")
        AssistantBridge.setPhase(Phase.LISTENING)
    }

    private fun onQuery(text: String) {
        captureToken++
        if (currentSettings.listeningSounds) sounds.play(SiriSound.LISTENING_END)
        AssistantBridge.setPhase(Phase.THINKING)

        scope.launch {
            val reply = commands.tryHandle(text) ?: aiReply(text)
            AssistantBridge.addMessage(text, reply)
            AssistantBridge.setPhase(Phase.SPEAKING)
            tts.speak(reply) {
                scope.launch {
                    vosk.setMode(VoskEngine.Mode.WAKE)
                    vosk.reset()
                    AssistantBridge.setTranscript("")
                    AssistantBridge.setPhase(Phase.LISTENING)
                }
            }
        }
    }

    /** Diagnostic hook: runs Gemini Nano directly and logs the outcome, no voice needed. */
    private fun testGemini() {
        scope.launch {
            val result = try {
                com.siridroid.ai.GeminiNanoProvider().complete(
                    "You are a diagnostic test for an on-device assistant. Reply with exactly one word.",
                    "Are you working? Reply with exactly one word.",
                )
            } catch (e: Exception) {
                "EXCEPTION ${e.javaClass.simpleName}: ${e.message}"
            }
            android.util.Log.i("GeminiTest", "RESULT: $result")
        }
    }

    private suspend fun aiReply(text: String): String {
        val provider = AiProviderFactory.create(currentSettings)
        if (provider == null) {
            return "I can't answer that on-device. Enable an AI provider in Settings, or try one of my built-in commands like the time, date, flashlight, or opening an app."
        }
        if (currentSettings.listeningSounds) sounds.play(SiriSound.THINKING)
        return try {
            provider.complete(SYSTEM_PROMPT, text)
        } catch (e: Exception) {
            "Sorry, the AI request failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ------------------------------------------------------------- plumbing

    private fun hasRecordPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = getString(R.string.notification_channel_desc) }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun startForeground() {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val captureIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, AssistantService::class.java).setAction(ACTION_CAPTURE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text, "Hey Siri"))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .addAction(0, "Talk", captureIntent)
            .addAction(0, getString(R.string.notification_stop), stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

}