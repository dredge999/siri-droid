package com.siridroid.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/**
 * Feeds 16 kHz / mono / 16-bit PCM chunks (the format VOSK expects) from the mic.
 *
 * [stop] releases the recorder. [interrupt] only stops it so a blocking [read]
 * returns; the engine thread then calls [stop]. Both are safe to call while
 * another thread is inside [read].
 */
class AudioEngine {
    @Volatile
    var running = false
        private set

    private val lock = Any()
    private var record: AudioRecord? = null

    fun start(): Boolean {
        synchronized(lock) {
            if (running && record != null) return true
            releaseLocked()
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuf <= 0) return false
            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, 3200 * 4),
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return false
            }
            record = rec
            rec.startRecording()
            running = true
            return true
        }
    }

    /** Blocking read; returns bytes read, or a negative value on error or stop. */
    fun read(buffer: ByteArray): Int {
        val rec = synchronized(lock) {
            if (!running) return -1
            record
        } ?: return -1
        return try {
            rec.read(buffer, 0, buffer.size)
        } catch (e: IllegalStateException) {
            -1
        }
    }

    /**
     * Unblocks a pending [read] without releasing the recorder.
     * The thread that owns the engine must still call [stop].
     */
    fun interrupt() {
        synchronized(lock) {
            running = false
            runCatching { record?.stop() }
        }
    }

    fun stop() {
        synchronized(lock) {
            releaseLocked()
        }
    }

    private fun releaseLocked() {
        running = false
        val rec = record
        record = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
    }

    companion object {
        const val SAMPLE_RATE = 16000
        /** 100 ms of 16 kHz mono 16-bit audio. */
        const val CHUNK_BYTES = 3200
    }
}
