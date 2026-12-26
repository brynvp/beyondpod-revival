package com.wittrplayer.app.service

import android.annotation.SuppressLint
import android.content.res.AssetFileDescriptor
import android.media.MediaPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 * The sound after playback has finished: [RecordedSignOff] plays the recording that the app was built with, and without one
 * [SpokenSignOff] says "Tinkety tonk" with Android's text-to-speech.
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

/**
 * Plays the recording of the phrase when the app was built with one: a sound file named `tinkety_tonk` in `res/raw` (wav, mp3, ogg
 * or m4a). It is looked up by that name each time, so adding the file needs no change here, only a new build. Without the file, or
 * when it cannot be played, the phone's voice says the phrase as before ([fallback]).
 *
 * Like the voice, it plays as media, so the media volume sets how loud it is, and it asks for no audio focus: it never makes another
 * app pause or go quiet.
 */
class RecordedSignOff(private val source: () -> AssetFileDescriptor?, private val fallback: SignOff) : SignOff {

    @Inject constructor(@ApplicationContext context: Context, spoken: SpokenSignOff) : this({ recording(context) }, spoken)

    override suspend fun play() {
        if (!playRecording()) fallback.play()
    }

    /** False when there is no recording, or it could not be played to its end. */
    private suspend fun playRecording(): Boolean {
        val file = try { source() } catch (e: Exception) { AppLog.w(TAG, "The recorded sign-off cannot be opened", e); null } ?: return false
        val done = CompletableDeferred<Boolean>()
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            player.setOnCompletionListener { done.complete(true) }
            player.setOnErrorListener { _, what, extra ->
                AppLog.w(TAG, "The recorded sign-off cannot be played: $what, $extra")
                done.complete(false)
                true
            }
            withContext(Dispatchers.IO) {
                file.use { player.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
                player.prepare()
            }
            player.start()
            // Longer than any phrase. One that never ends counts as not played, and the voice says it
            return withTimeoutOrNull(MAX_MS) { done.await() } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "The recorded sign-off cannot be played", e)
            return false
        } finally {
            player.release()
        }
    }

    companion object {
        /** The name of the sound file in `res/raw`, without its ending. */
        const val RESOURCE = "tinkety_tonk"
        private const val TAG = "WP.Playback"
        private const val MAX_MS = 20_000L

        /** The recording that this build has, or null. Found by name, because a build without the file must still compile. */
        @SuppressLint("DiscouragedApi")
        fun recording(context: Context): AssetFileDescriptor? {
            val id = context.resources.getIdentifier(RESOURCE, "raw", context.packageName)
            return if (id == 0) null else context.resources.openRawResourceFd(id)
        }
    }
}
