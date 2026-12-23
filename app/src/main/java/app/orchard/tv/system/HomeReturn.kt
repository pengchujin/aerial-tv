package app.orchard.tv.system

/** Set by Android on the Home it starts for the key (hidden in WindowManagerPolicy). */
const val EXTRA_FROM_HOME_KEY = "android.intent.extra.FROM_HOME_KEY"

/**
 * Android also pauses an activity in front just before its onNewIntent. Paused for less than this,
 * Aerial was in front when Home was started: Home on Home, whoever started it.
 */
private const val AWAY_MS = 500L

/**
 * Whether a start of Home by [caller] at [now] is SystemUI going back to it from the recent apps:
 * Aerial out of front since [awayFrom], the screen last off at [screenOffAt] (in uptime). See
 * MainActivity.broughtBackByRecents.
 */
fun returnsFromRecents(caller: String?, now: Long, awayFrom: Long, screenOffAt: Long): Boolean =
    caller == "com.android.systemui" && now - awayFrom >= AWAY_MS && screenOffAt < awayFrom
