package mobi.beyondpod.revival.service

import android.media.audiofx.LoudnessEnhancer
import android.util.Log

/**
 * Software gain beyond 0 dB through [LoudnessEnhancer] (§7.6). NEVER set player.volume > 1.0f.
 *
 * Some devices cannot provide the effect, and then creating or using it throws. Playback goes on without the boost.
 */
class VolumeBoost(private val createEnhancer: (audioSessionId: Int) -> LoudnessEnhancer = ::LoudnessEnhancer) {

    private var enhancer: LoudnessEnhancer? = null

    /** @param level 1 = no boost (0 dB), 2–10 = ~1 dB per step (max 10 dB) */
    fun apply(audioSessionId: Int, level: Int) {
        val gainMillibels = if (level <= 1) 0 else ((level - 1) * 111).coerceAtMost(1000)
        if (gainMillibels == 0 && enhancer == null) return   // nothing to switch off
        try {
            val effect = enhancer ?: createEnhancer(audioSessionId).also { enhancer = it }
            effect.setTargetGain(gainMillibels)
            effect.enabled = gainMillibels > 0
        } catch (e: RuntimeException) {
            Log.w("BP.Playback", "Volume boost is not available, playing without it", e)
            release()   // a broken effect is not reused; the next play tries a new one
        }
    }

    fun release() {
        try {
            enhancer?.release()
        } catch (e: RuntimeException) {
            Log.w("BP.Playback", "Could not release the volume boost", e)
        }
        enhancer = null
    }
}
