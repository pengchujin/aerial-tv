package app.orchard.tv.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AerialReturnTest {
    @Test fun onlyAcceptsNearbySamplesWithinThisFilm() {
        val still = AerialReturn("a", 10_000)
        assertEquals(still, AerialReturn.fromSample("a", 10_000, 10_000, 20_000))
        assertEquals(still, AerialReturn.fromSample("a", 7_500, 10_000, 20_000))
        assertNull(AerialReturn.fromSample("a", 7_499, 10_000, 20_000))
        assertNull(AerialReturn.fromSample("a", 9_900, 10_000, 10_000))
        assertNull(AerialReturn.fromSample("a", 9_900, 10_000, -1))
        assertNull(AerialReturn.fromSample("a", -1, 0, 20_000))
    }

    @Test fun repeatedShortVisitsNeverRewindToTheLastSyncSample() {
        assertNull(AerialReturn.fromSample("a", 5_001, 5_000, 10_000))
        assertNull(AerialReturn.fromSample("a", 5_400, 5_000, 10_000))
    }

    @Test fun skipOrSeekInvalidatesTheReturn() {
        val still = AerialReturn("a", 500)
        assertTrue(still.matches("a", 500))
        assertFalse(still.matches("b", 500))
        assertFalse(still.matches("a", 501))
        assertFalse(still.matches(null, 500))
        assertFalse(AerialReturn("a", -1).matches("a", -1))
    }

    @Test fun needsBothCallbacksAndAValidSurface() {
        val still = AerialReturn("a", 500)
        assertTrue(still.canReveal(true, true, true))
        assertFalse(still.canReveal(false, true, true))
        assertFalse(still.canReveal(true, false, true))
        assertFalse(still.canReveal(true, true, false))
    }
}
