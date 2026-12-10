package app.orchard.tv.guard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoveredUnseenTest {
    private val sonyHomes = setOf("com.gathin.tvhome", "com.google.android.tvlauncher")

    @Test fun inputOpenedByCecWakeIsNotACover() {
        // Sony BRAVIA VH2 (Android 12): Apple TV woke the TV with <Image View On> and <Active
        // Source>; Aerial's Home showed, and 1.5 s later the system opened HDMI 1 in its TV player.
        // No window change came for the player, but usage stats named it in front. Taken for a
        // stock launcher's cover, the input was closed and Aerial's Home put back over it.
        assertFalse(
            HomeGuardService.coveredUnseen(
                resumedAt = 1_000, pausedAt = 2_541, broughtBackAt = 0,
                usageFront = "com.sony.dtv.tvx" to "com.sony.dtv.tvx.MainActivity",
                stockHomePackages = sonyHomes,
            ),
        )
    }

    @Test fun withoutUsageStatsAFastCoverIsStillTheStockLauncher() {
        // Issue #1047: MiTV-MTEQ0 put PatchWall's start-up advert over Aerial 1.6 s in, no usage stats.
        assertTrue(HomeGuardService.coveredUnseen(1_000, 2_600, 0, null, setOf("com.mitv.tvhome")))
    }

    @Test fun stockLauncherNamedByUsageStatsIsACover() {
        // Its advert activity is no Home activity, but the package is the stock launcher's.
        assertTrue(
            HomeGuardService.coveredUnseen(
                1_000, 2_600, 0, "com.mitv.tvhome" to "com.mitv.tvhome.BootActivity", setOf("com.mitv.tvhome"),
            ),
        )
    }

    @Test fun slowCoverIsNot() {
        assertFalse(HomeGuardService.coveredUnseen(1_000, 4_100, 0, null, sonyHomes))
    }
}
