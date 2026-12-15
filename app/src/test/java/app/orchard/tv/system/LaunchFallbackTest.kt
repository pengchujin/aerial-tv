package app.orchard.tv.system

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Issue #1995: a page that crashed on the way in shows the stock launcher first, and Aerial is back late. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LaunchFallbackTest {
    private val next = Intent("next.page")

    @Test fun backAtOnceOpensTheNextPage() {
        LaunchFallback.arm(listOf(next))
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        assertEquals("next.page", LaunchFallback.next()?.action)
    }

    @Test fun backLateIsTheViewerLeaving() {
        LaunchFallback.arm(listOf(next))
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_000))
        assertNull(LaunchFallback.next())
    }

    @Test fun backLateOverTheStockLauncherOpensTheNextPage() {
        LaunchFallback.arm(listOf(next))
        ShadowSystemClock.advanceBy(Duration.ofMillis(900))
        LaunchFallback.coveredByStockHome()
        ShadowSystemClock.advanceBy(Duration.ofMillis(100))
        assertEquals("next.page", LaunchFallback.next()?.action)
    }

    @Test fun theStockLauncherLongAfterTheOpenIsNotACrash() {
        LaunchFallback.arm(listOf(next))
        ShadowSystemClock.advanceBy(Duration.ofMillis(3_000))
        LaunchFallback.coveredByStockHome()
        assertNull(LaunchFallback.next())
    }
}
