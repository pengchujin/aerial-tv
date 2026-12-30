package app.orchard.tv.system

/** Set by Android on the Home it starts for the key (hidden in WindowManagerPolicy). */
const val EXTRA_FROM_HOME_KEY = "android.intent.extra.FROM_HOME_KEY"

/**
 * Android also pauses an activity in front just before its onNewIntent. Paused for less than this,
 * Aerial was in front when Home was started: Home on Home, whoever started it.
 */
private const val AWAY_MS = 500L

/**
 * Whether a start of Home by [caller] at [now] is the recent apps going back to it: Aerial out of
 * front since [awayFrom], the screen last off at [screenOffAt] (in uptime). See
 * MainActivity.broughtBackByRecents. The recent apps are SystemUI's, or another app's where the
 * firmware names one ([recentsPackage]; a launcher's, from Android 9 on).
 */
fun returnsFromRecents(caller: String?, now: Long, awayFrom: Long, screenOffAt: Long, recents: String? = null): Boolean =
    caller != null && (caller == "com.android.systemui" || caller == recents) && now - awayFrom >= AWAY_MS && screenOffAt < awayFrom

/**
 * How long before the screen goes out a return from an app still counts as switching the TV off in
 * it: the firmware's own Home for the power key came under 6 s before (issue #2172).
 */
private const val POWER_OFF_HOME_MS = 10_000L

/**
 * Whether the screen going out at [screenOffAt] switched the TV off in an app: one still open, or
 * left for Home at [backFromAppAt] just before, by the power key itself (all in uptime).
 */
fun offFromApp(inApp: Boolean, backFromAppAt: Long, screenOffAt: Long): Boolean =
    inApp || screenOffAt - backFromAppAt < POWER_OFF_HOME_MS

/** The package whose recent apps screen this firmware shows, or null where it does not say (before Android 9). */
fun recentsPackage(): String? = runCatching {
    val res = android.content.res.Resources.getSystem()
    val id = res.getIdentifier("config_recentsComponentName", "string", "android")
    if (id == 0) null else res.getString(id).substringBefore('/').ifBlank { null }
}.getOrNull()
