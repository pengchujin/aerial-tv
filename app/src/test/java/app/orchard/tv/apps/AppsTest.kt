package app.orchard.tv.apps

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The apps Home lists (HANDOFF: "自动化测试"). A firmware app with no intent filter a
 * launcher-category query can match only shows up through UNLISTED_ENTRIES: 电视商城
 * (com.xiaomi.mitv.shop) on MiTV-MFFU0 is xiaomi.mitv.shop.action.SHOP_HOME_ACTIVITY +
 * CATEGORY_LAUNCHER, invisible to every launcher-category query (the same missing-app shape
 * as issue #1800).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AppsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val packages = shadowOf(context.packageManager)

    private val shop = ComponentName("com.xiaomi.mitv.shop", "com.xiaomi.mitv.shop.ShopHomeActivity")

    /** The activity as it ships on MiTV-MFFU0: exported and enabled, but no query finds it. */
    private fun addShop(exported: Boolean = true) {
        val info = packages.addActivityIfNotPresent(shop)
        info.exported = exported
        info.packageName = shop.packageName
        info.name = shop.className
        packages.addOrUpdateActivity(info)
    }

    private fun load() = runBlocking { AppCatalog.load(context) }.map { it.packageName }

    @Test fun unlistedFirmwareEntryIsListed() {
        addShop()
        assertTrue("电视商城 is a known firmware entry and must be listed", "com.xiaomi.mitv.shop" in load())
    }

    @Test fun unlistedEntryMustBeExported() {
        addShop(exported = false)
        assertFalse("an entry Home cannot start must not be listed", "com.xiaomi.mitv.shop" in load())
    }

    @Test fun disabledUnlistedEntryIsNotListed() {
        addShop()
        context.packageManager.setComponentEnabledSetting(
            shop, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP,
        )
        assertFalse("a disabled entry must not be listed", "com.xiaomi.mitv.shop" in load())
    }
}
