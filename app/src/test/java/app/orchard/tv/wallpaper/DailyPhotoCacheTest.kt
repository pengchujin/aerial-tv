package app.orchard.tv.wallpaper

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The markers of a whole JPEG around [text]; android.jar has no javax.imageio to make a real one with. */
internal fun fakeJpeg(text: String): ByteArray =
    byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte()) + text.padEnd(200, '.').toByteArray() +
        byteArrayOf(0xff.toByte(), 0xd9.toByte())

class DailyPhotoCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val file get() = File(temp.root, "20261223.jpg")
    private val jpeg get() = fakeJpeg("picture")

    @Test fun missingTextAndTruncatedJpegsAreDownloadedAgain() {
        val bytes = jpeg
        assertFalse(isCompleteDailyJpeg(file))
        for (bad in listOf("not an image".toByteArray(), bytes.copyOf(20))) {
            file.writeBytes(bad)
            assertFalse(isCompleteDailyJpeg(file))
            assertTrue(cacheDailyJpeg(file) { it.writeBytes(bytes) })
            assertTrue(isCompleteDailyJpeg(file))
            assertArrayEquals(bytes, file.readBytes())
        }
        assertFalse(cacheDailyJpeg(file) { fail("complete photo should not be downloaded") })
    }

    @Test fun paddingAfterTheEndMarkerIsStillAWholePicture() {
        file.writeBytes(jpeg + ByteArray(8))
        assertTrue(isCompleteDailyJpeg(file))
    }

    @Test fun invalidResponseDoesNotPublishAFile() {
        assertThrows(IOException::class.java) {
            cacheDailyJpeg(file) { it.writeText("<html>error</html>") }
        }
        assertFalse(file.exists())
        assertEquals(emptyList<String>(), temp.root.list()!!.toList())
    }

    @Test fun interruptedReplacementLeavesPreviousFileUntilRetry() {
        val bad = jpeg.copyOf(20)
        file.writeBytes(bad)
        assertThrows(IOException::class.java) {
            cacheDailyJpeg(file) {
                it.writeBytes(jpeg.copyOf(30))
                throw IOException("interrupted")
            }
        }
        assertArrayEquals(bad, file.readBytes())
        assertEquals(listOf(file.name), temp.root.list()!!.toList())
        val bytes = jpeg
        assertTrue(cacheDailyJpeg(file) { it.writeBytes(bytes) })
        assertArrayEquals(bytes, file.readBytes())
    }
}
