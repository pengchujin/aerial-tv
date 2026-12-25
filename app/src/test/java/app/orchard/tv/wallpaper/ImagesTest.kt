package app.orchard.tv.wallpaper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagesTest {
    /** A film's frame kept from a portrait screen is not blown up on a landscape one (issue #2093). */
    @Test
    fun aFrameKeptTheOtherWayUpIsTurned() {
        assertTrue(Images.turned(515, 1079, 1920, 1080))
        assertTrue(Images.turned(1920, 1080, 1080, 1920))
        assertFalse(Images.turned(1920, 1080, 3840, 2160))
        assertFalse(Images.turned(1080, 2201, 763, 1017))
        // No picture there, or a square one on a landscape screen.
        assertFalse(Images.turned(-1, -1, 1080, 1920))
        assertFalse(Images.turned(1080, 1080, 1920, 1080))
    }
}
