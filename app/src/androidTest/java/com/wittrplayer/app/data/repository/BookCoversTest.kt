package com.wittrplayer.app.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.wittrplayer.app.data.local.entity.FeedEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** The picture of a folder, with a real image. */
class BookCoversTest {

    private val bed = DownloadTestBed()
    private val folder = File(bed.context.cacheDir, "cover-test").apply { deleteRecursively(); mkdirs() }
    private var files = emptyList<FolderFile>()
    private val covers = BookCovers(bed.context, bed.db.feedDao(), bed.episodes, object : FolderReader(bed.context) { override fun list(folderUri: String) = files })

    @After
    fun close() {
        folder.deleteRecursively()
        bed.close()
    }

    private fun image(name: String, width: Int, height: Int): FolderFile {
        val file = File(folder, name)
        file.outputStream().use { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        return FolderFile(Uri.fromFile(file).toString(), name, "image/jpeg", file.length(), 1L)
    }

    @Test
    fun anImageInTheFolder_isCopiedSmall_andFoundAgainWhenTheCopyIsGone() = runBlocking {
        val uri = "content://docs/tree/primary%3ACover${System.nanoTime()}"
        val id = bed.db.feedDao().upsertFeed(FeedEntity(url = uri, title = "Book", isVirtualFeed = true, virtualFeedFolderPath = uri))
        suspend fun cover() = bed.db.feedDao().getFeedById(id)!!.imageUrl

        covers.loadMissing()
        assertNull(cover())
        files = listOf(image("scan.jpg", 100, 100), image("cover.jpg", 3_000, 1_500))
        val originals = folder.listFiles()!!.associate { it.name to it.length() }
        covers.loadMissing()
        assertNull("not looked for again at once", cover())

        covers.lookAgain(bed.db.feedDao().getFeedById(id)!!)
        var waited = 0
        while (cover() == null && waited++ < 100) Thread.sleep(50)
        val copy = File(Uri.parse(cover()).path!!)
        BitmapFactory.decodeFile(copy.path).run { assertEquals(600 to 300, width to height) }
        val first = cover()
        copy.delete()
        Thread.sleep(5)
        covers.loadMissing()
        assertNotEquals(first, cover())
        assertEquals("nothing in the user's folder changes", originals, folder.listFiles()!!.associate { it.name to it.length() })
    }
}
