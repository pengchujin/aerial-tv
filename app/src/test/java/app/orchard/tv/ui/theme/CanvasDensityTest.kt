package app.orchard.tv.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class CanvasDensityTest {
    @Test fun landscapeIsAsBefore() {
        assertEquals(2f, canvasDensity(1920, 1080), 0f)
        assertEquals(4f, canvasDensity(3840, 2160), 0f)
        assertEquals(1280 / 960f, canvasDensity(1280, 720), 0f)
        // Wider than 16:9: the height decides.
        assertEquals(2f, canvasDensity(2560, 1080), 0f)
    }

    /** Issue #2093. */
    @Test fun aTurnedWindowKeepsItsSize() = assertEquals(canvasDensity(1920, 1080), canvasDensity(1080, 1920), 0f)
}
