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
import com.siridroid.audio.AudioEngine
import com.siridroid.commands.CommandEngine
import com.siridroid.core.AppSettings
import com.siridroid.core.AssistantBridge
import com.siridroid.core.Phase
import com.siridroid.core.Settings
import com.siridroid.models.ModelManager
import com.siridroid.sounds.SiriSound
import com.siridroid.sounds.SoundPlayer
import com.siridroid.speech.TtsEngine
import com.siridroid.speech.VoskEngine
import com.siridroid.speech.VoskEvent
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class AssistantService : Service() {

    companion object {
        private const val ACTION_START = "com.siridroid.action.START"
        private const val ACTION_STOP = "com.siridroid.action.STOP"
        private const val ACTION_CAPTURE = "com.siridroid.action.CAPTURE"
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
    private val nudges = Channel<Unit>(Channel.CONFLATED)
    private val settingsLoadedOnce = CompletableDeferred<Unit>()
    private val captureToken = AtomicLong(0)

    @Volatile
    private var pendingCapture = false

    @Volatile
    private var releaseMicAfterRead = false

    @Volatile
    private var destroyed = false

    private var foregroundStarted = false
    private var initialized = false
    private lateinit var tts: TtsEngine
    private lateinit var sounds: SoundPlayer
    private lateinit var audio: AudioEngine
    private lateinit var vosk: VoskEngine
    private lateinit var commands: CommandEngine

    @Volatile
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
        observeSettings()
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
            else -> Unit
        }
        // Claim a non-microphone foreground type immediately. The engine
        // upgrades to the microphone type only while AudioRecord is open.
        if (!foregroundStarted) {
            startAsForeground(microphone = false)
            foregroundStarted = true
        }
        startEngine()
        return START_STICKY
    }

    override fun onDestroy() {
        destroyed = true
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
        foregroundStarted = false
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ---------------------------------------------------------------- engine

    private fun observeSettings() {
        settingsJob?.cancel()
        settingsJob = scope.launch {
            var previous: AppSettings? = null
            Settings.settingsFlow.collect { incoming ->
                val prev = previous
                previous = incoming
                currentSettings = incoming
                if (prev == null) {
                    if (initialized) vosk.setWakePhrase(incoming.wakePhrase)
                    if (!settingsLoadedOnce.isCompleted) settingsLoadedOnce.complete(Unit)
                } else if (initialized) {
                    if (incoming.wakePhrase != prev.wakePhrase) vosk.setWakePhrase(incoming.wakePhrase)
                    if (incoming.wakeWordEnabled != prev.wakeWordEnabled) {
                        onWakeWordToggled(incoming.wakeWordEnabled)
                    }
                }
            }
        }
    }

    private fun onWakeWordToggled(enabled: Boolean) {
        if (!enabled) {
            // A capture already in progress may finish; everything else drops the mic now.
            if (AssistantBridge.phase.value != Phase.CAPTURING) {
                releaseMicAfterRead = true
                if (audio.running) audio.interrupt() else nudgeEngine()
            }
        } else {
            nudgeEngine()
        }
    }

    private fun startEngine() {
        if (engineJob?.isActive == true) {
            nudgeEngine()
            return
        }
        engineJob = scope.launch {
            try {
                runEngine()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AssistantBridge.setError(e.message ?: "Assistant error: ${e.javaClass.simpleName}")
                AssistantBridge.setPhase(Phase.ERROR)
                releaseMicrophone()
                startAsForeground(microphone = false)
            }
        }
    }

    private suspend fun runEngine() {
        if (!hasRecordPermission()) {
            AssistantBridge.setError("Microphone permission is required.")
            AssistantBridge.setPhase(Phase.ERROR)
            startAsForeground(microphone = false)
            return
        }
        settingsLoadedOnce.await()
        if (!currentCoroutineContext().isActive || destroyed) return

        AssistantBridge.setPhase(Phase.LOADING_MODEL)
        if (!ModelManager.isInstalled(this@AssistantService)) {
            ModelManager.ensureInstalled(this@AssistantService)
        }
        if (!currentCoroutineContext().isActive || destroyed) return
        vosk.loadModel(ModelManager.modelDir(this@AssistantService).absolutePath)
        vosk.setWakePhrase(currentSettings.wakePhrase)
        AssistantBridge.setError(null)

        while (currentCoroutineContext().isActive && !destroyed) {
            val phase = AssistantBridge.phase.value
            if (phase == Phase.ERROR) {
                startAsForeground(microphone = false)
                waitForNudge()
                if (!currentCoroutineContext().isActive || destroyed) return
                AssistantBridge.setError(null)
                continue
            }
            val wakeOn = currentSettings.wakeWordEnabled
            val busy = phase == Phase.THINKING || phase == Phase.SPEAKING
            if (!wakeOn && (busy || !pendingCapture)) {
                if (!busy &&
                    (phase == Phase.LISTENING || phase == Phase.CAPTURING || phase == Phase.LOADING_MODEL)
                ) {
                    AssistantBridge.setTranscript("")
                    AssistantBridge.setPhase(Phase.IDLE)
                }
                startAsForeground(microphone = false)
                waitForNudge()
                continue
            }
            listen(pushToTalk = pendingCapture || !wakeOn)
        }
    }

    /**
     * Holds the microphone until wake-word mode is turned off, the capture
     * session ends while wake word is off, or the engine is stopped.
     * With the wake word on, this returns only when that session should end.
     */
    private suspend fun listen(pushToTalk: Boolean) {
        startAsForeground(microphone = true)
        try {
            if (!audio.start()) {
                AssistantBridge.setError("Could not open the microphone.")
                AssistantBridge.setPhase(Phase.ERROR)
                return
            }
            vosk.start()
            AssistantBridge.setError(null)
            if (pushToTalk || pendingCapture) {
                pendingCapture = false
                onWake(manual = true)
            } else {
                AssistantBridge.setPhase(Phase.LISTENING)
            }
            val chunk = ByteArray(AudioEngine.CHUNK_BYTES)
            while (currentCoroutineContext().isActive && audio.running && !releaseMicAfterRead) {
                if (!currentSettings.wakeWordEnabled &&
                    AssistantBridge.phase.value == Phase.LISTENING
                ) {
                    return
                }
                if (pendingCapture) {
                    val phase = AssistantBridge.phase.value
                    if (phase != Phase.THINKING && phase != Phase.SPEAKING) {
                        pendingCapture = false
                        onWake(manual = true)
                    }
                }
                val n = audio.read(chunk)
                if (releaseMicAfterRead || !audio.running) return
                if (n <= 0) continue
                when (val ev = vosk.feed(chunk, n)) {
                    is VoskEvent.Partial -> handlePartial(ev.text)
                    is VoskEvent.Final -> handleFinal(ev.text)
                    null -> Unit
                }
            }
        } finally {
            releaseMicAfterRead = false
            releaseMicrophone()
            val phase = AssistantBridge.phase.value
            if (!currentSettings.wakeWordEnabled &&
                phase != Phase.THINKING && phase != Phase.SPEAKING && phase != Phase.ERROR
            ) {
                AssistantBridge.setTranscript("")
                AssistantBridge.setPhase(Phase.IDLE)
            }
            if (!currentSettings.wakeWordEnabled || phase == Phase.ERROR) {
                startAsForeground(microphone = false)
            }
        }
    }

    private fun releaseMicrophone() {
        audio.stop()
        if (initialized) vosk.stop()
    }

    private fun stopEngine() {
        val job = engineJob
        engineJob = null
        releaseMicAfterRead = true
        if (initialized) audio.interrupt()
        job?.cancel()
        runBlocking {
            withTimeoutOrNull(2_000) { job?.join() }
        }
        if (initialized) {
            releaseMicrophone()
            tts.stop()
        }
        releaseMicAfterRead = false
        pendingCapture = false
        AssistantBridge.setTranscript("")
        AssistantBridge.setPhase(Phase.IDLE)
    }

    private fun nudgeEngine() {
        nudges.trySend(Unit)
    }

    private suspend fun waitForNudge() {
        nudges.receive()
    }

    // ----------------------------------------------------------- event handling

    private fun handlePartial(text: String) {
        if (text.isBlank()) return
        when (AssistantBridge.phase.value) {
            Phase.LISTENING -> if (currentSettings.wakeWordEnabled && isWakePhrase(text)) onWake(manual = false)
            Phase.CAPTURING -> AssistantBridge.setTranscript(text)
            else -> Unit
        }
    }

    private fun handleFinal(text: String) {
        when (AssistantBridge.phase.value) {
            Phase.LISTENING -> {
                if (currentSettings.wakeWordEnabled && isWakePhrase(text)) onWake(manual = false)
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
        val phase = AssistantBridge.phase.value
        val allowed = phase == Phase.LISTENING || phase == Phase.CAPTURING ||
            (manual && (phase == Phase.IDLE || phase == Phase.LOADING_MODEL))
        if (!allowed) return
        if (!manual && !currentSettings.wakeWordEnabled) return

        if (currentSettings.listeningSounds) {
            sounds.play(
                if (currentSettings.aiProvider != com.siridroid.core.AiProviderType.NONE)
                    SiriSound.AI_LISTENING_START else SiriSound.LISTENING_START
            )
        }
        val token = captureToken.incrementAndGet()
        AssistantBridge.setTranscript("")
        vosk.setMode(VoskEngine.Mode.CAPTURE)
        AssistantBridge.setPhase(Phase.CAPTURING)
        startAsForeground(microphone = true)

        scope.launch {
            delay(CAPTURE_TIMEOUT_MS)
            if (captureToken.get() == token && AssistantBridge.phase.value == Phase.CAPTURING) {
                cancelCapture()
            }
        }
    }

    private fun cancelCapture() {
        captureToken.incrementAndGet()
        if (currentSettings.listeningSounds) sounds.play(SiriSound.CANCELLED)
        AssistantBridge.setTranscript("")
        if (currentSettings.wakeWordEnabled) {
            vosk.setMode(VoskEngine.Mode.WAKE)
            vosk.reset()
            AssistantBridge.setPhase(Phase.LISTENING)
            startAsForeground(microphone = true)
        } else {
            releaseMicAfterRead = true
            audio.interrupt()
            AssistantBridge.setPhase(Phase.IDLE)
        }
    }

    private fun onQuery(text: String) {
        captureToken.incrementAndGet()
        if (currentSettings.listeningSounds) sounds.play(SiriSound.LISTENING_END)
        // Wake word off: this utterance is done, so the read loop must drop the mic
        // before thinking and speaking. The loop is on this thread, past read().
        if (!currentSettings.wakeWordEnabled) releaseMicAfterRead = true
        AssistantBridge.setPhase(Phase.THINKING)

        scope.launch {
            val reply = commands.tryHandle(text) ?: aiReply(text)
            AssistantBridge.addMessage(text, reply)
            AssistantBridge.setPhase(Phase.SPEAKING)
            tts.speak(reply) { afterSpeaking() }
        }
    }

    private fun afterSpeaking() {
        scope.launch {
            AssistantBridge.setTranscript("")
            if (currentSettings.wakeWordEnabled && audio.running) {
                vosk.setMode(VoskEngine.Mode.WAKE)
                vosk.reset()
                AssistantBridge.setPhase(Phase.LISTENING)
                startAsForeground(microphone = true)
            } else {
                AssistantBridge.setPhase(Phase.IDLE)
                if (currentSettings.wakeWordEnabled || pendingCapture) nudgeEngine()
            }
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

    private fun startAsForeground(microphone: Boolean) {
        val notification = buildNotification(microphone)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (microphone) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIF_ID, notification, type)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && microphone) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
        foregroundStarted = true
    }

    private fun buildNotification(microphone: Boolean): Notification {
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
        val title = when {
            !microphone -> getString(R.string.notification_title_idle)
            !currentSettings.wakeWordEnabled -> getString(R.string.notification_title_capture)
            else -> getString(R.string.notification_title)
        }
        val text = when {
            !microphone -> getString(R.string.notification_text_idle)
            !currentSettings.wakeWordEnabled -> getString(R.string.notification_text_capture)
            else -> getString(R.string.notification_text, currentSettings.wakePhrase.ifBlank { "Hey Siri" })
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .addAction(0, "Talk", captureIntent)
            .addAction(0, getString(R.string.notification_stop), stopIntent)
            .build()
    }
}
