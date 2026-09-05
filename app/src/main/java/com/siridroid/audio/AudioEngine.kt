package com.siridroid.audio

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/**
 * Feeds 16 kHz / mono / 16-bit PCM chunks (the format VOSK expects) from the mic.
 */
class AudioEngine {
    @Volatile
    var running = false
        private set

    private var record: AudioRecord? = null

    fun start(): Boolean {
        if (running) return true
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

    /** Blocking read; returns bytes read or -1 on error. */
    fun read(buffer: ByteArray): Int {
        val rec = record ?: return -1
        if (!running) return -1
        return rec.read(buffer, 0, buffer.size)
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        runCatching { record?.release() }
        record = null
    }

    companion object {
        const val SAMPLE_RATE = 16000
        /** 100 ms of 16 kHz mono 16-bit audio. */
        const val CHUNK_BYTES = 3200
    }
}