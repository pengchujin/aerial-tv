package app.orchard.tv.guard

import app.orchard.tv.system.Receivers
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.orchard.tv.MainActivity
import app.orchard.tv.R
import app.orchard.tv.dream.AerialDream
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.KidsLock
import app.orchard.tv.settings.Restricted
import app.orchard.tv.system.DeviceProfile
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.system.SystemScreensaver

/**
 * Kids and Elders mode while the TV is on, wherever it is (Restricted): counts the time spent in
 * apps and inputs (not on Aerial's Home or its screensaver), starts breaks, warns 5 and 1 minutes
 * before a lock, and brings Aerial back over whatever is in front once locked.
 *
 * Other apps are kept away by Home Guard as their windows come up (HomeGuardService). Without it,
 * where usage stats may be read, the app in front is looked at every few seconds instead; without
 * either, only Home itself is limited and the time is counted from Aerial's own pauses.
 *
 * Runs in Aerial's process on the main thread, started by Home and by Home Guard, whichever comes first.
 */
object KidsWatch {
    private const val TICK_MS = 10_000L

    /** Without Home Guard, how often usage stats are read for an app to keep away. */
    private const val USAGE_TICK_MS = 2_000L

    /** As long after a boot as Home Guard's boot window (HomeGuardService.BOOT_WINDOW_MS). */
    private const val BOOT_STOCK_HOLD_MS = 3 * 60 * 1000L

    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var ticking = false
    private var lastTickAt = 0L
    private var idleMs = 0L

    /** The last warning's step (5 or 1 minutes), so each is said once; 0 when none is due. */
    private var warnedStep = 0
    private var broughtBackAt = Long.MIN_VALUE / 2

    /** When Aerial's Home last went out of the front (uptime). */
    private var homeLeftAt = Long.MIN_VALUE / 2

    /** When Aerial's Home last came to the front (uptime). */
    private var homeBackAt = Long.MIN_VALUE / 2

    /**
     * Locked and just out of Home, how long to find out what came up before going back: a casting
     * page stays (CastPages). Its window event came about 1.5 s after Home paused on MiTV-MFFU0
     * (issue #2120). An app is known sooner and does not wait this long.
     */
    private const val LOCKED_LOOK_MS = 3_000L
    private const val LOCKED_LOOK_USAGE_MS = 1_500L
    private const val LOCKED_LOOK_STEP_MS = 300L

    /** How much sooner than Home's own pause the next window may be heard of. */
    private const val WINDOW_BEFORE_PAUSE_MS = 2_000L

    /** Aerial's Home is resumed (MainActivity): time there is not counted. */
    var homeInFront = false
        set(value) {
            if (field && !value) homeLeftAt = SystemClock.uptimeMillis()
            if (!field && value) {
                homeBackAt = SystemClock.uptimeMillis()
                saverByUsage = false
            }
            field = value
            // Out to an app or back: look now rather than up to a tick later.
            if (app != null) handler.post { tick() }
        }

    /**
     * Whether Aerial's Home came to the front after [uptime] and has been left again. Not told by
     * when it left: Home's pause can reach it later than the next app's window comes up.
     */
    fun homeSince(uptime: Long): Boolean = !homeInFront && homeBackAt > uptime

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // A parent who left the mode is gone once the TV sleeps.
            Restricted.rearm()
        }
    }

    /**
     * The TV's own screensaver, which the mode leaves alone as it does Aerial's: nobody is watching.
     * Locked, it was taken for an app and sent back within a second, however it had started
     * (MiTV-MFFU0, "System" chosen as the screensaver, issue #2195, the reporter's logs). Xiaomi's is
     * an activity, seen by its window or usage stats; a dream says so itself ([dreaming]).
     */
    private val dreams = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dreamingSince = if (intent.action == Intent.ACTION_DREAMING_STARTED) SystemClock.uptimeMillis() else null
            handler.post { tick() }
        }
    }
    private var dreamingSince: Long? = null

    /** A dream is on and no activity has come up since: one that does is what is in front. */
    private val dreaming: Boolean
        get() = dreamingSince?.let { since ->
            val front = HomeGuardService.frontWindowSince(since)
            front == null || SystemScreensaver.isSaverPage(front.first, front.second)
        } ?: false

    /** Usage stats last named the TV's own screensaver in front. */
    private var saverByUsage = false

    /** Known from usage stats alone, the screensaver is looked at again each tick: an app may follow it. */
    private fun checkSaverByUsage(ctx: Context) = askUsage(ctx) { used ->
        if (!saverByUsage || used != null && SystemScreensaver.isSaverPage(used.first, used.second)) return@askUsage
        // Nothing in the last minute (frontByUsage): nothing has come up since.
        if (used == null) return@askUsage
        saverByUsage = false
        tick()
    }

    private fun firmwareSaverInFront(): Boolean {
        if (homeInFront) return false
        if (dreaming) return true
        // Its window may be heard of a little before Home's pause is, but not before Home was back.
        val since = maxOf(homeLeftAt - WINDOW_BEFORE_PAUSE_MS, homeBackAt)
        return HomeGuardService.frontWindowSince(since)?.let { SystemScreensaver.isSaverPage(it.first, it.second) } ?: saverByUsage
    }

    private val loop = Runnable { tickAndPlan() }

    fun start(context: Context) {
        if (app == null) {
            app = context.applicationContext
            AerialSettings.init(context)
            Restricted.init(context)
            Receivers.register(app!!, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
            val dreamFilter = IntentFilter(Intent.ACTION_DREAMING_STARTED).apply { addAction(Intent.ACTION_DREAMING_STOPPED) }
            Receivers.register(app!!, dreams, dreamFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        poke()
    }

    /** The mode or its rules changed: look again now, and keep looking while it is on. */
    fun poke() {
        if (app == null) return
        handler.removeCallbacks(loop)
        handler.post(loop)
    }

    private fun tickAndPlan() {
        tick()
        if (!Restricted.enabled) {
            ticking = false
            Restricted.lock = null
            return
        }
        ticking = true
        handler.removeCallbacks(loop)
        handler.postDelayed(loop, if (watchesUsage()) USAGE_TICK_MS else TICK_MS)
    }

    private fun tick() {
        val ctx = app ?: return
        val now = System.currentTimeMillis()
        val at = SystemClock.elapsedRealtime()
        val since = if (lastTickAt == 0L) 0L else (at - lastTickAt).coerceAtLeast(0L)
        lastTickAt = at
        val interactive = ctx.getSystemService<PowerManager>()?.isInteractive != false
        val resting = AerialDream.showing || firmwareSaverInFront()
        val watching = Restricted.active && interactive && !homeInFront && !resting
        if (watching && Restricted.lock != null && castInFront()) {
            // Casting while locked is not the child's time: it neither uses it up nor rests from it.
            idleMs = 0
            Restricted.count(0, 0, now)
        } else if (watching) {
            idleMs = 0
            // A gap longer than two ticks is the process held up (standby), not watching.
            Restricted.count(since.coerceAtMost(2 * TICK_MS), 0, now)
        } else {
            idleMs += since
            Restricted.count(0, idleMs, now)
        }

        val lock = Restricted.lockNow(now)
        if (lock != Restricted.lock) DiagLog.i("kids: ${lockName(lock)}${if (lock == null) unlockedBy(now) else ""}")
        Restricted.lock = lock
        if (lock != null && interactive && !homeInFront && !resting) lockedOutsideHome(ctx, "locked (${lockName(lock)})")

        if (watching && lock == null) warnIfDue(ctx, now) else if (lock != null) warnedStep = 0
        if (watching && watchesUsage()) keepAwayByUsage(ctx)
        if (saverByUsage && !homeInFront) checkSaverByUsage(ctx)
    }

    private fun castInFront(): Boolean = HomeGuardService.frontWindowSince(homeLeftAt)?.let { CastPages.isPage(it.first, it.second) } ?: castByUsage

    /** Without Home Guard: usage stats last named a casting page in front. */
    private var castByUsage = false
    private val lookAgain = Runnable { tick() }

    /**
     * Locked with something else than Home in front: back to Home, unless a phone is casting
     * (CastPages). Right after Home paused nothing has said yet what came up, so it is looked at
     * again shortly; usage stats, where allowed, name it before its window does. The last window
     * counts only when it came up since Home paused: the one before that, an app or the screensaver
     * Home was opened from, sent AirPlay mirroring back 0.1 s after it started (MiTV-MFFU0, 2.36,
     * issue #2120, the reporter's log).
     */
    private fun lockedOutsideHome(ctx: Context, why: String) {
        handler.removeCallbacks(lookAgain)
        val front = HomeGuardService.frontWindowSince(homeLeftAt)
        if (front != null && CastPages.isPage(front.first, front.second)) return
        // Something else is known to be in front; usage stats may already have a casting page over it.
        val known = front != null && front.first != ctx.packageName && !CastPages.isReceiver(front.first)
        val usage = HomeGuardService.usageStatsAllowed(ctx)
        val saverAsked = SystemClock.uptimeMillis() - SystemScreensaver.firmwareAskedAt < LOCKED_LOOK_MS
        val look = if (HomeGuardService.isRunning || saverAsked) LOCKED_LOOK_MS else if (usage) LOCKED_LOOK_USAGE_MS else 0L
        val waiting = !known && SystemClock.uptimeMillis() - homeLeftAt < look
        if (!usage) {
            if (waiting) handler.postDelayed(lookAgain, LOCKED_LOOK_STEP_MS) else bringBack(ctx, why)
            return
        }
        askUsage(ctx) { used ->
            if (homeInFront || Restricted.lock == null) return@askUsage
            castByUsage = used != null && CastPages.isPage(used.first, used.second)
            saverByUsage = used != null && SystemScreensaver.isSaverPage(used.first, used.second)
            when {
                castByUsage || saverByUsage || dreaming -> Unit
                waiting && (used == null || used.first == ctx.packageName || CastPages.isReceiver(used.first) ||
                    SystemScreensaver.isDreamStarter(used.first, used.second)) ->
                    handler.postDelayed(lookAgain, LOCKED_LOOK_STEP_MS)
                else -> bringBack(ctx, why)
            }
        }
    }

    private fun warnIfDue(ctx: Context, now: Long) {
        val until = Restricted.untilLockMs(now)
        val step = when {
            until == null || until > 5 * 60_000L -> 0
            until > 60_000L -> 5
            else -> 1
        }
        if (step != 0 && (warnedStep == 0 || step < warnedStep)) {
            val minutes = ((until!! + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
            val rules = Restricted.rules
            val usage = Restricted.usage
            val toBreak = rules.breakEvery > 0 && usage.allowUntil <= now &&
                rules.breakEvery * 60_000L - usage.continuousMs == until
            warn(ctx, ctx.getString(if (toBreak) R.string.kids_warn_break else R.string.kids_warn, minutes))
        }
        warnedStep = step
    }

    private fun warn(ctx: Context, text: String) {
        DiagLog.i("kids: warning \"$text\"")
        when {
            homeInFront -> Restricted.warning = text to SystemClock.uptimeMillis()
            HomeGuardService.showBanner(text) -> Unit
            else -> runCatching { Toast.makeText(ctx, text, Toast.LENGTH_LONG).show() }
        }
    }

    private fun bringBack(ctx: Context, why: String) {
        val now = SystemClock.uptimeMillis()
        if (now - broughtBackAt < 3_000) return
        broughtBackAt = now
        DiagLog.i("kids: bringing Aerial back, $why")
        if (HomeGuardService.bringAerialBack()) return
        runCatching { ctx.startActivity(MainActivity.bringBackIntent(ctx)) }
            .onFailure { DiagLog.i("kids: could not bring Aerial back: $it") }
    }

    private val appCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val usageWorker by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "AerialKidsUsage").apply { isDaemon = true } } }
    private val usageQueryInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    fun clearAppCache() { appCache.clear() }

    /**
     * Whether the mode keeps [pkg] off the screen: once locked every app, else whatever is not
     * allowed, when it is an app (it has a launcher entry), the TV's settings or an input's player.
     * Dialogs, keyboards, permission prompts and the system's own windows go through, and so does
     * a phone casting to the TV, when [cls] is the page it plays on (CastPages).
     */
    fun keepsAway(ctx: Context, pkg: String, cls: String?): Boolean {
        if (!Restricted.active || pkg == ctx.packageName) return false
        if (CastPages.isPage(pkg, cls) || SystemScreensaver.isSaverPage(pkg, cls)) return false
        if (Restricted.lock == null && (!Restricted.blockOthers || pkg in Restricted.allowedPackages)) return false
        if (Restricted.lock == null && bootStockHold(ctx, pkg)) return false
        if (pkg == keyboard(ctx)) return false
        return pkg in Restricted.sourcePlayers || SystemProbe.isSettingsApp(ctx, pkg) || appCache.getOrPut(pkg) {
            val pm = ctx.packageManager
            runCatching { pm.getLeanbackLaunchIntentForPackage(pkg) != null || pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
        }
    }

    /**
     * The stock launcher in the first minutes after a boot on a TV whose profile leaves it on screen
     * then (bootStockMs): Home Guard holds back for it, and this mode must too. MiTV4-ANSM0 (Android
     * 6.0.1) with bootStockMs 35000: the mode took PatchWall away 1.5 s before the guard's hold
     * began, PatchWall never finished its start, and the Mi Home services it enables stayed disabled,
     * so the TV showed offline in the Mi Home app (issue #2028, the reporter's logcat).
     */
    private fun bootStockHold(ctx: Context, pkg: String): Boolean {
        if (SystemClock.elapsedRealtime() > BOOT_STOCK_HOLD_MS) return false
        if (runCatching { DeviceProfile.current(ctx).bootStockMs }.getOrDefault(0) <= 0) return false
        return runCatching {
            ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .any { it.activityInfo.packageName == pkg }
        }.getOrDefault(false)
    }

    private fun keyboard(ctx: Context): String? =
        runCatching { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) }.getOrNull()
            ?.substringBefore('/')

    /** Home Guard said it kept [pkg] away: Home names it. */
    fun noteKeptAway(ctx: Context, pkg: String) {
        val label = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        DiagLog.i("kids: kept $pkg away")
        // Locked, the lock screen says why; naming the app would only add to it.
        if (Restricted.lock == null) Restricted.blocked = label to SystemClock.uptimeMillis()
    }

    /** Without Home Guard, usage stats say what is in front. */
    private fun watchesUsage(): Boolean =
        Restricted.active && (Restricted.blockOthers || Restricted.lock != null) && !HomeGuardService.isRunning &&
            !homeInFront && app?.let { HomeGuardService.usageStatsAllowed(it) } == true

    private fun keepAwayByUsage(ctx: Context) {
        val appCtx = ctx.applicationContext
        askUsage(appCtx) { front ->
            if (front == null || !watchesUsage()) return@askUsage
            castByUsage = CastPages.isPage(front.first, front.second)
            saverByUsage = SystemScreensaver.isSaverPage(front.first, front.second)
            if (!keepsAway(appCtx, front.first, front.second)) return@askUsage
            noteKeptAway(appCtx, front.first)
            bringBack(appCtx, "${front.first} in front (usage stats)")
        }
    }

    /** What usage stats say is in front, read off the main thread and answered on it; one at a time. */
    private fun askUsage(ctx: Context, then: (Pair<String, String?>?) -> Unit) {
        if (!usageQueryInFlight.compareAndSet(false, true)) return
        usageWorker.execute {
            val front = try {
                frontByUsage(ctx)
            } finally {
                usageQueryInFlight.set(false)
            }
            handler.post { then(front) }
        }
    }

    private fun frontByUsage(ctx: Context): Pair<String, String?>? = runCatching {
        if (Build.VERSION.SDK_INT < 22) return null
        val now = System.currentTimeMillis()
        val usm = ctx.getSystemService<UsageStatsManager>() ?: return null
        val events = UsageFront.queryEvents(usm, now - 60_000L, now) ?: return null
        val maxAt = System.currentTimeMillis() + UsageFront.FUTURE_SLACK_MS
        val e = UsageEvents.Event()
        var last: Pair<String, String?>? = null
        var lastAt = Long.MIN_VALUE
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND && e.timeStamp <= maxAt && e.timeStamp >= lastAt) {
                last = e.packageName to e.className
                lastAt = e.timeStamp
            }
        }
        last
    }.getOrNull()

    /** Spelled out: R8 renames the classes. */
    private fun lockName(lock: KidsLock?) = when (lock) { is KidsLock.Break -> "break"; KidsLock.DayUsed -> "day used"; KidsLock.Late -> "late"; null -> "unlocked" }

    /** Why a lock went: a parent's allowance or the mode left with the PIN look alike otherwise (issue #1724). */
    private fun unlockedBy(now: Long): String = when {
        !Restricted.active -> " (mode left)"
        Restricted.usage.allowUntil > now -> " (allowed for ${(Restricted.usage.allowUntil - now + 59_999) / 60_000} min)"
        else -> ""
    }

    /** What the lock says, for the diagnostics. */
    fun diagnosticState(): String {
        val r = Restricted
        if (!r.enabled) return "Kids mode off"
        val lock = lockName(r.lock)
        return "Kids mode ${r.kind.key} active=${r.active} allowed=${r.allowed.size} block=${r.blockOthers} rules=${r.rules} " +
            "used=${r.usage.usedMs / 60_000} min continuous=${r.usage.continuousMs / 60_000} min lock=$lock ticking=$ticking"
    }
}
