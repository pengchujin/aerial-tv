package app.orchard.tv.guard

import android.content.Context
import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import app.orchard.tv.system.DiagLog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Xiaomi TVs ship /vendor/etc/adb_enable_on.ini too, so keep_adb is applied there and must not log as skipped. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class KeepAdbSkippedTest {
    @Test fun xiaomiIsNotSkippedAndLogsNothing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DiagLog.init(context)
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = "com.xiaomi.mitv.settings" })
        val before = DiagLog.recent(200).count { "keep_adb writes nothing" in it }
        assertFalse(GuardSetup.keepAdbSkipped(context, usbOtg = true))
        val after = DiagLog.recent(200).count { "keep_adb writes nothing" in it }
        assertTrue(after == before)
    }

    @Test fun nonXiaomiWithUsbOtgIsSkippedAndLogs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DiagLog.init(context)
        assertFalse(GuardSetup.keepAdbSkipped(context, usbOtg = false))
        assertTrue(GuardSetup.keepAdbSkipped(context, usbOtg = true))
        assertTrue(DiagLog.recent(200).any { "keep_adb writes nothing" in it })
    }
}
