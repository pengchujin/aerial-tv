package app.orchard.tv.wallpaper

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO

class DailyPhotoCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val file get() = File(temp.root, "20261223.jpg")
    private val jpeg get() = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "jpeg", it)
    }.toByteArray()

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
