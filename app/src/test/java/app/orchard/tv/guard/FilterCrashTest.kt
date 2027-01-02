package app.orchard.tv.guard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterCrashTest {
    /** #2204: Android restarted, the kernel did not. */
    @Test fun androidRestartedUnderTheFilter() {
        assertTrue(FilterCrash.restartedUnder(noted = 12, count = 13, sameBoot = true))
    }

    /** A power cut or a reboot raises the count too, on a new kernel boot. */
    @Test fun aRebootIsNone() {
        assertFalse(FilterCrash.restartedUnder(noted = 12, count = 13, sameBoot = false))
    }

    /** Aerial alone ended (an update, standby), or keys were not filtered. */
    @Test fun aerialAloneIsNone() {
        assertFalse(FilterCrash.restartedUnder(noted = 12, count = 12, sameBoot = true))
        assertFalse(FilterCrash.restartedUnder(noted = -1, count = 13, sameBoot = true))
    }

    @Test fun theKernelsBootIdDecidesAndTheClockOnlyWithoutIt() {
        assertTrue(FilterCrash.sameBoot("a", "a", 0L, 99_000L))
        assertFalse(FilterCrash.sameBoot("a", "b", 50_000L, 50_000L))
        assertTrue(FilterCrash.sameBoot(null, null, 50_000L, 52_000L))
        assertFalse(FilterCrash.sameBoot(null, null, 0L, 2_000L))
    }

    @Test fun onlyXiaomiUpToAndroid9() {
        assertTrue(FilterCrash.possible(28, xiaomi = true))
        assertFalse(FilterCrash.possible(30, xiaomi = true))
        assertFalse(FilterCrash.possible(28, xiaomi = false))
        assertFalse(FilterCrash.possible(23, xiaomi = true))
    }
}
