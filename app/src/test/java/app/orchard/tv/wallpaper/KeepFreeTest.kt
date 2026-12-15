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

    @Test fun aConcurrentFilmCountsAgainstBothStorageLimits() {
        // 2 GiB free, so the film library can initially take 1 GiB. A 768 MiB stream
        // leaves 256 MiB, regardless of how much of it has already reached disk.
        for (written in listOf(0L, 128L, 768L)) {
            assertEquals(256 * mb, ScreensaverVideos.roomForUpload(
                (2048 - written) * mb, 4096 * mb, 0, 768 * mb, written * mb,
            ))
        }
    }

    @Test fun bytesAlreadyWrittenDoNotSpendTheFreeSpaceReserveTwice() {
        // 1.5 GiB free on a large partition. The 1 GiB reserve limits the next film.
        for (written in listOf(0L, 128L, 384L)) {
            assertEquals(128 * mb, ScreensaverVideos.roomForUpload(
                (1536 - written) * mb, 16384 * mb, 128 * mb, 384 * mb, written * mb,
            ))
        }
    }

    @Test fun noStreamsStillObservesTheFileCapAndTheLibraryShare() {
        assertEquals(256 * mb, ScreensaverVideos.roomForUpload(1024 * mb, 4096 * mb, 512 * mb, 0, 0))
        assertEquals(ScreensaverVideos.MAX_FILE_BYTES, ScreensaverVideos.roomForUpload(
            8192 * mb, 16384 * mb, 0, 0, 0,
        ))
    }
}
