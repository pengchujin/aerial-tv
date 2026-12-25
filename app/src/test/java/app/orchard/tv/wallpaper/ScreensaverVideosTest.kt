package app.orchard.tv.wallpaper

import android.content.Context
import android.media.MediaMetadataRetriever
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaMetadataRetriever
import java.io.File
import java.io.RandomAccessFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ScreensaverVideosTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val root get() = File(context.filesDir, "screensaver-videos")

    private fun upload(): File = File.createTempFile("video", ".mov", context.cacheDir).apply {
        writeText("uploaded bytes")
        ShadowMediaMetadataRetriever.addMetadata(absolutePath, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO, "yes")
        ShadowMediaMetadataRetriever.addMetadata(absolutePath, MediaMetadataRetriever.METADATA_KEY_DURATION, "2000")
    }

    private fun stored(id: String, bytes: Long = 1) = File(root, id).apply {
        mkdirs()
        File(this, "info.json").writeText(JSONObject().put("name", "scene.mov").toString())
        RandomAccessFile(File(this, "video.mp4"), "rw").use { it.setLength(bytes) }
    }

    @Test
    fun uploadIsPublishedWithItsNameAndBytesButDoesNotSelectIt() {
        val original = upload()
        val bytes = original.readText()
        val video = ScreensaverVideos.add(context, original, "../phone/scene.mov")
        assertNotNull(video)
        assertEquals("scene.mov", video!!.name)
        assertEquals(bytes, video.file.readText())
        assertEquals(listOf(video), ScreensaverVideos.all(context))
        assertFalse(root.listFiles().orEmpty().any { it.name.startsWith("import-") })
        assertFalse(context.getSharedPreferences("wallpaper", Context.MODE_PRIVATE).contains("screensaver"))
    }

    @Test
    fun rejectsEmptyFilesAudioAndUnknownExtensionsWithoutPublishing() {
        val empty = File.createTempFile("empty", ".mp4", context.cacheDir)
        assertNull(ScreensaverVideos.add(context, empty, "empty.mp4"))
        val audio = upload()
        ShadowMediaMetadataRetriever.addMetadata(audio.absolutePath, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO, "no")
        assertNull(ScreensaverVideos.add(context, audio, "audio.mov"))
        assertNull(ScreensaverVideos.add(context, upload(), "script.html"))
        assertTrue(ScreensaverVideos.all(context).isEmpty())
    }

    @Test
    fun rejectsOversizedUploadBeforeCopyingAndPreservesTheLibrary() {
        val old = stored("a".repeat(32))
        val large = upload()
        RandomAccessFile(large, "rw").use { it.setLength(ScreensaverVideos.MAX_FILE_BYTES + 1) }
        assertNull(ScreensaverVideos.add(context, large, "large.mov"))
        assertEquals(listOf(old.name), ScreensaverVideos.all(context).map { it.id })
    }

    @Test
    fun aFullLibraryHasNoRoomAndDoesNotEvictExistingFilms() {
        repeat(64) { stored(it.toString().padStart(32, '0')) }
        assertEquals(0L, ScreensaverVideos.room(context))
        assertNull(ScreensaverVideos.add(context, upload(), "one-more.mp4"))
        assertEquals(64, ScreensaverVideos.all(context).size)
    }

    @Test
    fun roomLeavesHalfTheFreeSpaceAndNeverPassesTheFileCap() {
        val free = File(context.filesDir, "screensaver-videos").apply { mkdirs() }.usableSpace
        val room = ScreensaverVideos.room(context)
        assertTrue(room <= free / 2 && room <= ScreensaverVideos.MAX_FILE_BYTES)
    }

    @Test
    fun aStreamingUploadOwnsTheLastSlotUntilItFails() {
        repeat(63) { stored(it.toString().padStart(32, '0')) }
        val first = object : java.io.ByteArrayInputStream(ByteArray(0)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                // A second request arrives before the first has written anything.
                assertEquals(0L, ScreensaverVideos.room(context))
                val second = ByteArray(10).inputStream()
                assertNull(ScreensaverVideos.receive(context, second, 10, "second.mp4"))
                assertEquals(10, second.available())
                return -1
            }
        }
        assertNull(ScreensaverVideos.receive(context, first, 10, "first.mp4"))
        assertTrue(ScreensaverVideos.room(context) >= 10)
        assertEquals(63, ScreensaverVideos.all(context).size)
        assertFalse(root.listFiles().orEmpty().any { it.name.startsWith("import-") })
    }

    @Test
    fun roomReclaimsAbandonedImportsBeforeAnotherUploadIsAdmitted() {
        val saved = stored("a".repeat(32))
        val staging = stored("import-" + "b".repeat(32))
        val part = File(root, "import-" + "c".repeat(32) + ".part").apply { writeText("interrupted") }
        val recent = File(root, "import-" + "d".repeat(32) + ".part").apply { writeText("recent") }
        val other = File(root, "import-notes.txt").apply { writeText("keep") }
        for (file in listOf(saved, staging, part, other)) assertTrue(file.setLastModified(1000))

        // The phone checks videoRoom before it sends any bytes.
        ScreensaverVideos.room(context)

        assertFalse(part.exists())
        assertFalse(staging.exists())
        assertEquals("recent", recent.readText())
        assertEquals("keep", other.readText())
        assertEquals(listOf(saved.name), ScreensaverVideos.all(context).map { it.id })
    }

    @Test
    fun anOldPartBeingPublishedSurvivesBothSpaceChecks() {
        root.mkdirs()
        val part = File(root, "import-" + "e".repeat(32) + ".part").apply { writeText("complete") }
        ShadowMediaMetadataRetriever.addMetadata(part.absolutePath, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO, "yes")
        ShadowMediaMetadataRetriever.addMetadata(part.absolutePath, MediaMetadataRetriever.METADATA_KEY_DURATION, "2000")
        assertTrue(part.setLastModified(1000))
        val film = ScreensaverVideos.add(context, part, "slow.mp4")
        assertEquals("complete", film?.file?.readText())
    }

    @Test
    fun cleanupDoesNotDeleteAnActiveStreamWhenTheClockJumps() {
        val first = object : java.io.ByteArrayInputStream(ByteArray(0)) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val part = root.listFiles()!!.single { it.name.endsWith(".part") }
                assertTrue(part.setLastModified(1000))
                ScreensaverVideos.room(context)
                assertTrue(part.isFile)
                val empty = File.createTempFile("empty", ".mp4", context.cacheDir)
                assertNull(ScreensaverVideos.add(context, empty, "empty.mp4"))
                assertTrue(part.isFile)
                return -1
            }
        }
        assertNull(ScreensaverVideos.receive(context, first, 10, "first.mp4"))
        assertFalse(root.listFiles().orEmpty().any { it.name.startsWith("import-") })
    }

    @Test
    fun brokenOrOversizedStreamsLeaveNothingBehind() {
        val short = "short".toByteArray().inputStream()
        assertNull(ScreensaverVideos.receive(context, short, 100, "cut.mp4"))
        val unread = "never read".toByteArray().inputStream()
        assertNull(ScreensaverVideos.receive(context, unread, ScreensaverVideos.MAX_FILE_BYTES + 1, "huge.mp4"))
        assertEquals(10, unread.available())
        assertTrue(ScreensaverVideos.all(context).isEmpty())
        assertFalse(root.listFiles().orEmpty().any { it.name.startsWith("import-") })
    }

    @Test
    fun partialAndMalformedImportsAreNotPlayable() {
        val good = stored("a".repeat(32))
        stored("b".repeat(32)).resolve("info.json").writeText("broken")
        stored("import-" + "c".repeat(32))
        stored("d".repeat(32)).resolve("video.mp4").delete()
        assertEquals(listOf(good.name), ScreensaverVideos.all(context).map { it.id })
    }

    @Test
    fun deletionAcceptsOnlyLibraryIdsAndLeavesOtherOwnerFilesAlone() {
        val photo = File(context.filesDir, "keep.jpg").apply { writeText("owner photo") }
        assertFalse(ScreensaverVideos.delete(context, "../keep.jpg"))
        assertTrue(photo.exists())
        val film = stored("e".repeat(32))
        assertTrue(ScreensaverVideos.delete(context, film.name))
        assertTrue(photo.exists())
        assertFalse(ScreensaverVideos.delete(context, film.name))
    }

    @Test
    fun longTitleKeepsItsExtension() {
        val title = ScreensaverVideos.titleOf("C:\\films\\" + "a".repeat(200) + ".MP4")
        assertEquals(120, title!!.length)
        assertTrue(title.endsWith(".MP4"))
        assertEquals("trip.mov", ScreensaverVideos.titleOf("/sdcard/trip.mov"))
        assertNull(ScreensaverVideos.titleOf("photo.jpg"))
        assertNull(ScreensaverVideos.titleOf("noextension"))
        // Not cut through a surrogate pair.
        val emoji = "a".repeat(115) + "\uD83C\uDF04" + ".mp4"
        assertEquals("a".repeat(115) + ".mp4", ScreensaverVideos.titleOf(emoji))
    }
}
