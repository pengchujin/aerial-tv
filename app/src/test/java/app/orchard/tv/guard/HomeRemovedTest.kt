package app.orchard.tv.guard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Aerial's Home closed from outside: an app in front stays, a stock launcher does not. */
class HomeRemovedTest {
    private val own = "app.orchard.tv"
    private val patchWall = "com.mitv.tvhome"
    private val jellyfin = "org.jellyfin.androidtv"

    private fun stays(last: String?, lastFor: Long, usage: UsageFront.Front? = null) =
        HomeGuardService.appStillInFront(last, lastFor, usage, own, setOf(patchWall))

    private fun front(pkg: String, closed: Boolean = false) = UsageFront.Front(pkg, "$pkg.Main", 0, closed)

    @Test fun anAppWhoseSecondTaskPushedAerialOutStays() {
        // Issue #2178: MainActivity up 1.06 s before Aerial's task was trimmed.
        assertTrue(stays(jellyfin, 1_060, front(jellyfin)))
        assertTrue(stays(jellyfin, 1_060))
        assertTrue(stays(jellyfin, -300))
    }

    @Test fun clearedInTheTaskCentreAerialComesBack() {
        // Issue #1946: no usage stats, PatchWall uncovered with no window change.
        assertFalse(stays("com.xiaomi.mitv.systemui", 2_000))
        assertFalse(stays(own, 60_000))
        assertFalse(stays(jellyfin, 60_000))
        assertFalse(stays(null, 0))
    }

    @Test fun usageStatsOutweighTheLastWindow() {
        assertFalse(stays(jellyfin, 1_000, front(jellyfin, closed = true)))
        assertFalse(stays(jellyfin, 1_000, front(patchWall)))
        assertTrue(stays(own, 60_000, front(jellyfin)))
    }
}
