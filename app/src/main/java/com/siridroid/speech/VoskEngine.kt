package com.siridroid.speech

import com.siridroid.audio.AudioEngine
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

sealed class VoskEvent {
    data class Partial(val text: String) : VoskEvent()
    data class Final(val text: String) : VoskEvent()
}

/**
 * Wraps the VOSK recognizer in two modes:
 *  - [Mode.WAKE]: a grammar restricted to the wake phrase ("hey siri" / "siri"),
 *    so random speech doesn't produce false positives and CPU stays low.
 *  - [Mode.CAPTURE]: full vocabulary, used to decode the request after waking.
 *
 * All access to the native recognizer is serialized under [lock]: the audio feed
 * loop can run on one thread while the settings job, the capture timeout, or the
 * TTS-finished callback swaps modes on another. Without the lock, closing a
 * recognizer that is mid-`acceptWaveForm` frees native memory that is still being
 * read, which crashes inside Kaldi with a SIGSEGV use-after-free.
 */
class VoskEngine {
    enum class Mode { WAKE, CAPTURE }

    private val lock = Any()
    private var model: Model? = null
    private var recognizer: Recognizer? = null

    @Volatile
    var mode = Mode.WAKE
        private set

    val modelLoaded: Boolean
        get() = synchronized(lock) { model != null }

    init {
        // Quietest public level: warnings and errors only, not recognition text.
        runCatching { LibVosk.setLogLevel(LogLevel.WARNINGS) }
    }

    fun loadModel(modelPath: String) {
        synchronized(lock) {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            if (model != null) {
                runCatching { recognizer?.close() }
                recognizer = null
                runCatching { model?.close() }
                model = null
            }
            model = Model(modelPath)
        }
    }

    fun setWakePhrase(phrase: String) {
        synchronized(lock) {
            wakePhrase = phrase
            if (mode == Mode.WAKE) swapRecognizerLocked()
        }
    }

    fun start() {
        synchronized(lock) {
            mode = Mode.WAKE
            swapRecognizerLocked()
        }
    }

    fun setMode(m: Mode) {
        synchronized(lock) {
            if (mode == m) return
            mode = m
            swapRecognizerLocked()
        }
    }

    /** Clears the current recognizer state without changing the mode. */
    fun reset() {
        synchronized(lock) { swapRecognizerLocked() }
    }

    fun stop() {
        synchronized(lock) {
            runCatching { recognizer?.close() }
            recognizer = null
        }
    }

    fun release() {
        synchronized(lock) {
            runCatching { recognizer?.close() }
            recognizer = null
            runCatching { model?.close() }
            model = null
        }
    }

    /**
     * Feed one PCM chunk; returns an event when there is something to act on.
     */
    fun feed(chunk: ByteArray, len: Int): VoskEvent? = synchronized(lock) {
        val r = recognizer ?: return@synchronized null
        try {
            if (!r.acceptWaveForm(chunk, len)) {
                val partial = textOf(r.partialResult, "partial")
                if (partial.isNotBlank()) VoskEvent.Partial(partial) else null
            } else {
                val final = textOf(r.result, "text")
                VoskEvent.Final(final)
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Callers must hold [lock]. */
    private fun swapRecognizerLocked() {
        runCatching { recognizer?.close() }
        val m = model ?: return
        recognizer = Recognizer(m, AudioEngine.SAMPLE_RATE.toFloat()).apply {
            setWords(true)
            setPartialWords(true)
            if (mode == Mode.WAKE) setGrammar(grammarJson())
        }
    }

    private fun grammarJson(): String {
        val phrases = wakePhrase
            .trim()
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return Json.encodeToString(phrases)
    }

    private fun textOf(json: String, field: String): String {
        return try {
            Json.parseToJsonElement(json).jsonObject[field]?.jsonPrimitive?.content?.trim().orEmpty()
        } catch (e: Exception) {
            ""
        }
    }

    companion object {
        private var wakePhrase = "hey siri"
    }
}