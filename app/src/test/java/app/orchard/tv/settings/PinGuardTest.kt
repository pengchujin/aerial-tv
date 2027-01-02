package app.orchard.tv.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinGuardTest {
    private var now = 1_000_000L
    private fun guard(failures: Int = 0, blocks: Int = 0, blockedUntil: Long = 0L) = PinGuard({ now }, failures, blocks, blockedUntil)
    private fun PinGuard.wrong(times: Int = 1) { repeat(times) { failed() } }

    @Test
    fun fourWrongEntriesDoNotLock() {
        val g = guard()
        g.wrong(4)
        assertFalse(g.blocked())
        assertEquals(0L, g.waitMs())
        assertEquals(4, g.failures)
    }

    @Test
    fun fifthWrongEntryLocksForThirtySeconds() {
        val g = guard()
        g.wrong(4)
        assertEquals(30_000L, g.failed())
        assertTrue(g.blocked())
        assertEquals(30_000L, g.waitMs())
        assertEquals(0, g.failures)
        now += 29_999L
        assertEquals(1L, g.waitMs())
        now += 1L
        assertFalse(g.blocked())
        assertEquals(0L, g.waitMs())
    }

    @Test
    fun eachFurtherRunDoublesTheWaitUpToFiveMinutes() {
        val g = guard()
        val waits = listOf(30_000L, 60_000L, 120_000L, 240_000L, 300_000L, 300_000L)
        for (expected in waits) {
            g.wrong(4)
            assertEquals(expected, g.failed())
            now += g.waitMs()
        }
        assertEquals(6, g.blocks)
    }

    @Test
    fun rightEntryForgetsCountAndDoubling() {
        val g = guard()
        g.wrong(4)
        g.failed()
        now += g.waitMs()
        g.wrong(4)
        g.failed()
        g.succeeded()
        assertFalse(g.blocked())
        assertEquals(0, g.failures)
        assertEquals(0, g.blocks)
        g.wrong(4)
        assertEquals(30_000L, g.failed())
    }

    @Test
    fun savedWaitContinuesFromTheWallClock() {
        now = 1_000_000L
        val first = guard()
        first.wrong(4)
        first.failed()
        val saved = first.blockedUntil
        now += 10_000L
        val reopened = PinGuard({ now }, first.failures, first.blocks, saved)
        assertTrue(reopened.blocked())
        assertEquals(20_000L, reopened.waitMs())
        // A deadline that already passed, as after the TV was off for a while, is not waited again.
        now += 30_000L
        assertFalse(PinGuard({ now }, reopened.failures, reopened.blocks, saved).blocked())
    }
}
