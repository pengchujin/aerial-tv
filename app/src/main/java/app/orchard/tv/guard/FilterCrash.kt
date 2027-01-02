package app.orchard.tv.guard

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import app.orchard.tv.system.BootOpen
import app.orchard.tv.system.DiagLog
import kotlin.math.abs

/**
 * Whether filtering keys takes the whole system down on this firmware. Xiaomi MiTV-ASTP0 (Android 9,
 * build 22.10.28.1526, issue #2204; the same stack in #249): every key an accessibility filter asks
 * for goes to Xiaomi's MitvFreezer.interceptKeyBeforeDispatching with no window, which throws on a
 * volume key, and system_server restarts: half a minute of black at each press. Build 24.7.4.3982 of
 * the same model does not (issue #569), and the crash comes before the guard sees the key, so it is
 * learned afterwards: a note of Android's boot count is kept while keys are filtered, and a count
 * that has gone up with the kernel still on the same boot means Android itself restarted under the
 * filter. From then on nothing is filtered on that build: Home goes to the system, and the guard
 * brings Aerial back from PatchWall. Only Xiaomi up to Android 9, where it was seen; not tried on
 * that TV.
 */
internal object FilterCrash {
    private const val KEY_COUNT = "guard_filter_boot_count"
    private const val KEY_BOOT_ID = "guard_filter_boot_id"
    private const val KEY_BOOT_AT = "guard_filter_boot_at"
    private const val KEY_DOWNED = "guard_filter_downed_system"

    /** The count goes up as Android finishes booting: a guard up this long has the settled one. */
    const val SETTLED_MS = 90_000L

    private const val SAME_BOOT_SLACK_MS = 10_000L

    @Volatile private var downedNow: Boolean? = null

    /** The count is this boot's: the boot broadcast has come, or the guard has been up [SETTLED_MS]. */
    @Volatile private var settled = false

    fun possible(sdk: Int, xiaomi: Boolean): Boolean = xiaomi && sdk in 24..28

    // Credential storage: nothing is read or written before the unlock (Direct Boot).
    private fun prefs(context: Context) = context.getSharedPreferences("system", Context.MODE_PRIVATE)

    fun downed(context: Context): Boolean = downedNow
        ?: if (!GuardSetup.isUserUnlocked(context)) false
        else (prefs(context).getString(KEY_DOWNED, null) == Build.FINGERPRINT).also { downedNow = it }

    private fun bootCount(context: Context): Int =
        runCatching { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)

    private fun bootAt() = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    /** Once the boot count is this boot's: what the last note says, then a new one if keys are [filtering]. */
    fun settle(context: Context, filtering: Boolean) {
        if (settled || !GuardSetup.isUserUnlocked(context)) return
        settled = true
        val p = prefs(context)
        val noted = p.getInt(KEY_COUNT, -1)
        val count = bootCount(context)
        val sameBoot = sameBoot(p.getString(KEY_BOOT_ID, null), BootOpen.BOOT_ID, p.getLong(KEY_BOOT_AT, 0L), bootAt())
        if (restartedUnder(noted, count, sameBoot)) {
            downedNow = true
            p.edit().putString(KEY_DOWNED, Build.FINGERPRINT).remove(KEY_COUNT).remove(KEY_BOOT_ID).remove(KEY_BOOT_AT).commit()
            DiagLog.i("guard: Android restarted with keys filtered (boot count $noted to $count, same kernel boot); no keys filtered on this firmware from now on")
            return
        }
        note(context, filtering)
    }

    /** Keys are [filtering] now, or no longer. */
    fun note(context: Context, filtering: Boolean) {
        if (!settled || downed(context)) return
        val p = prefs(context)
        if (filtering) {
            val count = bootCount(context)
            if (count < 0 || p.getInt(KEY_COUNT, -1) == count) return
            // At once: the next key may be the one that takes Android down.
            p.edit().putInt(KEY_COUNT, count).putString(KEY_BOOT_ID, BootOpen.BOOT_ID).putLong(KEY_BOOT_AT, bootAt()).commit()
        } else if (p.contains(KEY_COUNT)) {
            p.edit().remove(KEY_COUNT).remove(KEY_BOOT_ID).remove(KEY_BOOT_AT).commit()
        }
    }

    /** For a TV where something else restarted Android (ConfigReceiver forget_input_crash). */
    fun forget(context: Context) {
        downedNow = false
        prefs(context).edit().remove(KEY_DOWNED).remove(KEY_COUNT).remove(KEY_BOOT_ID).remove(KEY_BOOT_AT).commit()
    }

    internal fun sameBoot(notedId: String?, id: String?, notedAt: Long, at: Long): Boolean =
        if (notedId != null && id != null) notedId == id else notedAt > 0 && abs(notedAt - at) < SAME_BOOT_SLACK_MS

    internal fun restartedUnder(noted: Int, count: Int, sameBoot: Boolean): Boolean = noted >= 0 && count > noted && sameBoot
}
