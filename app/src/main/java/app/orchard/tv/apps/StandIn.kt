package app.orchard.tv.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * An entry of the same page that Aerial may start, for a launcher entry that needs a permission
 * Aerial cannot hold. Xiaomi's PatchWall lists `.MainActivityUserMode`, which requires its
 * signature permission HOME_STATE; `.MainActivity` beside it shows the same home and needs none
 * (MiTV-ANSP0, Android 9, issue #971; the same two entries on MiTV-MFTR0, Android 11). With
 * Aerial as the default home, the "Desktop" tile did nothing at all. Context.checkSelfPermission is
 * Android 6+; ContextCompat keeps this from crashing Android 5.
 */
object StandIn {
    private const val PATCHWALL = "com.mitv.tvhome"

    /**
     * PatchWall's own home where its launcher entry [entry] is a screen of something bundled in
     * the package, else null. On MiTV-ANTL0 (Android 5.1.1, PatchWall 3.38.1017) the TV entry is
     * Dangbei Music's welcome page, com.dangbei.dbmusic.model.welcome.ui.WelcomeActivity, which
     * goes on to a link nothing answers and stays black; `.MainActivity` opened the home there
     * (issue #2157, the reporter's logcat and adb). The Home itself where Aerial may start it,
     * else its stand-in. PatchWall only: other makers' homes carry names outside their package too.
     */
    fun homeBehind(context: Context, entry: ComponentName): ComponentName? {
        if (entry.packageName != PATCHWALL) return null
        val homes = runCatching {
            context.packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(PATCHWALL), 0,
            )
        }.getOrNull().orEmpty().mapNotNull { it.activityInfo }
        if (!foreign(entry.className, PATCHWALL, homes.map { it.name })) return null
        homes.firstOrNull {
            it.exported && (it.permission == null ||
                ContextCompat.checkSelfPermission(context, it.permission) == PackageManager.PERMISSION_GRANTED)
        }?.let { return ComponentName(PATCHWALL, it.name) }
        return homes.firstNotNullOfOrNull { find(context, ComponentName(PATCHWALL, it.name)) }
    }

    /** Whether [entry] is no Home of [pkg] ([homes]) and not even one of its own classes. */
    fun foreign(entry: String, pkg: String, homes: List<String>): Boolean =
        homes.isNotEmpty() && entry !in homes && !entry.startsWith("$pkg.")

    fun find(context: Context, blocked: ComponentName): ComponentName? {
        val pm = context.packageManager
        val entries = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).setPackage(blocked.packageName), 0)
        }.getOrNull().orEmpty().mapNotNull { r ->
            val a = r.activityInfo ?: return@mapNotNull null
            val open = a.exported && (a.permission == null ||
                ContextCompat.checkSelfPermission(context, a.permission) == PackageManager.PERMISSION_GRANTED)
            if (open) a.name else null
        }
        return pick(blocked.className, entries)?.let { ComponentName(blocked.packageName, it) }
    }

    /**
     * Among [open] activity names, the one [blocked]'s name extends (`MainActivityUserMode` →
     * `MainActivity`): the same page. Nothing else of the package is taken for it (PatchWall also
     * has an ErrorActivity and a video player under MAIN).
     */
    fun pick(blocked: String, open: List<String>): String? =
        open.filter { it != blocked && blocked.startsWith(it) }.maxByOrNull { it.length }
}
