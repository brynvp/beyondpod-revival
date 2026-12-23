package com.wittrplayer.app.service

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.wittrplayer.app.data.settings.TinketyTonk
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import javax.inject.Inject

/**
 * The sound after playback has finished. [SpokenSignOff] says "Tinkety tonk" with Android's text-to-speech. A recorded
 * clip can replace it later: bind another implementation in `SignOffModule`.
 */
interface SignOff {
    /** Returns once the sound has played, or could not play. */
    suspend fun play()
}

/** Decides when the app says "Tinkety tonk". Pause and stop never get here: only the ends below do. */
object SignOffPolicy {

    enum class End {
        /** An episode played to the end and the next one is about to start, or nothing follows. */
        EPISODE,
        /** The queue played to the end, or continuous playback stopped after an episode. */
        QUEUE,
        /** The sleep timer paused playback. */
        SLEEP_TIMER
    }

    fun shouldSay(setting: TinketyTonk, end: End, isCasting: Boolean): Boolean = !isCasting && when (setting) {
        TinketyTonk.OFF           -> false
        TinketyTonk.END_OF_QUEUE  -> end != End.EPISODE
        TinketyTonk.EVERY_EPISODE -> true
    }
}

class SpokenSignOff @Inject constructor(@ApplicationContext private val context: Context) : SignOff {

    override suspend fun play() {
        val ready = CompletableDeferred<Boolean>()
        val done = CompletableDeferred<Unit>()
        val tts = TextToSpeech(context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
        try {
            if (withTimeoutOrNull(5_000) { ready.await() } != true) {
                AppLog.w(TAG, "Text-to-speech is not available")
                return
            }
            if (tts.isLanguageAvailable(Locale.UK) >= TextToSpeech.LANG_AVAILABLE) tts.language = Locale.UK
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) { done.complete(Unit) }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { done.complete(Unit) }
                override fun onError(utteranceId: String?, errorCode: Int) { done.complete(Unit) }
            })
            if (tts.speak(TEXT, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE) != TextToSpeech.SUCCESS) return
            withTimeoutOrNull(10_000) { done.await() }
        } finally {
            tts.shutdown()
        }
    }

    private companion object {
        const val TAG = "WP.Playback"
        const val TEXT = "Tinkety tonk"
        const val UTTERANCE = "tinkety_tonk"
    }
}
