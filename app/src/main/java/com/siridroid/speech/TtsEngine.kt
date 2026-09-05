package com.siridroid.speech

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

class TtsEngine(context: Context) {

    private var ready = false
    private val tts = TextToSpeech(context) { status ->
        ready = status == TextToSpeech.SUCCESS
    }

    private var onDone: (() -> Unit)? = null
    private var utteranceId = 0

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                val cb = onDone
                onDone = null
                cb?.invoke()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                val cb = onDone
                onDone = null
                cb?.invoke()
            }
        })
    }

    fun speak(text: String, done: (() -> Unit)? = null) {
        if (!ready || text.isBlank()) {
            done?.invoke()
            return
        }
        tts.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        tts.language = Locale.US
        tts.setSpeechRate(0.95f)
        onDone = done
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "utt-${utteranceId++}")
    }

    fun stop() {
        tts.stop()
    }

    fun shutdown() {
        onDone = null
        tts.stop()
        tts.shutdown()
    }
}