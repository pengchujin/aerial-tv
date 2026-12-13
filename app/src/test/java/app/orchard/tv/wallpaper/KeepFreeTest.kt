package app.orchard.tv.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Test

class KeepFreeTest {
    private val mb = 1024L * 1024

    @Test fun largePartitionsKeepAGigabyte() {
        assertEquals(1024 * mb, ScreensaverVideos.keepFree(32 * 1024 * mb))
    }

    // Issue #1975: Sony BRAVIA VH1, about 4 GB of data.
    @Test fun smallPartitionsKeepAnEighth() {
        assertEquals(512 * mb, ScreensaverVideos.keepFree(4 * 1024 * mb))
        assertEquals(256 * mb, ScreensaverVideos.keepFree(1024 * mb))
    }

    @Test fun unknownSizeKeepsTheGigabyte() {
        assertEquals(1024 * mb, ScreensaverVideos.keepFree(0))
    }
}
