package app.orchard.tv.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeReturnTest {
    private val never = Long.MIN_VALUE / 2
    private val systemUi = "com.android.systemui"

    @Test fun backInRecentsKeepsThePlace() =
        assertTrue(returnsFromRecents(systemUi, now = 10_000, awayFrom = 8_000, screenOffAt = 4_000))

    @Test fun theKeyComesFromTheSystem() {
        assertFalse(returnsFromRecents("android", now = 10_000, awayFrom = 8_000, screenOffAt = never))
        assertFalse(returnsFromRecents(null, now = 10_000, awayFrom = 8_000, screenOffAt = never))
    }

    @Test fun homeOnHomeIsTheKey() =
        assertFalse(returnsFromRecents(systemUi, now = 10_000, awayFrom = 9_990, screenOffAt = never))

    @Test fun afterStandbyHomeStartsAfresh() =
        assertFalse(returnsFromRecents(systemUi, now = 10_000, awayFrom = 8_000, screenOffAt = 8_100))

    @Test
    fun anotherAppsRecentsCountOnlyWhereTheFirmwareNamesIt() {
        val launcher = "com.android.launcher3"
        assertTrue(returnsFromRecents(launcher, now = 10_000, awayFrom = 8_000, screenOffAt = 4_000, recents = launcher))
        assertFalse(returnsFromRecents(launcher, now = 10_000, awayFrom = 8_000, screenOffAt = 4_000, recents = null))
        assertFalse(returnsFromRecents(null, now = 10_000, awayFrom = 8_000, screenOffAt = 4_000, recents = null))
    }

    /** Issue #2172: the power key goes Home from the app, and the screen goes out seconds later. */
    @Test fun switchedOffInAnApp() {
        assertTrue(offFromApp(inApp = true, backFromAppAt = never, screenOffAt = 50_000))
        assertTrue(offFromApp(inApp = false, backFromAppAt = 44_000, screenOffAt = 50_000))
        assertFalse(offFromApp(inApp = false, backFromAppAt = 20_000, screenOffAt = 50_000))
        assertFalse(offFromApp(inApp = false, backFromAppAt = never, screenOffAt = 50_000))
    }
}
