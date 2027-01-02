package app.orchard.tv.guard

import app.orchard.tv.system.LaunchFallback
import app.orchard.tv.system.Receivers
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.media.AudioManager
import android.media.tv.TvInputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.orchard.tv.MainActivity
import app.orchard.tv.dream.AerialDream
import app.orchard.tv.dream.IdleScreensaverActivity
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.wallpaper.ScreensaverMode
import app.orchard.tv.wallpaper.Wallpapers
import app.orchard.tv.system.BootOpen
import app.orchard.tv.system.CecSwitch
import app.orchard.tv.system.CoocaaHome
import app.orchard.tv.system.DeviceProfile
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.settings.Restricted

/**
 * Keeps Aerial as the home screen on firmwares that will not let a third-party app own HOME
 * (Xiaomi PatchWall, some TCL and Hisense builds), without disabling any system app:
 *
 * 1. When the stock launcher's home activity comes to the front (the Home key, an app exiting to
 *    it, the TV booting into it), Aerial is brought back on top.
 * 2. The viewer can still open the stock launcher on purpose (its tile in Aerial's grid, for the
 *    maker's own content). While it is in front the Home key is answered with Aerial, since
 *    pressing Home there would otherwise just stay put.
 *
 * Keys are filtered only up to Android 11 (see updateKeyFilter). With the filter on, every key
 * press on the TV detours through this service; some apps then see a press as held and move twice
 * (云视听小电视 on Xiaomi MiTV-MFTR0, reported by a user and gone once Aerial was uninstalled).
 *
 * Where the stock launcher raises no accessibility event at all (Xiaomi's PatchWall up to Android
 * 6, Hisense VIDAA's 聚好看), the app in front is also read from usage stats once a second (see
 * foregroundCheck).
 *
 * Both only act while Aerial is not the resolved HOME app; once it is, the system does the work.
 * The service reads window-change events and, on those TVs, which app is in front; it never reads
 * screen content.
 */
class HomeGuardService : AccessibilityService() {

    /** HOME activities that are not ours: package to class names. Refreshed on every connect. */
    @Volatile private var stockHomes: Map<String, Set<String>> = emptyMap()

    /**
     * Fallback Home activities (negative priority, kept out of stockHomes): the setup wizard's and
     * Settings' FallbackHome, which show only for a moment at boot. One seen last says nothing about
     * what is in front now: on Tencent 极光 BA101 (Android 14) the guard last saw
     * com.android.provision at boot, and the launcher after it raised no window change, so both
     * boot rechecks left the launcher in front (issue #701, the reporter's 1.61 log).
     */
    @Volatile private var fallbackHomes: Set<Pair<String, String>> = emptySet()

    @Volatile private var destroyed = false
    @Volatile private var cachedResolvedHome: String? = null
    @Volatile private var resolvedHomeCached = false


    /**
     * When the guard itself pressed Home to open the stock launcher from its tile. The system sends
     * "homekey" for that press as for one on the remote; taken for the viewer's, it brought Aerial
     * back at once (MiTV-MFFU0, Android 14, issue #680).
     */
    private var ownHomeAt = Long.MIN_VALUE / 2

    /** The last window that came to the front, as package to class; null until one does. */
    @Volatile private var lastWindow: Pair<String, String>? = null
        set(value) {
            field = value
            lastWindowAt = SystemClock.uptimeMillis()
        }

    /** When [lastWindow] came up (uptime): one from before Home left says nothing of what is over it now. */
    @Volatile private var lastWindowAt = Long.MIN_VALUE / 2

    private val handler = Handler(Looper.getMainLooper())

    /** When the screen last lit, for take-overs that are really a wake (issue #111). */
    private var screenOnAt = Long.MIN_VALUE / 2

    /** When BOOT_COMPLETED arrived, for boot-only steps a slow boot outlasts; see inBootWindow. */
    @Volatile private var bootCompletedAt = 0L

    private var takeOverReason = ""
    private var takeOverOnWake = false
    // On a wake, also ask usage stats whether a stock home silently covered Aerial: Tencent's Aurora
    // box 4 Pro (A4111, Android 11) puts com.ktcp.launcher in front while it goes to sleep, with no
    // window change, so the last window seen was still Aerial's and the launcher stayed after the
    // wake (issue #928, the reporter's log). coveredAerial needs Aerial's Home not resumed and a
    // stock home as the newest move to the front.
    private val takeOver = Runnable {
        patchwallEarlyTakeOver = false
        takeOverIfStockHomeInFront(takeOverReason, takeOverOnWake, coveredSilently = takeOverOnWake)
    }

    /** The take-over onCreate started on PatchWall is still settling; see onServiceConnected. */
    private var patchwallEarlyTakeOver = false

    /**
     * A profile's [DeviceProfile.bootStockMs]: at power-on the stock launcher is left in front
     * until it has shown for that long (or, if it never says it showed, for [BOOT_STOCK_CAP_MS]).
     */
    private var bootStockHolding = false
    private var bootStockShown = false
    private val endBootStockHold = Runnable {
        if (!bootStockHolding) return@Runnable
        bootStockHolding = false
        endStockVisit("the boot hold is over")
        DiagLog.i("guard: stock launcher left on screen at boot (${if (bootStockShown) "it showed" else "it never said so"}); taking Home")
        takeOverOnceSettled("after the stock launcher showed at boot", woke = true)
    }

    /**
     * Mi TV 4 (MiTV4-ANSM0, Android 6.0.1) covers Aerial some 20 s into a boot with PatchWall's
     * BootActivity, which is not its home activity. When that closes, the home activity under it is
     * only uncovered and no window change follows, so Aerial stayed behind for good (issue #318,
     * the reporter's boot timings). Looks again twice in the first minute after a boot take-over.
     */
    private val bootRecheck = Runnable {
        if (SystemClock.elapsedRealtime() >= BOOT_WINDOW_MS) return@Runnable
        // Bound early in a boot, the guard found no stock launcher at all on the same Mi TV 4, and
        // so took PatchWall for an app the viewer chose (issue #318, the reporter's 1.40 log).
        if (stockHomes.isEmpty()) refreshStockHomes()
        takeOverIfStockHomeInFront("looking again after boot", woke = false, coveredSilently = true)
    }

    // PatchWall's non-HOME boot cover also appears on MiTV-AZFP0 / Android 9.
    // Watch only during boot/wake; old firmware's existing continuous polling is unchanged.
    private var patchwallBootCover = false

    /**
     * When the guard was bound with the screen already on, outside the windows: a process revived
     * after standby may have missed SCREEN_ON. Only the poll window reads it; screenOnAt (which
     * decides whether a take-over counts as a wake) is left to the screen-on receiver.
     */
    private var boundAwakeAt = Long.MIN_VALUE / 2

    private fun recoveryWindow(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return now < BOOT_WINDOW_MS || now - screenOnAt in 0 until WAKE_WINDOW_MS ||
            now - boundAwakeAt in 0 until WAKE_WINDOW_MS
    }

    /**
     * Still in the boot window, counted from BOOT_COMPLETED as well as from power-on. A firmware
     * that spends minutes in dexopt has AMS ready long after [BOOT_WINDOW_MS] of uptime, and the
     * input it then opens, seconds before BOOT_COMPLETED, would be outside the window: the guard
     * pulled Aerial over it (JMGO S60, Android 5.1, 2026-11-07: AMS ready at 205 s, input taken
     * over 8 s later).
     */
    private fun inBootWindow(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return now < BOOT_WINDOW_MS || (bootCompletedAt != 0L && now - bootCompletedAt < BOOT_WINDOW_MS)
    }

    private fun isPatchwallHomeCover(pkg: String, cls: String): Boolean =
        pkg == PATCHWALL && cls == PATCHWALL_BOOT && recoveryWindow()

    private fun continuousForegroundCheck(): Boolean =
        Build.VERSION.SDK_INT <= Build.VERSION_CODES.M || INVISIBLE_LAUNCHERS.any { it in stockHomes }

    private fun restartForegroundCheck() {
        handler.removeCallbacks(foregroundCheck)
        if (!continuousForegroundCheck() && !(patchwallBootCover && recoveryWindow())) return
        if (usageStatsAllowed(this)) handler.post(foregroundCheck)
        else Log.i(TAG, "usage stats not allowed; not watching the front by them")
    }

    /**
     * Xiaomi PatchWall up to Android 6 is invisible to accessibility: no window change when it comes
     * to the front, no Home key in the filter (MitvPhoneWindowManager takes it first), while other
     * apps' events arrive (MiTV4-ANSM0, Android 6.0.1, issue #81; also #209, #220, #355, #413 on
     * MiTV4A, MiTV4X and MiBOX4). Usage stats still say what is in front, so look there once a
     * second. Each take-over answers one move to the front: Aerial takes seconds to open on those
     * TVs, and the stock launcher's event stays the newest meanwhile. Found and checked on a
     * MiTV4-ANSM0 by a user, with a local build (issue #81). Needs GET_USAGE_STATS, granted over
     * ADB by the install command; without it nothing is polled.
     */
    private val foregroundCheck = object : Runnable {
        override fun run() {
            if (!continuousForegroundCheck() && (!patchwallBootCover || !recoveryWindow() || screenOff)) return
            handler.postDelayed(this, FOREGROUND_POLL_MS)
            // Not skipped where Aerial is the default Home, for the same reason as the Home key:
            // Panasonic DX01C (Skyworth-made, Tianci, Android 6) shows its own launcher at power-on
            // and on the Home key whatever Home resolves to.
            if (screenOff || !GuardSetup.isUserUnlocked(this@HomeGuardService)) return
            if (SystemClock.uptimeMillis() < allowStockUntil) return
            // Off the main thread: Binder to usage stats took over 5 s in the first minutes after a
            // cold boot on MiTV-ANSM0 (Android 6, 1 GB), the remote went dead on the ANR and the
            // guard died with the process (five times, one stack, issue #1284).
            if (foregroundQueried) return
            foregroundQueried = true
            usageWorker.post {
                val front = foreground()
                handler.post {
                    foregroundQueried = false
                    if (front != null && !destroyed && instance === this@HomeGuardService) answerForeground(front.first, front.second)
                }
            }
        }

        private fun answerForeground(window: Pair<String, String>, at: Long) {
            if (screenOff || SystemClock.uptimeMillis() < allowStockUntil) return
            if (at <= foregroundTakenAt) return
            if (stockHomes.isEmpty()) refreshStockHomes()
            // Its home screen only, as for window changes: PatchWall's children's mode, opened
            // from its tile, is in the same package and stays.
            val (pkg, cls) = window
            val bootCover = isPatchwallHomeCover(pkg, cls)
            if (cls !in stockHomes[pkg].orEmpty() && !bootCover) return
            foregroundTakenAt = at
            if (SystemClock.uptimeMillis() - broughtBackAt < 1_000) return
            // PatchWall's boot screen comes up seconds after what the TV starts on was opened (DTV,
            // 5 s later, MiTV4A, Android 6.0.1, issue #963's log): back to that, not Aerial's Home.
            // Not keyed to BootActivity: its home activity can come first (see bootTargetCovered).
            if (bootTargetCovered()) {
                Log.i(TAG, "stock launcher's screen over what the TV starts on; opening that again")
                // Which screen usage stats gave, for the next report from a TV without logcat.
                DiagLog.i("guard: $pkg/$cls over what the TV starts on; opening that again")
                goHome(reopenBoot = true)
                return
            }
            Log.i(TAG, "stock launcher $pkg in front by usage stats; bringing Aerial back")
            // A settings page that crashed on the way in: Aerial opens the next one (issue #1995).
            LaunchFallback.coveredByStockHome()
            val woke = SystemClock.elapsedRealtime() - screenOnAt < WAKE_WINDOW_MS
            if (!woke && homeKeyReachesAerial && isDefaultHome() && pressHomeForStock()) {
                broughtBackAt = SystemClock.uptimeMillis()
                handler.removeCallbacks(homeKeyCheck)
                handler.postDelayed(homeKeyCheck, HOME_KEY_CHECK_MS)
                return
            }
            goHome(woke)
        }
    }

    private var foregroundQueried = false
    private val usageThread = lazy { android.os.HandlerThread("AerialGuardUsage").apply { start() } }
    private val usageWorker by lazy { Handler(usageThread.value.looper) }

    /**
     * Where Aerial is the default Home, the guard answers the stock launcher with a Home press of
     * its own, which the system answers with Aerial. Mi Home's remote starts PatchWall by component
     * from the system, and an activity start from here was then held back as an app switch for
     * about 5 s ("Activity start request from 10028 stopped", MiTV4 pulpfiction, Android 6.0.1,
     * the reporter's log in issue #933). Where that press did not bring Aerial (a firmware that
     * answers Home with its own launcher, as Panasonic DX01C does), the guard starts Aerial as
     * before, and from then on in this process.
     */
    private var homeKeyReachesAerial = true
    private val homeKeyCheck = Runnable {
        if (aerialResumed) return@Runnable
        Log.i(TAG, "a Home press did not bring Aerial back; starting it instead from now on")
        homeKeyReachesAerial = false
        goHome()
    }

    /** A package installer or app store, what an update from Control Center leaves in front. */
    private fun isInstaller(pkg: String): Boolean =
        "installer" in pkg || pkg == "com.android.vending" || pkg == "com.dangbeimarket"

    /** Whether usage stats, where Aerial may read them, show a stock launcher in front now. */
    private fun stockLauncherByUsageStats(): Boolean {
        if (!usageStatsAllowed(this)) return false
        val pkg = foreground()?.first?.first ?: return false
        if (stockHomes.isEmpty()) refreshStockHomes()
        return pkg in stockHomes
    }

    /** The usage-stats time of the move to the front the foreground check last answered. */
    private var foregroundTakenAt = Long.MIN_VALUE / 2

    /** The newest activity moved to the front in the last few seconds, with its time; null if none. */
    private fun foreground(lookbackMs: Long = FOREGROUND_LOOKBACK_MS): Pair<Pair<String, String>, Long>? =
        usageFront(lookbackMs)?.let { (it.pkg to it.cls) to it.at }



    /** The activity that last moved to the front, from usage stats, unless it is Aerial's; see takeOverIfStockHomeInFront. */
    private fun frontByUsage(): Pair<String, String>? {
        if (!usageStatsAllowed(this)) return null
        val front = usageFront(UNKNOWN_FRONT_LOOKBACK_MS)?.takeIf { !it.closed } ?: return null
        return (front.pkg to front.cls).takeIf { it.first != packageName }
    }

    /** Whether usage stats say the app in front went to the back with nothing after it (UsageFront, issue #1023). */
    /**
     * An app left in front that only usage stats named, no window change seen since the binding:
     * backed out of, it may raise none either. LeTV X4-50 (eUI, Android 6.0, issue #1023) force-
     * stops Aerial 2 s after an app opens; revived and bound again, the guard left the app (a
     * NativeActivity), whose exit then sent no window change, and the screen stayed black for
     * 10-23 s, until the deaf check's restart read usage stats again. Asked every few seconds
     * instead, for a while, until a window change comes.
     */
    private fun watchUnseenApp(pkg: String) {
        handler.removeCallbacks(unseenAppCheck)
        unseenApp = pkg
        unseenAppWindows = windowsSeen
        unseenAppUntil = SystemClock.uptimeMillis() + UNSEEN_APP_WATCH_MS
        handler.postDelayed(unseenAppCheck, UNSEEN_APP_POLL_MS)
    }

    private var unseenApp: String? = null
    private var unseenAppWindows = 0L
    private var unseenAppUntil = 0L
    private val unseenAppCheck: Runnable = object : Runnable {
        override fun run() {
            val pkg = unseenApp ?: return
            if (windowsSeen != unseenAppWindows || screenOff || SystemClock.uptimeMillis() > unseenAppUntil) {
                unseenApp = null
                return
            }
            if (nothingInFrontByUsage()) {
                unseenApp = null
                Log.i(TAG, "$pkg went to the back with no window change and nothing came up; bringing Aerial back")
                DiagLog.i("guard: $pkg left with no window change and nothing came up; bringing Aerial back")
                goHome()
                return
            }
            handler.postDelayed(this, UNSEEN_APP_POLL_MS)
        }
    }

    private fun nothingInFrontByUsage(): Boolean =
        usageStatsAllowed(this) && usageFront(UNKNOWN_FRONT_LOOKBACK_MS)?.closed == true

    @Volatile
    private var futureUsageLogged = false

    private fun usageFront(lookbackMs: Long): UsageFront.Front? = runCatching {
        val now = System.currentTimeMillis()
        val usm = getSystemService<UsageStatsManager>() ?: return null
        val events = UsageFront.queryEvents(usm, now - lookbackMs, now) ?: return null
        val queryNow = System.currentTimeMillis()
        val picker = UsageFront.Picker(queryNow + UsageFront.FUTURE_SLACK_MS)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            picker.add(event.eventType, event.packageName, event.className, event.timeStamp)
        }
        if (picker.skippedFuture && !futureUsageLogged) {
            futureUsageLogged = true
            Log.i(TAG, "usage stats contain future-dated events; ignoring timestamps past now")
            DiagLog.i("guard: usage stats contain future-dated events; ignoring timestamps past now")
        }
        picker.result(queryNow, ACTIVITY_SETTLE_MS)
    }.getOrNull()

    /**
     * The stock home that usage stats say moved to the front last, when the last window seen is
     * Aerial's yet its Home is not resumed; null otherwise. Xiaomi MiTV-MTEQ0 (Android 10) puts
     * PatchWall over Aerial's Home some 15 s into a boot with no window change, so both boot
     * rechecks found Aerial in front and left PatchWall there (issue #704: Home created and
     * paused, never shown). Only a stock home counts, so Aerial's own screensaver or settings stay;
     * only at the boot rechecks, when Aerial is not in the middle of opening.
     */
    private fun coveredAerial(window: Pair<String, String>): Pair<String, String>? {
        if (window.first != packageName || aerialResumed || !usageStatsAllowed(this)) return null
        val (front, _) = foreground(UNKNOWN_FRONT_LOOKBACK_MS) ?: return null
        if (front.second !in stockHomes[front.first].orEmpty()) return null
        Log.i(TAG, "Aerial's Home is not resumed and usage stats say ${front.first} is in front")
        return front
    }

    /**
     * Without usage stats to ask (see coveredAerial), or with them naming a stock launcher's package
     * in front (see coveredUnseen): Aerial's Home was brought back, covered with no
     * window change within moments of showing, and is still not resumed. Xiaomi MiTV-MTEQ0 (Android
     * 10) started PatchWall's BootActivity, its 15 s start-up advert, 1.6 s after the boot take-over
     * and then uncovered PatchWall; the boot rechecks found Aerial's window last and left it there
     * (issue #1047, the reporter's log). No viewer opens an app that fast from a Home just shown.
     */
    private fun aerialCoveredUnseen(window: Pair<String, String>): Boolean {
        if (window.first != packageName || !window.second.endsWith(".MainActivity") || aerialResumed) return false
        // Left for an app Aerial opened itself, such as what the TV starts on: that app is meant to
        // cover Home at once. MiTV-MFTR0 (Android 14) woke with Aerial's process gone; the revived
        // guard brought Home back, Home opened the boot app 0.3 s later, and the guard's recheck took
        // the app for a cover and pulled Aerial over it 1.7 s after (PR #1366's test, 2026-11-08).
        if (MainActivity.leftForAnApp) return false
        // The same, kept on disk: Home opened what the TV starts on while it was still coming to the
        // front, so its own resume can be later than the open (issue #1725: covered 321 ms after
        // showing, 0.6 s after TVBox was opened again).
        if (BootOpen.openedWithin(this, COVERED_UNSEEN_MS)) return false
        // Usage stats, when they name an app, overrule the timing: only a stock launcher's package
        // counts as the cover. Sony BRAVIA VH2 (Android 12): an HDMI-CEC wake opened com.sony.dtv.tvx
        // 1.5 s after Home showed, and the guard pulled Aerial over the HDMI input.
        val front = frontByUsage()
        // Usage stats that can be read but name nothing yet: the cover may be an app still starting,
        // which they note only once it resumes. Sony BRAVIA VH21 (Android 12, issue #1960, 2.28's
        // log): com.sony.dtv.tvx took 2.8 s from its start to onResume after a CEC wake, the guard
        // looked 0.5 s in, and pulled Aerial over the HDMI input. Look once more after it could have.
        if (front == null && usageStatsAllowed(this) && !coverRecheckPosted) {
            coverRecheckPosted = true
            DiagLog.i("guard: Home covered at once, usage stats name nothing yet; looking again in $COVER_RECHECK_MS ms")
            handler.postDelayed({
                takeOverIfStockHomeInFront("Home covered at once, looked at again", woke = false, coveredSilently = true)
                coverRecheckPosted = false
            }, COVER_RECHECK_MS)
            return false
        }
        if (!coveredUnseen(aerialResumedAt, aerialPausedAt, broughtBackAt, front, stockHomes.keys)) return false
        Log.i(TAG, "Aerial's Home was covered ${aerialPausedAt - aerialResumedAt} ms after it showed, with no window change")
        return true
    }

    /** Set for the second look at Xiaomi's no-signal page (takeOverIfStockHomeInFront). */
    private var noSignalConfirmed = false

    private val noSignalRecheck = Runnable {
        noSignalConfirmed = true
        try {
            takeOverIfStockHomeInFront("woke on Xiaomi's input page, looked at again", woke = true)
        } finally {
            noSignalConfirmed = false
        }
    }

    /**
     * Xiaomi's input player in front ([window]) while the TV lists its inputs' states and none of
     * them is connected. Redmi G Pro 32U 2026 (MediaTek, issue #1949, the reporter's dumpsys
     * tv_input): HDMI 1 was 0 (connected) with the computer's picture on it and 1 (standby) on the
     * no-signal countdown after the computer was off, which stayed in front after a wake. Any
     * passthrough input counts, not only HDMI (the reporter also uses USB-C). Only where the TV
     * lists passthrough inputs at all: Amlogic Xiaomi TVs list only their tuners (MiTV-ANTL0).
     */
    private fun noSignalOnXiaomiInput(window: Pair<String, String>): Boolean {
        if (window.first != "com.xiaomi.mitv.tvplayer" || !window.second.endsWith(".ExternalSourceActivity")) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        val tim = getSystemService(Context.TV_INPUT_SERVICE) as? android.media.tv.TvInputManager ?: return false
        return runCatching {
            val inputs = tim.tvInputList.filter { it.isPassthroughInput && it.type != android.media.tv.TvInputInfo.TYPE_TUNER }
            inputs.isNotEmpty() && inputs.none { tim.getInputState(it.id) == android.media.tv.TvInputManager.INPUT_STATE_CONNECTED }
        }.getOrDefault(false)
    }

    /** A second look of aerialCoveredUnseen is waiting; it decides on what it finds then. */
    private var coverRecheckPosted = false

    private fun scheduleBootRechecks() {
        handler.removeCallbacks(bootRecheck)
        BOOT_RECHECKS_MS.forEach { handler.postDelayed(bootRecheck, it) }
    }

    /** Whether any window change has reached this binding. */
    private var sawEvent = false

    /**
     * Like [sawEvent], but not counting a dialog's event: the locked-boot start in unlockPoll waits
     * on this one. XGIMI H3S (pig_chivalrous, Android 9) raises com.xgimi.systemui's
     * com.open.ui.widget.dialog.TVUIDialog during its automatic focus and keystone at boot, while
     * locked; counted, it kept the start back for good and the screen stayed black (PR #1449, the
     * author's boot log of 1.97). A dialog does not cover the screen, so it says nothing of whether
     * something is shown. Only an activity's window counts (isScreenEvent): a view's event did not
     * mean anything was drawn (issue #1391).
     */
    private var sawScreenEvent = false

    /** The event that set [sawScreenEvent] while locked, for the diagnostics (issue #1391). */
    private var firstLockedScreenEvent: String? = null

    /** The locked-boot start was looked at and held back; written to DiagLog once. */
    private var bootBlackHeldLogged = false

    /**
     * Whether another enabled service filters keys without being marked default (flagDefault), up
     * to Android 6. There a key goes to one service only: AccessibilityManagerService
     * .notifyKeyEventLocked walks the bound services from the one bound last and hands the key to
     * the first that filters keys, first among the services not marked default, then among those
     * that are; a key that service lets go goes back to the system, not to the next one. Read from
     * the services.jar of Mi TV 4 (MiTV4 pulpfiction, Android 6.0.1, firmware 9.1.8.2318), where
     * Xiaomi's voice microphone service (小米语言麦克风, com.xiaomi.mitv.karaoke.service) filters
     * keys too: marked default, the guard never got a key and Home went to PatchWall (issue #81).
     * Not marked, it got every key there in 8 boots: started with the others, its process connects
     * last and so is bound last.
     */
    private val keyFilterRival by lazy { keyFilterRival() }

    /**
     * On the same Mi TV 4 the guard bound at boot is sometimes deaf: bound, yet no window change
     * ever arrives, and only switching accessibility off and on again brings them (issue #318:
     * rewriting the list of services was not enough). Up to Android 6, once per process. Also
     * looks for the stock launchers again if none were found at the connection.
     */
    private val deafCheck = Runnable {
        if (stockHomes.isEmpty()) refreshStockHomes()
        if (sawEvent || deafRetried) return@Runnable
        // An app usage stats name as in front since before the binding sends no window change
        // while it stays: no sign of a deaf guard, and that app's exit is watched anyway
        // (watchUnseenApp). Switched off here, LeTV X50 (eUI, Android 6.0) force-stopped Aerial
        // between off and on, and accessibility stayed off with no Home at all until a revival
        // 35 s later turned it back on (issue #1023, the reporter's log).
        if (unseenApp != null) {
            Log.i(TAG, "no window change since bound, with $unseenApp in front; not switching accessibility off and on")
            return@Runnable
        }
        deafRetried = true
        Log.i(TAG, "no window change since bound; switching accessibility off and on")
        GuardSetup.restartAccessibility(this)
    }

    /**
     * Bound before unlock (Direct Boot), the guard takes over as soon as credential storage is
     * available, from a process that is already running: on TCL 75S365C (Amlogic t982) starting a
     * process right after unlock waits several seconds behind TCL's boot-time scheduling (PR #45:
     * unlock to Aerial 7.6 s -> 0.9 s). It looks at what is in front first, like every take-over, so
     * an input that HDMI-CEC switched to at power-on is left alone.
     */
    private val userUnlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = onUserUnlocked("user unlocked")
    }

    /** Bound while locked and the unlock not handled yet; see onUserUnlocked. */
    private var unlockPending = false
    private var unlockPolledSince = 0L

    /**
     * Not every firmware sends ACTION_USER_UNLOCKED to the guard: on Formovie spiderman (Android 9,
     * ro.crypto.state=unsupported) the guard bound while locked, Aerial's receivers then had
     * LOCKED_BOOT_COMPLETED and BOOT_COMPLETED, and the guard heard nothing more, so Home went to
     * FallbackHome for good (1.82, issue
     * #1213, the reporter's log; polling isUserUnlocked fixed it in their local build). So the
     * unlock is also looked for every 2 s, for 10 min, and taken from BOOT_COMPLETED.
     */
    private val unlockPoll = object : Runnable {
        override fun run() {
            if (!unlockPending) return
            if (GuardSetup.isUserUnlocked(this@HomeGuardService)) {
                onUserUnlocked("user unlocked (polled)")
                return
            }
            // Still locked with the boot animation already gone, yet not one event has ever reached
            // this binding: the screen is on and nothing is coming. XGIMI H3S (pig_chivalrous,
            // Android 9) sits here (issues #942 #1377; PR #1449, verified by its author on an H3S):
            // the firmware drops the HOME record, the resolver it falls to never draws, and
            // onAccessibilityEvent returns at its unlock guard, so nothing takes over. Not after an
            // activity's window came (sawScreenEvent): one that came while locked, from an activity
            // not found by isActivity before unlock, leaves lastWindow empty though the screen
            // shows something; XGIMI's boot-time focus dialog and RS Pro 2's CellView, on the
            // other hand, showed nothing (PR #1449, issue #1391).
            if (!bootBlackStarted && !screenOff && !sawScreenEvent && lastWindow == null && !aerialResumed &&
                bootAnimRaw()?.trim() == "stopped"
            ) {
                bootBlackStalls++
                Log.i(TAG, "boot animation gone, no window ever and still locked ($bootBlackStalls/$BOOT_BLACK_STALLS); bringing Aerial back")
                if (bootBlackStalls >= BOOT_BLACK_STALLS) {
                    // goHome() returns at its unlock guard while locked, so start it from here.
                    // Once; the poll goes on, so an unlock that sends no broadcast is still found
                    // (issue #1213).
                    bootBlackStarted = true
                    DiagLog.i("guard: still locked, boot animation gone and no window ever; starting Aerial")
                    runCatching { startActivity(MainActivity.bringBackIntent(this@HomeGuardService)) }
                        .onFailure {
                            Log.w(TAG, "could not start Aerial on a locked boot", it)
                            DiagLog.i("guard: could not start Aerial on a locked boot: ${it.javaClass.simpleName}")
                        }
                }
            } else {
                bootBlackStalls = 0
                // Why not, once, where logcat cannot be read: XGIMI RS Pro 2 (pig_chivalrous,
                // Android 9) stayed black on 1.98 with the guard bound and the boot animation gone,
                // and nobody could tell which condition held the start back (issue #1391).
                if (!bootBlackStarted && !bootBlackHeldLogged && !screenOff && bootAnimRaw()?.trim() == "stopped") {
                    bootBlackHeldLogged = true
                    DiagLog.i("guard: locked boot, boot animation gone; start held back: screenEvent=${firstLockedScreenEvent ?: sawScreenEvent} window=${lastWindow?.first} aerialResumed=$aerialResumed")
                }
            }
            if (SystemClock.elapsedRealtime() - unlockPolledSince < UNLOCK_POLL_FOR_MS) handler.postDelayed(this, UNLOCK_POLL_MS)
        }
    }

    /** init.svc.bootanim, read through hidden SystemProperties.get; null when the call is refused. */
    private fun bootAnimRaw(): String? = runCatching {
        val c = Class.forName("android.os.SystemProperties")
        val m = c.getMethod("get", String::class.java)
        m.invoke(null, "init.svc.bootanim") as? String
    }.onFailure { Log.w(TAG, "could not read init.svc.bootanim", it) }.getOrNull()

    /** Consecutive readings of a locked boot with nothing on screen; see unlockPoll. */
    private var bootBlackStalls = 0

    /** Aerial was started once over a locked boot with nothing on screen; see unlockPoll. */
    private var bootBlackStarted = false

    private fun onUserUnlocked(how: String) {
        if (!unlockPending) return
        unlockPending = false
        handler.removeCallbacks(unlockPoll)
        // Before unlock only Direct Boot aware launchers resolve, and only Direct Boot aware
        // activities are found: PatchWall's home screen was cached as missing while locked, so
        // FIRMWARE_HOMES_WITHOUT_FILTER lost it until Aerial restarted (MiTV-MOOQ0, Android 11).
        activityCache.clear()
        refreshStockHomes()
        KidsWatch.start(this@HomeGuardService)
        checkMotionWithFilter(this@HomeGuardService)
        restartForegroundCheck()
        watchCecInput()
        updateKeyFilter()
        // Nothing is noted while locked: a mouse or pad already in is noted now.
        keepMotionNote(connected = false)
        // The ADB and screensaver checks were skipped while locked.
        GuardSetup.ensureEnabled(this@HomeGuardService)
        // The diagnostic file, with the locked boot's lines, before Home or a revival opens it.
        runCatching { DiagLog.init(this@HomeGuardService) }
        // Not bounded by the boot window: the unlock is where a boot ends for apps, however late
        // it comes. XGIMI Play 6 (GMUI, Android 11, low RAM) unlocked 5 min 35 s into a boot,
        // and the guard, bound since Direct Boot, left the firmware's Home chooser on screen
        // (issue #1126, the reporter's timeline). The take-over still looks at the front first.
        val skipReason = when {
            getSystemService<PowerManager>()?.isInteractive != true -> "screen off"
            else -> null
        }
        DiagLog.i("guard: $how; running what was put off while locked")
        if (skipReason == null) takeOverOnceSettled(how, woke = true)
        else Log.i(TAG, "$how; not taking over Home ($skipReason)")
    }

    /**
     * Dangbei's projector firmware sends this from its shutdown path about half a second before it
     * force-stops Aerial. On the DBF3 Air (MStar m7221, Android 8.0) that force-stop, with the
     * guard bound and a window's detach still queued behind a busy android.ui thread, crashed
     * system_server with a null view in ViewRootImpl, and the light stayed off until the power was
     * pulled (issue #1497, the reporter's logcat saved across the crash). Out of the list before
     * the stop, the guard is not in that path. The force-stop would have taken it out anyway, and
     * the next start puts it back (ensureEnabled), so nothing is lost; if Aerial is not stopped,
     * SCREEN_ON puts it back.
     */
    private val dangbeiShutdown = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            DiagLog.i("guard: Dangbei shutdown broadcast; out of the list before the firmware stops Aerial")
            GuardSetup.stepOutForShutdown(this@HomeGuardService)
        }
    }

    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            screenOff = intent.action == Intent.ACTION_SCREEN_OFF
            updateKeyFilter()
            if (screenOff) {
                // Credential storage, like the Home note below: not while locked.
                if (GuardSetup.isUserUnlocked(this@HomeGuardService)) BootOpen.noteScreenOff(this@HomeGuardService)
                if (GuardSetup.offInStandby(this@HomeGuardService)) GuardSetup.stepOutForStandby(this@HomeGuardService)
                return
            }
            // Firmwares put their own launcher back in front while the TV is in standby, and no
            // window change follows on wake. Look once things have settled after the screen lights.
            screenOnAt = SystemClock.elapsedRealtime()
            restartForegroundCheck()
            takeOverOnceSettled("screen on", woke = true)
            closeChooserAfterWake()
        }
    }

    /**
     * Wake from standby: the firmware may put the Home chooser in front before the guard is
     * delivering events again, and no window change ever follows it (XGIMI H3S, pig_chivalrous,
     * Android 9: three minutes with the chooser holding the focus and not one accessibility event
     * seen, 2026-11-19). canRetrieveWindowContent is off, so usage stats are the only front the
     * guard can read there: they are read again a few times after the screen lights, and while
     * Aerial stays behind, Back closes the chooser, which resumes Aerial.
     */
    private var chooserCheckRun = 0

    private fun closeChooserAfterWake(run: Int = 0, left: Int = WAKE_CHOOSER_RECHECKS) {
        // One run at a time: a boot pauses Aerial more than once, and two runs would both send
        // the Back that one chooser needs.
        if (run == 0) {
            chooserCheckRun++
            return closeChooserAfterWake(chooserCheckRun, left)
        }
        if (run != chooserCheckRun || left <= 0 || aerialResumed) return
        handler.postDelayed({ closeChooserAfterWake(run, left - 1) }, WAKE_CHOOSER_RECHECK_MS)
        if (SystemClock.uptimeMillis() - aerialPausedAt > WAKE_CHOOSER_MS) return
        // Read off the main thread, as the foreground check is: called from Aerial's onPause in
        // the boot window, the Binder call to usage stats held MainActivity's pause on MiTV4-ANSM0
        // (Android 6.0.1, 1 GB) after a cold boot until the input dispatch timed out (issue #1783,
        // the reporter's ANR stack on 2.17; #1284 was the same call from the periodic check).
        usageWorker.post {
            val front = foreground()?.first
            handler.post { if (front != null && !destroyed && instance === this@HomeGuardService) answerChooserAfterWake(run, front) }
        }
    }

    private fun answerChooserAfterWake(run: Int, front: Pair<String, String>) {
        if (run != chooserCheckRun || aerialResumed) return
        if (!isHomeChooser(front.first, front.second)) return
        val since = SystemClock.uptimeMillis() - aerialPausedAt
        Log.i(TAG, "the Home chooser is in front after the wake; closing it")
        DiagLog.i(
            "guard: wake, usage stats name ${front.first}/${front.second} in front, " +
                "sincePaused=$since, wide=${wideResolvedHome()}; Back"
        )
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    /**
     * In standby the guard filters no keys, so the power key that wakes the TV goes to the system
     * alone rather than through Aerial's process, which the firmware may have frozen by then. A TCL
     * tc8000_ay30a2 (Android 11) with the guard running never came back from standby and had to be
     * unplugged; without the guard it woke every time (issue #371). Back on at SCREEN_ON.
     */
    @Volatile private var screenOff = false

    /**
     * The Home key where keys are not filtered (see updateKeyFilter): the system closes its dialogs
     * with reason "homekey" for it. In the stock launcher, opened on purpose from Aerial or simply
     * in front, Home starts the launcher over itself and no window change follows. With the front
     * unknown too: the guard leaves an unknown front alone when Aerial keeps being stopped, but a
     * Home press says what the viewer wants. Elsewhere the window change does it.
     */
    private val homeKey = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Not skipped where Aerial is the default Home: Panasonic DX01C (Skyworth-made, Tianci,
            // Android 6) answers the Home key by starting its own launcher by component, and Home
            // resolution never happens.
            if (intent.getStringExtra("reason") != "homekey") return
            if (!GuardSetup.isUserUnlocked(this@HomeGuardService)) return
            // The guard's own press for the stock launcher's tile, not the viewer's.
            if (SystemClock.uptimeMillis() - ownHomeAt < OWN_HOME_MS) return
            // Over Aerial's own screensaver, Home ends it, as other keys do. Hisense E8N Ultra
            // (VIDAA_TV, MT9653, Android 11, issue #2016): Home did nothing over AerialDream while
            // OK and Back woke it; the firmware does not wake the dream for Home. Not tried there:
            // whether this broadcast comes over the dream is the reporter's to confirm.
            AerialDream.endForHome()
            // On disk as well: in the boot window, answering Home here can end with accessibility
            // restarted (frontAfterHome), and the guard that starts then has to know of it too.
            if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS && GuardSetup.isUserUnlocked(this@HomeGuardService)) {
                BootOpen.noteHomeKey(this@HomeGuardService)
            }
            if (backOnPause) noteHomeInAerial()
            val front = lastWindow?.first
            if (front != null && front !in stockHomes) {
                windowsAtHome = windowsSeen
                homePressedAt = SystemClock.uptimeMillis()
                homeFrom = front
                handler.removeCallbacks(frontAfterHome)
                handler.removeCallbacks(frontAfterHomeAgain)
                val quiet = deafAfterHome || front in quietHomeApps(this@HomeGuardService)
                handler.postDelayed(frontAfterHome, if (quiet) DEAF_LOOK_MS else FRONT_AFTER_HOME_MS)
                return
            }
            // The stock launcher's window change usually comes first and already brought Aerial
            // back; starting it again redid Home's resume (MiTV-MFTR0: 0.2 s apart).
            if (SystemClock.uptimeMillis() - broughtBackAt < 1_000) return
            // Nothing seen yet: the stock launcher's window change, a moment away, brings Aerial
            // back before it is drawn. Started at once, Aerial lost to the launcher the firmware
            // started by component 3 ms later, which then drew in full for 1.1 s (NVIDIA SHIELD
            // TV, Android 11, the first Home after a boot, issue #1380). If none comes, Aerial anyway.
            if (front == null) {
                handler.removeCallbacks(unknownFrontHome)
                handler.postDelayed(unknownFrontHome, UNKNOWN_FRONT_HOME_MS)
                return
            }
            Log.i(TAG, "Home pressed with $front in front; bringing Aerial back")
            endStockVisit("Home pressed")
            goHome()
        }
    }

    private val unknownFrontHome = Runnable {
        if (SystemClock.uptimeMillis() - broughtBackAt < 1_000 || aerialResumed) return@Runnable
        Log.i(TAG, "Home pressed with an unknown app in front and nothing came up; bringing Aerial back")
        endStockVisit("Home pressed")
        goHome()
    }

    @Volatile private var windowsSeen = 0L
    private var windowsAtHome = 0L
    private var homePressedAt = Long.MIN_VALUE / 2

    /**
     * Home pressed in another app, and no window change since: the guard may have gone deaf. On
     * Xiaomi Box 5 Max (MiTV-AZFU0, Android 14) it did after Xiaomi Weather or Mi Home had been
     * open, and stayed so: the last window it had seen was the app's, so Home in it left PatchWall
     * in front, and so did Home in every app after (issue #651). Usage stats still see PatchWall
     * come to the front; then Aerial comes back, and accessibility is switched off and on once per
     * process, which is what brought the events back there (Aerial started by hand did too).
     * Where that did not bring them back, each Home after it waited the full 1.5 s with PatchWall
     * on screen (1.61, the reporter's log: 1.98 s every time). Once deaf, usage stats are read
     * every DEAF_LOOK_MS from the press on instead, until a window change is seen again.
     */
    private val frontAfterHome: Runnable = Runnable {
        // XGIMI (Android 9, m7642) answers Home with its own Home chooser when set-home-activity did
        // not take; it was never drawn and the remote went dead over it (issue #44). Only right
        // after Home: the same chooser also serves apps' "open with".
        lastWindow?.takeIf { isHomeChooser(it.first, it.second) }?.let {
            Log.i(TAG, "Home pressed and the Home chooser (${it.first}) came up; bringing Aerial back")
            goHome()
            return@Runnable
        }
        if (windowsSeen != windowsAtHome) return@Runnable
        if (!GuardSetup.isUserUnlocked(this)) return@Runnable
        val front = frontByUsage()
        if (front == null || (front.first !in stockHomes && !isFallbackHomeScreen(front.first, front.second))) {
            // Usage stats may not have the stock launcher yet: look again until the usual wait is up.
            val quiet = deafAfterHome || homeFrom in quietHomeApps(this)
            if (quiet && SystemClock.uptimeMillis() - homePressedAt < FRONT_AFTER_HOME_MS) {
                handler.postDelayed(frontAfterHomeAgain, DEAF_LOOK_MS)
            }
            return@Runnable
        }
        Log.i(TAG, "Home pressed, no window change since, and usage stats say ${front.first} is in front; bringing Aerial back")
        lastWindow = front
        endStockVisit("Home pressed, seen by usage stats")
        goHome()
        homeFrom?.let { noteQuietHomeApp(this, it) }
        deafAfterHome = true
        if (!deafAfterHomeRestarted) {
            deafAfterHomeRestarted = true
            Log.i(TAG, "no window change for that; switching accessibility off and on")
            GuardSetup.restartAccessibility(this)
        }
    }
    private val frontAfterHomeAgain: Runnable = Runnable { frontAfterHome.run() }

    /** The Home press this chooser Back was already sent for, so that it is sent once per press. */
    private var chooserBackFor = Long.MIN_VALUE

    /**
     * The chooser half of [frontAfterHome] alone, for the Back that closes it right after Home: if that
     * Back did not close it, this still brings Aerial back at the same deadline, and if it did, the
     * chooser is gone from [lastWindow] and nothing happens. The rest of frontAfterHome is left out
     * because it guesses from usage stats and may restart accessibility, which a Back that worked
     * must not trigger.
     */
    private val chooserAfterBack: Runnable = Runnable {
        val chooser = lastWindow?.takeIf { isHomeChooser(it.first, it.second) } ?: return@Runnable
        Log.i(TAG, "Back did not close the Home chooser (${chooser.first}); bringing Aerial back")
        goHome()
    }

    /** When that Home was sent, so that a Home of ours is never taken for the viewer's own press. */
    private var chooserHomeAt = Long.MIN_VALUE / 2

    /** The Home that follows the Back which closed the chooser over another app. */
    private fun chooserThenHome() {
        chooserHomeAt = SystemClock.uptimeMillis()
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    /** Xiaomi's UI boost, where Aerial answers Home in other apps itself; see uiBoostChanged. */
    private fun watchUiBoost() {
        if (!backOnPause || uiBoostWatched || Settings.Global.getString(contentResolver, UI_BOOST) == null) return
        uiBoostWatched = true
        contentResolver.registerContentObserver(Settings.Global.getUriFor(UI_BOOST), false, uiBoostObserver)
    }

    private var uiBoostWatched = false

    private val uiBoostObserver by lazy {
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = uiBoostChanged()
        }
    }

    /**
     * MediaTek's MonitorActivityController (com.mediatek.tv.service) registers as ActivityManager's
     * IActivityController and writes [RUNNING_PACKAGE] as each activity start begins — 20-50 ms
     * after Home key-up on Xiaomi MiTV-MFTR0 (Android 14, OS3.0.17.0.UFTMATV), carrying the target
     * package name directly without waiting 55-200 ms for usage stats. Feature-detected so it only
     * activates on firmwares exposing this setting; [uiBoostChanged] and window changes remain as
     * fallback (for example when the setting value did not change).
     */
    private fun watchRunningPackage() {
        if (!backOnPause || runningPackageWatched || Settings.Global.getString(contentResolver, RUNNING_PACKAGE) == null) return
        runningPackageWatched = true
        contentResolver.registerContentObserver(Settings.Global.getUriFor(RUNNING_PACKAGE), false, runningPackageObserver)
    }

    private var runningPackageWatched = false

    private val runningPackageObserver by lazy {
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = runningPackageChanged()
        }
    }

    private fun runningPackageChanged() {
        if (screenOff || !stockHomeMayCome(needsUsage = false)) return
        if (getSystemService<PowerManager>()?.isInteractive == false) return
        val pkg = Settings.Global.getString(contentResolver, RUNNING_PACKAGE) ?: return
        if (stockHomes.isEmpty()) refreshStockHomes()
        val cls = stockHomes[pkg]?.firstOrNull() ?: return
        handler.removeCallbacks(stockHomeLook)
        Log.i(TAG, "$RUNNING_PACKAGE switched to $pkg; bringing Aerial back")
        lastWindow = pkg to cls
        goHome()
    }

    /**
     * Home in another app on Xiaomi from Android 12 (backOnPause): PatchWall showed for some 300 ms
     * before Aerial came back (MiTV-MFFU1, Android 14, Home in Quark: seven frames of it in a
     * screen recording). PatchWall's window change, which the guard answers, comes once it has
     * been drawn: 290 ms after the key there, and PatchWall is drawn at about 220 ms. The
     * "homekey" broadcast is no help: it is held back from Aerial while Aerial is in the back,
     * and comes only once it is in front again (363 ms).
     *
     * Xiaomi's UI boost (TVQSService in services.jar) sets [UI_BOOST] as an activity switch
     * starts, 45-65 ms after the key. From then usage stats are read until they have PatchWall's
     * home screen just come to the front, and Aerial then starts over it, as Home in Aerial is
     * answered on onPause. They lag: PatchWall was there 116-279 ms after the key on MiTV-MFFU1,
     * and 199-434 ms with 云视听小电视 in front on MiTV-MFTR0 (Android 14), which draws PatchWall
     * later. Another app moving to the front ends the look, as a switch within an app does.
     *
     * Not with accessibility's window changes as a second signal: asking for them holds the
     * window change of PatchWall back until the window list has caught up, and on MiTV-MFTR0 the
     * fallback below came at 336 ms instead of 177-277 ms, after PatchWall was on the screen. Not
     * by the last window seen either: an app brought back to its task sends none (issue #475), so
     * the guard still had Aerial in front after 云视听极光 was opened again from it. Boot and wake
     * keep their own handling of PatchWall, as does the stock launcher's tile.
     */
    private fun uiBoostChanged() {
        if (!stockHomeMayCome()) return
        stockHomeLookFrom = System.currentTimeMillis()
        stockHomeLookUntil = SystemClock.uptimeMillis() + STOCK_HOME_LOOK_FOR_MS
        handler.removeCallbacks(stockHomeLook)
        stockHomeLook.run()
    }

    private var stockHomeLookFrom = 0L
    private var stockHomeLookUntil = Long.MIN_VALUE / 2

    private val stockHomeLook: Runnable = object : Runnable {
        override fun run() {
            if (!stockHomeMayCome()) return
            val front = usageFront(STOCK_HOME_FRONT_MS)
            if (front != null && !front.closed && front.at >= stockHomeLookFrom - STOCK_HOME_FRONT_MS) {
                if (stockHomes[front.pkg]?.contains(front.cls) == true) {
                    Log.i(TAG, "usage stats have ${front.pkg} just come to the front; bringing Aerial back")
                    lastWindow = front.pkg to front.cls
                    goHome()
                    return
                }
                // Something else came to the front since the boost started: not Home.
                if (front.at >= stockHomeLookFrom - STOCK_HOME_SLACK_MS) return
            }
            if (SystemClock.uptimeMillis() < stockHomeLookUntil) handler.postDelayed(this, STOCK_HOME_LOOK_MS)
        }
    }

    /** Aerial's Home not in front, so Home may leave something for PatchWall; see uiBoostChanged. */
    private fun stockHomeMayCome(needsUsage: Boolean = true): Boolean {
        if (!backOnPause || aerialResumed || bootStockHolding) return false
        val now = SystemClock.uptimeMillis()
        if (now < allowStockUntil || now - broughtBackAt < 1_000) return false
        val sinceBoot = SystemClock.elapsedRealtime()
        if (sinceBoot < BOOT_WINDOW_MS || sinceBoot - screenOnAt < WAKE_WINDOW_MS) return false
        return !needsUsage || usageStatsAllowed(this)
    }

    /** The app Home was last pressed in; see frontAfterHome. */
    private var homeFrom: String? = null

    /** The firmware putting its own screensaver back while Aerial's is chosen (GuardSetup). */
    private val screensaverObserver by lazy {
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = GuardSetup.screensaverSettingChanged(this@HomeGuardService)
        }
    }

    /** When this binding was connected; see adbObserver. */
    private var connectedAt = 0L

    private val adbObserver by lazy {
        object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                // Decided a moment later, once the wake (if this is one) has reached usage stats and
                // SCREEN_ON has reached the guard; a firmware's switch-off at the wake comes first.
                handler.removeCallbacks(adbCheck)
                handler.postDelayed(adbCheck, ADB_DECIDE_DELAY_MS)
            }
        }
    }

    private val adbCheck = Runnable {
        // Counted from the connection too: a guard revived after a standby kill missed SCREEN_ON,
        // so screenOnAt says the screen has been on for ever, and the firmware switching ADB off at
        // the wake was taken for the viewer's doing (Xiaomi MiTV-MFTP0, Android 9: STR standby stops
        // Aerial and ADB; from 1.89 keep_adb ended at the first wake, issue #1537, the reporter's log).
        val now = SystemClock.elapsedRealtime()
        // Nor while the guard has seen the screen go off and not yet come on: on Xiaomi MiTV-MFTR0
        // (Android 14) the process and the binding live through standby, and at the wake the
        // firmware switches ADB off before SCREEN_ON reaches Aerial, so the screen looked on since
        // the last wake, hours ago (the owner's TV, 2026-11-17).
        val own = if (screenOff) 0L else minOf(now - screenOnAt, now - connectedAt)
        // And the system's own record above both: what the guard saw of the screen can still be
        // stale. On the same TV keep_adb had ended again by 2026-12-02, with the 2.0 fix in, and
        // ADB stayed off after every wake until switched on by hand (2026-12-04); every standby
        // stops Aerial there, so how the guard's state went wrong was lost with the process.
        val awakeFor = systemAwakeFor()?.let { minOf(it, own) } ?: own
        // Nor with Aerial's Home in front all along: no settings page was open to switch it off in.
        // Xiaomi MiTV-ASTP0 (Android 9, 2.38) switched it off 2 min after a wake, on Home, and
        // keep_adb ended (issue #2167, the reporter's keep_adb_ended).
        val onHome = aerialResumed && SystemClock.uptimeMillis() - aerialResumedAt > ADB_DECIDE_DELAY_MS + ADB_LEFT_SETTINGS_MS
        if (!onHome && GuardSetup.adbSwitchedOffInUse(this, awakeFor, lastWindow?.first)) return@Runnable
        GuardSetup.ensureAdb(this)
    }

    /**
     * How long the screen has been on by the system's usage events, which outlive Aerial's process:
     * 0 while it is off, null with no screen change in the lookback (or no usage access, or before
     * Android 9). Xiaomi MiTV-MFTR0 (Android 14) records both at the exact power-key moments.
     */
    private fun systemAwakeFor(): Long? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !usageStatsAllowed(this)) return null
        return runCatching {
            val now = System.currentTimeMillis()
            val usm = getSystemService<UsageStatsManager>() ?: return null
            val events = UsageFront.queryEvents(usm, now - SCREEN_EVENT_LOOKBACK_MS, now) ?: return null
            val event = UsageEvents.Event()
            var lastType = 0
            var lastAt = Long.MIN_VALUE
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val type = event.eventType
                if (type != SCREEN_INTERACTIVE && type != SCREEN_NON_INTERACTIVE) continue
                if (event.timeStamp > now + UsageFront.FUTURE_SLACK_MS || event.timeStamp < lastAt) continue
                lastType = type
                lastAt = event.timeStamp
            }
            when (lastType) {
                SCREEN_NON_INTERACTIVE -> 0L
                SCREEN_INTERACTIVE -> (now - lastAt).coerceAtLeast(0L)
                else -> null
            }
        }.getOrNull()
    }

    /**
     * At power-on the guard's process starts well before Android connects the service: on Xiaomi
     * MiTV-MFTR0 (Android 14) 4.7 s and 5 s in two boots, with PatchWall on screen meanwhile
     * (11-13 s from the screen lighting to Aerial). Within the boot window the take-over starts
     * here; it treats the front as unknown, as onServiceConnected does when nothing has been seen.
     * With something chosen to open at power-on, which goes over whatever is in front anyway; or
     * on PatchWall while usage stats show its home itself in front ([patchwallHomeInFront]).
     * Otherwise an input PatchWall plays at power-on (the last one used) or an HDMI-CEC device
     * switched to would be pulled out of, which only the window changes after the connection can
     * tell (see takeOverOnceSettled). Not after a wake either, for the same reason.
     */
    override fun onCreate() {
        super.onCreate()
        // On XGIMI the guard is bound before the unlock, and MainActivity may never start (the boot
        // chooser stayed in front on the H3S): watch the list from here too, so a rewrite after the
        // unlock is put back without waiting for the sync.
        GuardSetup.watchEnabledList(this)
        if (SystemClock.elapsedRealtime() >= BOOT_WINDOW_MS || !GuardSetup.isUserUnlocked(this)) return
        if (getSystemService<PowerManager>()?.isInteractive != true) return
        val bootSource = hasBootSource()
        val patchwall = !bootSource && patchwallHomeInFront()
        if (!bootSource && !patchwall) return
        Log.i(TAG, "started shortly after boot; taking over before the service is connected")
        takeOverOnceSettled("started shortly after boot", woke = true)
        patchwallEarlyTakeOver = patchwall
    }

    /**
     * PatchWall's home activity is what usage stats last saw come to the front. MiTV-MFTR0
     * (Android 14) lets third-party processes start 4.6 s after the screen lights, and the service
     * was connected 3.9 s and, in another boot, 9.7 s after that (two boots on 2026-11-03: 12.3 s
     * and 19 s of PatchWall). An input PatchWall plays at power-on, or one a CEC device switches
     * to, is its ExternalSourceActivity there, so it is left alone here; the take-over looks again
     * once settled, and an input opened after that comes up over Aerial.
     */
    private fun patchwallHomeInFront(): Boolean {
        if (!usageStatsAllowed(this)) return false
        val (pkg, cls) = frontByUsage() ?: return false
        if (pkg != PATCHWALL) return false
        // Read here as well: the take-over needs them, and the connection may come after it.
        refreshStockHomes()
        return cls in stockHomes[PATCHWALL].orEmpty()
    }

    // The opt-in CEC Home (CecHome) depends on the input in front, which can change without a new
    // window from the player. Watched only while it is configured, and only its own setting key.
    private val cecInputObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = updateKeyFilter()
    }
    private val cecInputCallback = object : TvInputManager.TvInputCallback() {
        override fun onInputAdded(inputId: String) = updateKeyFilter()
        override fun onInputRemoved(inputId: String) = updateKeyFilter()
        override fun onInputUpdated(inputId: String) = updateKeyFilter()
        override fun onInputStateChanged(inputId: String, state: Int) = updateKeyFilter()
    }
    private var cecWatching = false
    /** Keys are filtered only for CecHome: everything but its Home goes on untouched. */
    private var filteringForCecOnly = false

    private fun watchCecInput() {
        if (cecWatching) {
            runCatching { contentResolver.unregisterContentObserver(cecInputObserver) }
            runCatching { getSystemService<TvInputManager>()?.unregisterCallback(cecInputCallback) }
            cecWatching = false
        }
        val key = CecHome.inputSettingKey(this) ?: return
        runCatching {
            contentResolver.registerContentObserver(Settings.System.getUriFor(key), false, cecInputObserver)
            contentResolver.registerContentObserver(Settings.Global.getUriFor(key), false, cecInputObserver)
            getSystemService<TvInputManager>()?.registerCallback(cecInputCallback, handler)
            cecWatching = true
        }.onFailure { Log.w(TAG, "could not watch the current input", it) }
    }

    override fun onServiceConnected() {
        instance = this
        connectedAt = SystemClock.elapsedRealtime()
        unlockPending = !GuardSetup.isUserUnlocked(this)
        if (GuardSetup.isUserUnlocked(this)) restoreStockVisit(this)
        // Both read credential storage: bound before unlock, the guard crashed here twice and the
        // system put off its restart for 30 min, so nothing took Home at boot (1.79 to 1.81: Redmi
        // Projector 4 mt5873, Android 13, issue #684; Formovie spiderman, Android 9, issue #1213;
        // Haier HRA962X2, Android 9, issue #1205; all from the reporters' crash logs). The unlock
        // receiver starts them instead.
        if (GuardSetup.isUserUnlocked(this)) {
            KidsWatch.start(this)
            BootOpen.noteStartedInStandby(this)
        }
        checkMotionWithFilter(this)
        if (filterCrashPossible) handler.postDelayed(filterSettled, FilterCrash.SETTLED_MS)
        watchUiBoost()
        watchRunningPackage()
        CecSwitch.register(this)
        handler.postDelayed(idleDreamCheck, IDLE_DREAM_POLL_MS)
        // The profile is in credential storage: only once unlocked.
        if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS && GuardSetup.isUserUnlocked(this) &&
            DeviceProfile.current(this).bootStockMs > 0
        ) {
            bootStockHolding = true
            // An invisible PatchWall never says it showed, so the cap is the hold there: the 20 s
            // cap cut a longer profile short (MiTV4-ANSM0, Android 6: MiIO binds about 29 s after
            // PatchWall comes up, the reporter's measurement in issue #1071).
            val hold = maxOf(BOOT_STOCK_CAP_MS, DeviceProfile.current(this).bootStockMs.toLong())
            allowStockUntil = SystemClock.uptimeMillis() + hold + DeviceProfile.current(this).bootStockMs
            handler.postDelayed(endBootStockHold, hold)
            DiagLog.i("guard: bound at boot; leaving the stock launcher on screen first (device profile)")
        }
        // Register before querying homes or checking the state so an unlock cannot be missed.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            registerReceiver(userUnlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED))
        }
        // Start the boot take-over timer before the init below. With an unknown front the decision
        // does not need stockHomes, and the init is not free: on Skyworth skyT963 (1AA46_V58FP,
        // Android 9) refreshStockHomes and the rest took ~3 s, all of it added to what the stock
        // launcher showed at boot. CEC is safe the same way it was: the take-over only acts when a
        // stock home is still in front when it fires, so an input the firmware has already switched
        // to is left alone; the input-switch pass-through below keeps its own longer settle.
        // Killed by the firmware in the first minutes after boot while the viewer was in an app,
        // and bound again in a new process: the boot take-over pulled Aerial over the video (OPPO
        // K9, Android 9, low RAM: com.heytap.tvapiservice stopped Aerial 4 s after an app opened,
        // the sync revival brought it back 15 s later; issue #989, the reporter's log). Aerial's
        // own record of this boot says an app was in front; usage stats, where they show the stock
        // launcher, still win.
        val appLeftInFront = GuardSetup.isUserUnlocked(this) && SystemClock.elapsedRealtime() < BOOT_WINDOW_MS && !justUpdated() &&
            GuardSetup.homeInFrontThisBoot(this) == false && !GuardSetup.stockHomeSinceHomeLeft(this) &&
            (Build.VERSION.SDK_INT < 24 || SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < 60_000) &&
            !stockLauncherByUsageStats()
        if (appLeftInFront) {
            DiagLog.i("guard: bound again soon after boot with an app in front when Aerial died; leaving it")
            // Watched as an app left in front after a revival is (watchUnseenApp): on LeTV X50
            // (eUI, Android 6.0) a NativeActivity left this way exited with no window change, and
            // the screen stayed black 10 s, until the deaf check (issue #1023, the reporter's log).
            frontByUsage()?.let { watchUnseenApp(it.first) }
        }
        val fastBootTakeOver = !appLeftInFront && GuardSetup.isUserUnlocked(this) &&
            SystemClock.elapsedRealtime() < BOOT_WINDOW_MS &&
            getSystemService<PowerManager>()?.isInteractive == true
        if (fastBootTakeOver) {
            // Starting the wait again would undo what onCreate saved: on MiTV-MFTR0 the connection
            // came 1.3 s into it, and Aerial came a few seconds later than it could have.
            if (!patchwallEarlyTakeOver) takeOverOnceSettled("bound shortly after boot", woke = true)
            scheduleBootRechecks()
        }
        refreshStockHomes()
        registerReceiver(packageChanges, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        screenOff = getSystemService<PowerManager>()?.isInteractive == false
        // On every version: a gamepad only matters up to Android 11, but a mouse also hangs the
        // filter Android 12+ keeps on while Aerial is in front (issue #988).
        runCatching { getSystemService<InputManager>()?.registerInputDeviceListener(gamepadListener, handler) }
        lookForGamepads()
        updateKeyFilter()
        watchCecInput()
        volumeSeen = volumeNow()
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) })
        // Sent by system_server (non-protected), so it needs an exported receiver on Android 14.
        Receivers.register(this, dangbeiShutdown, IntentFilter(DANGBEI_STR_SHUTDOWN), ContextCompat.RECEIVER_EXPORTED)
        @Suppress("DEPRECATION")
        Receivers.register(this, homeKey, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS), ContextCompat.RECEIVER_NOT_EXPORTED)
        contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, adbObserver)
        contentResolver.registerContentObserver(Settings.Secure.getUriFor("screensaver_components"), false, screensaverObserver)
        GuardSetup.ensureAdb(this)
        // Not only at boot: a guard switched on later was just as deaf, for good, until Aerial was
        // stopped or accessibility switched off and on (MiTV4-ANSM0, issue #381).
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.M) handler.postDelayed(deafCheck, DEAF_AFTER_MS)
        // Hisense VIDAA's own launcher (聚好看, com.jamdeo.tv.vod) raises no window change to
        // third-party services on any version seen, while other apps' events arrive; usage stats
        // record its moves to the front as on PatchWall (Vidda C1S, MT9669, Android 9, PR #545,
        // checked by the author with a local build). Tencent's 极光 launcher (com.ktcp.launcher) on
        // the Aurora box 4 Pro (A4111, Amlogic SC2, Android 11) is the same: it comes to the front
        // at boot, during standby and on Home with no window change (issue #928, the reporter's
        // logs), while usage stats record it. Only where one of these launchers is a stock home,
        // so other TVs past Android 6 are not polled.
        // On MiTV-AZFP0 (Android 9) PatchWall's BootActivity is watched the same way, but only for
        // a bounded window after boot and wake (restartForegroundCheck). A process revived after
        // standby may have missed SCREEN_ON before binding, so its window is not left open.
        patchwallBootCover = isActivity(PATCHWALL, PATCHWALL_BOOT)
        // Not only with PatchWall: MiTV-MFTR0 (Android 14) keeps Aerial's process through standby,
        // so the guard is created after the screen lights, SCREEN_ON is already gone, and nothing
        // below counts as a wake — no boot window, no revival, nothing died in front. What the TV
        // starts on then stayed shut on every wake (issue #1229, the reporter's log).
        // BootOpen reads credential storage: bound while locked outside the boot window (Aerial
        // updated before the unlock, Android 9 emulator with a boot PIN), the guard crashed here
        // three times in a row on 2026-11-27, as at #1213's sites above.
        if (!screenOff && !recoveryWindow() &&
            (patchwallBootCover || (GuardSetup.isUserUnlocked(this) && BootOpen.dueAfterMissedWake(this)))
        ) {
            boundAwakeAt = SystemClock.elapsedRealtime()
        }
        restartForegroundCheck()
        // Unlocked while binding: what was skipped above at once, whether or not the broadcast follows.
        if (unlockPending && GuardSetup.isUserUnlocked(this)) onUserUnlocked("user unlocked while binding")
        if (!GuardSetup.isUserUnlocked(this)) {
            Log.i(TAG, "bound while user locked; deferred takeover until unlock")
            unlockPolledSince = SystemClock.elapsedRealtime()
            handler.postDelayed(unlockPoll, UNLOCK_POLL_MS)
            return
        }
        // Bound again after an update Control Center installed: the installer can be left on its
        // "installed" page, with Aerial the default Home under it and no window change to come.
        // On Dangbei DBF6 (Hi3751V811, Android 12) it stayed there until Home was pressed; its
        // completion broadcast was refused as a background start (issue #1544, the reporter's
        // logcat). Once, as the marker is consumed; a short wait lets the page say it is done.
        if (justUpdated() && getSystemService<PowerManager>()?.isInteractive == true &&
            GuardSetup.installerJustClosed(this)
        ) {
            handler.postDelayed({
                if (aerialResumed) return@postDelayed
                // Not into a screen that went off meanwhile (PR #1735's point).
                if (screenOff || getSystemService<PowerManager>()?.isInteractive != true) {
                    DiagLog.i("guard: bound again after Aerial's own update; the screen is off, leaving it")
                    return@postDelayed
                }
                // Only over the installer or a stock launcher. An update finished in the
                // background while TVBox played on Xiaomi MiTV-MFTR0 (Android 14), and this pulled
                // the viewer back to Home (issue #1689, the reporter's logcat). A window seen since
                // this binding (a new process: the update killed the old one) is newer than usage
                // stats, which may not have the app's move to the front yet (2.16 still pulled
                // Aerial over TVBox there, the reporter's reading of it).
                val app = lastWindow?.first?.takeIf { it != packageName } ?: frontByUsage()?.first
                if (app != null && !isInstaller(app) && !isStockHome(app)) {
                    DiagLog.i("guard: bound again after Aerial's own update with $app in front; leaving it there")
                } else {
                    DiagLog.i("guard: bound again after Aerial's own update; bringing Aerial back over the installer")
                    goHome()
                }
            }, AFTER_UPDATE_MS)
        }
        // Bound a little after boot, or brought back after the firmware killed Aerial: either way
        // the stock launcher is what's in front, and the window change that showed it is long gone.
        // Not after an update, though: installing over Aerial also kills it, and whoever is watching
        // an input or another app at that moment must not be pulled back to Home.
        val revived = SystemClock.elapsedRealtime() - GuardSetup.lastRevivedAt < 60_000 && !justUpdated()
        // Aerial died with its home screen in front (it crashed, was updated, or was killed) and the
        // stock launcher was uncovered; pressing Home there changes nothing the guard could see
        // (TCL MT5879, after the screensaver crash of 1.14). Updates count too: Aerial was in front.
        val diedInFront = GuardSetup.wasHomeInFront(this) &&
            (Build.VERSION.SDK_INT < 24 || SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < 60_000)
        // Killed in the background while the viewer was in an app, and taken off the accessibility
        // list with it, so that putting it back counts as revived: with no usage stats to ask, the
        // unknown front was taken for the stock launcher, and Aerial came up over the video every
        // few minutes (XGIMI MT9660, Android 13, fongmi; issue #845, from Aerial's own log). Aerial
        // was not on screen when it died, so an app is what is in front. Also where usage stats are
        // allowed but name nothing: XGIMI Z9X (MT9660, Android 13, usage allowed) pulled Aerial
        // over TVBox the same way (issue #1068, PR #1090, checked there for an hour). Where they
        // name the stock launcher, or an app gone to the back with nothing after it (#1023), Home
        // is still taken back. So it is where the guard saw a stock home come up after Aerial's
        // Home left: Xiaomi MiTV-MTEQ0 (Android 10) going to standby starts PatchWall over Aerial
        // and stops Aerial 2 s later, and at wake PatchWall stayed (issue #1047, the reporter's log).
        if (revived && !diedInFront && !GuardSetup.wasHomeInFront(this) && !GuardSetup.stockHomeSinceHomeLeft(this) &&
            !GuardSetup.steppedOutFromHome(this) &&
            frontByUsage() == null && !nothingInFrontByUsage() &&
            SystemClock.elapsedRealtime() >= BOOT_WINDOW_MS && !fastBootTakeOver
        ) {
            // In Aerial's own diagnostics too: on these TVs the owner often cannot read logcat.
            DiagLog.i("guard: re-enabled after being switched off, with an app in front when Aerial died; leaving it")
            return
        }
        // Stopped right after the stock launcher came up, and started again by the system's own
        // rebind rather than revived: Dangbei H3S (RK3566, Android 11) force-stops Aerial a second
        // after every Home press, after the guard had already started it again from Dangbei's
        // launcher, and binds the guard again 23 s later; nothing was taken over then, so Home
        // stayed on Dangbei's launcher for good (1.84, issue #1276, the reporter's log and exit
        // info). The take-over still looks at the front first.
        val stoppedOverStock = Build.VERSION.SDK_INT >= 24 && SystemClock.elapsedRealtime() >= BOOT_WINDOW_MS &&
            SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < 60_000 &&
            GuardSetup.stockHomeSinceHomeLeft(this) && GuardSetup.stockHomeSeenWithin(this, STOPPED_OVER_STOCK_MS)
        // Stopped by the firmware in the same moment the stock launcher came up, before the guard
        // could see it: Dangbei Z1 Pro (DBZ1 Pro, w400, Android 9) force-stops every third-party
        // app on the Home press's CLOSE_SYSTEM_DIALOGS, and when the notification listener brought
        // the process back 10 s later nothing above held (no window had been seen), so Home stayed
        // on Dangbei's launcher until the next window change (issue #1584, the reporter's log).
        // Usage stats saying a stock launcher is in front are enough; the take-over looks again.
        val stockFrontByUsage = Build.VERSION.SDK_INT >= 24 && SystemClock.elapsedRealtime() >= BOOT_WINDOW_MS &&
            SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime() < 60_000 && !justUpdated() &&
            frontByUsage()?.first?.let { it in stockHomes } == true
        if (stockFrontByUsage) DiagLog.i("guard: bound in a new process with the stock launcher in front by usage stats")
        // Revived with the screen off (standby): the screen-on check takes over at wake.
        // Not gated on being the default Home: Skyworth/Coolita (8R145, Android 11) starts its own
        // launcher at boot whatever Home resolves to (issue #43). The take-over looks first, and
        // bringing Aerial back over itself changes nothing.
        // Bound with the screen already lit and SCREEN_ON missed: this binding is the wake itself.
        val wokeUnseen = boundAwakeAt > 0 && SystemClock.elapsedRealtime() >= BOOT_WINDOW_MS && recoveryWindow()
        if (!fastBootTakeOver && !appLeftInFront &&
            (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS || revived || diedInFront || stoppedOverStock || wokeUnseen || stockFrontByUsage) &&
            getSystemService<PowerManager>()?.isInteractive == true
        ) {
            takeOverOnceSettled(
                when {
                    revived -> "re-enabled after being switched off"
                    diedInFront -> "back after Aerial died in front"
                    stoppedOverStock -> "back after Aerial was stopped over the stock launcher"
                    wokeUnseen -> "bound after the screen lit"
                    stockFrontByUsage -> "bound with the stock launcher in front"
                    else -> "bound shortly after boot"
                },
                // Back from standby or a boot, not from a crash: the moment to open the input
                // the owner wants the TV to start on.
                woke = (!diedInFront && !stoppedOverStock && !stockFrontByUsage) || revived,
            )
            if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) scheduleBootRechecks()
        }
    }

    /**
     * Takes Home back after a short wait, and only if nothing but the stock launcher came to the
     * front meanwhile. At power-on an HDMI-CEC source (an Apple TV) switches the TV to its input
     * just as the screen lights and the guard is bound again; taking Home at once bounced the
     * viewer straight back out of the input (reported by a user, reproduced on Xiaomi MiTV-MFTR0:
     * the input's ExternalSourceActivity started 130 ms before the guard was bound).
     */
    private fun takeOverOnceSettled(reason: String, woke: Boolean) {
        takeOverReason = reason
        takeOverOnWake = woke
        handler.removeCallbacks(takeOver)
        handler.postDelayed(takeOver, SETTLE_MS)
    }

    private fun hasBootSource(): Boolean = runCatching {
        AerialSettings.init(this)
        AerialSettings.hasBootTarget
    }.getOrDefault(false)

    /**
     * Whether the stock launcher came over what the TV starts on a moment after that opened, rather
     * than the viewer leaving it with Home: then the target is opened again instead of Aerial's Home.
     *
     * Which screen of the launcher it is must not matter. On MiTV4-ANSM0 (Android 6.0.1, firmware
     * 22.10.20.3352, issue #963) the input opened at 8.4 s into the boot, PatchWall's home activity
     * resumed at 30.6 s and its BootActivity started at 31.5 s; the usage-stats poll at 32.7 s still
     * had only the home activity, so a check keyed to BootActivity missed it and Aerial's Home
     * covered the input. Answered at the first poll after the launcher appears, as before.
     *
     * Not after Home: pressing it there means Aerial, and on a wake the target is opened again in
     * the same boot window, where every such press would otherwise reopen it. Kept on disk as well
     * (BootOpen.noteHomeKey): answering that Home can end with accessibility restarted and the
     * guard in a new process, which would otherwise reopen what the viewer just left.
     *
     * Also after a wake, long past the boot window, while the target is fresh: MiTV-MFTR0 (Android
     * 14) brought PatchWall to the front 1.3 s after Aerial had opened the boot app on a wake, and
     * the guard answered with Aerial's Home, so the app stayed shut (2026-11-08, on the owner's TV).
     * Only an open this recent, which nothing but a wake or a boot makes.
     */
    private fun bootTargetCovered(): Boolean {
        if (!hasBootSource()) return false
        if (SystemClock.uptimeMillis() - homePressedAt < HOME_LEFT_MS || BootOpen.homeKeyWithin(this, HOME_LEFT_MS)) {
            // Said, as the other refusals below are: an H96 Max box (RK3528, Android 14) had the
            // system start its Home over the app just opened at boot, and Aerial came back with no
            // reason in the report (issue #1956).
            if (BootOpen.openedWithin(this, BOOT_TARGET_COVER_MS)) DiagLog.i("guard: stock launcher after a Home press; not opening what the TV starts on again")
            return false
        }
        if (!BootOpen.openedWithin(this, if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) BOOT_TARGET_COVER_MS else WAKE_TARGET_COVER_MS)) return false
        val (openedAt, reopen) = BootOpen.lastOpen(this) ?: return false
        // Once per open, and not after a key: the firmware's cover comes on its own, while a viewer
        // who pressed Back in the target left it. Coocaa 8A001_J3 (Android 9, issue #1855): Back
        // from 凤凰秀 uncovered the stock launcher and the guard opened 凤凰秀 again, round and round.
        // Up to Android 11 the filter sees every key; later the once-only rule is what stops it.
        if (reopen) {
            DiagLog.i("guard: stock launcher after what the TV starts on was opened again already; not again")
            return false
        }
        if (keyAtElapsed > openedAt) {
            DiagLog.i("guard: stock launcher after a key in what the TV starts on; the viewer left it")
            return false
        }
        return true
    }

    /**
     * A preinstalled app the firmware starts by itself after a boot, over Aerial: 蓝光影院 on Haier
     * HRA920L (YunOS 5.1, Android 5.1) about a minute in; it declares no boot receiver and cannot be
     * disabled (issue #1301, the reporter's agent). Only in the boot window and before any key:
     * opened from Aerial's tile, a key comes first (filtered everywhere up to Android 11).
     */
    private fun firmwarePushedAtBoot(pkg: String): Boolean =
        pkg in FIRMWARE_BOOT_APPS && SystemClock.elapsedRealtime() < BOOT_WINDOW_MS && !keySeen

    private var keySeen = false

    /** elapsedRealtime of the last key the filter saw, for bootTargetCovered. */
    private var keyAtElapsed = Long.MIN_VALUE
    /** The last key or window change, elapsed time; the idle dream resets it when it starts one. */
    @Volatile private var lastActivity = SystemClock.elapsedRealtime()
    private val idleDreamCheck = object : Runnable {
        override fun run() {
            try {
                idleDreamCheck()
            } catch (t: Throwable) {
                Log.w(TAG, "idle dream check failed", t)
            }
            handler.postDelayed(this, IDLE_DREAM_POLL_MS)
        }
    }

    private fun justUpdated(): Boolean = runCatching {
        System.currentTimeMillis() - packageManager.getPackageInfo(packageName, 0).lastUpdateTime < 2 * 60_000
    }.getOrDefault(false)

    /**
     * Also when Aerial is the default Home: that only steers the HOME intent. Xiaomi MiTV-ANSP0
     * (Android 9) accepts set-home-activity, yet when standby force-stops Aerial, PatchWall's old
     * task is simply uncovered and stays in front after wake (issue #6).
     */
    private fun takeOverIfStockHomeInFront(reason: String, woke: Boolean, coveredSilently: Boolean = false) {
        if (!GuardSetup.isUserUnlocked(this)) return
        // No window seen since bound: ask usage stats what moved to the front last. Revived after
        // the firmware killed Aerial in the background, an unknown front was taken for the stock
        // launcher and Aerial was pulled over the video the viewer was watching (Toshiba
        // tsbU6800C, Android 8, and XGIMI Z6X, Android 11, issue #497, with the logs). The same at
        // the boot rechecks, on firmwares that raise no window change for the app the viewer
        // opened (Skyworth 9S52_Q4A, Android 6, issue #489). Aerial itself says nothing about what
        // it uncovered when it died, so it stays unknown.
        // Aerial's Home resumed in this process is what is in front, whether a window change said so
        // or not. XGIMI H3 (m7221, Android 8, issue #1383, the reporter's log): the firmware stopped
        // Aerial while an app was open, Back started it cold, and the guard put back on the list 9 s
        // later saw no window, took the unknown front for the stock launcher and brought Aerial back
        // over itself, which sent the focus to the first tile every time.
        val seen = lastWindow?.takeIf { it !in fallbackHomes }?.let { (if (coveredSilently) coveredAerial(it) else null) ?: it }
            ?: if (aerialResumed) packageName to MainActivity::class.java.name else null
        // The app in front was backed out of and nothing came up: a black screen with no window on
        // LeTV X4-50 (eUI, Android 6.0, issue #1023). That is the stock launcher's place.
        val empty = seen == null && nothingInFrontByUsage()
        if (empty) Log.i(TAG, "$reason; usage stats say the app in front went to the back and nothing came up")
        val last = seen ?: if (empty) null else frontByUsage()?.also { Log.i(TAG, "$reason; usage stats say ${it.first} is in front") }
        // Why nothing is known, for TVs whose logcat cannot be read (XGIMI GMUI; PR #1090).
        if (last == null && !empty) {
            DiagLog.i("guard: $reason; front unknown (${if (usageStatsAllowed(this)) "usage stats name no app in ${UNKNOWN_FRONT_LOOKBACK_MS / 3_600_000} h" else "usage stats not allowed"})")
        }
        // Unknown means we were only just bound, which happens after a standby kill. Any screen of
        // the stock launcher counts: when Aerial is killed, whatever was on top of the launcher's
        // task is uncovered, not always its home activity (PatchWall's StrategicLayerActivity).
        // Unless the firmware keeps stopping Aerial: then an unknown front is most likely the app
        // the viewer is in, and Home stays with the Home key (LeTV eUI, issue #63).
        if (last == null && !empty && GuardSetup.revivedOften(this)) {
            Log.i(TAG, "$reason, but Aerial keeps being stopped and the front is unknown; leaving it")
            return
        }
        // Revived with the front unknown, after Aerial died away from its Home, and no stock launcher
        // seen since Home was left: the viewer's app is what is in front, as at boot
        // (appLeftInFront). Coocaa 5S21 (Android 5.1, 1 GB, no usage stats) stops Aerial whenever a
        // big app opens; each revival pulled Aerial over the app a few seconds in, and within a
        // while of the boot took that for the stock launcher over the app the TV starts on and
        // opened it again, round and round (issue #1430). Not after a standby since Home was left:
        // the firmware may have put its launcher up meanwhile. Home still brings Aerial back.
        val homeLeftAt = GuardSetup.homeLeftAt(this)
        if (last == null && !empty && homeLeftAt != null && !GuardSetup.stockHomeSinceHomeLeft(this) &&
            !BootOpen.screenOffSince(this, homeLeftAt) && !screenOff
        ) {
            DiagLog.i("guard: $reason; Aerial died away from its Home and the front is unknown; leaving it")
            return
        }
        // Brought back a moment ago and nothing seen since: what is in front is Aerial. The boot
        // take-over in onCreate and the one at the connection are a few seconds apart, and the
        // second redid Home's resume (MiTV-MFTR0).
        if (last == null && SystemClock.uptimeMillis() - broughtBackAt < 30_000) return
        // JMGO S60: with its Settings' "Startup Source" set, the TV opens that input seconds before
        // BOOT_COMPLETED. Android 5.1 does not let the guard read usage stats, so this take-over saw
        // no front and pulled Aerial over the input (2026-11-07 boot: "front unknown; bringing
        // Aerial back" right after the input). The input is what the viewer is waiting for; Home
        // still brings Aerial back, and the key rebind runs here because no Aerial activity starts.
        // inBootWindow also counts from BOOT_COMPLETED: see its comment for the dexopt-slowed boot.
        if (last == null && inBootWindow() && GuardSetup.startsOnSignalSource(this)) {
            DiagLog.i("guard: $reason; the TV starts on a signal source; leaving it")
            GuardSetup.rebindForJmgoKeys(this)
            return
        }
        // XGIMI Z9X (MT9660-class, Android 13, GMUI v6.17.12): with no HOME preferred-activity on
        // record, power-on and wake land on the firmware's own Home chooser
        // (com.xgimi.xgimiframeworkui/.resolver.ResolverActivity) and stay there: usage stats name
        // com.xgimi.xgimiframeworkui, which is no stock home, so the guard left it ("leaving it
        // there") on every take-over, and the firmware force-stopped Aerial every ~30 s during the
        // boot on top. The chooser's own "always" does not persist across reboots there, and
        // set-home-activity reports success without changing what HOME resolves to. Treat the
        // chooser like a stock launcher so the take-over covers boot and wake, the same condition
        // frontAfterHome already accepts right after a Home press (issue #44). The same chooser
        // also serves "open with", but only right after a revival or a wake, which is rarer than a
        // boot and was already accepted there. Android's own chooser likewise: on OBE C3 Ultra
        // (MT9669, Android 9, issue #1401) the firmware's FallbackHome joins the Home candidates
        // during the boot, the system drops the preferred Home for the changed set and asks, and
        // the guard left android/ResolverActivity there for good ("user unlocked with android in
        // front; leaving it there").
        // JMGO S60 (Amlogic T968, Android 5.1): its TV app declares Home, so the guard counted it as
        // the stock launcher by package alone and pulled Aerial back over the input
        // AmlogicTvActivity had just opened, leaving Aerial's Home on screen. That activity is the
        // input player, not a Home, so it never is one whatever opened it; the package's Home is its
        // MainActivity, which the package check still covers. Not timed by BootOpen: this TV sets
        // its clock from the network a while into the boot, which dates the saved open as another
        // boot and let the guard take over 34 s after the input had opened anyway.
        val jmgoPlayer = last != null && isJmgoPlayer(last.first, last.second)
        if (jmgoPlayer) {
            DiagLog.i("guard: $reason with JMGO's TV player in front; leaving it")
            // The firmware can open the input without Aerial's activity ever running, and then the
            // once-per-boot key rebind there would not happen (seen on this TV's boot).
            GuardSetup.rebindForJmgoKeys(this)
        }
        // Woken onto Xiaomi's input page with nothing on any input: its no-signal countdown, not a
        // device to watch. Looked at twice, NO_SIGNAL_RECHECK_MS apart, as a device woken with the
        // TV can take seconds to send a picture (see noSignalOnXiaomiInput).
        // Not where the viewer chose an input to start on: that page is theirs, signal or not.
        val noSignal = woke && last != null && !hasBootSource() && noSignalOnXiaomiInput(last)
        if (noSignal && !noSignalConfirmed) {
            DiagLog.i("guard: $reason on Xiaomi's input page with no input connected; looking again in $NO_SIGNAL_RECHECK_MS ms")
            handler.removeCallbacks(noSignalRecheck)
            handler.postDelayed(noSignalRecheck, NO_SIGNAL_RECHECK_MS)
            return
        }
        if (noSignal) DiagLog.i("guard: $reason; still no input connected on Xiaomi's input page; bringing Aerial back")
        // Android's FallbackHome in front after the user is unlocked: it waits for a Home that never
        // comes where the firmware lists none other (Mijia projector 2 Pro FMProjA2, Fengmi,
        // Android 9, issue #2010: homes={}, Aerial refused as Home, FallbackHome logging "no home"
        // every 0.5 s for minutes after a cold boot). It is no app of the viewer's.
        val fallbackInFront = last != null && isFallbackHomeScreen(last.first, last.second)
        if (fallbackInFront) DiagLog.i("guard: $reason with Android's FallbackHome in front; bringing Aerial back")
        val stockInFront = last == null || (last.first in stockHomes && !jmgoPlayer) || noSignal || fallbackInFront ||
            isHomeChooser(last.first, last.second) ||
            firmwarePushedAtBoot(last.first) ||
            (coveredSilently && aerialCoveredUnseen(last))
        // Aerial is in front after a wake because the guard already brought it back when the stock
        // launcher showed, or because it survived standby; either way the input the TV starts on
        // still has to open. Only with one chosen: bringing Aerial back also resets its focus.
        // Xiaomi MiTV-MTEQ0, where the guard is revived after the screen lights (issue #111).
        if (woke && last?.first == packageName && hasBootSource()) {
            // Not when the target was opened already since the TV came on: what is in front is that
            // app, and the window or usage stats have not caught up. Bringing Aerial back covered it,
            // and Home's 15 s guard against opening it twice then kept it shut. MiTV-MFTR0 (Android
            // 14) after a wake, 0.6 s after the guard had reopened TVBox (issue #1725, the reporter's
            // log); MiTV3 (Android 5.1) 1 s after the boot opened 酷9 (issue #1742).
            if (!BootOpen.due(this)) {
                DiagLog.i("guard: $reason with Aerial's window last, but what the TV starts on was opened already; leaving it")
                return
            }
            Log.i(TAG, "$reason with Aerial itself in front; flagging the wake")
            goHome(woke = true)
            return
        }
        if (!stockInFront) {
            Log.i(TAG, "$reason with ${last.first} in front; leaving it there")
            if (seen == null && !jmgoPlayer) watchUnseenApp(last.first)
            return
        }
        if (SystemClock.uptimeMillis() < allowStockUntil) return
        // What the TV starts on was opened and then covered: it is what the viewer is waiting for,
        // not Aerial's Home. Reached at the boot rechecks and by a process started again in the boot
        // window, where usage stats still have the stock launcher's move to the front from before
        // the target opened (MiTV4-ANSM0, Android 6.0.1, issue #963's log: 38 s after the target).
        if (bootTargetCovered()) {
            Log.i(TAG, "$reason with the stock launcher over what the TV starts on; opening that again")
            val front = last?.let { "${it.first}/${it.second}" } ?: "unknown"
            DiagLog.i("guard: $reason, front $front; opening what the TV starts on again")
            goHome(reopenBoot = true)
            return
        }
        Log.i(TAG, "$reason with the stock launcher in front; bringing Aerial back")
        DiagLog.i("guard: $reason, front ${last?.first ?: "unknown"}; bringing Aerial back")
        goHome(woke)
    }

    /**
     * `adb shell dumpsys activity service app.orchard.tv/.guard.HomeGuardService`: the guard's state
     * and Aerial's log, as RevivalListener's dump. The notification listener is only a running
     * service where the firmware binds it, and some never do: XGIMI H3 (Android 8) and RS Pro 2
     * (Android 9) answered "No services match" for it (issues #1383, #1391). The guard, bound by
     * the accessibility manager, is there whenever it runs.
     */
    override fun dump(fd: java.io.FileDescriptor?, writer: java.io.PrintWriter, args: Array<out String>?) {
        writer.println("Aerial guard")
        if (GuardSetup.isUserUnlocked(this)) runCatching { writer.println(diagnosticState()) }
        DiagLog.dump(writer)
    }

    override fun onDestroy() {
        destroyed = true
        if (usageThread.isInitialized()) usageThread.value.quitSafely()
        handler.removeCallbacks(refreshHomesAfterPackageChange)
        handler.removeCallbacks(removeBanner)
        removeBanner.run()
        runCatching { unregisterReceiver(packageChanges) }
        runCatching { unregisterReceiver(screenOn) }
        runCatching { unregisterReceiver(dangbeiShutdown) }
        runCatching { unregisterReceiver(homeKey) }
        if (uiBoostWatched) {
            uiBoostWatched = false
            runCatching { contentResolver.unregisterContentObserver(uiBoostObserver) }
        }
        if (runningPackageWatched) {
            runningPackageWatched = false
            runCatching { contentResolver.unregisterContentObserver(runningPackageObserver) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            runCatching { unregisterReceiver(userUnlocked) }
        }
        runCatching { getSystemService<InputManager>()?.unregisterInputDeviceListener(gamepadListener) }
        runCatching { contentResolver.unregisterContentObserver(adbObserver) }
        handler.removeCallbacks(adbCheck)
        runCatching { contentResolver.unregisterContentObserver(screensaverObserver) }
        if (cecWatching) {
            runCatching { contentResolver.unregisterContentObserver(cecInputObserver) }
            runCatching { getSystemService<TvInputManager>()?.unregisterCallback(cecInputCallback) }
        }
        handler.removeCallbacksAndMessages(null)
        // The guard unbound with its process alive: a later restart is not this one's to count.
        clearMotionNote(this, motionNoteAt, sync = true)
        motionNoteAt = 0L
        if (filterCrashPossible) FilterCrash.note(this, filtering = false)
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onInterrupt() = Unit

    /**
     * Filters keys up to Android 11: there, once Home reaches the system, it holds every
     * background activity start for five seconds, so Aerial came back only after five seconds of
     * the TCL launcher (TCL MT5879, since 1.11 stopped filtering by default). Later versions take
     * Home in the stock launcher and other apps from the "homekey" broadcast instead (homeKey).
     * They used to filter there too, and the stock launcher then moved two or three places per
     * press (Xiaomi S Pro mini-LED 2026, issue #293). With Aerial itself in front they filter
     * again (1.42): Home there showed PatchWall for a moment first.
     *
     * With the opt-in X7 CEC transport, filter only while its configured HDMI input is in front,
     * even when Aerial is the default Home. Otherwise leave a default Home's keys to the system;
     * the filter only costs. On Xiaomi MiTV-ASTP0 (Android 9) it crashed the system: every filtered
     * volume key reached Xiaomi's MitvFreezer with no window, which threw in system_server and
     * restarted the TV (issue #249). With Aerial not the default Home it still did, so there the
     * filter stays off once it has happened (issue #2204, see [FilterCrash]).
     */
    private fun updateKeyFilter() {
        val info = serviceInfo ?: return
        val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        // Later versions filter while Aerial itself is in front, so Home there never reaches the
        // system, which would start PatchWall and show it for a moment before the guard brought
        // Aerial back (MiTV-MFTR0, Android 14). Elsewhere they leave keys alone: #293's
        // repeating keys were in the stock launcher, and in other apps Home goes as above.
        // In front means resumed, not the last window change: an app brought back to its task
        // sends none the guard takes for an activity, and keys stayed filtered in it, two or three
        // places a press again (云视听极光 on MiTV-MFTR0, Android 14; issue #475).
        // Not on Xiaomi, which answers Home in Aerial another way: see backOnPause.
        val aerialInFront = aerialResumed && !backOnPause
        // Asked for by this TV's profile (issue #684): on with the screen, Aerial in front or not.
        val always = filterHomeAlways()
        // A game played with a gamepad: with the filter on, every event of the pad goes through
        // system_server's main thread and is injected again. On Xiaomi MiTV-MFTR0 (Android 11)
        // streaming with Moonlight and a pad, that thread hung in AccessibilityInputFilter's
        // nativeInjectInputEvent holding InputManagerService's lock, and the watchdog restarted the
        // TV every 5-20 minutes (issue #774, eight dropbox records). Home in that app then goes to
        // the system, and Aerial comes back after Android's 5 s hold.
        val padGame = gamepadAttached && !aerialResumed && lastWindow?.first.let { it != null && it != packageName && it !in stockHomes }
        // A mouse hangs it the same way anywhere it moves, Aerial's Home included (issue #988), so
        // on Xiaomi nothing is filtered with one connected: Home goes to the system, and the guard
        // brings Aerial back from the stock launcher. Only there: on TCL 75Q10L (MT9655) a mouse
        // never hung with the filter on, and without it Home showed the TCL launcher first
        // (issue #1039).
        // And where the system went down once with one plugged in and the filter on: TCL TC8000
        // (ay30a2, Android 11) casts every event the filter passes on to KeyEvent, and the mouse's
        // first MotionEvent threw in system_server 0.5 s after it connected (issue #1109, the
        // reporter's crash log; 1.75, which stopped filtering for any mouse, never did).
        val mouseHang = mouseAttached && (xiaomiInput || mouseDownedSystem(this))
        // A gamepad on Xiaomi's input stack hangs it with Aerial itself in front too, not only in a
        // game: MiTV-MFTR0 (Android 11, OS2.0.23) with an Xbox Wireless Controller over Bluetooth,
        // any button pressed on Aerial's Home, and the watchdog restarted the TV with #774's stack
        // (issue #1882: five dropbox records; neverFilterKeys stopped it). As with a mouse, Home then
        // goes to the system and the guard brings Aerial back from PatchWall.
        // And where the system went down once with a mouse or a gamepad in: a pad's hat and sticks
        // are MotionEvents too, and #1109's cast threw on them the same way (FFALCON T966D5, 雷鸟
        // Ultra 27, Android 14, 2026-12-04: a virtual Bluetooth gamepad's D-pad on Aerial's Home
        // restarted system_server after a mouse had been remembered; ClassCastException in
        // InputFilterHost.sendInputEvent both times).
        val padHang = gamepadAttached && (xiaomiInput || mouseDownedSystem(this))
        // A Home press taken in Aerial stays taken until its key comes up, wherever Aerial went
        // meanwhile: held, it opens the recent apps, and on TCL T966D5 (Android 14, issue #1402,
        // the reporter's 1.89 log) that is the launcher's MainActivity, so Aerial paused, the filter
        // stopped, and the lift went to the system as a Home press of its own. Its "homekey" then
        // ended the visit and Aerial came back 0.4 s after the task manager opened.
        val homeStillDown = SystemClock.uptimeMillis() - homeDownTakenAt < HOME_DOWN_KEEP_MS
        // With a gamepad connected too: pressed twice, Home opened SystemUI's recent apps, which
        // made this a pad game in another app, so the filter stopped before the second press came
        // up. The lift went to the system, which started the stock launcher 0.3 s later (NVIDIA
        // SHIELD, Android 11, issue #1798: the reporter's logcat, "stopped filtering keys" 16 ms
        // before WindowManager saw the key up). The hold ends with the key, as a press is short.
        val padGameNow = padGame && !homeStillDown
        val wanted = !keysPassThrough && !screenOff && !padGameNow && !mouseHang && !padHang &&
            (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R || aerialInFront || always || homeStillDown)
        // A profile asking for the filter has it with Aerial the default Home too. Coocaa firmware
        // starts its own launcher on Home through a category of its own whatever Home resolves
        // to, and on 8R39_K5C (Android 8) filterHomeAlways written over ADB changed nothing, a
        // held volume key still repeating, so the filter never came on (issue #1462).
        val homeWanted = wanted && (!isDefaultHome() || defaultHomeNeedsHomeFilter || always)
        val cecWanted = !screenOff && !mouseHang && !padHang && CecHome.active(this, lastWindow?.first)
        filteringForCecOnly = cecWanted && !homeWanted
        var want = if (homeWanted || cecWanted) info.flags or flag else info.flags and flag.inv()
        if (GuardSetup.isUserUnlocked(this) && DeviceProfile.current(this).neverFilterKeys) want = want and flag.inv()
        if (filterCrashPossible && FilterCrash.downed(this)) want = want and flag.inv()
        if (keyFilterRival) want = want and AccessibilityServiceInfo.DEFAULT.inv()
        if (want == info.flags) return
        val filteringNow = want and flag != 0
        if (!filteringNow) cancelHeldKeys()
        info.flags = want
        serviceInfo = info
        Log.i(TAG, if (filteringNow) "filtering keys" else "stopped filtering keys")
        keepMotionNote(connected = false)
        if (filterCrashPossible) FilterCrash.note(this, filteringNow)
    }

    private val filterCrashPossible by lazy { FilterCrash.possible(Build.VERSION.SDK_INT, xiaomiInput) }

    /** Android's boot count is this boot's by now: whether the last one ended under the filter. */
    private val filterSettled = Runnable {
        if (destroyed || !filterCrashPossible) return@Runnable
        val filtering = ((serviceInfo?.flags ?: 0) and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0
        FilterCrash.settle(this, filtering)
        updateKeyFilter()
    }

    /** Stops any key-hold timers whose matching ACTION_UP will never arrive once filtering stops. */
    private fun cancelHeldKeys() {
        handler.removeCallbacks(volumeRepeat)
        handler.removeCallbacks(volumeStepIfUnmoved)
        handler.removeCallbacks(homeHold)
        handler.removeCallbacks(cecHomeHold)
        volumeKeyTaken = false
        volumeStepPending = false
        cecHomeDown = false
    }

    /**
     * Keeps the note that a mouse or gamepad is in while keys are filtered, for the next process to
     * check (checkMotionWithFilter). Android 11+ tells a system restart from Aerial ending alone by
     * the exit record Android keeps for each process, so there the note lasts as long as both do,
     * and goes [MOTION_NOTE_GRACE_MS] after either ends: the T966D5 went down at the pad's first
     * D-pad press, which can come long after it connected. Earlier versions keep 1.75's note,
     * written when a mouse connects and good for [MOUSE_CRASH_MS].
     */
    private fun keepMotionNote(connected: Boolean) {
        val filtering = ((serviceInfo?.flags ?: 0) and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS) != 0
        if (Build.VERSION.SDK_INT < 30) {
            if (connected && mouseAttached && filtering) {
                val at = noteMotionWithFilter(this)
                if (at != 0L) {
                    val app = applicationContext
                    handler.postDelayed({ clearMotionNote(app, at) }, MOUSE_CRASH_MS)
                }
            }
            return
        }
        if ((mouseAttached || gamepadAttached) && filtering) {
            if (motionNoteDropPending) {
                handler.removeCallbacks(motionNoteDrop)
                motionNoteDropPending = false
            }
            if (motionNoteAt == 0L) motionNoteAt = noteMotionWithFilter(this)
        } else if (motionNoteAt != 0L && !motionNoteDropPending) {
            motionNoteDropPending = true
            handler.postDelayed(motionNoteDrop, MOTION_NOTE_GRACE_MS)
        }
    }

    /** The time of the note this guard wrote and still holds (Android 11+), or 0. */
    private var motionNoteAt = 0L
    private var motionNoteDropPending = false
    private val motionNoteDrop = Runnable {
        motionNoteDropPending = false
        clearMotionNote(this, motionNoteAt)
        motionNoteAt = 0L
    }

    /**
     * Whether a gamepad is connected; see updateKeyFilter. Not the joystick bit: TCL's IR receiver has it.
     * Nor a device named virtual: Sony's voice search device "virtual-search" says it is a gamepad
     * and not virtual, so keys were never filtered in other apps and the first Home there went to
     * the stock launcher (BRAVIA 4K GB, Android 9, issue #840, found by the reporter).
     */
    private var gamepadAttached = false

    /** The device counted as a gamepad, for the diagnostics. */
    @Volatile private var gamepadName: String? = null

    /** Whether an external mouse is connected (Android 10+, where isExternal is public); see updateKeyFilter. */
    @Volatile private var mouseAttached = false

    /**
     * Xiaomi's input stack, where events injected again by the filter hung system_server (MiTV-MFTR0,
     * Android 11: a gamepad in #774, a Bluetooth mouse in #988). Known by PatchWall or Xiaomi's
     * system UI being installed; the hang itself can't be seen before it happens.
     */
    private val xiaomiInput by lazy {
        listOf(PATCHWALL, "com.xiaomi.mitv.systemui").any { runCatching { packageManager.getPackageInfo(it, 0) }.isSuccess }
    }

    private fun lookForGamepads() {
        val hadMouse = mouseAttached
        val hadPad = gamepadAttached
        mouseAttached = Build.VERSION.SDK_INT >= 29 && runCatching {
            InputDevice.getDeviceIds().any { id ->
                InputDevice.getDevice(id)?.let {
                    GamepadDevices.isExternalMouse(
                        isExternal = it.isExternal,
                        isVirtual = it.isVirtual,
                        supportsMouse = it.supportsSource(InputDevice.SOURCE_MOUSE),
                    )
                } == true
            }
        }.getOrDefault(false)
        gamepadName = runCatching {
            InputDevice.getDeviceIds().asSequence().mapNotNull { id ->
                InputDevice.getDevice(id)?.takeIf {
                    GamepadDevices.isPhysicalGamepad(
                        name = it.name,
                        isVirtual = it.isVirtual,
                        supportsGamepad = it.supportsSource(InputDevice.SOURCE_GAMEPAD),
                        vendorId = it.vendorId,
                        productId = it.productId,
                        alphabetic = it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC,
                    )
                }?.let { it.name.orEmpty().ifEmpty { "(no name)" } }
            }.firstOrNull()
        }.getOrNull()
        gamepadAttached = gamepadName != null
        updateKeyFilter()
        keepMotionNote(connected = (mouseAttached && !hadMouse) || (gamepadAttached && !hadPad))
    }

    private val gamepadListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = lookForGamepads()
        override fun onInputDeviceRemoved(deviceId: Int) = lookForGamepads()
        override fun onInputDeviceChanged(deviceId: Int) = lookForGamepads()
    }

    private fun keyFilterRival(): Boolean {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.M) return false
        val me = ComponentName(this, HomeGuardService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').mapNotNull { ComponentName.unflattenFromString(it) }.toSet()
        val installed = getSystemService<AccessibilityManager>()?.installedAccessibilityServiceList.orEmpty()
        return installed.any { info ->
            val name = ComponentName.unflattenFromString(info.id)
            name != me && name in enabled &&
                info.flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS != 0 &&
                info.flags and AccessibilityServiceInfo.DEFAULT == 0 &&
                info.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS != 0
        }
    }

    /**
     * Hisense VIDAA handles volume in its own firmware, which never sees keys that went through an
     * accessibility filter: with the filter on, the volume keys did nothing anywhere, though this
     * service passes them on (VIDAA_TV, RTD2851D, Android 10, issue #7). Home is no help there
     * either: VIDAA starts its launcher by component, or Aerial through persist.vt.use_home_pkg.
     */
    private val keysPassThrough by lazy {
        VIDAA_PACKAGES.any { runCatching { packageManager.getPackageInfo(it, 0) }.isSuccess }
    }

    /**
     * Redmi Projector Lite (Projector_10, CVTE/ASU Android 9) runs a vendor cleanup in its normal
     * HOME dispatch that force-stops the process in front. When Aerial is default, that process is
     * Aerial itself, so every Home press becomes a 2-3 second cold start. Detect the firmware's AT
     * package and take HOME before the system, even though Aerial is already default.
     *
     * YunOS (Haier HRA962X2_2G_ALI6G_A, Amlogic tl1, Android 9) answers Home from system_server
     * with yunostv_homeshell://start_home, which names Youku's launcher and never asks what Home
     * resolves to: with Aerial default and no filter, every Home showed it and Aerial came back
     * after Android's 5 s hold (issue #883, the reporter's log). Known by YunOS's home shell being
     * installed.
     *
     * Not on Coocaa, though its CVTE firmware has the same AT package: Coocaa C10 (3H352_C10,
     * Hi3751V350, Android 9) dispatched every volume press the filter passed on a second time,
     * one lift for the two, and the other ran on as Android's repeats, the volume to 0 or 100.
     * 1.76, which left a default Home's keys alone there, stepped once a press (issue #1113, the
     * reporter's system_server log). Known by Coocaa's system app; not tested on a C10.
     */
    /** [DeviceProfile.filterHomeAlways]; the profile is in credential storage, so false while locked. */
    private fun filterHomeAlways(): Boolean =
        GuardSetup.isUserUnlocked(this) && DeviceProfile.current(this).filterHomeAlways

    private val defaultHomeNeedsHomeFilter by lazy {
        fun installed(name: String) = runCatching { packageManager.getPackageInfo(name, 0) }.isSuccess
        (installed("com.cvte.factory.at") && !installed("com.tianci.system")) || installed("com.yunos.tv.homeshell")
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        keySeen = true
        if (event.keyCode !in VOLUME_KEYS) keyAtElapsed = SystemClock.elapsedRealtime()
        lastActivity = SystemClock.elapsedRealtime()
        if (!GuardSetup.isUserUnlocked(this)) return false
        if (event.keyCode in VOLUME_KEYS) {
            return if (filteringForCecOnly || (isDefaultHome() && defaultHomeNeedsHomeFilter)) {
                false
            } else {
                takeVolumeKey(event)
            }
        }
        // Any key that is done: whatever it did to the volume (Control Center's slider) is in.
        // Deferred off onKeyEvent so AudioManager Binder IPC never delays InputDispatcher.
        if (event.action == KeyEvent.ACTION_UP) handler.post { if (!destroyed) volumeSeen = volumeNow() }
        if (event.keyCode == KeyEvent.KEYCODE_TV_INPUT) return takeInputKey(event)
        if (event.keyCode != KeyEvent.KEYCODE_HOME && !isStrayHome(event)) return false
        if (takeCecHome(event)) return true
        // A profile's filterHomeAlways takes Home with Aerial the default too: Coocaa starts its own
        // launcher whatever Home resolves to, so a Home handed back flashed it (8R39_K5C, Android 8,
        // issue #1462; the reporter built 1.94 with this line and the flash was gone).
        if (isDefaultHome() && !defaultHomeNeedsHomeFilter && !filterHomeAlways()) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) DiagLog.i("guard: Home key left to the system, Aerial being the default Home")
            return false
        }
        // Held, Home is the firmware's task center, which taking the key hid (Xiaomi, issue #185):
        // open the recent apps instead, and leave Home alone when the key comes up. Timed here:
        // the filter sees keys before Android makes the repeats that would say the key is held.
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            homeHeld = false
            homeDownTakenAt = SystemClock.uptimeMillis()
            handler.removeCallbacks(homeDownLapsed)
            handler.postDelayed(homeDownLapsed, HOME_DOWN_KEEP_MS)
            handler.removeCallbacks(homeHold)
            // Pressed twice, Home is the task center on Xiaomi too (MiTV-MFTP0, issue #335). The
            // first press already brought Aerial back; the second opens the recent apps.
            if (event.eventTime - lastHomeUpAt < DOUBLE_HOME_MS) {
                homeHeld = true
                lastHomeUpAt = Long.MIN_VALUE / 2
                Log.i(TAG, "Home pressed twice; opening recent apps")
                handler.post { if (!destroyed) openRecents() }
                return true
            }
            handler.postDelayed(homeHold, ViewConfiguration.getLongPressTimeout().toLong())
        }
        if (event.action == KeyEvent.ACTION_UP) {
            handler.removeCallbacks(homeHold)
            if (homeDownTakenAt > Long.MIN_VALUE / 2) {
                homeDownTakenAt = Long.MIN_VALUE / 2
                handler.removeCallbacks(homeDownLapsed)
                handler.post(homeDownLapsed)
            }
            if (!event.isCanceled && !homeHeld) {
                Log.i(TAG, "Home key taken before the system saw it")
                // In the diagnostics too: on TVs whose logcat cannot be read, nothing said whether
                // the guard had the key (XGIMI H6 4K, issue #1618; TCL ak30a5, issue #1602).
                DiagLog.i("guard: Home key taken before the system saw it; bringing Aerial back")
                // Over Aerial's screensaver, Home closes it. Not counted toward a double press: an IR
                // remote's press can come twice (TCL MT5879), and the second opened the recent apps.
                lastHomeUpAt = if (AerialDream.endForHome()) Long.MIN_VALUE / 2 else event.eventTime
                goHome()
                closeSystemDialogs()
            }
        }
        return true
    }

    /** The page the input key's press went to, opened as it comes up; null when the key was left alone. */
    private var inputKeyPage: Intent? = null

    /**
     * The remote's input key over Aerial, on Haier YunOS: the firmware gave it to nobody with Aerial
     * in front (the stock launcher answers it with Haier's source page, where a second press shows
     * the list of inputs), so it did nothing. Taken here, before the firmware, and that page opened
     * (Haier HRA982_ALI7G_A, Amlogic, Android 9, issue #2041: the reporter's agent took the key in
     * an accessibility filter and opened the page, the second press then showed the list). Only
     * where that page is there for Aerial to start, and not in Kids or Elders mode, which switch
     * only to the inputs they show.
     */
    private fun takeInputKey(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            inputKeyPage = if (aerialResumed && !Restricted.active) SystemProbe.haierSourcePage(this) else null
            if (inputKeyPage != null) DiagLog.i("guard: input key taken over Aerial; opening Haier's source page")
        }
        val page = inputKeyPage ?: return false
        if (event.action == KeyEvent.ACTION_UP) {
            inputKeyPage = null
            if (!event.isCanceled) handler.post { if (!destroyed) runCatching { startActivity(page) }.onFailure { Log.w(TAG, "source page: $it") } }
        }
        return true
    }

    /**
     * A remote's Home key the firmware's key layout gets wrong, which then never reached the system
     * as Home either: Xiaomi's Bluetooth remote 2717:32b8 has no layout of its own on MiTV4A
     * (Android 6.0.1, issue #1396), and Generic.kl makes its KEY_HOME (102) MOVE_HOME; Haier's
     * HaierTV-RC (LRH812_ALI7G_A, Android 12, issue #1388) sends KEY_HOMEPAGE (172), which its own
     * layout leaves out, so it comes as UNKNOWN. Not from a keyboard with letters, where MOVE_HOME
     * is the key that moves the cursor to the start of the line.
     */
    private fun isStrayHome(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_MOVE_HOME && event.keyCode != KeyEvent.KEYCODE_UNKNOWN) return false
        val stray = strayHome(event.keyCode, event.scanCode, event.device?.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC)
        if (stray && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            DiagLog.i("guard: ${KeyEvent.keyCodeToString(event.keyCode)} (scan code ${event.scanCode}) from ${event.device?.name} taken as Home")
        }
        return stray
    }

    private var cecHomeDown = false
    private var cecHomeDouble = false
    private var cecHomeHeld = false
    private val cecHomeHold = Runnable {
        if (cecHomeDown && CecHome.active(this, lastWindow?.first)) {
            cecHomeHeld = true
            lastCecHomeUp = Long.MIN_VALUE / 2
            Log.i(TAG, "HDMI Home held; returning to Aerial")
            goHome()
        }
    }
    private var lastCecHomeUp = Long.MIN_VALUE / 2

    private fun takeCecHome(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (!CecHome.active(this, lastWindow?.first)) return false
            cecHomeDown = true
            cecHomeHeld = false
            cecHomeDouble = event.eventTime - lastCecHomeUp in 0 until DOUBLE_HOME_MS
            handler.removeCallbacks(cecHomeHold)
            if (!cecHomeDouble) {
                // A single press is Home on the Apple TV, sent on key-down: never wait for the
                // key-up or the double-press window. Held or pressed twice, Home is Aerial's.
                Log.i(TAG, "HDMI Home down; sending CEC Home")
                CecHome.send(this, lastWindow?.first)
                handler.postDelayed(cecHomeHold, ViewConfiguration.getLongPressTimeout().toLong())
            }
        }
        if (!cecHomeDown) return false
        if (event.action == KeyEvent.ACTION_UP) {
            handler.removeCallbacks(cecHomeHold)
            cecHomeDown = false
            if (!event.isCanceled && !cecHomeHeld) {
                if (cecHomeDouble) {
                    lastCecHomeUp = Long.MIN_VALUE / 2
                    Log.i(TAG, "HDMI Home pressed twice; returning to Aerial")
                    goHome()
                } else {
                    lastCecHomeUp = event.eventTime
                }
            }
        }
        return true
    }

    /** The music stream's level and mute when the guard last looked, after the last key was done. */
    private var volumeSeen: Pair<Int, Boolean>? = null

    /** Whether the volume key being pressed is kept from the system, repeats included. */
    private var volumeKeyTaken = false

    private fun volumeNow(): Pair<Int, Boolean>? = getSystemService<AudioManager>()?.let {
        runCatching {
            it.getStreamVolume(AudioManager.STREAM_MUSIC) to (Build.VERSION.SDK_INT >= 23 && it.isStreamMute(AudioManager.STREAM_MUSIC))
        }.getOrNull()
    }

    /**
     * TCL MT5879 (Android 11) acts on a volume key before it reaches the filter, then again when
     * the filter passes it on: one press moved the volume two steps (28 -> 29 -> 30, 25 ms apart,
     * reported by a user and seen in the TV's log). Where the volume has already changed by the
     * time the key gets here, the key is not passed on. Decided once per press; elsewhere keys pass
     * as before (where Android's own TV volume handling has the key, it never gets here at all).
     * A held key's repeats are made by Android after the filter, so a key not passed on has none:
     * the guard steps the volume itself at Android's key repeat pace until the key comes up.
     *
     * That stepping is TCL's only (com.tcl.settings), where it was checked. Skyworth's firmware also
     * acts on the key before the filter, but the key's lift never reached the guard while Aerial
     * was in front, and one press ran the volume to 100 or 0 (7AA46_H5D and 8A002_H5D, Android 9,
     * issues #448 #451). There the firmware has the held key. Never longer than VOLUME_REPEAT_MAX_MS.
     *
     * On Skyworth/Coocaa 8R145_P3DM (Android 11, issue #460), the same "key's lift never reached
     * the guard" is caused by this method swallowing the key-up: once the volume has changed before
     * the filter (taken == true), `return taken` also swallowed the ACTION_UP, the firmware never
     * saw the lift and repeated the key indefinitely (logcat: 902 ACTION_DOWN, zero ACTION_UP;
     * one tap drove the volume for ~17 s). With the guard disabled the key-up reached the system
     * and everything was normal (6 events, 4 ACTION_UP). The key-up is therefore always passed on.
     */
    private fun takeVolumeKey(event: KeyEvent): Boolean {
        val stepKey = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            lastVolumeDown = event.downTime
            handler.removeCallbacks(volumeRepeat)
            // Held, the remote sends a new press every 200 ms, sooner than the step waits: each
            // cancelled the one before, and holding the key moved the volume one step in all
            // (Skyworth 8R134_A7D, Android 11, issue #937 on 1.80). Settle the one before first.
            if (volumeStepPending) volumeStepIfUnmoved.run()
            handler.removeCallbacks(volumeStepIfUnmoved)
            // A second key pressed during the first (two remotes) is not it: a lift lost there
            // leaves the volume running for seconds before the next press.
            if (stepKey && event.downTime - volumeDownPassedAt >= VOLUME_LIFT_WAIT_MS) noteVolumeLiftUnseen(this)
            val now = volumeNow()
            val seen = volumeSeen
            val movedFirst = now != null && seen != null && now != seen
            volumeKeyTaken = movedFirst || (stepKey && volumeLiftUnseen(this))
            if (volumeKeyTaken && !movedFirst) {
                // The firmware acts on the press before the filter, a moment later at times; where
                // it did not, the step is Aerial's, once.
                volumeStepFrom = now
                volumeStepDirection = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
                volumeStepPending = true
                handler.postDelayed(volumeStepIfUnmoved, VOLUME_UNMOVED_MS)
                // Held, such a press got one step and no more: Android makes no repeats for a key
                // the filter keeps (TCL ak30a5, Android 9, issue #1499: a 6 s hold, one DOWN and
                // one UP from the IR driver, one step; MiTV4-ANSM0, Android 6, issue #1498). Where
                // the lifts of kept presses reach the filter, a held one steps on at Android's
                // repeat pace until it comes up, as on TCL below.
                if (stepKey && takenVolumeLiftSeen) {
                    volumeRepeatDirection = volumeStepDirection
                    volumeRepeatShowsUi = true
                    volumeRepeatUntil = SystemClock.uptimeMillis() + VOLUME_REPEAT_MAX_MS
                    handler.postDelayed(volumeRepeat, ViewConfiguration.getKeyRepeatTimeout().toLong())
                }
            }
            volumeDownPassedAt = if (stepKey && !volumeKeyTaken) event.downTime else Long.MAX_VALUE
            if (movedFirst) {
                Log.i(TAG, "volume already changed before the key filter; not passing the key on")
                volumeRepeatDirection = when (event.keyCode) {
                    KeyEvent.KEYCODE_VOLUME_UP -> 1
                    KeyEvent.KEYCODE_VOLUME_DOWN -> -1
                    else -> 0
                }
                if (volumeRepeatDirection != 0 && (repeatsHeldVolume || takenVolumeLiftSeen)) {
                    volumeRepeatShowsUi = false
                    volumeRepeatUntil = SystemClock.uptimeMillis() + VOLUME_REPEAT_MAX_MS
                    handler.postDelayed(volumeRepeat, ViewConfiguration.getKeyRepeatTimeout().toLong())
                }
            }
        } else if (event.action == KeyEvent.ACTION_DOWN) {
            // The firmware repeats the key itself, and acts on each before the filter.
            handler.removeCallbacks(volumeRepeat)
        }
        val taken = volumeKeyTaken
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            DiagLog.i("guard: ${KeyEvent.keyCodeToString(event.keyCode)} down at ${event.downTime}${if (taken) ", not passed on" else ""}")
        }
        if (event.action == KeyEvent.ACTION_UP) {
            if (taken && stepKey && !takenVolumeLiftSeen) {
                noteTakenVolumeLiftSeen(this)
                DiagLog.i("guard: the lift of a volume press not passed on reached the filter; held keys step the volume from now on")
            }
            volumeDownPassedAt = Long.MAX_VALUE
            volumeUps[event.keyCode] = event.eventTime
            DiagLog.i("guard: ${KeyEvent.keyCodeToString(event.keyCode)} up at ${event.eventTime}")
            handler.removeCallbacks(volumeRepeat)
            volumeKeyTaken = false
            volumeSeen = volumeNow()
            // Skyworth/Coocaa (8R145 etc.): swallowing the key-up keeps the firmware's repeats
            // running (hundreds of ACTION_DOWN, zero ACTION_UP) and the volume runs away. Always
            // pass the key-up on so the firmware stops repeating; only repeat-downs are swallowed,
            // so the volume still steps once per physical press.
            return false
        }
        return taken
    }

    /**
     * When the volume press passed on, whose lift the filter has not seen yet, went down; see
     * [volumeLiftUnseen]. MAX_VALUE when there is none.
     */
    private var volumeDownPassedAt = Long.MAX_VALUE
    private var volumeStepFrom: Pair<Int, Boolean>? = null
    private var volumeStepDirection = 0
    private var volumeStepPending = false
    private val volumeStepIfUnmoved = Runnable {
        volumeStepPending = false
        if (volumeNow() != volumeStepFrom) return@Runnable
        DiagLog.i("guard: the volume did not move for a press not passed on; stepping it")
        // With the volume bar, as the key itself has it: the firmware did nothing with this press,
        // so nothing else shows one. Without it the volume moved unseen (MiTV4-ANSM0, Android 6,
        // issue #1498: "no volume window any more, only blind steps").
        SystemProbe.adjustVolume(this, volumeStepDirection, fromKey = true, showUi = true)
        // Its own step is no change the firmware made: the next press must not look moved first.
        volumeSeen = volumeNow()
    }

    /**
     * A volume press not passed on gets no repeats from Android, so held it moved one step:
     * Skyworth/Coocaa 8R145_P3DM (Android 11, issue #1091 on 1.80, the reporter's log: one step
     * for a 6.3 s hold, the lift at the end). Where such a press's lift has reached the filter, the
     * guard steps a held key as on TCL. Not before: on 7AA46_H5D and 8A002_H5D (issues #448 #451)
     * and 8R134_A7D (issue #937, Aerial's log on 1.81) no lift ever came, and stepping until the
     * cap would run the volume for seconds after every press.
     *
     * Kept per firmware build like [volumeLiftUnseen]: in memory only, every new process (each
     * boot, and TCL stops Aerial often) began with presses that stepped once when held, and a hold
     * right after a boot stepped once (TCL ak30a5, Android 9, issue #1521 on 1.96: fine after
     * `pm clear`, one step again after each reboot).
     */
    private val takenVolumeLiftSeen: Boolean get() = takenVolumeLiftSeen(this)

    private var volumeRepeatDirection = 0

    /** Whether the held key's steps show the volume bar: the firmware's own did not act on it. */
    private var volumeRepeatShowsUi = false
    private var volumeRepeatUntil = 0L
    private val volumeRepeat: Runnable = object : Runnable {
        override fun run() {
            if (SystemClock.uptimeMillis() > volumeRepeatUntil) {
                Log.i(TAG, "volume key still not up after ${VOLUME_REPEAT_MAX_MS / 1000} s; no more steps")
                return
            }
            SystemProbe.adjustVolume(this@HomeGuardService, volumeRepeatDirection, fromKey = true, showUi = volumeRepeatShowsUi)
            handler.postDelayed(this, ViewConfiguration.getKeyRepeatDelay().toLong())
        }
    }

    /** See takeVolumeKey. */
    private val repeatsHeldVolume by lazy {
        runCatching { packageManager.getPackageInfo("com.tcl.settings", 0) }.isSuccess
    }

    /**
     * What Android does for a Home press it sees, and so does not for one the filter took: Xiaomi's
     * settings panel (a system dialog window over the activity) stayed over Aerial, which was in
     * front under it (MiTV4-ANSM0, Android 6.0.1; the reporter closed it with this broadcast, issue
     * #471). Apps may send it up to Android 11 only; from 12 keys are filtered only in Aerial.
     * The guard's own homeKey receiver ignores it: Aerial was brought back just before.
     * Only where Xiaomi's settings app is: firmwares that clear apps on a Home press listen for
     * it, and Dangbei H3S (RK3566, Android 11) stopped Aerial itself on it, so its Home press
     * ended on Dangbei's launcher (issue #849, the broadcast alone sent from adb did it).
     */
    private val closesXiaomiPanel by lazy {
        runCatching { packageManager.getPackageInfo("com.xiaomi.mitv.settings", 0) }.isSuccess
    }

    private fun closeSystemDialogs() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || !closesXiaomiPanel) return
        @Suppress("DEPRECATION")
        runCatching { sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).putExtra("reason", "homekey")) }
            .onFailure { Log.w(TAG, "could not close the system dialogs", it) }
    }

    /** When a Home press the guard answered came up, for a second press just after it. */
    private var lastHomeUpAt = Long.MIN_VALUE / 2

    private var homeHeld = false

    /** When a Home press the filter took went down, until its key comes up; see updateKeyFilter. */
    private var homeDownTakenAt = Long.MIN_VALUE / 2
    private val homeDownLapsed = Runnable { updateKeyFilter() }

    private val homeHold = Runnable {
        homeHeld = true
        Log.i(TAG, "Home held; opening recent apps")
        openRecents()
    }

    /**
     * The task centre Home opens. Dangbei OS (D5X Pro, Android 9) keeps its own recents app for the
     * remote's D-pad and leaves SystemUI's in place behind it, so the global action still opens the one
     * the remote cannot drive: start the vendor activity when the set has one, else the system's.
     */
    /** When Home held sent TCL's task manager broadcast, in uptime; see the stock launcher check. */
    private var tclTaskCentreAt = Long.MIN_VALUE / 2

    private fun openRecents() {
        // Xiaomi's task centre is a system overlay, not an exported RecentsActivity.
        // Its normal-permission service initializes the overlay before toggling it.
        val xiaomi = ComponentName("com.xiaomi.mitv.systemui", "com.xiaomi.mitv.systemui.MiTVSystemUIService")
        val service = runCatching { packageManager.getServiceInfo(xiaomi, 0) }.getOrNull()
        if (service?.enabled == true && service.applicationInfo.enabled && service.exported &&
            (service.permission.isNullOrEmpty() ||
                ContextCompat.checkSelfPermission(this, service.permission) == PackageManager.PERMISSION_GRANTED)) {
            if (runCatching { startService(Intent().setComponent(xiaomi).putExtra("recent_control", 2)) }.getOrNull() != null) return
        }
        // TCL's task manager (TaskManagerActivity) is not exported. Held, Home makes the firmware
        // send this broadcast to TCL's launcher, which opens it; the receiver is exported without a
        // permission. Verified on TCL 65Q9K (tcl_mt5879_cn, Android 11), issue #1354.
        val tcl = ComponentName("com.tcl.cyberui", "com.tcl.global.history.receiver.GlobalHistoryReceiver")
        val receiver = runCatching { packageManager.getReceiverInfo(tcl, 0) }.getOrNull()
        if (receiver?.enabled == true && receiver.applicationInfo.enabled && receiver.exported &&
            receiver.permission.isNullOrEmpty()) {
            val sent = runCatching {
                sendBroadcast(Intent(TCL_TASK_CENTRE).setComponent(tcl).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
            }.isSuccess
            if (sent) {
                tclTaskCentreAt = SystemClock.uptimeMillis()
                return
            }
        }
        for (action in TASK_CENTRE_ACTIONS) {
            val intent = Intent(action)
                .addCategory(Intent.CATEGORY_DEFAULT)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        // Firmwares whose recent apps are an activity of their own and whose SystemUI has none:
        // GLOBAL_ACTION_RECENTS and KEYCODE_APP_SWITCH did nothing there. Started only where the
        // activity is exported and needs no permission Aerial lacks. Opened by the reporters with
        // `am start -n`; not tried by Aerial on those TVs.
        for (component in TASK_CENTRE_ACTIVITIES) {
            val info = runCatching { packageManager.getActivityInfo(component, 0) }.getOrNull() ?: continue
            if (!info.enabled || !info.applicationInfo.enabled || !info.exported) continue
            if (!info.permission.isNullOrEmpty() &&
                ContextCompat.checkSelfPermission(this, info.permission) != PackageManager.PERMISSION_GRANTED) continue
            val intent = Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
        performGlobalAction(GLOBAL_ACTION_RECENTS)
    }

    /**
     * The screensaver over other apps, for firmwares that never start a dream outside their own
     * launcher. Xiaomi's Android 9 boxes bring their own screensaver (com.mitv.screensaver,
     * tv.gallery) over any app themselves, so once the owner disables those for their ads nothing
     * starts the dream but Home: MiTV-AZFP0 (Android 9), idle in another app with no wake lock
     * held and screensaver_timeout set, never dreamed — and its SystemUI starts Somnambulator
     * without ever rendering the dream, so SystemScreensaver.startDream is a no-op there. The
     * guard shows [IdleScreensaverActivity] instead: the same content AerialDream hosts, over
     * whatever was on screen. Only with the flag on (--ez idle_dream true), since a screensaver
     * over whatever is on screen is not wanted everywhere (issue #333: one came up over casting
     * on a Haier Android 9); casting receivers are left alone for the same reason.
     */
    private fun idleDreamCheck() {
        if (!GuardSetup.isUserUnlocked(this)) return
        if (!GuardSetup.idleDream(this)) return
        val minutes = AerialSettings.screensaverMinutes
        if (minutes == AerialSettings.NEVER) return
        if (aerialResumed) return // Home starts its own screensaver.
        val power = getSystemService<PowerManager>() ?: return
        if (!power.isInteractive) return
        // The window seen last, or — bound with the screen already on an app and no change since
        // (an update while a player sat in front) — what usage stats say came to the front. Unknown
        // still goes ahead: Aerial in front is already ruled out by aerialResumed above, and
        // staying put would leave the box showing whatever was there, the thing this replaces.
        val front = lastWindow?.first ?: frontByUsage()?.first
        if (front == packageName || front in castFronts) return
        val idleMs = SystemClock.elapsedRealtime() - lastActivity
        if (idleMs < minutes * 60_000L) return
        if (MediaPlaying.playing(this, front)) {
            Log.i(TAG, "idle ${idleMs / 60_000} m over $front, but it is playing (a session announces it, or a chosen silent player has audio); leaving it alone")
            return
        }
        // The screensaver chosen in Personalize governs here too: Standby (Sleep) puts the TV to
        // sleep on the timer, as Home does on its own (see MainActivity.startScreensaver) — and
        // this is the guard itself, so sleep() is at hand. Where it cannot, the film shows as
        // usual instead. lastActivity resets either way, so a firmware that stayed awake is not
        // asked again at every poll.
        if (Wallpapers.screensaver == ScreensaverMode.Sleep && sleep("idle screensaver")) {
            Log.i(TAG, "idle ${idleMs / 60_000} m over $front with nothing playing; going to standby")
            lastActivity = SystemClock.elapsedRealtime()
            return
        }
        Log.i(TAG, "idle ${idleMs / 60_000} m over $front with nothing playing; showing the screensaver over it")
        IdleScreensaverActivity.show(applicationContext)
        lastActivity = SystemClock.elapsedRealtime()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        sawEvent = true
        if (!sawScreenEvent && isScreenEvent(event)) {
            if (unlockPending) firstLockedScreenEvent = "${event.packageName}/${event.className}"
            sawScreenEvent = true
        }
        deafAfterHome = false
        windowsSeen++
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        lastActivity = SystemClock.elapsedRealtime()
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        // Only activities count as what is in front. Overlays and dialogs also raise this event:
        // TCL's voice assistant (com.tcl.walleve) does at boot on TCL 75S365C, and taking it for
        // an app the viewer chose kept the guard from taking over (PR #45).
        val before = lastWindow?.first
        // When the window came up, which can be over a second before the guard hears of it.
        val cameUpAt = SystemClock.uptimeMillis().let { now -> event.eventTime.takeIf { it in 1..now } ?: now }
        if (isActivity(pkg, cls)) {
            lastWindow = pkg to cls
            lastWindowAt = cameUpAt
            if (!CecHome.active(this, pkg)) {
                lastCecHomeUp = Long.MIN_VALUE / 2
                handler.removeCallbacks(cecHomeHold)
            }
        }
        if (!GuardSetup.isUserUnlocked(this)) return
        // XGIMI (Android 9): with no default Home set, Home from Aerial puts the Home chooser in front,
        // and frontAfterHome reaches it only FRONT_AFTER_HOME_MS later (issue #44). Its own start then
        // came through 4.4 s later; with the chooser closed first it would come through at once, but
        // closing it also resumes whatever ran before it, so only do this when that was Aerial itself.
        // Gated on a Home press just before it: this activity also serves apps' "open with".
        // After the unlock check, like the rest of this method: nothing here may act in the seconds
        // before the user is unlocked (that window is the boot recovery's, see #1449).
        // Skipped altogether when the wide query already answers Aerial: a record with MAIN + HOME
        // and no CATEGORY_DEFAULT (the split state of #1569, and what a reboot leaves of a dual set)
        // answers the wide query and leaves the DEFAULT one to the system's chooser. Neither branch
        // below helps there: closing the chooser only makes it come back on the next press, and the
        // Home after it is answered by the system, which is the same chooser again. Those machines
        // had this chooser before #1523 and are left with it, nothing added.
        if (isHomeChooser(pkg, cls) && wideResolvedHome() != packageName) {
            // Answered once per Home press: Aerial restarts itself on that press, which also refreshes
            // broughtBackAt, so a cooldown on it would skip the Back on every ordinary press.
            if (before == packageName &&
                SystemClock.uptimeMillis() - homePressedAt <= FRONT_AFTER_HOME_MS &&
                chooserBackFor != homePressedAt
            ) {
                chooserBackFor = homePressedAt
                handler.removeCallbacks(frontAfterHome)
                handler.removeCallbacks(frontAfterHomeAgain)
                handler.removeCallbacks(chooserAfterBack)
                performGlobalAction(GLOBAL_ACTION_BACK)
                // Same deadline as frontAfterHome, without a new constant of its own.
                val spent = SystemClock.uptimeMillis() - homePressedAt
                handler.postDelayed(chooserAfterBack, (FRONT_AFTER_HOME_MS - spent).coerceAtLeast(0L))
                return
            }
            // Home from another app leaves the chooser over that app and the remote dead. Back closes
            // it; the Home after that is answered by the system rather than by us, so Aerial comes up
            // without waiting out the switch protection. A Home of ours must not count as another
            // press, or the two of us keep bringing the chooser back.
            if (before != null &&
                before != packageName &&
                SystemClock.uptimeMillis() - homePressedAt <= FRONT_AFTER_HOME_MS &&
                chooserBackFor != homePressedAt &&
                SystemClock.uptimeMillis() - chooserHomeAt > DOUBLE_HOME_MS
            ) {
                chooserBackFor = homePressedAt
                handler.removeCallbacks(frontAfterHome)
                handler.removeCallbacks(frontAfterHomeAgain)
                handler.removeCallbacks(chooserAfterBack)
                Log.i(TAG, "Home over $before left the Home chooser; closing it, then Home again")
                performGlobalAction(GLOBAL_ACTION_BACK)
                chooserThenHome()
                return
            }
        }
        // Kids and Elders mode: an app not chosen for it (or any, once locked) goes straight back
        // to Home. The stock launcher's home activity and input switches are left to the rest below.
        // Not for a window from before Home was last in front: on MiTV-MFTR0 the one of an app already
        // sent back came 1.1 s late and ended the AirPlay video started since (issue #2120).
        if (isActivity(pkg, cls) && pkg !in SOURCE_SWITCHERS && stockHomes[pkg]?.contains(cls) != true &&
            !KidsWatch.homeSince(cameUpAt) && KidsWatch.keepsAway(this, pkg, cls)
        ) {
            Log.i(TAG, "$pkg kept away by Kids mode; bringing Aerial back")
            KidsWatch.noteKeptAway(this, pkg)
            goHome()
            return
        }
        // A FallbackHome in front once the user is unlocked: Home went nowhere. On Formovie spiderman
        // (Android 9, unlock heard only by polling) Home pressed in Aerial left Settings'
        // FallbackHome on screen, and the guard, which keeps fallbacks out of stockHomes, did
        // nothing; switching accessibility off and on brought Aerial back (issue #1213, the
        // reporter's 1.83 log). The setup wizard's fallbacks are left alone.
        if (isFallbackHomeScreen(pkg, cls) && !screenOff) {
            if (SystemClock.uptimeMillis() - broughtBackAt < 1_000) return
            DiagLog.i("guard: $pkg/$cls in front after the unlock; bringing Aerial back")
            goHome()
            return
        }
        // Old VIDAA (Android 5.1.1, Hi3751v620): the remote has no Home key, and its smart key (F12)
        // is taken in system_server to show Jamdeo's GlobalPanel, a system overlay whose only window
        // event names a RelativeLayout. The reporters asked for the key to be Home everywhere
        // (issue #808, events from the reporter's logcat): close the panel and bring Aerial back.
        // Not tried on that TV.
        // Android 6 VIDAA too (MSD6A648): the firmware maps the remote's Home to F12 and shows the
        // same GlobalPanel (a full-screen system overlay, type 2014) for it, and VIDAA keys are not
        // filtered (keysPassThrough), so every Home showed the panel for about 5 s and from Settings
        // it stayed (issue #1505, the reporter's dumpsys and logcat). Not tried on that TV either.
        // Not while the stock launcher was opened on purpose: from Aerial's tile it comes up with
        // this panel, which was closed at once and the launcher with it (Hi3751V551, Android 5.1,
        // issue #1502, the reporter's log: "opened on purpose", then "Jamdeo's panel").
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.M && pkg == JAMDEO_LAUNCHER && isJamdeoPanel(cls) &&
            pkg in stockHomes && !screenOff && SystemClock.uptimeMillis() >= allowStockUntil
        ) {
            DiagLog.i("guard: Jamdeo's panel over ${before ?: "?"}; closing it and bringing Aerial back")
            performGlobalAction(GLOBAL_ACTION_BACK)
            goHome()
            return
        }
        if (firmwarePushedAtBoot(pkg) && isActivity(pkg, cls) && !screenOff) {
            DiagLog.i("guard: $pkg/$cls came up at boot with no key pressed; bringing Aerial back")
            goHome()
            return
        }
        var allowed = SystemClock.uptimeMillis() < allowStockUntil
        // A visit opened for a place inside the stock launcher ends when the viewer leaves that
        // place for the launcher's home screen: Back in Xiaomi's children's desk finished
        // KidsHomeActivity and uncovered MainActivityUserMode, and PatchWall stayed in front until
        // Home was pressed (MiTV-MFFU0, Android 14, issue #2080, the reporter's log).
        val place = visitPlace
        if (allowed && place != null && pkg == place.packageName && pkg in stockHomes) {
            if (cls == place.className) {
                visitPlaceSeen = true
            } else if (visitPlaceSeen && cls in stockHomes.getValue(pkg)) {
                endStockVisit("left ${place.shortClassName} for $cls")
                allowed = false
            }
        }
        if (pkg in stockHomes) {
            // Any of its screens, uncovered once the installer of an update from Control Center closed.
            if (!allowed && isActivity(pkg, cls) && GuardSetup.installerJustClosed(this)) {
                // In Aerial's log as well, to tell this from the take-over at the binding above
                // (issue #1689: 2.16 still covered TVBox after an update, which of the two unknown).
                DiagLog.i("guard: stock launcher $pkg/$cls in front after Aerial's own update; bringing Aerial back")
                goHome()
                return
            }
            updateKeyFilter()
            if (cls in stockHomes.getValue(pkg)) GuardSetup.noteStockHomeInFront(this)
            if (bootStockHolding && !bootStockShown && cls in stockHomes.getValue(pkg)) {
                bootStockShown = true
                handler.removeCallbacks(endBootStockHold)
                handler.postDelayed(endBootStockHold, DeviceProfile.current(this).bootStockMs.toLong())
            }
            // The task manager opened for Home held: on TCL T966D5 (Android 14, issue #1402) and
            // Q9L Pro (#1369) the launcher's broadcast brings up its MainActivity, the task manager
            // inside it, and the guard took it away a second later. On TCL 65Q9K (MT5879) the same
            // broadcast opens TaskManagerActivity, a screen of its own, and this never comes up.
            if (!allowed && cls in stockHomes.getValue(pkg) &&
                SystemClock.uptimeMillis() - tclTaskCentreAt < TCL_TASK_CENTRE_MS) {
                tclTaskCentreAt = Long.MIN_VALUE / 2
                Log.i(TAG, "$pkg came up for its task manager after Home was held; leaving it in front")
                allowStockLauncher()
                return
            }
            // Only the stock launcher's home activity itself, not its dialogs or other screens.
            // Not gated on isDefaultHome(): see takeOverIfStockHomeInFront.
            val bootCover = isPatchwallHomeCover(pkg, cls)
            if ((cls !in stockHomes.getValue(pkg) && !bootCover) || allowed) return
            // Switching inputs passes through the stock launcher on Skyworth: the TV service starts
            // its SkyLauncher, the launcher shows for a moment, then the input. Taking Home at once
            // aborted the switch (Skyworth 8H26_M9, Android 5.1, issues #108, #155). Look again
            // once it has settled; the input will be in front by then.
            if (before in SOURCE_SWITCHERS || pkg in SOURCE_SWITCHERS) {
                Log.i(TAG, "stock home $pkg came to the front during an input switch; looking again shortly")
                takeOverOnceSettled("after an input switch", woke = false)
                return
            }
            // One Home press shows two window changes 0.2 s apart (MiTV-MFTR0); one start will do.
            // Yet a second press can come that soon, and then no window changes again: look once
            // more after the second (Coocaa C10, Android 9: Home pressed 0.39 s after Aerial was
            // back left the stock launcher in front for good, issue #487).
            val since = SystemClock.uptimeMillis() - broughtBackAt
            if (since < 1_000) {
                handler.removeCallbacks(stockHomeRecheck)
                handler.postDelayed(stockHomeRecheck, 1_000 - since + 300)
                return
            }
            // What the TV starts on opened, then the stock launcher came up over it: 16 s later on
            // MiTV-MFTR0 (Android 14, 1.85, issue #1229's log), and Aerial's Home then took "already
            // opened" for done, so the target was lost. This path missed the check the two others have.
            if (bootTargetCovered()) {
                Log.i(TAG, "stock home $pkg came to the front over what the TV starts on; opening that again")
                DiagLog.i("guard: stock home $pkg/$cls over what the TV starts on; opening that again")
                goHome(reopenBoot = true)
                return
            }
            Log.i(TAG, "stock home $pkg came to the front; bringing Aerial back")
            DiagLog.i("guard: stock home $pkg/$cls in front, not opened on purpose${if (allowStockUntil != 0L) " (allowance ran out)" else ""}; bringing Aerial back")
            LaunchFallback.coveredByStockHome()
            // Shortly after the screen lit, this is the wake itself (issue #111).
            goHome(woke = SystemClock.elapsedRealtime() - screenOnAt < WAKE_WINDOW_MS)
            return
        }
        updateKeyFilter()
        // Leaving the stock launcher for a real app ends the visit: Home goes to Aerial again. Not
        // while the stock launcher's own start is still on screen, where the firmware's SystemUI
        // comes to the front for a moment and would end the visit before it began.
        if (allowed && pkg != packageName && isApp(pkg) && !visitStillOpening()) endStockVisit("$pkg in front")
    }

    private var bannerView: android.view.View? = null
    private val removeBanner = Runnable {
        bannerView?.let { v -> runCatching { getSystemService<android.view.WindowManager>()?.removeView(v) } }
        bannerView = null
    }

    private fun banner(text: String) {
        val wm = getSystemService<android.view.WindowManager>() ?: return
        handler.removeCallbacks(removeBanner)
        removeBanner.run()
        // Sized on Aerial's 960 x 540 canvas, as Home's own notice.
        val dp = resources.displayMetrics.widthPixels / 960f
        val view = android.widget.TextView(this).apply {
            this.text = text
            setTextColor(android.graphics.Color.WHITE)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 17 * dp)
            setPadding((22 * dp).toInt(), (12 * dp).toInt(), (22 * dp).toInt(), (12 * dp).toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xE61C1C1E.toInt())
                cornerRadius = 22 * dp
            }
        }
        @Suppress("InlinedApi")
        val lp = android.view.WindowManager.LayoutParams(
            android.view.WindowManager.LayoutParams.WRAP_CONTENT, android.view.WindowManager.LayoutParams.WRAP_CONTENT,
            android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            y = (28 * dp).toInt()
        }
        runCatching { wm.addView(view, lp); bannerView = view }.onFailure { Log.w(TAG, "could not show a banner", it) }
        handler.postDelayed(removeBanner, BANNER_MS)
    }

    private val activityCache = HashMap<Pair<String, String>, Boolean>()

    /**
     * Whether [event] says an activity's window came to the front, for [sawScreenEvent]: a window
     * state change, of a class that is an activity (looked up past Direct Boot, so an app that is not
     * direct-boot aware is found while locked too), and neither a dialog nor a FallbackHome, which
     * cover nothing or show nothing. XGIMI RS Pro 2 (pig_chivalrous, Android 9) sent one event at
     * boot from com.android.newsettings/CellView, a view and no activity, while not one window was
     * on the black screen; counted, it held the locked-boot start back for good (issue #1391, the
     * reporter's 2.1 log).
     */
    private fun isScreenEvent(event: AccessibilityEvent): Boolean {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return false
        val pkg = event.packageName?.toString() ?: return false
        val cls = event.className?.toString() ?: return false
        if (cls.contains("Dialog", ignoreCase = true) || cls.endsWith("FallbackHome")) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return isActivity(pkg, cls)
        val flags = PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE
        return runCatching { packageManager.getActivityInfo(android.content.ComponentName(pkg, cls), flags) }.isSuccess
    }

    private fun isActivity(pkg: String, cls: String): Boolean = activityCache.getOrPut(pkg to cls) {
        runCatching { packageManager.getActivityInfo(android.content.ComponentName(pkg, cls), 0) }.isSuccess
    }

    /**
     * Jamdeo's GlobalPanel: a window of the launcher's process that is no activity of it. The
     * Android 5.1 event named a RelativeLayout (issue #808); on Android 6 the panel's root view
     * class was not in the report (#1505), so any view that is no activity or dialog counts.
     */
    private fun isJamdeoPanel(cls: String): Boolean =
        cls == "android.widget.RelativeLayout" ||
            (Build.VERSION.SDK_INT == Build.VERSION_CODES.M && !isActivity(JAMDEO_LAUNCHER, cls) && !cls.contains("Dialog"))

    /** True for packages with a launcher entry, i.e. apps rather than system overlays and dialogs. */
    private fun isApp(pkg: String): Boolean =
        packageManager.getLeanbackLaunchIntentForPackage(pkg) != null || packageManager.getLaunchIntentForPackage(pkg) != null

    /** Settings' FallbackHome (one of fallbackHomes, named so), not the setup wizard's; see onAccessibilityEvent. */
    private fun isFallbackHomeScreen(pkg: String, cls: String): Boolean =
        cls.endsWith(".FallbackHome") && (pkg to cls) in fallbackHomes && GuardSetup.isUserUnlocked(this)

    private fun isDefaultHome(): Boolean =
        (if (resolvedHomeCached) cachedResolvedHome else resolvedHome()) == packageName

    /**
     * What the wide query alone (MAIN + HOME, no DEFAULT) hands Home to. No flag here: a preferred
     * record written without CATEGORY_DEFAULT answers this one while the DEFAULT query falls to the
     * chooser, which is the state the start of onAccessibilityEvent's chooser block checks for.
     */
    private fun wideResolvedHome(): String? =
        packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            0,
        )?.activityInfo?.packageName

    private fun resolvedHome(): String? =
        packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName

    /**
     * The stock launcher list is read again when a package is enabled, disabled, installed or
     * removed. Read only at bind and unlock, it went stale: a guard bound while PatchWall was
     * disabled kept ignoring it after `pm enable`, so Home stayed on PatchWall until a reboot
     * (Xiaomi MiTV-MFTR0, OS3.0.101, issue #901). One update sends several broadcasts, so they
     * are folded into one read.
     */
    private val refreshHomesAfterPackageChange = Runnable {
        activityCache.clear()
        KidsWatch.clearAppCache()
        refreshStockHomes()
    }

    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            handler.removeCallbacks(refreshHomesAfterPackageChange)
            handler.postDelayed(refreshHomesAfterPackageChange, PACKAGE_SETTLE_MS)
        }
    }

    private fun refreshStockHomes() {
        val standard = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        // Coocaa's launcher (Skyworth 9H89_G91 and 9S60_G60, Android 8) declares only private
        // categories such as android.intent.category.HOME.CC; the firmware starts it by component
        // (issues #69, #73). Coocaa 8R134_P6E (RTD2885N, Android 11) uses
        // smartdevice.intent.category.LITE_HOME instead (issue #122). Every MAIN activity is
        // listed so their filters can be read.
        val vendor = runCatching {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN), PackageManager.GET_RESOLVED_FILTER)
                .filter { ri -> ri.filter?.categoriesIterator()?.asSequence()?.any(Companion::isVendorHomeCategory) == true }
        }.getOrDefault(emptyList())
        // The TV player is where inputs play, even where it also declares a Home filter: TCL
        // 85G60E (Android 11) lists com.tcl.tv as a Home next to com.tcl.cyberui, and every input
        // switch, from Aerial or the remote, was taken back at once (issue #223). It stays one
        // only where it is the Home the system resolves.
        val resolved = resolvedHome().also {
            cachedResolvedHome = it
            resolvedHomeCached = true
        }
        fallbackHomes = runCatching {
            packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                .filter { it.priority < 0 && it.activityInfo.packageName != packageName }
                .filter { it.activityInfo.name != LOW_PRIORITY_HOMES[it.activityInfo.packageName] }
                .map { it.activityInfo.packageName to it.activityInfo.name }.toSet()
        }.getOrDefault(emptySet())
        val homes = (standard + vendor)
            // Negative priority entries are fallbacks shown only while nothing else can be Home,
            // except the ones a firmware does start.
            .filter { it.activityInfo.packageName != packageName }
            .filter { it.priority >= 0 || it.activityInfo.name == LOW_PRIORITY_HOMES[it.activityInfo.packageName] }
            .filter { it.activityInfo.packageName !in INPUT_PLAYERS || it.activityInfo.packageName == resolved }
            // JMGO's TV app as well, beside JMGO's own launcher: its MainActivity only passes the input
            // on to TvActivity there (H931, MT5889, Android 11, issue #2130, the reporter's list of
            // Homes). Without that launcher it stays one, as on S60, where nobody has looked.
            .filter { ri ->
                ri.activityInfo.packageName != JMGO_TV || resolved == JMGO_TV ||
                    standard.none { it.activityInfo.packageName == JMGO_LAUNCHER }
            }
            .filter { it.activityInfo.packageName !in NOT_LAUNCHERS }
            // A setup a firmware update puts in front of Home until it has been gone through is
            // not a launcher: kept away, it can never finish. Sony's upgrade setup after S158 /
            // S159 is a Home at priority 6 (BRAVIA VH21, Android 12, issue #1916: the guard kept
            // it away); there, and on a VH1 updated the same day (#1917), the remote's input and
            // settings keys did nothing and no HDMI input opened until the stock launcher was put
            // back. Likely Sony holding those back until the setup is done; not tried on a Sony.
            // Launchers sit at priority 0.
            .filter { !isSetup(it) }
            // An app the viewer installed that declares Home too, but that Home does not resolve
            // to, only comes up when the viewer opens it: Pegasus Frontend's one activity carries
            // LAUNCHER, LEANBACK_LAUNCHER and HOME, and every time it was opened from Aerial the
            // guard took it for a launcher and brought Aerial back over it (Mi TV 4A, Android 6,
            // issue #1136). Firmware launchers are system apps; one installed and made the
            // default Home stays a stock home.
            .filter {
                (it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    it.activityInfo.packageName == resolved
            }
            .groupBy({ it.activityInfo.packageName }, { it.activityInfo.name })
            .mapValues { it.value.toSet() }
        // Some launchers register Home on a trampoline that starts the screen actually shown, which
        // declares no Home filter itself: LeTV's ExternalJumpActivity opens ui.activity.Launcher
        // (LeTV Zero65 Pro, eUI 8.2, Android 6; reported with a local build in issue #121).
        var next = homes.mapValues { (pkg, classes) ->
            classes + HOME_SCREENS_BEHIND_TRAMPOLINES[pkg].orEmpty().filter { isActivity(pkg, it) }
        }
        // Added to what the package's filters gave, never in place of it: Tianci's movieplatform
        // declares HOME.CC on another activity than the one the firmware shows.
        val unfiltered = FIRMWARE_HOMES_WITHOUT_FILTER.mapValues { (pkg, classes) ->
            classes.filter { isActivity(pkg, it) }.toSet()
        }.filterValues { it.isNotEmpty() }
        next = (next.keys + unfiltered.keys).associateWith {
            next[it].orEmpty() + unfiltered[it].orEmpty()
        }
        // Tianci / Coocaa: the launcher the firmware names in persist.service.homepage.* first for
        // its package, so the 原桌面 tile opens that one and not another activity of the package
        // (Skyworth 8R734_A7HP: the AI launcher com.coocaa.aigc.home.home.rootpage.HomeActivity, in
        // com.tianci.movieplatform, declares no Home; that package's HOME.CC is the older UI).
        CoocaaHome.launcher(this)?.takeIf { isActivity(it.packageName, it.className) }?.let { own ->
            next = next + (own.packageName to (setOf(own.className) + next[own.packageName].orEmpty()))
        }
        // And the screen of the mode it is in (elder, kids), which the Home key opens instead.
        CoocaaHome.modeScreen(this)?.takeIf { isActivity(it.packageName, it.className) }?.let { mode ->
            next = next + (mode.packageName to (next[mode.packageName].orEmpty() + mode.className))
        }
        stockHomes = next
        // Kept in the companion: a tile pressed while the guard is unbound still has to be
        // recognised as the stock launcher (see knownStockHomes).
        knownStockHomes = next
    }

    /**
     * Brings Aerial's one task to the front ([MainActivity.bringBackIntent]). No CATEGORY_HOME on
     * firmwares where Aerial is not the system Home: there that category made the system open a
     * second, home-type task with a fresh MainActivity every time, which lost the focused tile
     * (Xiaomi MiTV-MFTR0, 1.11). Where Aerial is the system Home it is a Home intent, see there.
     */
    /** When goHome last started Aerial. */
    private var broughtBackAt = Long.MIN_VALUE / 2

    /** The stock launcher's home screen came up just after Aerial was brought back; is it still there? */
    private val stockHomeRecheck: Runnable = Runnable {
        // Whether Aerial is in front, from Aerial itself: the window changes of the two starts can
        // arrive in either order, and Aerial's came last with PatchWall on top (MiTV-MFTR0).
        if (aerialResumed || SystemClock.uptimeMillis() < allowStockUntil) return@Runnable
        val since = SystemClock.uptimeMillis() - broughtBackAt
        if (since < 1_000) return@Runnable
        // Unless the viewer has opened an app since. Not a window of SystemUI or another package
        // with nothing to launch: the recent apps Home opened went away under the stock launcher
        // and sent the last window change, and the stock launcher stayed (NVIDIA SHIELD,
        // Android 11, issue #1798: RecentsTvActivity, then tvlauncher, then a SystemUI event).
        val front = lastWindow?.first
        if (front != null && front != packageName && front !in stockHomes && isApp(front)) return@Runnable
        // Or unless Aerial, brought back, has opened what the TV starts on since: an input's player
        // has no launcher entry, and the guard saw no window of it, so the check above passed it
        // by and Aerial covered HDMI 1 1.3 s after opening it on a wake (FFALCON T966D5, Android
        // 14, issue #2088, the reporter's log). A stock launcher that comes over the input after
        // this is answered where its window is seen (bootTargetCovered).
        if (hasBootSource() && BootOpen.openedWithin(this, since)) {
            DiagLog.i("guard: the stock launcher came back just after Aerial did, but what the TV starts on was opened since; leaving it")
            return@Runnable
        }
        // Up to Android 11, a Home the system handled itself holds app starts back for 5 s, and the
        // start is still to come (TCL MT5879): look once more after that rather than start twice.
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.R && aerialResumedAt < broughtBackAt && since < APP_SWITCH_HOLD_MS) {
            handler.postDelayed(stockHomeRecheck, APP_SWITCH_HOLD_MS - since)
            return@Runnable
        }
        Log.i(TAG, "the stock launcher came back just after Aerial did; bringing Aerial back again")
        goHome()
    }

    /**
     * Xiaomi from Android 12: Aerial in front filters no keys either, and Home there is answered
     * when Aerial pauses for it. The filter took Home before the system saw it, so PatchWall never
     * came up (1.42), but Xiaomi then made no repeats for a held volume key: the filter drops a key
     * the firmware has already acted on, and repeats are made only after it (MiTV-MFTR0, Android 14,
     * issue #632). Unfiltered, Home starts PatchWall and pauses Aerial 30-80 ms after the key comes
     * up, before PatchWall's task is put over Aerial's; starting Aerial again right then kept
     * PatchWall from the screen in five presses out of five, and Aerial was back in 120-290 ms.
     * Waiting for PatchWall's window instead showed it for 220-370 ms. A timer after the "homekey"
     * broadcast is no good: one that fires before PatchWall starts leaves PatchWall on top.
     * An overlay hiding the bounce is no good either: Xiaomi force-stopped Aerial whenever one was
     * up as PatchWall came. Up to Android 11 Home holds app starts back for five seconds, so the
     * filter stays there (MiTV-MFTP0, issue #460).
     */
    private val backOnPause by lazy {
        Build.VERSION.SDK_INT > Build.VERSION_CODES.R &&
            runCatching { packageManager.getPackageInfo("com.mitv.tvhome", 0) }.isSuccess
    }

    /** When a "homekey" broadcast came with Aerial in front; see backOnPause. */
    private var homeInAerialAt = Long.MIN_VALUE / 2

    /** The Home before it, for a second press: the recent apps once Aerial is back. */
    private var lastHomeInAerialAt = Long.MIN_VALUE / 2
    private var recentsWhenBackAt = Long.MIN_VALUE / 2

    /**
     * Also just after Aerial was brought back for the press before, still on its way to the front:
     * a quick second press pauses it again. Pressed twice, Home opens the recent apps, as the
     * filter did here up to 1.52 (issue #335); MiTV-MFTR0 has no double press of its own, and
     * holding Home is still Xiaomi's task center. Timed by the broadcasts, which come later than
     * the keys while Aerial is on its way back: presses 120 ms apart came 350 ms apart or more.
     */
    private fun noteHomeInAerial() {
        val now = SystemClock.uptimeMillis()
        if (!aerialResumed && now - broughtBackAt > 1_000) return
        if (now - lastHomeInAerialAt < DOUBLE_HOME_BROADCAST_MS) {
            lastHomeInAerialAt = Long.MIN_VALUE / 2
            recentsWhenBackAt = now
            Log.i(TAG, "Home pressed twice; recent apps once Aerial is back")
        } else {
            lastHomeInAerialAt = now
        }
        homeInAerialAt = now
    }

    private fun pressHomeForStock(): Boolean {
        ownHomeAt = SystemClock.uptimeMillis()
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun goHome(woke: Boolean = false, reopenBoot: Boolean = false) {
        if (!GuardSetup.isUserUnlocked(this)) return
        // Starting an activity can light the screen: on OPPO K9 the TV came back on by itself a few
        // seconds into standby (issue #22). The screen-on check takes over at wake instead.
        if (getSystemService<PowerManager>()?.isInteractive == false) {
            Log.i(TAG, "screen off; leaving Home to the screen-on check")
            return
        }
        // ColorOS TV's quick standby keeps Android awake behind a black screen and shows the stock
        // launcher on the way down; starting Aerial then lit the TV again (OPPO S1 OPPOCNM950,
        // Android 9, found by a user in issue #22). Only that setting tells.
        if (runCatching { Settings.Global.getString(contentResolver, "tv_power_mode") }.getOrNull() == "QUICK") {
            Log.i(TAG, "quick standby; leaving Home alone")
            return
        }
        broughtBackAt = SystemClock.uptimeMillis()
        // Every way back comes through here, and most said why only in logcat: a LeTV X4-55M (eUI,
        // Android 6, issue #2187) came back over an input 2 s after "leaving it", with logcat gone
        // by the time anyone looked.
        // Seen by CLOSE_SYSTEM_DIALOGS only: newer TVs send none, and a filtered key has its own line.
        val homeAgo = broughtBackAt - homePressedAt
        DiagLog.i("guard: starting Aerial's Home over ${lastWindow?.let { "${it.first}/${it.second}" } ?: "an unknown front"}, " +
            if (homeAgo in 0..60_000) "Home pressed $homeAgo ms ago" else "no Home press seen")
        runCatching {
            val intent = MainActivity.bringBackIntent(this).putExtra(MainActivity.EXTRA_WOKE, woke)
                .putExtra(MainActivity.EXTRA_REOPEN_BOOT, reopenBoot)
            if (!startPastHomeHold(intent)) startActivity(intent)
        }.onFailure { Log.w(TAG, "could not bring Aerial Home to the front", it) }
    }

    /**
     * Android 5 to 8.1 hold an app's activity starts for 5 s after a Home the system handled
     * (stopAppSwitches). A PendingIntent is sent by the system there, which may switch apps, so
     * it is not held: Home from the Mi Home app's remote reaches PatchWall without the key filter,
     * and Aerial came back after 5 s; sent this way, 0.25 s (Mi TV 4, Android 6.0.1, tried by the
     * reporter, issue #933). Android 9 counts the app that sends it instead.
     */
    private fun startPastHomeHold(intent: Intent): Boolean {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.O_MR1) return false
        val flags = PendingIntent.FLAG_CANCEL_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        return runCatching { PendingIntent.getActivity(this, BRING_BACK_REQUEST, intent, flags).send() }
            .onFailure { Log.w(TAG, "bringing Aerial back through a PendingIntent failed; starting it directly", it) }
            .isSuccess
    }

    companion object {
        private const val TAG = "AerialGuard"
        private const val BRING_BACK_REQUEST = 933
        private const val BOOT_WINDOW_MS = 3 * 60 * 1000L

        /** How recently the stock launcher must have come up for a new process to count as stopped over it (issue #1276). */
        private const val STOPPED_OVER_STOCK_MS = 2 * 60 * 1000L
        private const val UNLOCK_POLL_MS = 2_000L
        private const val UNLOCK_POLL_FOR_MS = 10 * 60 * 1000L
        /** Consecutive readings before bringing Aerial back; see unlockPoll. */
        private const val BOOT_BLACK_STALLS = 2
        private const val HOME_KEY_CHECK_MS = 1500L
        /**
         * How long after what the TV starts on was opened the stock launcher may still come over it
         * and be answered by opening that again. 24.3 s on MiTV4-ANSM0 (Android 6.0.1, firmware
         * 22.10.20.3352, issue #963), 38.4 s in that boot when the guard's process was started again
         * and usage stats still had the launcher's move to the front from before the target opened.
         * Slower TVs come later: 30 s left little room.
         */
        private const val BOOT_TARGET_COVER_MS = 60_000L
        /** The same after a wake, outside the boot window; see bootTargetCovered. */
        private const val WAKE_TARGET_COVER_MS = 15_000L
        /** A Home press this recently is the viewer leaving what the TV starts on; see bootTargetCovered. */
        private const val HOME_LEFT_MS = 5_000L
        private const val SETTLE_MS = 1500L
        private const val BOOT_STOCK_CAP_MS = 20_000L
        /** How long the stock launcher's own start may show the firmware's SystemUI; see visitStillOpening. */
        private const val STOCK_OPENING_MS = 2_000L
        private const val WAKE_WINDOW_MS = 15_000L
        /** How long after ADB is switched off to decide whose doing it was; see adbCheck. */
        private const val ADB_DECIDE_DELAY_MS = 2_000L

        /** Home in front this long before ADB went off: not switched off on the way out of settings. */
        private const val ADB_LEFT_SETTINGS_MS = 3_000L
        /** How far back systemAwakeFor looks for the screen going on or off. */
        private const val SCREEN_EVENT_LOOKBACK_MS = 10 * 60_000L
        // UsageEvents.Event.SCREEN_INTERACTIVE / SCREEN_NON_INTERACTIVE, Android 9.
        private const val SCREEN_INTERACTIVE = 15
        private const val SCREEN_NON_INTERACTIVE = 16
        /** How often and how many times to look for the chooser a wake leaves in front; see closeChooserAfterWake. */
        private const val WAKE_CHOOSER_RECHECK_MS = 1_000L
        private const val WAKE_CHOOSER_RECHECKS = 15
        /** How recently Aerial must have been in front for the chooser to be the wake's own; see closeChooserAfterWake. */
        private const val WAKE_CHOOSER_MS = 60_000L
        private val BOOT_RECHECKS_MS = listOf(30_000L, 45_000L)
        private const val COVERED_UNSEEN_MS = 3_000L
        private const val COVER_RECHECK_MS = 3_500L
        private const val NO_SIGNAL_RECHECK_MS = 5_000L
        private const val DEAF_AFTER_MS = 20_000L
        /** How long Home with no front seen yet waits for a window change; see homeKey. */
        private const val UNKNOWN_FRONT_HOME_MS = 400L
        /** See watchUnseenApp. */
        private const val UNSEEN_APP_POLL_MS = 2_000L
        /** The idle dream re-checks at this pace; see idleDreamCheck. */
        private const val IDLE_DREAM_POLL_MS = 30_000L
        /** Apps that show what another device casts; a dream over them hides the cast (issue #333). */
        private val castFronts = setOf(
            "com.xiaomi.miplay", "com.xiaomi.mitv.smartshare", "com.duokan.airkan.tvbox",
            "com.xiaomi.wfdsinkhelperservice",
        )
        private const val UNSEEN_APP_WATCH_MS = 2 * 60_000L
        /** How long a stock launcher's window change may take to arrive after Home (see frontAfterHome). */
        private const val FRONT_AFTER_HOME_MS = 1_500L
        /** How often usage stats are read after Home once the guard has been found deaf. */
        private const val DEAF_LOOK_MS = 150L
        /** How recently PatchWall must have come to the front, and how often and how long to look; see uiBoostChanged. */
        private const val STOCK_HOME_FRONT_MS = 2_000L
        private const val STOCK_HOME_LOOK_MS = 20L
        private const val STOCK_HOME_LOOK_FOR_MS = 600L
        /** Usage stats' times and the boost's are the same clock read in two processes. */
        private const val STOCK_HOME_SLACK_MS = 100L
        /** Xiaomi's UI boost; see uiBoostChanged. */
        private const val UI_BOOST = "mitv_fast_cur_anim_scale"
        /** MediaTek's MonitorActivityController setting; see watchRunningPackage. */
        private const val RUNNING_PACKAGE = "running_package_name"
        private const val XGIMI_FRAMEWORK = "com.xgimi.xgimiframeworkui"
        /** Linux input codes of a remote's Home key: KEY_HOME and KEY_HOMEPAGE; see isStrayHome. */
        private const val SCAN_KEY_HOME = 102
        private const val SCAN_KEY_HOMEPAGE = 172

        /**
         * See aerialCoveredUnseen: Aerial's Home, resumed at [resumedAt] after the guard's last
         * bring-back at [broughtBackAt], was paused within moments at [pausedAt]. [usageFront] is
         * the app usage stats name in front (not Aerial), null when they cannot be read or name none;
         * [stockHomePackages] the stock launchers. The timing alone decides only when usage stats name
         * nothing; when they name an app outside the stock launchers, that app is what covered Home and
         * it is left in front. Sony BRAVIA VH2 (Android 12): an HDMI-CEC wake opened com.sony.dtv.tvx,
         * the TV player, 1.5 s after Aerial's Home showed; taken for a cover, the input was closed. Any
         * activity of a stock launcher's package still counts, as its start-up advert is no Home activity.
         */
        internal fun coveredUnseen(
            resumedAt: Long,
            pausedAt: Long,
            broughtBackAt: Long,
            usageFront: Pair<String, String>?,
            stockHomePackages: Set<String>,
        ): Boolean {
            if (usageFront != null && usageFront.first !in stockHomePackages) return false
            return resumedAt >= broughtBackAt && pausedAt - resumedAt in 0 until COVERED_UNSEEN_MS
        }

        /** See isStrayHome; [lettered] is a keyboard with letters. */
        internal fun strayHome(keyCode: Int, scanCode: Int, lettered: Boolean): Boolean = when (keyCode) {
            KeyEvent.KEYCODE_MOVE_HOME -> scanCode == SCAN_KEY_HOME && !lettered
            KeyEvent.KEYCODE_UNKNOWN -> scanCode == SCAN_KEY_HOME || scanCode == SCAN_KEY_HOMEPAGE
            else -> false
        }

        /** The system's chooser asking which Home to use: XGIMI's own, or Android's (see takeOver). */
        internal fun isHomeChooser(pkg: String, cls: String): Boolean =
            (pkg == XGIMI_FRAMEWORK && cls.endsWith(".resolver.ResolverActivity")) ||
                (pkg == "android" && cls == "com.android.internal.app.ResolverActivity")
        private const val JMGO_TV = "com.jmgo.tv"
        private const val JMGO_LAUNCHER = "com.jmgo.launcher"

        /**
         * JMGO's pages that play an input: AmlogicTvActivity on S60 (#1348), TvActivity on the MediaTek
         * H931. There com.jmgo.hippo stops Aerial every minute or so, and each guard started anew took
         * the player for a launcher and pulled Aerial over the input (issue #2130).
         */
        internal fun isJmgoPlayer(pkg: String, cls: String): Boolean =
            pkg == JMGO_TV && (cls.endsWith(".AmlogicTvActivity") || cls.endsWith(".TvActivity"))

        private const val FOREGROUND_POLL_MS = 1_000L
        private const val FOREGROUND_LOOKBACK_MS = 10_000L
        /** How far back to look for the front when no window has been seen; see frontByUsage. */
        private const val UNKNOWN_FRONT_LOOKBACK_MS = 6 * 60 * 60 * 1000L
        private const val DOUBLE_HOME_MS = 400L
        private const val STOCK_VISIT_MS = 60 * 60 * 1000L
        /** Android's hold on app starts after Home (stopAppSwitches), with a margin. */
        private const val APP_SWITCH_HOLD_MS = 5_500L
        private const val PACKAGE_SETTLE_MS = 1000L
        private const val ACTIVITY_SETTLE_MS = 1000L
        private const val PATCHWALL = "com.mitv.tvhome"
        /**
         * PatchWall's boot cover, which comes up over Aerial some 20 s into a boot and is no home
         * activity. Taken over from usage stats in the boot window, at the next poll instead of at
         * the boot recheck: 19.7 s of it before, 1.0 s with this (MiTV4 pulpfiction, Android 6.0.1;
         * the class is the one usage stats record at every boot there).
         */
        private const val PATCHWALL_BOOT = "com.mitv.tvhome.BootActivity"
        /** Hisense VIDAA's launcher, invisible to window changes; see foregroundCheck. */
        private const val VIDAA_LAUNCHER = "com.jamdeo.tv.vod"

        /** Stock launchers that come to the front with no window change; see foregroundCheck. */
        private val INVISIBLE_LAUNCHERS = setOf(VIDAA_LAUNCHER, "com.ktcp.launcher")
        /** Actions the firmware's own task centre answers, tried in order before SystemUI's recents. */
        private const val JAMDEO_LAUNCHER = "com.jamdeo.launcher"
        private const val TCL_TASK_CENTRE ="com.tcl.action.OPEN_GLOBAL_HISTORY"
        /** How long after that broadcast TCL's launcher coming up is its task manager (1 s seen, #1402). */
        private const val TCL_TASK_CENTRE_MS = 4_000L
        /** How long a Home press may stay down and keep the filter on for its lift; a lost lift ends it. */
        private const val HOME_DOWN_KEEP_MS = 10_000L
        private const val AFTER_UPDATE_MS = 1_500L
        private const val DANGBEI_STR_SHUTDOWN = "com.dangbei.action.STR_SHUTDOWN"
        private val TASK_CENTRE_ACTIONS = listOf("com.dangbei.recentstask.action.SHOW_RECENTS_FOR_USER")
        private val TASK_CENTRE_ACTIVITIES = listOf(
            // Tencent Aurora 5S / Skyworth A4141 (Amlogic, issue #1463).
            ComponentName("com.skyworthdigital.recentsmanager", "com.skyworthdigital.recentsmanager.RecentTaskActivity"),
            // Not Dangbei's ChildRecentActivity: on the DBX5 Ultra (mt5879, Android 11) it is the
            // watch history, not the running apps (issue #1525, the reporter's retest of 1.97).
        )
        private const val VOLUME_REPEAT_MAX_MS = 8_000L
        private const val HOME_PAUSE_MS = 400L
        /** "homekey" came 350 ms or more after the key while Aerial was busy (see noteHomeInAerial). */
        private const val OWN_HOME_MS = 1_500L
        private const val DOUBLE_HOME_BROADCAST_MS = 600L
        private val VOLUME_KEYS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)

        /** When the filter last saw each volume key come up (event time); see volumeKeyCameUp. */
        private val volumeUps = java.util.concurrent.ConcurrentHashMap<Int, Long>()

        /**
         * Whether the volume key of a press that went down at [downTime] has come up at the filter.
         * On Coocaa with the filter on, the lift never reached Aerial's window, and Android went on
         * repeating the press there every 50 ms until another key came, each repeat a volume step
         * (8R134_A7D and 8R145_P3DM on Realtek RTD2885N, Android 11; 8A002_A3 on T963, Android 9;
         * issues #937 #1091 #1058, Aerial's own key log in each). MainActivity drops such repeats.
         */
        fun volumeKeyCameUp(keyCode: Int, downTime: Long): Boolean = (volumeUps[keyCode] ?: Long.MIN_VALUE) >= downTime

        /** When the filter last saw a volume press go down (down time); see volumePressOver. */
        @Volatile
        private var lastVolumeDown = Long.MIN_VALUE

        /**
         * Whether a volume press that went down at [downTime] is over at the filter: a newer volume
         * press went down there, or the firmware's lifts never reach it (see [volumeLiftUnseen]).
         * Android repeats a press passed on whose lift never came until another key reaches it, and
         * a press the guard keeps is none: Skyworth 8R134_A7D (RTD2885N, Android 11) with 1.78 sent
         * VOLUME_UP #120 to #152 to Aerial's window every 50 ms while the guard kept three newer
         * presses (issue #937, the reporter's log); every repeat there was a volume step.
         */
        fun volumePressOver(context: Context, downTime: Long): Boolean =
            lastVolumeDown > downTime || volumeLiftUnseen(context)

        /**
         * A mouse or gamepad in while the filter was on: since when, in which boot, and the
         * process that saw it. If the guard is bound again in a new process in the same boot
         * (system_server restarted, the kernel did not) and that process left no exit record, the
         * system went down under it, and from then on a mouse or a gamepad stops the filter on this
         * firmware build; see updateKeyFilter. The keys keep 1.75's "mouse" names so a TV that
         * learned it then keeps it.
         */
        private const val KEY_MOUSE_FILTER_AT = "guard_mouse_filter_at"
        private const val KEY_MOUSE_FILTER_BOOT = "guard_mouse_filter_boot"
        private const val KEY_MOUSE_FILTER_BOOT_ID = "guard_mouse_filter_boot_id"
        private const val KEY_MOUSE_FILTER_ELAPSED = "guard_mouse_filter_elapsed"
        private const val KEY_MOUSE_FILTER_PID = "guard_mouse_filter_pid"
        private const val KEY_MOUSE_DOWNED_SYSTEM = "guard_mouse_downed_system"
        private const val MOUSE_CRASH_MS = 180_000L
        private const val MOTION_NOTE_GRACE_MS = 15_000L
        @Volatile
        private var mouseDownedSystem: Boolean? = null

        private fun bootStartedAt() = System.currentTimeMillis() - SystemClock.elapsedRealtime()

        // Credential storage: nothing is read or written before the unlock (Direct Boot).
        private fun mouseDownedSystem(context: Context): Boolean = mouseDownedSystem
            ?: if (!GuardSetup.isUserUnlocked(context)) false else (context.getSharedPreferences("system", Context.MODE_PRIVATE).getString(KEY_MOUSE_DOWNED_SYSTEM, null) == Build.FINGERPRINT)
                .also { mouseDownedSystem = it }

        /** Writes the note; returns its time, or 0 when nothing was written. */
        private fun noteMotionWithFilter(context: Context): Long {
            if (!GuardSetup.isUserUnlocked(context) || mouseDownedSystem(context)) return 0L
            val prefs = context.getSharedPreferences("system", Context.MODE_PRIVATE)
            val at = System.currentTimeMillis()
            val edit = prefs.edit().putLong(KEY_MOUSE_FILTER_AT, at).putLong(KEY_MOUSE_FILTER_BOOT, bootStartedAt())
                .putLong(KEY_MOUSE_FILTER_ELAPSED, SystemClock.elapsedRealtime())
                .putInt(KEY_MOUSE_FILTER_PID, Process.myPid())
            if (BootOpen.BOOT_ID != null) edit.putString(KEY_MOUSE_FILTER_BOOT_ID, BootOpen.BOOT_ID)
            edit.commit()
            return at
        }

        /** Removes the note written at [at], and not a newer one. */
        private fun clearMotionNote(context: Context, at: Long, sync: Boolean = false) {
            if (at == 0L || !GuardSetup.isUserUnlocked(context)) return
            val prefs = context.getSharedPreferences("system", Context.MODE_PRIVATE)
            if (prefs.getLong(KEY_MOUSE_FILTER_AT, 0L) == at) {
                val edit = prefs.edit().remove(KEY_MOUSE_FILTER_AT).remove(KEY_MOUSE_FILTER_BOOT)
                    .remove(KEY_MOUSE_FILTER_BOOT_ID).remove(KEY_MOUSE_FILTER_ELAPSED).remove(KEY_MOUSE_FILTER_PID)
                if (sync) edit.commit() else edit.apply()
            }
        }

        private fun checkMotionWithFilter(context: Context) {
            if (!GuardSetup.isUserUnlocked(context)) return
            val prefs = context.getSharedPreferences("system", Context.MODE_PRIVATE)
            val at = prefs.getLong(KEY_MOUSE_FILTER_AT, 0L)
            if (at == 0L) return
            val pid = prefs.getInt(KEY_MOUSE_FILTER_PID, 0)
            // This process's own note, from a guard bound before in it: nothing went down.
            if (pid == Process.myPid()) return
            val boot = prefs.getLong(KEY_MOUSE_FILTER_BOOT, 0L)
            val bootId = prefs.getString(KEY_MOUSE_FILTER_BOOT_ID, null)
            val notedElapsed = prefs.getLong(KEY_MOUSE_FILTER_ELAPSED, -1L)
            val edit = prefs.edit().remove(KEY_MOUSE_FILTER_AT).remove(KEY_MOUSE_FILTER_BOOT)
                .remove(KEY_MOUSE_FILTER_BOOT_ID).remove(KEY_MOUSE_FILTER_ELAPSED).remove(KEY_MOUSE_FILTER_PID)
            val nowBoot = bootStartedAt()
            val clockSteady = kotlin.math.abs(nowBoot - boot) < 10_000
            val sameBoot = if (bootId != null && BootOpen.BOOT_ID != null) bootId == BootOpen.BOOT_ID else clockSteady
            val since = if (notedElapsed >= 0L && sameBoot) SystemClock.elapsedRealtime() - notedElapsed else System.currentTimeMillis() - at
            val newProcess = Build.VERSION.SDK_INT >= 24 && (
                if (notedElapsed >= 0L && sameBoot) Process.getStartElapsedRealtime() > notedElapsed
                else nowBoot + Process.getStartElapsedRealtime() > at
            )
            // Android 11+ keeps a record of how each process ended: killed, crashed, force-stopped
            // (USER_REQUESTED for `am force-stop` and Aerial's own updates), low memory. A process
            // that went down with system_server has none: the two Aerial processes the T966D5 took
            // down on 2026-12-04 left no record, while the MT5879's force-stops (Android 11) did.
            // The record's reason and description, "" for none; null where there are no records.
            // Records outlive reboots, and a process started at boot often gets the same pid as one
            // the boot before: only a record from this boot is the noted process's.
            val exit: String? = if (Build.VERSION.SDK_INT >= 30 && pid != 0) {
                runCatching {
                    val uptime = SystemClock.elapsedRealtime()
                    context.getSystemService<ActivityManager>()?.getHistoricalProcessExitReasons(context.packageName, pid, 0)
                        ?.let { list ->
                            list.firstOrNull {
                                it.timestamp >= nowBoot - 10_000 ||
                                    (!clockSteady && it.timestamp in (boot - 10_000)..(boot + uptime + 10_000))
                            }?.let { "reason ${it.reason} ${it.description.orEmpty()}".trim() } ?: ""
                        }
                }.getOrNull()
            } else null
            if (GamepadDevices.motionDownedSystem(since, MOUSE_CRASH_MS, sameBoot, newProcess, exit?.isNotEmpty())) {
                mouseDownedSystem = true
                edit.putString(KEY_MOUSE_DOWNED_SYSTEM, Build.FINGERPRINT)
                val how = if (exit != null) "process $pid left no exit record" else "Aerial died ${since / 1000} s after it connected"
                Log.w(TAG, "the system went down with a mouse or gamepad in and keys filtered ($how); a mouse or gamepad stops the filter from now on")
                DiagLog.i("guard: the system went down with a mouse or gamepad in and keys filtered ($how); a mouse or gamepad stops the filter from now on")
            } else if (!exit.isNullOrEmpty() && sameBoot) {
                DiagLog.i("guard: process $pid ended by itself with a mouse or gamepad in ($exit), not counted")
            }
            edit.apply()
        }

        /**
         * Forgets that a mouse or gamepad took the system down on this firmware: for a TV where
         * something else restarted it while one was in, or a test that killed Aerial. The next
         * real restart teaches it again.
         */
        fun forgetMotionCrash(context: Context): Boolean {
            if (!GuardSetup.isUserUnlocked(context)) return false
            context.getSharedPreferences("system", Context.MODE_PRIVATE).edit().remove(KEY_MOUSE_DOWNED_SYSTEM)
                .remove(KEY_MOUSE_FILTER_AT).remove(KEY_MOUSE_FILTER_BOOT)
                .remove(KEY_MOUSE_FILTER_BOOT_ID).remove(KEY_MOUSE_FILTER_ELAPSED).remove(KEY_MOUSE_FILTER_PID).commit()
            mouseDownedSystem = false
            FilterCrash.forget(context)
            DiagLog.i("guard: forgot that a mouse, a gamepad or the key filter took the system down")
            instance?.let { s -> s.handler.post { s.motionNoteAt = 0L; s.updateKeyFilter(); s.keepMotionNote(connected = false) } }
            return true
        }

        /**
         * Firmwares where a volume key's lift never reaches the filter, while its press does. Passed
         * on, the press reached a second volume path in the firmware that then waited for a lift
         * that never came and repeated the key every 50 ms until another key: one press ran the
         * volume to 0 or 100. The firmware has already acted on the press before the filter there,
         * so from the first press passed on with no lift before the next, no volume press is passed
         * on again on this firmware. Seen in the reporters' logs: Skyworth 4T834_Z22S (MT9638,
         * Android 10; the guard logged downs and no ups, issue #937) and Coocaa C10 projector
         * (3H352_C10, Hi3751, Android 9; DOWN on VolServer's Local and Broadcast paths, UP on Local
         * only, issue #1113); also #1058 #1091. Kept per firmware build.
         */
        private const val KEY_VOLUME_LIFT_UNSEEN = "guard_volume_lift_unseen"
        private const val VOLUME_UNMOVED_MS = 300L
        private const val VOLUME_LIFT_WAIT_MS = 1_000L
        @Volatile
        private var volumeLiftUnseen: Boolean? = null

        private fun volumeLiftUnseen(context: Context): Boolean = volumeLiftUnseen
            ?: if (!GuardSetup.isUserUnlocked(context)) false else (context.getSharedPreferences("system", Context.MODE_PRIVATE).getString(KEY_VOLUME_LIFT_UNSEEN, null) == Build.FINGERPRINT)
                .also { volumeLiftUnseen = it }

        private fun noteVolumeLiftUnseen(context: Context) {
            if (!GuardSetup.isUserUnlocked(context) || volumeLiftUnseen(context)) return
            volumeLiftUnseen = true
            Log.i(TAG, "a volume press passed on never came up at the filter; no volume press is passed on from now on")
            DiagLog.i("guard: a volume press passed on never came up here; volume presses stay with the firmware from now on")
            context.getSharedPreferences("system", Context.MODE_PRIVATE).edit().putString(KEY_VOLUME_LIFT_UNSEEN, Build.FINGERPRINT).apply()
        }

        /** See HomeGuardService.takenVolumeLiftSeen; kept per firmware build. */
        private const val KEY_TAKEN_VOLUME_LIFT_SEEN = "guard_taken_volume_lift_seen"
        @Volatile
        private var takenVolumeLiftSeen: Boolean? = null

        private fun takenVolumeLiftSeen(context: Context): Boolean = takenVolumeLiftSeen
            ?: if (!GuardSetup.isUserUnlocked(context)) false else (context.getSharedPreferences("system", Context.MODE_PRIVATE).getString(KEY_TAKEN_VOLUME_LIFT_SEEN, null) == Build.FINGERPRINT)
                .also { takenVolumeLiftSeen = it }

        private fun noteTakenVolumeLiftSeen(context: Context) {
            takenVolumeLiftSeen = true
            if (!GuardSetup.isUserUnlocked(context)) return
            context.getSharedPreferences("system", Context.MODE_PRIVATE).edit().putString(KEY_TAKEN_VOLUME_LIFT_SEEN, Build.FINGERPRINT).apply()
        }

        @Volatile
        private var deafRetried = false

        /** Accessibility switched off and on for a deaf guard once already in this process; see frontAfterHome. */
        @Volatile
        private var deafAfterHomeRestarted = false

        /** Home has found the guard deaf, and no window change has come since; see frontAfterHome. */
        @Volatile
        private var deafAfterHome = false

        /**
         * Apps where Home brought no window change of the stock launcher, kept across processes.
         * In the Bilibili client blbl.cat3399 on Xiaomi MiTV-MFTR0 (Android 14, OS3.0.106), the
         * guard saw the app's window but none of PatchWall's after Home, every time and again after
         * accessibility was switched off and on; any window change after that ended deafAfterHome,
         * so each Home there waited the full FRONT_AFTER_HOME_MS with PatchWall on screen (issue
         * #984). In these apps usage stats are read every DEAF_LOOK_MS from the press on.
         */
        @Volatile private var quietHomeApps: Set<String>? = null

        private const val QUIET_HOME_PREFS = "guard_quiet_home"
        private const val QUIET_HOME_MAX = 20

        private fun quietHomeApps(context: Context): Set<String> {
            if (!GuardSetup.isUserUnlocked(context)) return emptySet()
            return quietHomeApps
                ?: context.getSharedPreferences(QUIET_HOME_PREFS, Context.MODE_PRIVATE)
                    .getStringSet("apps", null).orEmpty().toSet().also { quietHomeApps = it }
        }

        private fun noteQuietHomeApp(context: Context, pkg: String) {
            if (!GuardSetup.isUserUnlocked(context)) return
            val now = quietHomeApps(context)
            if (pkg in now) return
            val next = (now + pkg).toList().takeLast(QUIET_HOME_MAX).toSet()
            quietHomeApps = next
            Log.i(TAG, "no window change after Home in $pkg; reading usage stats at once there from now on")
            context.getSharedPreferences(QUIET_HOME_PREFS, Context.MODE_PRIVATE).edit().putStringSet("apps", next).apply()
        }

        /** VIDAA's assistant and its launcher (聚好看), on the two VIDAA builds reported (issues #7, #40). */
        private val VIDAA_PACKAGES = listOf("com.hisense.vidaaassistant", "com.jamdeo.tv.vod")
        /**
         * The apps that play the TV's inputs (SystemProbe's TCL, Xiaomi and Skyworth routes).
         * HiSilicon's TV player declares a TV_HOME category and plays the input picked in Coocaa's
         * source dialog: taken for the stock launcher, it was closed half a second after every
         * switch to HDMI (Coocaa C10 projector 3H352_C10, Android 9, issue #779, with the log).
         */
        private val INPUT_PLAYERS = setOf("com.tcl.tv", "com.xiaomi.mitv.tvplayer", "com.skyworth.tv", "com.hisilicon.tvui")
        /**
         * Packages that declare Home but are no launcher to keep away. LeTV's app daemon shows its
         * DaemonActivity on the way into apps, and every app the viewer opened was taken back
         * within seconds; its children's app has a Home of its own and is opened on purpose (LeTV
         * X3-55 Pro, Android 5.0.1, issue #328).
         */
        private val NOT_LAUNCHERS = setOf("com.stv.appdaemon", "com.letv.lekids")

        /** A Home above the launchers' priority named as a setup or provisioning step. */
        internal fun isSetup(ri: android.content.pm.ResolveInfo): Boolean =
            ri.priority > 0 && Regex("setup|provision", RegexOption.IGNORE_CASE)
                .containsMatchIn(ri.activityInfo.packageName + "/" + ri.activityInfo.name)
        /** TV services whose input switch shows the stock launcher on the way (Skyworth, #155). */
        private val SOURCE_SWITCHERS = setOf("com.tianci.tv")
        private const val BANNER_MS = 8_000L
        private const val VENDOR_HOME_PREFIX = "android.intent.category.HOME."
        private const val VENDOR_HOME_SUFFIX = "_HOME"

        /**
         * Android's own SECONDARY_HOME is for other displays, and comes with CATEGORY_HOME anyway.
         * Nor an automatic test's "home": CVTE's factory test com.cvte.factory.at declares
         * CVTE_AT_HOME, and as a 原桌面 tile it switched the TV into factory mode, a yellow K on
         * screen until the factory app was told to quit (OPPO OPPOCNM632, m7332, Android 9; issue #1028).
         */
        internal fun isVendorHomeCategory(category: String): Boolean =
            category.startsWith(VENDOR_HOME_PREFIX) ||
                (category.endsWith(VENDOR_HOME_SUFFIX) && category != "android.intent.category.SECONDARY_HOME" &&
                    !category.endsWith("_AT_HOME"))

        /** Launcher package to the screens its Home trampoline opens; see refreshStockHomes. */
        private val FIRMWARE_BOOT_APPS = setOf("com.yunos.tv.bluray")

        private val HOME_SCREENS_BEHIND_TRAMPOLINES = mapOf(
            "com.stv.deskplatform" to listOf("com.stv.deskplatform.ui.activity.Launcher"),
            // Tencent 极光 boxes: Home is LauncherMainActivity, the screen shown is this one
            // (极光盒子 6SE Q0102, Android 10, issue #270; 7S, Android 14, #269).
            "com.ktcp.launcher" to listOf("com.ktcp.launcher.activity.LauncherHomeSingleTaskActivity"),
            // Dangbei launcher preinstalled by Skyworth: Tianci's Home starts cos.launcher.Mac, the
            // screen shown is this one (7S72_G25, m7221, Android 8, issue #1297, the reporter's log).
            "com.cos.launcher" to listOf("com.dangbei.tvlauncher.IndexActivity"),
            // JD's launcher on Coocaa's JD edition (3A202_K3 / 50K3JD01, Android 14): Home is
            // ui.activity.TvEntryActivity, started by the system; JD's own process then starts
            // MainActivity and its elder mode's ElderMainActivity 16-307 ms after the guard had
            // brought Aerial back, and the guard took those for an app the viewer opened, so the
            // elder home stayed until the next press (issue #2032, the reporter's timeline of
            // five presses: three lost this way).
            "com.jd.tvos.launcher" to listOf(
                "com.jd.tvos.launcher.MainActivity",
                "com.jd.tvos.launcher.ui.activity.elder.ElderMainActivity",
            ),
        )

        /**
         * Launcher screens a firmware starts by component that declare no Home filter at all, by
         * package: they match neither CATEGORY_HOME nor a vendor category, so the guard would take
         * them for an app the viewer had opened. Panasonic DX01C (Skyworth-made, Tianci, Android 6)
         * starts this one from /system/pcfg's DEFAULT_HOMEPAGE, and it declares only the private
         * action com.skyworth.home.neo, which left it in front at power-on and on the Home key.
         * E900V21F's LeJia is here for the other reason: it does declare CATEGORY_HOME, but the
         * firmware keeps Home candidates out of a third-party caller's query, so that query does
         * not return it either.
         */
        private val FIRMWARE_HOMES_WITHOUT_FILTER = mapOf(
            "com.skyworth.panasonichome" to listOf("com.skyworth.panasonichome.MainActivity"),
            // Coocaa's AI launcher, started by com.tianci.system's SLauncher on the Home key and at
            // power-on (Coocaa C10 projector 3H352_C10, Android 9, issue #487, with the log; Coocaa
            // P60, Android 11; Skyworth 7T863_N6E, Android 10, issue #106). It declares no Home.
            "com.coocaa.aigc.home" to listOf("com.coocaa.aigc.home.home.rootpage.HomeActivity"),
            // What Tianci shows as its home, named only in persist.service.homepage.cls; the
            // package's HOME.CC is on MainActivity (Skyworth 7S70_A9, Android 8, issues #106 #461).
            // Its elder mode's home, ElderMainActivity, is the one com.tianci.system starts on the
            // Home key once that mode is on (Skyworth 8R40_G20, RTD2852, Android 8, issue #1626;
            // persist.service.model.cls names it, see CoocaaHome.modeScreen).
            // And the AI launcher built into this package rather than com.coocaa.aigc.home, where
            // persist.service.homepage.* does not name it: Skyworth 8R710_A6E (rtd2885p, Android
            // 13, issue #1787, the reporter's report) showed it as the stock launcher and the guard
            // never took it for one. Only where the package has that activity (isActivity).
            "com.tianci.movieplatform" to listOf(
                "com.coocaa.homepage.vast.HomePageActivity",
                "com.ccos.cooui.movieplatform.ElderMainActivity",
                "com.coocaa.aigc.home.home.rootpage.HomeActivity",
            ),
            // China Mobile "Mobile HD Box 6" 2024 (Skyworth E900V21F, S905L3S, Android 9): the
            // firmware starts LeJia's DesktopActivity by component at power-on and on the Home
            // key. It declares CATEGORY_HOME, but queryIntentActivities(HOME) from a third-party
            // process returns nothing (the firmware filters Home candidates by signature), so
            // resolve-activity stays on FallbackHome and set-home-activity rejects Aerial with
            // "cannot be home". Verified on device; dumpsys and logs in the linked issue.
            "com.mylejia.launcher" to listOf("com.mylejia.launcher.activity.DesktopActivity"),
            // China Mobile's launcher on Skyworth E900V22F (p291_iptv, Android 9, issue #2206): the
            // firmware starts it by component on Home. The Home query does return it, but it is no
            // system app there and Home resolves to Android's chooser, so it was passed over as an
            // app the viewer had installed (#1136) and stayed in front. From the reporter's
            // diagnostics; not tried on that box.
            "com.pukka.ydepg" to listOf("com.pukka.ydepg.launcher.ui.MainActivity"),
            // TCL's launcher on sugarcane_mi (MStar m7221, Android 8.0): a Home query from Aerial
            // found nothing at all, not even this, so it stayed in front after every power-on until
            // Aerial was opened once (issue #1076, the reporter's agent sampling every 2 minutes).
            // Other TCLs list it as a Home; the class is theirs (sugarcane #898, MT5879).
            "com.tcl.cyberui" to listOf("com.tcl.cyberui.MainActivity"),
            // Hisense VIDAA's 聚好看 on VIDAA_TV V7N_Ultra (MT9653, Android 11): Home showed it, the
            // diagnostics list it as a Home candidate (priority 50), yet the guard did not keep it
            // away, so Home stayed there and its usage stats were not watched (issue #700). Not
            // seen on a TV here; named so it counts wherever the activity exists.
            "com.jamdeo.tv.vod" to listOf("com.ju.main.launcher.LauncherActivity"),
            // Xiaomi's office mode (办公模式) home on Mi TV 4 (MiTV4-ANSM0, Android 6.0.1): with it
            // on, Aerial stopped from the task list never came back, as the guard did not count
            // it (issue #861, the reporter's mResumedActivity). The elderly mode's home is
            // PatchWall's MainActivityUserMode, which already counts.
            "com.xiaomi.eetv.litehome" to listOf("com.xiaomi.eetv.litehome.Launcher"),
            // PatchWall on Xiaomi's Android TV firmware is its own package, and its home screen
            // declares no Home: the Mi key (KEYCODE_BUTTON_5) makes partnercustomizer's
            // GlobalKeyReceiver start it by component (the owner saw it at power-on too), and it
            // stayed over Aerial (MiTV-MOOQ0, Android 11; dumpsys window on device). Its input
            // source popup is another activity in the package, and stays.
            "com.mitv.tvhome.atv" to listOf("com.mitv.tvhome.atv.app.PatchWallActivity"),
        )

        /**
         * Home activities with a negative priority that a firmware really starts, by package. Hisense
         * VIDAA_TV (MT9653, Android 11) brings up its voice launcher's HomeActivity (priority -150)
         * at Home and on wake; reported with a local build in issue #261.
         */
        private val LOW_PRIORITY_HOMES = mapOf(
            "com.keylab.speech.view.vidaa" to "com.ju.secondscreen.HomeActivity",
        )

        @Volatile
        private var instance: HomeGuardService? = null

        val isRunning: Boolean get() = instance != null

        /**
         * The activity last seen in front (package, class), when it came up at or after [uptime]; null
         * when none has since, or the guard is not running.
         */
        fun frontWindowSince(uptime: Long): Pair<String, String>? =
            instance?.let { s -> s.lastWindow?.takeIf { s.lastWindowAt >= uptime } }

        /** Brings Aerial's Home to the front as Home does; false while the guard is not running. */
        fun bringAerialBack(): Boolean {
            val s = instance ?: return false
            s.handler.post { s.goHome() }
            return true
        }

        /**
         * Whether [sleep] can put the TV to sleep: the guard is running, on Android 9+, where
         * GLOBAL_ACTION_LOCK_SCREEN exists. No other way is open to an app: the power key cannot be
         * sent and goToSleep needs DEVICE_POWER.
         */
        val canSleep: Boolean get() = instance != null && Build.VERSION.SDK_INT >= 28

        /**
         * Puts the TV to sleep as its power key does, for the phone page's "Turn Off the TV"
         * (issue #1615) and the Standby screensaver (#1436). GLOBAL_ACTION_LOCK_SCREEN has the
         * system call PowerManager.goToSleep and lock (AOSP SystemActionPerformer.lockScreen); what
         * sleep means is the firmware's: standby on most TVs, after which the power key, not any
         * key, wakes it. Not tried on the TVs at hand: nothing could wake them again from afar.
         * False where it cannot be done ([canSleep]).
         */
        fun sleep(why: String): Boolean {
            val s = instance ?: return false
            if (Build.VERSION.SDK_INT < 28) return false
            DiagLog.i("sleep asked ($why)")
            s.handler.post {
                val done = s.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                DiagLog.i("sleep: lock screen action ${if (done) "taken" else "refused"}")
            }
            return true
        }

        /**
         * A line at the top of the screen over whatever app is in front (Kids mode's warnings),
         * drawn as the accessibility service's own overlay: no other permission is needed. False
         * where it cannot be (no guard, Android 5.0).
         */
        fun showBanner(text: String): Boolean {
            val s = instance ?: return false
            if (Build.VERSION.SDK_INT < 22) return false
            s.handler.post { s.banner(text) }
            return true
        }

        /**
         * Three presses in a row reached Home about 500 ms late: a service that filters keys no
         * longer answers Android (LatePress, issue #2091). Says in the diagnostics whether this
         * guard still gets the keys. If it asks for them and gets none, it is the one Android waits
         * for: bound anew, once per Home. If it gets them, it answers at once and another app's
         * service holds them up, which is left alone.
         */
        fun keysComeLate(context: Context) {
            val s = instance
            val filtering = s?.serviceInfo?.flags?.and(AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS).let { it != null && it != 0 }
            // The three presses took over a second to come: one the guard saw is this recent.
            val seen = s != null && s.keySeen && SystemClock.elapsedRealtime() - s.keyAtElapsed < LATE_KEYS_SEEN_MS
            DiagLog.i("guard: keys reach Home 500 ms late; bound=${s != null} filtering=$filtering, the guard gets them=$seen")
            if (filtering && !seen) {
                DiagLog.i("guard: asked for keys and gets none; binding it anew")
                GuardSetup.restartAccessibility(context)
            }
        }

        private const val LATE_KEYS_SEEN_MS = 2_000L

        fun diagnosticState(): String {
            val s = instance ?: return "Home Guard bound=false resumed=$aerialResumed"
            val flag = AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
            return "Home Guard bound=true resumed=$aerialResumed filter=${s.serviceInfo?.flags?.and(flag) != 0} " +
                "screenOff=${s.screenOff} gamepad=${s.gamepadName?.let { "'$it'" } ?: false} mouse=${s.mouseAttached} mouseDowned=${mouseDownedSystem(s)} filterDowned=${FilterCrash.downed(s)} volumeLiftUnseen=${volumeLiftUnseen(s)} stockAllowed=${SystemClock.uptimeMillis() < allowStockUntil} " +
                "front=${s.lastWindow} windowEvents=${s.windowsSeen} resolved=${s.resolvedHome()} homes=${s.stockHomes}"
        }

        /** Whether usage stats may be read (GET_USAGE_STATS, granted over ADB); see foregroundCheck. */
        fun usageStatsAllowed(context: Context): Boolean = runCatching {
            @Suppress("DEPRECATION")
            context.getSystemService<AppOpsManager>()?.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName,
            ) == AppOpsManager.MODE_ALLOWED
        }.getOrDefault(false)

        fun refreshCecHome() { instance?.run { watchCecInput(); updateKeyFilter() } }

        /**
         * A profile written from ADB (ConfigReceiver device_profile) takes hold of the key filter
         * now: filterHomeAlways and neverFilterKeys were read only at the next window change, and
         * Home pressed in Aerial right after still went to the firmware (Skyworth K6 Ultra
         * 8R710_P8F, Android 13, issue #2085: it worked only after a restart).
         */
        fun profileChanged() { instance?.run { handler.post { if (!destroyed) updateKeyFilter() } } }

        /** Looks once more at boot completion; false if the guard is not running. */
        fun onBootCompleted(): Boolean {
            val s = instance ?: return false
            s.bootCompletedAt = SystemClock.elapsedRealtime()
            s.handler.post(s.filterSettled)
            s.handler.post {
                // Unlocked by now, whether or not the guard heard of it (issue #1213).
                if (s.unlockPending && GuardSetup.isUserUnlocked(s)) {
                    s.onUserUnlocked("boot completed while the unlock was unheard")
                    return@post
                }
                // Aerial already in front: the take-over at bind time worked, and has opened the
                // input the TV starts on if there is one.
                if (s.lastWindow?.first == s.packageName) return@post
                if (s.getSystemService<PowerManager>()?.isInteractive == true) {
                    s.takeOverOnceSettled("boot completed", woke = true)
                    s.scheduleBootRechecks()
                }
            }
            return true
        }

        /** The stock launchers the guard keeps away from the front, or null while it is not running. */
        fun stockHomes(): Map<String, Set<String>>? = instance?.stockHomes

        /**
         * The stock launchers the guard found last, kept in the companion so it outlives the
         * service. The firmware may unbind the guard at any moment — Xiaomi kills Aerial's process
         * and binds the service again — and a tile pressed in that gap must still be recognised as
         * the stock launcher: [isStockHome] answered false without this, so Aerial took PatchWall
         * for an ordinary app, the direct start threw for the signature permission and
         * [MainActivity.startStockLauncher] opened the same screen from its fallback, which never
         * calls [allowStockLauncher]; the guard then took Home back at once (MiTV-ANSP0, Android 9,
         * issue #971).
         */
        @Volatile
        private var knownStockHomes: Map<String, Set<String>> = emptyMap()

        /** True if [packageName] is a stock launcher the guard keeps away from the front. */
        fun isStockHome(packageName: String): Boolean =
            instance?.stockHomes?.containsKey(packageName) == true || knownStockHomes.containsKey(packageName)

        /**
         * Opens the stock launcher [pkg] on purpose (its tile in Aerial's grid). While Home still
         * resolves to it, through the system Home action, as the remote's Home key would: Xiaomi's
         * launcher activities require a signature permission (com.mitv.tvhome.permission.HOME_STATE),
         * and since 1.19 tried a direct start first, users of other Xiaomi models report the tile
         * no longer opens PatchWall or its VIP content (not reproduced on MiTV-MFTR0, where the
         * direct start throws and Home was used all along). Otherwise [startDirectly]
         * first: Hisense VIDAA hands the Home action to Aerial once persist.vt.use_home_pkg points
         * at it (issue #87), as does any firmware where Aerial is the default Home.
         * Returns false if neither opened it.
         */
        fun openStockLauncher(pkg: String, startDirectly: () -> Boolean): Boolean {
            // Before the instance check: the allowance lives in the companion, so it counts even
            // while the guard is unbound, and the guard reads it again as soon as it binds.
            allowStockLauncher()
            val s = instance ?: return startDirectly()
            if (s.resolvedHome() == pkg && s.pressHomeForStock()) return true
            return startDirectly() || s.pressHomeForStock()
        }

        /**
         * Set when the viewer opens the stock launcher on purpose from Aerial's grid. Kept for the
         * process, not the service: on Xiaomi MiTV-ASTP0 and MiTV-ANSP0 (Android 9) PatchWall
         * opened from its tile was taken away 0.3-5 s later as if Home had been pressed, with the
         * guard's allowance already gone and no path that ends it logged (issues #971 #1055, the
         * reporters' logs); one guess is a service bound again in between. Each end is logged now.
         */
        @Volatile
        private var allowStockUntil = 0L

        /**
         * The screen inside the stock launcher the visit was opened for (Xiaomi's children's desk),
         * and whether it has been seen in front; see onWindowChanged. Null for the launcher itself.
         */
        @Volatile
        private var visitPlace: ComponentName? = null
        @Volatile
        private var visitPlaceSeen = false

        /**
         * When that allowance was set. Starting the stock launcher shows the firmware's own
         * SystemUI over Aerial for a moment — Xiaomi's com.xiaomi.mitv.systemui has a launch intent
         * too, so it counts as an app — and ending the visit there left PatchWall in front with no
         * allowance, taken away at once (MiTV-ANSP0, Android 9, issue #971, the reporter's log:
         * "opened on purpose" 19:41:54.321, "visit over (com.xiaomi.mitv.systemui in front)"
         * .563, "bringing Aerial back" .644).
         */
        @Volatile
        private var allowStockFrom = 0L

        private fun endStockVisit(why: String) {
            visitPlace = null
            visitContext?.let { GuardSetup.noteStockVisit(it, null) }
            if (allowStockUntil == 0L) return
            if (SystemClock.uptimeMillis() < allowStockUntil) DiagLog.i("guard: stock launcher visit over ($why)")
            allowStockUntil = 0L
        }

        /** Where the visit is kept on disk (GuardSetup.noteStockVisit): the application context. */
        @Volatile
        private var visitContext: Context? = null

        /**
         * Lets the stock launcher stay in front until Aerial is back: the viewer opened it on purpose.
         * Kept on disk too, for a guard revived in a new process (GuardSetup.noteStockVisit).
         */
        fun allowStockLauncher(context: Context? = null, place: ComponentName? = null) {
            val now = SystemClock.uptimeMillis()
            allowStockUntil = now + STOCK_VISIT_MS
            visitPlace = place
            visitPlaceSeen = false
            allowStockFrom = now
            allowedAway = !aerialResumed
            (context?.applicationContext ?: instance?.applicationContext)?.let {
                visitContext = it
                GuardSetup.noteStockVisit(it, SystemClock.elapsedRealtime() + STOCK_VISIT_MS)
            }
            DiagLog.i("guard: the stock launcher opened on purpose; leaving it in front")
        }

        /** The visit a guard before this process allowed, if it still runs; see allowStockLauncher. */
        private fun restoreStockVisit(context: Context) {
            visitContext = context.applicationContext
            if (aerialResumed) return GuardSetup.noteStockVisit(context, null)
            val left = GuardSetup.stockVisitLeftMs(context)
            if (left <= 0L || SystemClock.uptimeMillis() < allowStockUntil) return
            allowStockUntil = SystemClock.uptimeMillis() + left
            DiagLog.i("guard: the stock launcher visit opened before Aerial was stopped still holds; leaving it in front")
        }

        /** Whether the visit was allowed while Aerial's Home was not resumed; see onAerialResumed. */
        @Volatile
        private var allowedAway = false

        /** The visit has not begun yet while the stock launcher's own start is still on screen. */
        private fun visitStillOpening(): Boolean =
            SystemClock.uptimeMillis() - allowStockFrom < STOCK_OPENING_MS

        /** Whether Aerial's Home is resumed; set by MainActivity, in this same process. */
        @Volatile
        private var aerialResumed = false

        /** When Aerial last came to the front, in uptime. */
        @Volatile
        private var aerialResumedAt = Long.MIN_VALUE / 2

        /** When Aerial last left the front, in uptime. */
        @Volatile
        private var aerialPausedAt = Long.MIN_VALUE / 2

        /** Called when Aerial comes back to the front: the stock launcher is fair game again. */
        fun onAerialResumed(context: Context) {
            aerialResumed = true
            aerialResumedAt = SystemClock.uptimeMillis()
            // Back in Aerial, guard or not: a visit kept on disk is over.
            visitContext = context.applicationContext
            GuardSetup.noteStockVisit(context, null)
            val s = instance ?: return
            // Back in Aerial: an installer opened from Control Center was left without updating.
            GuardSetup.installerJustClosed(s)
            // Opened before Aerial's Home had resumed (the boot open runs from onCreate or
            // onNewIntent): this resume is Aerial's own start, the stock launcher still to come over
            // it. China Mobile TBx1-2e (Hi3798MV320, Android 9, issue #2023, the reporter's cold-boot
            // log): 未来电视 opened, Aerial resumed 0.2-0.3 s later and ended the visit, and the guard
            // then took 未来电视 for the stock launcher and brought Aerial back over it.
            if (allowedAway && visitStillOpening()) {
                DiagLog.i("guard: Aerial came up just after it opened the stock launcher; the visit holds")
            } else {
                endStockVisit("Aerial back")
            }
            allowedAway = false
            s.updateKeyFilter()
            if (SystemClock.uptimeMillis() - s.recentsWhenBackAt < 2_000) {
                s.recentsWhenBackAt = Long.MIN_VALUE / 2
                s.openRecents()
            }
        }

        /**
         * Called when Aerial's Home activity was destroyed by someone else: its task removed, as
         * Xiaomi's task centre does for 清空全部 on Android 6 (MiTV4-ANSM0, issue #1946). The
         * process lived on, PatchWall was uncovered with no window change the guard saw, and with
         * no usage stats there nothing told it; Home stayed on PatchWall until the next key. Aerial
         * is Home and never closes its own Home, so unless an app comes up meanwhile (opened from
         * the task centre), it is brought back. On MiTV-MFTR0 (Android 14) the same clear kills the
         * process instead, and the revived guard brings Aerial back 0.6 s later (2026-12-08).
         *
         * Android also drops Aerial's task by itself, as it is kept out of the recent apps: an app
         * whose start screen opens its main one in a task of its own pushes it out
         * ("recent-task-trimmed"). Jellyfin on MiTV-MFTR0 (Android 14, issue #2178) was then
         * covered 2 s after it opened, being in front before the removal and not after it.
         */
        fun onAerialHomeRemoved() {
            val s = instance ?: return
            val at = SystemClock.uptimeMillis()
            s.handler.postDelayed({
                if (aerialResumed || s.screenOff || SystemClock.uptimeMillis() < allowStockUntil) return@postDelayed
                val now = s.lastWindow
                val usage = if (usageStatsAllowed(s)) s.usageFront(UNKNOWN_FRONT_LOOKBACK_MS) else null
                if (appStillInFront(now?.first, at - s.lastWindowAt, usage, s.packageName, s.stockHomes.keys)) {
                    DiagLog.i("guard: Aerial's Home was closed from outside with ${usage?.pkg ?: now?.first} in front; leaving it there")
                    return@postDelayed
                }
                DiagLog.i("guard: Aerial's Home was closed from outside (window ${now?.first}); bringing Aerial back")
                s.goHome()
            }, HOME_REMOVED_MS)
        }

        /**
         * Whether an app is in front with Aerial's Home gone. Usage stats say so where they can be
         * read. Without them it is the last window seen ([last]), where that came up at most
         * [APP_JUST_OPENED_MS] before the removal ([lastFor]) or since: an app opened longer ago may
         * be gone with Aerial, cleared in the task centre, which brings up no window change (#1946).
         */
        internal fun appStillInFront(
            last: String?, lastFor: Long, usage: UsageFront.Front?, own: String, stockHomes: Set<String>,
        ): Boolean {
            fun isApp(pkg: String) = pkg != own && pkg !in stockHomes && pkg !in TASK_CENTRE_PACKAGES
            if (usage != null) return !usage.closed && isApp(usage.pkg)
            return last != null && isApp(last) && lastFor < APP_JUST_OPENED_MS
        }

        private const val APP_JUST_OPENED_MS = 5_000L

        /** How long after Aerial's Home was closed from outside to look; see onAerialHomeRemoved. */
        private const val HOME_REMOVED_MS = 800L

        /** Task centres whose window may be the last one seen when they close Aerial's task. */
        private val TASK_CENTRE_PACKAGES = setOf("com.xiaomi.mitv.systemui", "com.android.systemui")

        /**
         * Called when Aerial leaves the front: keys are no longer filtered from Android 12 on.
         * True when the pause is only Home's bounce (backOnPause) and Aerial is on its way back.
         */
        fun onAerialPaused(): Boolean {
            aerialResumed = false
            aerialPausedAt = SystemClock.uptimeMillis()
            val s = instance ?: return false
            s.updateKeyFilter()
            // Within the pause Home itself makes, not one the viewer makes after it by opening an app.
            if (s.backOnPause && SystemClock.uptimeMillis() - s.homeInAerialAt < HOME_PAUSE_MS) {
                s.homeInAerialAt = Long.MIN_VALUE / 2
                Log.i(TAG, "Aerial paused for Home; bringing it back before the stock launcher shows")
                s.goHome()
                return true
            }
            // The same firmware puts the chooser in front while Aerial is still starting after a
            // boot: XGIMI H3S, 18 s of a dead remote before the boot rechecks came round
            // (2026-11-19). A pause this early in a boot gets the look a wake gets, and only a
            // chooser found in front is answered.
            if (SystemClock.elapsedRealtime() < BOOT_WINDOW_MS) s.closeChooserAfterWake()
            return false
        }
    }
}
