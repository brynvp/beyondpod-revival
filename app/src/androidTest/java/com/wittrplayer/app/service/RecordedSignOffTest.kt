package com.wittrplayer.app.service

import android.content.res.AssetFileDescriptor
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.data.repository.silence
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "Tinkety tonk" as a recording: the file that the app was built with plays, and the phone's voice says the phrase when there is none
 * or it cannot be played.
 */
class RecordedSignOffTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "sign-off-test.wav")
    private var spoken = 0
    private val voice = object : SignOff { override suspend fun play() { spoken++ } }

    @After
    fun cleanUp() { file.delete() }

    private fun open(): AssetFileDescriptor = AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length())

    @Test
    fun theAppIsBuiltWithoutARecording_soThePhonesVoiceSaysIt() = runBlocking {
        // The owner adds the file later: res/raw/tinkety_tonk, found by this name
        assertEquals("tinkety_tonk", RecordedSignOff.RESOURCE)
        assertEquals(0, context.resources.getIdentifier(RecordedSignOff.RESOURCE, "raw", context.packageName))
        assertNull(RecordedSignOff.recording(context))
        RecordedSignOff({ RecordedSignOff.recording(context) }, voice).play()
        assertEquals(1, spoken)
    }

    @Test
    fun aRecording_isPlayedToItsEnd_andTheVoiceStaysSilent() = runBlocking {
        file.writeBytes(silence(2))
        val start = SystemClock.elapsedRealtime()
        RecordedSignOff(::open, voice).play()
        val took = SystemClock.elapsedRealtime() - start
        assertEquals(0, spoken)
        // It returns when the sound is over, not before: after every episode the next one waits for it
        assertTrue("it took $took ms", took in 1_500..15_000)
    }

    @Test
    fun aFileThatIsNoSound_orCannotBeOpened_leavesItToTheVoice() = runBlocking {
        file.writeBytes(ByteArray(4_000) { 7 })
        RecordedSignOff(::open, voice).play()
        assertEquals(1, spoken)
        RecordedSignOff({ throw java.io.FileNotFoundException("gone") }, voice).play()
        assertEquals(2, spoken)
        file.writeBytes(ByteArray(0))
        RecordedSignOff(::open, voice).play()
        assertEquals(3, spoken)
    }
}
