package com.siridroid.sounds

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.annotation.RawRes
import com.siridroid.R

/**
 * Maps the extracted iOS assistant sounds to assistant events.
 * Source mapping (from the user):
 *  - listening started (wake word / manual activate)  -> jbl_begin_sae
 *  - listening sound when AI is enabled               -> siri_begin_improved
 *  - AI thinking                                      -> jbl_latency_sae
 *  - end of listening                                 -> jbl_success_sae
 *  - cancelled / could not understand                 -> attending_window_end
 */
enum class SiriSound(@RawRes val resId: Int) {
    LISTENING_START(R.raw.jbl_begin_sae),
    AI_LISTENING_START(R.raw.siri_begin_improved),
    THINKING(R.raw.jbl_latency_sae),
    LISTENING_END(R.raw.jbl_success_sae),
    CANCELLED(R.raw.attending_window_end),
}

class SoundPlayer(context: Context) {
    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val loadedIds = mutableMapOf<SiriSound, Int>()

    init {
        SiriSound.entries.forEach { s ->
            loadedIds[s] = pool.load(context, s.resId, 1)
        }
    }

    fun play(sound: SiriSound) {
        val id = loadedIds[sound] ?: return
        pool.play(id, 1f, 1f, 1, 0, 1f)
    }

    fun release() {
        pool.release()
    }
}