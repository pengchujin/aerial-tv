package app.orchard.tv.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemScreensaverTest {
    private val xiaomi = SystemScreensaver.XIAOMI

    /** Kids mode leaves the TV's own screensaver up, and only the screensaver itself (#2195). */
    @Test fun saverPages() {
        assertTrue(SystemScreensaver.isSaverPage(xiaomi, "$xiaomi.MainActivity"))
        assertTrue(SystemScreensaver.isSaverPage("com.android.deskclock", "android.service.dreams.DreamActivity"))
        assertFalse(SystemScreensaver.isSaverPage(xiaomi, "$xiaomi.SettingsActivity"))
        assertFalse(SystemScreensaver.isSaverPage("com.example", "$xiaomi.MainActivity"))
        assertFalse(SystemScreensaver.isSaverPage(xiaomi, null))
        assertFalse(SystemScreensaver.isSaverPage(null, null))
        assertFalse(SystemScreensaver.isSaverPage("com.android.systemui", "com.android.systemui.Somnambulator"))
        assertTrue(SystemScreensaver.isDreamStarter("com.android.systemui", "com.android.systemui.Somnambulator"))
    }
}
