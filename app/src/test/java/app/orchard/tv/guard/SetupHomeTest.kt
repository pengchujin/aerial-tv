package app.orchard.tv.guard

import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Issue #1916: a setup that is a Home for a while is not a launcher to keep away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class SetupHomeTest {
    private fun home(pkg: String, cls: String, priority: Int) = ResolveInfo().apply {
        activityInfo = ActivityInfo().apply { packageName = pkg; name = cls }
        this.priority = priority
    }

    @Test fun sonysUpgradeSetup() {
        assertTrue(HomeGuardService.isSetup(home("com.sony.dtv.upgradesetup", "com.sony.dtv.upgradesetup.UpgradeSetupActivity", 6)))
        assertTrue(HomeGuardService.isSetup(home("com.android.provision", "com.android.provision.DefaultActivity", 3)))
    }

    @Test fun launchersStay() {
        assertFalse(HomeGuardService.isSetup(home("com.mitv.tvhome", "com.mitv.tvhome.MainActivityUserMode", 0)))
        assertFalse(HomeGuardService.isSetup(home("com.tcl.cyberui", "com.tcl.cyberui.MainActivity", 0)))
        // Priority alone is not enough: only a setup or provisioning step by name.
        assertFalse(HomeGuardService.isSetup(home("com.example.launcher", "com.example.launcher.Home", 5)))
        // Fallbacks (negative) are handled apart, as before.
        assertFalse(HomeGuardService.isSetup(home("com.google.android.tungsten.setupwraith", "x.SetupActivity", -1)))
    }
}
