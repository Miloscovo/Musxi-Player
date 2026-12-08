package tech.musxi.player.ui.player

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import tech.musxi.core.lyrics.LyricLine
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class)
class LyricsShareStorageTest {
    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun rawTranslationSurvivesPlayerTranslationPreference() {
        val ui = LyricsUi(
            phase = LyricsPhase.TIMED,
            lines = listOf(LyricLine(0L, "original", translation = "translated")),
            translation = TranslationUi(chip = TranslationChip.OFF, hasText = true),
        )

        assertNull(ui.translationOf(ui.lines.single()))
        assertEquals("translated", shareableLyricLines(ui).single().translation)
    }

    @Test
    fun bitmapBudgetRejectsOversizedPixelsBeforeAllocation() {
        assertTrue(lyricsCardBitmapWithinBudget(1024, 4096))
        assertTrue(!lyricsCardBitmapWithinBudget(1024, 4097))
        assertTrue(!lyricsCardBitmapWithinBudget(1440, 4096))
    }

    @Test
    fun longLinesUseThePreviewCapsAndStayWithinTheBitmapBudget() {
        val bitmap = renderLyricsCardBitmap(
            LyricsShareCardSpec(
                title = "title",
                artist = "artist",
                lines = listOf(
                    LyricsShareLine(0, "A".repeat(4_096), "B".repeat(4_096)),
                    LyricsShareLine(1, "C".repeat(4_096), "D".repeat(4_096)),
                    LyricsShareLine(2, "E".repeat(4_096), "F".repeat(4_096)),
                    LyricsShareLine(3, "G".repeat(4_096), "H".repeat(4_096)),
                ),
                showTranslation = true,
                theme = LyricsCardTheme.PAPER,
                coverTopColor = Color(0xFF31445A),
                coverBottomColor = Color(0xFF19222E),
                accentColor = Color(0xFF7FA6C9),
            ),
            widthPx = 1080,
        )

        try {
            assertTrue(bitmap.height <= MaxLyricsCardHeightPx)
            assertTrue(bitmap.width.toLong() * bitmap.height <= MaxLyricsCardBitmapBytes / 4L)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun everyShareGetsANewFileAndLeavesEarlierBytesUntouched() {
        val bitmapA = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFF0000.toInt()) }
        val bitmapB = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF0000FF.toInt()) }
        var firstFile: File? = null
        var secondFile: File? = null
        try {
            firstFile = writeLyricsCardShareFile(app, bitmapA).getOrThrow()
            val firstBytes = firstFile.readBytes()
            secondFile = writeLyricsCardShareFile(app, bitmapB).getOrThrow()

            assertNotEquals(firstFile, secondFile)
            assertArrayEquals(firstBytes, firstFile.readBytes())
            assertTrue(!firstBytes.contentEquals(secondFile.readBytes()))
        } finally {
            firstFile?.delete()
            secondFile?.delete()
            bitmapA.recycle()
            bitmapB.recycle()
        }
    }

    @Test
    fun cleanupOnlyRemovesFilesOlderThanRetention() {
        val dir = File(app.cacheDir, "shared-lyrics")
        dir.mkdirs()
        val old = File(dir, "old.png").apply { writeText("old") }
        val fresh = File(dir, "fresh.png").apply { writeText("fresh") }
        val now = 10 * SharedLyricsRetentionMs
        check(old.setLastModified(now - SharedLyricsRetentionMs - 1))
        check(fresh.setLastModified(now - SharedLyricsRetentionMs + 1))

        cleanupStaleSharedLyrics(dir, now)

        assertTrue(!old.exists())
        assertTrue(fresh.exists())
        fresh.delete()
    }

    @Test
    fun galleryRollsBackWhenMediaStoreCannotPublish() {
        val provider = MediaStoreProvider(updateCount = 0)
        provider.attachInfo(app, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        try {
            val result = saveLyricsCardToGallery(app, bitmap, "title")

            assertTrue(result.isFailure)
            assertEquals(1, provider.inserts.get())
            assertEquals(1, provider.updates.get())
            assertEquals(1, provider.deletes.get())
            assertTrue(!provider.insertedFile.exists())
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun dismissalWinsBeforePublishButLosesOnceCommitBegins() {
        val beforePublish = LyricsShareCommitGate()
        assertTrue(beforePublish.dismiss())
        assertTrue(!beforePublish.beginCommit())

        val afterPublish = LyricsShareCommitGate()
        assertTrue(afterPublish.beginCommit())
        assertTrue(!afterPublish.dismiss())
    }

    private class MediaStoreProvider(private val updateCount: Int) : ContentProvider() {
        val inserts = AtomicInteger()
        val updates = AtomicInteger()
        val deletes = AtomicInteger()
        lateinit var insertedFile: File

        override fun onCreate(): Boolean = true

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            inserts.incrementAndGet()
            insertedFile = File(context!!.cacheDir, "pending-gallery.png")
            insertedFile.writeText("pending")
            return Uri.parse("content://${MediaStore.AUTHORITY}/image/1")
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            updates.incrementAndGet()
            return updateCount
        }

        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int {
            deletes.incrementAndGet()
            insertedFile.delete()
            return 1
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val output = ParcelFileDescriptor.open(insertedFile, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY)
            return output
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String = "image/png"
    }
}
