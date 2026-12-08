package app.orchard.tv.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MitvPanelProbeTest {

    @Test
    fun rejectsNoOpWhereReadingDidNotMove() {
        assertFalse(MitvPanel.probeMatches(before = 50, step = -1, moved = 50, restored = 50))
        assertFalse(MitvPanel.probeMatches(before = 20, step = 1, moved = 20, restored = 20))
    }

    @Test
    fun rejectsOppositeDirectionMove() {
        assertFalse(MitvPanel.probeMatches(before = 50, step = -1, moved = 51, restored = 50))
        assertFalse(MitvPanel.probeMatches(before = 20, step = 1, moved = 19, restored = 20))
    }

    @Test
    fun rejectsNullReadingsOrWildDrift() {
        assertFalse(MitvPanel.probeMatches(before = 50, step = -1, moved = null, restored = 50))
        assertFalse(MitvPanel.probeMatches(before = 50, step = -1, moved = 49, restored = null))
        assertFalse(MitvPanel.probeMatches(before = 50, step = -1, moved = 40, restored = 50))
        assertFalse(MitvPanel.probeMatches(before = 50, step = -1, moved = 49, restored = 55))
    }

    @Test
    fun acceptsValidStepAndReturn() {
        assertTrue(MitvPanel.probeMatches(before = 50, step = -1, moved = 49, restored = 50))
        assertTrue(MitvPanel.probeMatches(before = 20, step = 1, moved = 21, restored = 20))
        // Animated getter slightly overshoots within PROBE_TOLERANCE = 2
        assertTrue(MitvPanel.probeMatches(before = 50, step = -1, moved = 48, restored = 51))
    }
}
