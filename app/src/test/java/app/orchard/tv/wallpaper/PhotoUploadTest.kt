package app.orchard.tv.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PhotoUploadTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun failedWritesLeaveNothingForThePhotoPicker() {
        val dir = temp.newFolder("photos")
        val upload = temp.newFile("upload.bin")
        upload.writeText("input")
        assertNull(storePhoto(dir, upload) { it.write(1); false })
        assertNull(storePhoto(dir, upload) { it.write(2); throw IOException("full") })
        assertNull(storePhoto(dir, upload) { true })
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun failedMoveDoesNotReturnAPhotoId() {
        val unavailable = File(temp.root, "missing")
        assertNull(storePhoto(unavailable, temp.newFile()) { it.write(1); true })
    }

    @Test fun uploadsInTheSameMillisecondKeepBothPicturesAndTheOriginal() {
        val dir = temp.newFolder("photos")
        val now = 42L
        val original = File(dir, "${now.toString(36)}.jpg").apply { writeText("original") }
        fun add(text: String) = checkNotNull(storePhoto(dir, temp.newFile(), now) { out ->
            out.write(text.toByteArray())
            true
        })
        val first = add("first")
        val second = add("second")
        assertNotEquals(first, second)
        assertEquals("original", original.readText())
        assertEquals("first", File(dir, first.removePrefix("photo:") + ".jpg").readText())
        assertEquals("second", File(dir, second.removePrefix("photo:") + ".jpg").readText())
    }
}
