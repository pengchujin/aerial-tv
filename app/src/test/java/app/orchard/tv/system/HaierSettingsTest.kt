package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Haier YunOS (issue #2041): settings as its floating menu, the input key's source page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HaierSettingsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val pm = shadowOf(context.packageManager)
    private val panel = ComponentName("com.haier.tv.menusetting.ui", "com.haier.tv.menusetting.ui.SettingsService")
    private val root = ComponentName("com.haier.tv.menusetting", "com.haier.tv.menusetting.RootActivity")

    @Test
    fun settingsOpenTheFloatingMenuOverTheSourcePage() {
        pm.addActivityIfNotPresent(root).exported = true
        pm.addServiceIfNotPresent(panel).exported = true
        val intent = SystemProbe.settingsIntent(context)
        assertEquals(panel, intent.component)
        assertEquals("com.haier.settings.intent.action.SettingsService", intent.action)
        assertEquals(0, intent.getIntExtra("command", -1))
        val caller = RecordingContext()
        SystemProbe.startSettingsIntent(caller, intent)
        assertEquals(listOf(panel), caller.services.map { it.component })
        assertTrue(caller.activities.isEmpty())
    }

    @Test
    fun withoutTheServiceSettingsStayOnRootActivity() {
        pm.addActivityIfNotPresent(root).exported = true
        assertEquals(root, SystemProbe.settingsIntent(context).component)
    }

    @Test
    fun unexportedServiceIsLeftAlone() {
        pm.addActivityIfNotPresent(root).exported = true
        pm.addServiceIfNotPresent(panel).exported = false
        assertNotEquals(panel, SystemProbe.settingsIntent(context).component)
    }

    @Test
    fun aServiceThatWillNotStartFallsBackToTheActivity() {
        pm.addActivityIfNotPresent(root).exported = true
        pm.addServiceIfNotPresent(panel).exported = true
        val caller = RecordingContext(serviceResult = null)
        SystemProbe.startSettingsIntent(caller, SystemProbe.settingsIntent(caller))
        assertEquals(root, caller.activities.single().component)
    }

    @Test
    fun sourcePageOnlyWhereAerialMayStartIt() {
        assertNull(SystemProbe.haierSourcePage(context))
        val info = pm.addActivityIfNotPresent(root)
        info.exported = false
        assertNull(SystemProbe.haierSourcePage(context))
        info.exported = true
        val page = SystemProbe.haierSourcePage(context)
        assertNotNull(page)
        assertEquals(root, page!!.component)
        assertTrue(page.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test
    fun sourcePageNotWhereItAsksForAPermission() {
        pm.addActivityIfNotPresent(root).apply {
            exported = true
            permission = "com.huanglong.permission.COMMON_PERMISSION"
        }
        assertNull(SystemProbe.haierSourcePage(context))
    }

    private inner class RecordingContext(val serviceResult: ComponentName? = panel) : ContextWrapper(context) {
        val services = mutableListOf<Intent>()
        val activities = mutableListOf<Intent>()

        // API 28 starts it as a foreground service; both are recorded the same.
        override fun startForegroundService(intent: Intent): ComponentName? = startService(intent)

        override fun startService(intent: Intent): ComponentName? {
            services += intent
            return serviceResult
        }

        override fun startActivity(intent: Intent) {
            activities += intent
        }
    }
}
