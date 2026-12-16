package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.IntentFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Where TCL keeps the input panel the remote's input key shows (issue #2047). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class TclInputPanelTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val pm = shadowOf(context.packageManager)

    private fun panelIn(pkg: String, cls: String) {
        val component = ComponentName(pkg, cls)
        pm.addServiceIfNotPresent(component).exported = true
        pm.addIntentFilterForService(component, IntentFilter("com.tcl.insrc.SHOW_WINDOW"))
    }

    @Test
    fun noPanelNoTcl() {
        assertNull(SystemProbe.tclInputPanel(context))
    }

    @Test
    fun panelInTheTvApp() {
        panelIn("com.tcl.tv", "com.tcl.sourcemenu.insrc.ShowWindowService")
        assertEquals("com.tcl.tv", SystemProbe.tclInputPanel(context)?.`package`)
    }

    @Test
    fun tclSettingsStaysFirst() {
        panelIn("com.tcl.tv", "com.tcl.sourcemenu.insrc.ShowWindowService")
        panelIn("com.tcl.settings", "com.tcl.settings.insrc.ShowWindowService")
        assertEquals("com.tcl.settings", SystemProbe.tclInputPanel(context)?.`package`)
    }
}
