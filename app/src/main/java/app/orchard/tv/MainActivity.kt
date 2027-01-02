package app.orchard.tv

import app.orchard.tv.system.Receivers
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.media.AudioManager
import android.os.Build
import android.net.NetworkCapabilities
import android.net.Uri
import android.content.res.Configuration
import android.os.Bundle
import android.os.PowerManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.getSystemService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import app.orchard.tv.apps.AppEntry
import app.orchard.tv.apps.CustomIcons
import app.orchard.tv.apps.IconLibrary
import app.orchard.tv.apps.AppNames
import app.orchard.tv.apps.SourceLooks
import app.orchard.tv.apps.StandIn
import app.orchard.tv.apps.TileArtFactory
import app.orchard.tv.apps.rewritesLauncher
import app.orchard.tv.guard.GuardSetup
import app.orchard.tv.guard.HomeGuardService
import app.orchard.tv.ui.home.FilmAfterInput
import app.orchard.tv.ui.home.HomeScreen
import app.orchard.tv.ui.home.AerialStart
import app.orchard.tv.ui.home.LiveFilm
import app.orchard.tv.ui.home.saverCarriesPicture
import app.orchard.tv.ui.home.saverCarriesWallpaper
import app.orchard.tv.ui.home.asFocusedTile
import app.orchard.tv.ui.theme.LocalReducedMotion
import app.orchard.tv.ui.home.TileFaces
import app.orchard.tv.ui.theme.FontWarmup
import app.orchard.tv.ui.theme.canvasDensity
import app.orchard.tv.ui.components.UhdCanvas
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.Restricted
import app.orchard.tv.guard.KidsWatch
import app.orchard.tv.apps.SOURCE_KEY_PREFIX
import app.orchard.tv.wallpaper.PhoneServer
import app.orchard.tv.wallpaper.Wallpapers
import app.orchard.tv.system.BootOpen
import app.orchard.tv.system.CecSwitch
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.FrameStats
import app.orchard.tv.system.DroidlogicTvControl
import app.orchard.tv.system.HisiliconTpvSources
import app.orchard.tv.system.MstarSources
import app.orchard.tv.wallpaper.AerialFormats
import app.orchard.tv.wallpaper.HdrStills
import app.orchard.tv.wallpaper.ScreensaverMode
import app.orchard.tv.system.SystemScreensaver
import app.orchard.tv.system.WhaleyBoot
import app.orchard.tv.system.WhaleyCecSwitch
import app.orchard.tv.system.Diagnostics
import app.orchard.tv.system.MissingClipboard
import app.orchard.tv.system.Sounds
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.system.HisenseSources
import app.orchard.tv.system.KonkaSources
import app.orchard.tv.system.EXTRA_FROM_HOME_KEY
import app.orchard.tv.system.HomeReopen
import app.orchard.tv.system.LatePress
import app.orchard.tv.system.LaunchFallback
import app.orchard.tv.system.recentsPackage
import app.orchard.tv.system.offFromApp
import app.orchard.tv.system.returnsFromRecents
import app.orchard.tv.system.settingsLaunchIntent
import app.orchard.tv.update.SelfCompile
import app.orchard.tv.update.Updates
import app.orchard.tv.weather.Weather
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainActivity : ComponentActivity() {

    private val vm by viewModels<HomeViewModel>()

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.reload()
    }

    private val externalAppsReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pkgs = intent.getStringArrayExtra(Intent.EXTRA_CHANGED_PACKAGE_LIST)
            DiagLog.i("${intent.action?.substringAfterLast('.')}: ${pkgs?.size ?: 0} apps")
            vm.reload()
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = vm.refreshVolume()
    }

    /** Midnight, or the clock set at boot: a new daily photo, and the next of the rotating ones. */
    private val dayReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            Weather.clockSet()
            Wallpapers.refreshDailyIfStale()
            Wallpapers.rotateIfDue()
        }
    }

    /**
     * Each minute while Home is in front: "My Photos, in turn" with a short interval moves on
     * (issue #1314). Registered only while resumed; a check that is not due does nothing.
     */
    private val minuteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = Wallpapers.rotateIfDue()
    }
    private var minuteReceiverOn = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = runOnUiThread {
            vm.refreshNetwork()
            Wallpapers.refreshDailyIfStale(networkCameUp = true)
            Weather.refreshIfStale(networkCameUp = true)
            Updates.checkIfStale(networkCameUp = true)
        }
        override fun onLost(network: Network) = runOnUiThread { vm.refreshNetwork() }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = runOnUiThread { vm.refreshNetwork() }
    }

    // See MissingClipboard.
    override fun getSystemService(name: String): Any? =
        super.getSystemService(name) ?: if (name == CLIPBOARD_SERVICE) MissingClipboard.standIn else null

    /**
     * Started at power-on before the user is unlocked. Home is direct-boot aware so that it, not the
     * firmware's launcher, is what shows then (TCL MT5879 showed its own launcher for a few
     * seconds, PR #334). Until unlock nothing in credential storage can be read (settings, the
     * PIN, photos, the app list), so it shows only the picture Wallpapers keeps for this and
     * starts for real when the user is unlocked.
     */
    private var locked = false

    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = startReal(null)
    }

    private fun showLocked() {
        locked = true
        DiagLog.i("onCreate before the user is unlocked; showing the kept backdrop")
        val picture = Wallpapers.lockedBootBackdrop(this)?.takeIf { it.exists() }
            ?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
        window.setBackgroundDrawable(picture?.let { BitmapDrawable(resources, it) } ?: ColorDrawable(Color.BLACK))
        Receivers.register(this, unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED), ContextCompat.RECEIVER_EXPORTED)
        // Unlocked between the check and the registration.
        if (GuardSetup.isUserUnlocked(this)) startReal(null)
    }

    private var realStarted = false

    /**
     * Where the firmware ships its own FallbackHome (not one of AOSP's), leaves the locked boot to
     * it: Aerial only comes back once the user is unlocked, by the guard or the boot receiver.
     * Redmi Projector 4 and 5 Pro (ASU mt5873, Android 13, com.asu.settings.FallbackHome) stayed
     * on the boot animation for good, with no network and no ADB, from 1.47 on, when Home Guard
     * stopped crashing the process before the unlock and the locked start below got to stay in
     * front; 1.36, before Home was direct-boot aware, booted fine (issues #684 #688). Not seen on
     * that TV: we have none; the hand-over itself was walked on the Android 13 Google TV emulator.
     * Once per process, so a FallbackHome that steps aside before the unlock cannot start a loop;
     * and only when it starts, or Home would be restarted to Aerial again.
     */
    private fun handOverToFirmwareFallbackHome(): Boolean {
        if (handedOverAtBoot) return false
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val fallback = runCatching { packageManager.queryIntentActivities(home, PackageManager.MATCH_SYSTEM_ONLY) }
            .getOrDefault(emptyList())
            .map { it.activityInfo }
            .firstOrNull { it.packageName != packageName && it.name.endsWith(".FallbackHome") && it.name !in AOSP_FALLBACK_HOMES }
            ?: return false
        handedOverAtBoot = true
        val started = runCatching {
            startActivity(home.setClassName(fallback.packageName, fallback.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        DiagLog.i("onCreate before the user is unlocked; ${if (started) "left to" else "could not start"} ${fallback.packageName}/${fallback.name}")
        if (started) {
            closingItself = true
            finish()
            watchHandOver(applicationContext)
        }
        return started
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        DiagLog.catchCrashes()
        if (!GuardSetup.isUserUnlocked(this)) {
            super.onCreate(null)
            if (handOverToFirmwareFallbackHome()) return
            hideSystemBars()
            showLocked()
            return
        }
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null && reopenAsHome()) return
        WhaleyBoot.turnOffPowerLight(this)
        startReal(savedInstanceState)
    }

    /**
     * Started fresh into a task of its own by something other than a Home intent while Aerial is the
     * system's Home: starts itself again as Home ([bringBackIntent]) and closes this task. Coocaa's
     * launcher opens the default Home's launcher entry at boot (Skyworth 8R734_A7HP, Android 13),
     * which made a standard task, and on that firmware a standard task kept its surface hidden: no
     * keys, an ANR, a kill, until the guard brought Aerial back as Home.
     *
     * Once in [HomeReopen.WINDOW_MS]: where the firmware answers every Home intent itself and starts
     * the Home it was told by component, the reopened Aerial again has no Home category, and it
     * reopened over and over, 606 times in 3 minutes, never showing a window (Skyworth 100K6,
     * 100P6E, Android 13, with persist.service.model.* set to Aerial; issue #1278, the reporter's log).
     */
    private fun reopenAsHome(): Boolean {
        val started = intent ?: return false
        if (started.action != null && started.action != Intent.ACTION_MAIN) return false
        if (started.hasCategory(Intent.CATEGORY_HOME) || !isTaskRoot) return false
        val again = bringBackIntent(this)
        if (!again.hasCategory(Intent.CATEGORY_HOME)) return false
        if (!HomeReopen.mayReopen(SystemClock.elapsedRealtime())) {
            DiagLog.i("started as ${started.categories} again right after reopening as Home; staying")
            return false
        }
        DiagLog.i("started as ${started.categories} in task $taskId; reopening as Home")
        return runCatching {
            startActivity(again)
            closingItself = true
            finishAndRemoveTask()
            true
        }.getOrDefault(false)
    }

    /**
     * The real start, in the window the locked instance already shows. Recreating the activity at
     * the unlock left the screen black for the second or two the new window took: unlock 20.4 s,
     * new window 21.9 s, first frame 22.5 s on an OPPO K9 (ColorOS TV 2.4, 2026-10-24).
     */
    private fun startReal(savedInstanceState: Bundle?) {
        if (realStarted) return
        realStarted = true
        val fromLocked = locked
        if (locked) {
            locked = false
            runCatching { unregisterReceiver(unlocked) }
        }
        DiagLog.init(this)
        DiagLog.i("onCreate ${intent.action} restored=${savedInstanceState != null}; ${DiagLog.device()}")
        hideSystemBars()
        // Unlocked at power-on: what the system kept. Unlocked under the locked window: nothing to
        // restore, and this is the boot's first real start.
        val fresh = savedInstanceState == null
        FontWarmup.start(this)
        val uhd = UhdCanvas.scale(this)
        app.orchard.tv.ui.components.allowHardwareBitmaps =
            Build.VERSION.SDK_INT >= 26 && Build.FINGERPRINT != "robolectric" &&
                !DiagLog.softLayer(this) && DiagLog.hardwareBitmaps(this)
        Wallpapers.init(this)
        // A receiver may have started the wallpapers with the app's size; Home's window is the one.
        Wallpapers.fitScreen(this)
        Weather.init(this)
        Updates.init(this)
        lifecycleScope.launch(Dispatchers.IO) { SelfCompile.init(this@MainActivity) }
        CustomIcons.init(this)
        IconLibrary.init(this)
        SourceLooks.init(this)
        AppNames.init(this)
        AerialSettings.init(this)
        SystemProbe.noteXgimiFirmware(this)
        Restricted.init(this)
        KidsWatch.start(this)
        // After the settings: the artwork's size follows the number of apps a row.
        TileArtFactory.useCanvasDensity(canvasDensity(resources.displayMetrics) * uhd)
        Sounds.init(this)
        val reducedMotion = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

        // The home screen paints every pixel itself; a window background would be one more
        // full-screen fill per frame for the TV's GPU. Only until Home's first frame, the backdrop
        // baked at the last start, so the window never shows black while Compose sets up. Without
        // one, keep what the window already shows (the kept backdrop of a locked start).
        val baked = Wallpapers.backdrop
        if (baked != null) window.setBackgroundDrawable(BitmapDrawable(resources, baked.asAndroidBitmap()))
        // Clear whatever the window showed until the first frame (the baked backdrop, or the kept
        // one of a locked start): from then on Home paints every pixel itself.
        window.decorView.viewTreeObserver.addOnDrawListener(object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                // Not from inside the draw itself.
                idleHandler.post {
                    window.setBackgroundDrawable(null)
                    window.decorView.viewTreeObserver.removeOnDrawListener(this)
                }
            }
        })
        if (DiagLog.modeSwitch(this)) preferSmoothestRefreshRate() else DiagLog.i("refresh rate left as it is (mode_switch off)")
        if (DiagLog.softLayer(this) && uhd == 1f) window.decorView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        FrameStats.attach(window)
        logWindow()

        val home: @Composable () -> Unit = {
            // TVs ship at different densities for the same 1080p panel (Xiaomi 320dpi, TCL 240dpi),
            // which would make the same layout bigger on one and smaller on the other. Aerial is
            // designed on a 960×540 canvas, so it scales that canvas to whatever the panel is.
            // Read again whenever the window changes size: the metrics alone are no Compose state.
            LocalConfiguration.current
            val canvas = Density(
                density = canvasDensity(resources.displayMetrics),
                fontScale = LocalDensity.current.fontScale,
            )
            CompositionLocalProvider(LocalReducedMotion provides reducedMotion, LocalDensity provides canvas) {
                HomeScreen(
                    vm = vm,
                    onLaunch = ::launch,
                    onOpen = ::open,
                    onAppInfo = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", it, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                    onUninstall = { open(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", it, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
                    // Posted so the key-up of the Back press that started it does not end it at once.
                    // One at a time, and dropped by the next key or touch (see dispatchKeyEvent).
                    onStartScreensaver = { idleHandler.removeCallbacks(startAsked); idleHandler.postDelayed(startAsked, 150) },
                )
            }
        }
        if (Build.VERSION.SDK_INT >= 29 && uhd > 1f) {
            setContentView(UhdCanvas.host(this, ComposeView(this).apply { setContent(home) }, uhd))
        } else {
            setContent(content = home)
        }

        Receivers.register(
            this, screenOnReceiver,
            IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Apps on adopted storage (a USB drive made internal) are registered once the drive is
        // mounted, which on Sony KD-65X9088H came after the boot catch-up: they stayed off Home
        // until Aerial restarted (issue #1829). No package broadcast is sent for them, only this
        // one, so it is heard while Home exists, stopped or not. Protected: only the system sends it.
        Receivers.register(
            this, externalAppsReceiver,
            IntentFilter(Intent.ACTION_EXTERNAL_APPLICATIONS_AVAILABLE).apply { addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_UNAVAILABLE) },
            ContextCompat.RECEIVER_EXPORTED,
        )
        // Whaley: a device switched on over HDMI-CEC takes the TV while Home is in front and the
        // owner turned it on (WhaleyCecSwitch); the setting changes in Control Center take effect at once.
        if (WhaleyBoot.isWhaley(this)) lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    snapshotFlow { AerialSettings.cecSwitch }.collect { on ->
                        if (on) WhaleyCecSwitch.start(this@MainActivity) else WhaleyCecSwitch.stop()
                    }
                } finally {
                    WhaleyCecSwitch.stop()
                }
            }
        }
        // Control Center shows things that change while it is open (Home Guard binds a few seconds
        // after Aerial starts): look again every few seconds, only while it is open and Aerial is on screen.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                snapshotFlow { vm.overlay is Overlay.ControlCenter }.collectLatest { open ->
                    while (open) {
                        delay(PANEL_REFRESH_MS)
                        vm.refreshPanel()
                    }
                }
            }
        }
        if (fresh && firstStartSinceBoot()) openBootSource("boot")
        if (intent.getBooleanExtra(EXTRA_WOKE, false)) openBootSource("brought back on wake")
        if (intent.getBooleanExtra(EXTRA_REOPEN_BOOT, false)) openBootSource("covered by the stock launcher", again = true)
        if (fromLocked) {
            // This window already went through onStart and onResume while locked (both returned
            // early) and the system will not call them again unless it stops and starts the
            // activity: do their work for the state it is in now. Doing it unconditionally would
            // register receivers while stopped, or mark Aerial resumed with the screen off.
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startWork()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resumeWork()
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    /**
     * The system is short of memory. On a 1-2 GB TV Aerial is killed in the background while a
     * video plays, and Home then starts cold at the next press of Home (issue #294); what it can
     * make again cheaply goes first, so that it is less likely to be the process picked.
     */
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Memory running low, or Aerial in the background on the system's list to kill. Not merely
        // Home out of sight (UI_HIDDEN, every time an app opens): coming back, the first moves along
        // the row would make the focused faces again on the main thread.
        if (level < TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_UI_HIDDEN) return
        DiagLog.i("trim memory, level $level")
        Wallpapers.trimMemory()
        TileFaces.trimMemory()
        app.orchard.tv.ui.components.trimBakedShapes()
        app.orchard.tv.ui.home.SaverFrames.clear()
        app.orchard.tv.ui.home.VideoSaverFrames.latest = null
        app.orchard.tv.wallpaper.FilmKeyFrame.clearIndex()
    }

    /** Aerial closing its own Home: handing over at boot, or reopening as Home. */
    private var closingItself = false

    override fun onDestroy() {
        // Closed from outside, its task removed (Xiaomi's task centre on Android 6, issue #1946).
        if (isFinishing && !isChangingConfigurations && !closingItself) {
            DiagLog.i("Home closed from outside")
            HomeGuardService.onAerialHomeRemoved()
        }
        if (locked) runCatching { unregisterReceiver(unlocked) }
        runCatching { unregisterReceiver(screenOnReceiver) }
        runCatching { unregisterReceiver(externalAppsReceiver) }
        drawLogger?.let { listener ->
            runCatching { window.decorView.viewTreeObserver.removeOnDrawListener(listener) }
            drawLogger = null
        }
        idleHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---- The input the TV starts on (issue #25) ----

    private var bootSourceOpenedAt = Long.MIN_VALUE / 2

    /**
     * Woken with Aerial still in front (TCL keeps it through standby). Where the firmware killed
     * Aerial instead (Xiaomi), Home Guard brings it back with [EXTRA_WOKE].
     */
    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                screenOffAt = SystemClock.uptimeMillis()
                BootOpen.noteScreenOff(context)
                if (realStarted) {
                    vm.screenOff = true
                    // Switched off in an app: the next evening starts at the top row, not on that
                    // app's tile, which may be far down the grid (issue #2154). The power key may
                    // go Home first and put the screen out after it (Hisense VIDAA_TV T963D4,
                    // Android 11, issue #2172, the reporter's log), so a moment ago counts too.
                    if (offFromApp(openedAppSinceHome, backFromAppAt, screenOffAt)) vm.homeResetPending = true
                }
                return
            }
            if (realStarted) vm.screenOff = false
            idleHandler.postDelayed({
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) openBootSource("screen on")
            }, 1500)
        }
    }

    /** Once per boot (Settings.Global.BOOT_COUNT, Android 7+), within a few minutes of it. */
    private fun firstStartSinceBoot(): Boolean {
        if (SystemClock.elapsedRealtime() > 3 * 60 * 1000L) {
            // In the diagnostics: an app to start on that never opened at power-on (MiTV4-ANSM0,
            // Android 6.0.1, issue #1009) may be Home created later than this.
            if (AerialSettings.bootSource != null || AerialSettings.bootApp != null) {
                DiagLog.i("boot target: Home first created ${SystemClock.elapsedRealtime() / 1000} s after boot, too late to open it")
            }
            return false
        }
        if (Build.VERSION.SDK_INT < 24) return true
        val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)
        val prefs = getSharedPreferences("system", MODE_PRIVATE)
        if (boot < 0 || prefs.getInt("boot_source_boot", -2) == boot) return false
        prefs.edit().putInt("boot_source_boot", boot).apply()
        return true
    }

    /**
     * Opens the input or app the owner wants the TV to start on, if any. Both list with the apps,
     * so wait for them a moment. Several routes may fire for one wake; the first wins.
     */
    /** [again]: the target was opened and then covered at once (Home Guard's EXTRA_REOPEN_BOOT). */
    private fun openBootSource(reason: String, again: Boolean = false) {
        val id = AerialSettings.bootSource
        val pkg = AerialSettings.bootApp
        if (id == null && pkg == null) return
        // In Kids and Elders mode only what the mode shows.
        if (Restricted.active && (pkg ?: (SOURCE_KEY_PREFIX + id)) !in Restricted.allowed) {
            DiagLog.i("$reason: ${id ?: pkg} is not in Kids mode; not opening it")
            return
        }
        if (!again && SystemClock.elapsedRealtime() - bootSourceOpenedAt < 15_000) {
            // Said in the log: silent, it hid why the target stayed shut (issue #1725).
            DiagLog.i("$reason: ${id ?: pkg} was opened ${(SystemClock.elapsedRealtime() - bootSourceOpenedAt) / 1000} s ago; not again")
            return
        }
        if (!again && !BootOpen.due(this)) {
            DiagLog.i("$reason: already opened ${id ?: pkg} since the TV came on")
            return
        }
        bootSourceOpenedAt = SystemClock.elapsedRealtime()
        lifecycleScope.launch {
            // An app opens from its own entry at once: listing every app took 6.5 s at power-on on
            // Xiaomi MiTV-MFTR0 once Aerial came up earlier in the boot, all of it on PatchWall's
            // heels. Inputs and Aerial's own tiles (AppCatalog.shortcuts) only Home lists.
            val direct = pkg?.let { p ->
                runCatching {
                    val launch = packageManager.getLeanbackLaunchIntentForPackage(p) ?: packageManager.getLaunchIntentForPackage(p)
                    launch?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        ?.let { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() to it }
                }.getOrNull()
            }
            // Inputs can take a while to list right after a wake (Xiaomi MiTV-MTEQ0, issue #111).
            val intent = direct ?: withTimeoutOrNull(30_000) {
                snapshotFlow {
                    if (id != null) vm.sources.firstOrNull { it.id == id }?.let { it.label to it.intent }
                    else vm.entry(pkg!!)?.let { it.label to it.launchIntent() }
                }.filterNotNull().first()
            } ?: run {
                DiagLog.i("$reason: ${id ?: pkg} not listed; not opening it")
                return@launch
            }
            // A live TV app opened before the network is up shows an error and stays on it: a box
            // that boots fast had no network yet (issue #553). Inputs need none.
            if (id == null && SystemProbe.network(this@MainActivity).kind == NetKind.Offline) {
                withTimeoutOrNull(BOOT_APP_NETWORK_WAIT_MS) {
                    while (SystemProbe.network(this@MainActivity).kind == NetKind.Offline) delay(500)
                }
            }
            DiagLog.i("$reason: opening ${intent.first}, what the TV starts on")
            BootOpen.noteOpened(this@MainActivity, again)
            openedAppSinceHome = true
            // An app that is one of the TV's Homes as well, chosen to start on: opened on purpose,
            // like its tile. China Mobile TBx1-2e (Hi3798MV320, Android 9): 未来电视 tv.icntv.ott is
            // the system's Home, and the guard took it for the stock launcher and closed it at once
            // (issue #2023).
            if (pkg != null && pkg != packageName && isHomeApp(pkg)) HomeGuardService.allowStockLauncher(this@MainActivity)
            open(intent.second)
            if (again && id != null) nudgeVolumeAfterReopen()
        }
    }

    /**
     * Opening an input again right after the firmware did can leave Amlogic's tvserver with its
     * pre-mute on: the picture came, but HDMI had no sound until a volume key was pressed
     * (MiTV4-ANSM0, Android 6: 2 of 5 cold boots, the pre-mute landing after the "still stable"
     * that would have lifted it; the reporter's logcat, issue #1337). Any volume change lifts it.
     * A step down and back, without the volume panel, leaves the volume where it was. Only after
     * that reopen, and never on a stream the viewer muted.
     */
    private fun nudgeVolumeAfterReopen() {
        val appCtx = applicationContext
        idleHandler.postDelayed({
            val am = appCtx.getSystemService<AudioManager>() ?: return@postDelayed
            runCatching {
                if (Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC)) return@runCatching
                val level = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val other = if (level > 0) level - 1 else 1
                if (other > am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) return@runCatching
                am.setStreamVolume(AudioManager.STREAM_MUSIC, other, 0)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)
                DiagLog.i("boot input opened again; volume set again at $level")
            }
        }, REOPEN_VOLUME_NUDGE_MS)
    }

    /**
     * Runs Home at the fastest refresh rate the panel can switch to without going black, so focus
     * and scrolling move as smoothly as the TV allows (a 120 Hz TV that idles its UI at 60 Hz).
     * Only seamless switches, which Android 12 can name: on a TV a mode change is otherwise a second
     * of black screen, every time Home comes back. Xiaomi MiTV-MFTR0 and MFFU1 have a single 60 Hz
     * mode; TCL MT5879 (Android 11) lists 50 to 120 Hz but cannot say which switches are seamless,
     * so both stay as they are.
     */
    private fun preferSmoothestRefreshRate() {
        if (Build.VERSION.SDK_INT < 31) return
        // Twice the frames is twice the GPU's work: Lite stays at the rate the TV chose.
        if (AerialSettings.lite) return DiagLog.i("refresh rate left as it is (lite effects)")
        val display = display ?: return
        val current = display.mode
        val seamless = current.alternativeRefreshRates
        val best = display.supportedModes
            .filter { m ->
                m.physicalWidth == current.physicalWidth && m.physicalHeight == current.physicalHeight &&
                    m.refreshRate <= 120.5f && seamless.any { kotlin.math.abs(it - m.refreshRate) < 0.5f }
            }
            .maxByOrNull { it.refreshRate }
            ?.takeIf { it.refreshRate > current.refreshRate + 0.5f } ?: return
        DiagLog.i("refresh rate ${current.refreshRate} -> ${best.refreshRate} Hz (mode ${best.modeId})")
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    // ---- What Home's window does, for a TV whose logcat shows nothing (see DiagLog) ----

    private var draws = 0
    private var keysLogged = 0
    private var drawLogger: ViewTreeObserver.OnDrawListener? = null

    /** The press whose leftover volume repeats were last dropped; see dropVolumeKey. */
    private var staleVolumeDown = Long.MIN_VALUE

    /** The last volume press to go down here and when the last one came up; see dropVolumeKey. */
    private var volumeDownHere = Long.MIN_VALUE
    private var volumeUpHere = Long.MIN_VALUE

    /** The press the firmware had already acted on when it got here; see dropVolumeKey. */
    private var volumeMovedDown = Long.MIN_VALUE

    /** The music stream's level and mute after the last key here came up. */
    private var volumeAtLift: Pair<Int, Boolean>? = null

    private fun volumeNow(): Pair<Int, Boolean>? = getSystemService<AudioManager>()?.let {
        runCatching {
            it.getStreamVolume(AudioManager.STREAM_MUSIC) to (Build.VERSION.SDK_INT >= 23 && it.isStreamMute(AudioManager.STREAM_MUSIC))
        }.getOrNull()
    }

    /**
     * Volume keys that reach Aerial's window are a volume step each (Android's own handling of a
     * key no view takes), repeats included. Where the TV's firmware already acts on the key before
     * it gets here, that is a second step, and a press whose lift never comes runs the volume to
     * 0 or 100. Seen on Skyworth / Coocaa: 8R134_A7D and 8R145_P3DM (RTD2885N, Android 11),
     * 8A002 (T963, Android 9), Coocaa C10 (Hi3751, Android 9), issues #937 #1058 #1091 #1113.
     * Dropped here, none of which a TV whose volume keys never reach apps sees:
     * - repeats of a press that is over: its key came up here or at the guard's filter, or a newer
     *   volume press went down (C10 sent VOLUME_UP #47 here after its lift, and its VOLUME_DOWN
     *   went on repeating with a lift between every three; A7D's repeats ran on while the guard
     *   kept newer presses, see HomeGuardService.volumePressOver);
     * - a press, repeats included, that had already moved the volume by the time it got here, as
     *   the guard does for keys at its filter (HomeGuardService.takeVolumeKey). The level is the
     *   one after the last key here came up, so Control Center's slider counts as no change.
     * Not tested on any of these TVs; none at hand.
     */
    private fun dropVolumeKey(event: KeyEvent): Boolean {
        val name = KeyEvent.keyCodeToString(event.keyCode)
        if (event.action == KeyEvent.ACTION_UP) {
            volumeUpHere = event.eventTime
            volumeAtLift = volumeNow()
            return event.downTime == volumeMovedDown
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (event.repeatCount == 0) {
            volumeDownHere = event.downTime
            val now = volumeNow()
            val before = volumeAtLift
            if (now != null && before != null && now != before) {
                volumeMovedDown = event.downTime
                DiagLog.i("key $name down: the volume already moved ($before -> $now); dropped")
                return true
            }
            return false
        }
        if (event.downTime == volumeMovedDown) return true
        val over = volumeUpHere >= event.downTime || volumeDownHere > event.downTime ||
            HomeGuardService.volumeKeyCameUp(event.keyCode, event.downTime) ||
            HomeGuardService.volumePressOver(this, event.downTime)
        if (!over) return false
        if (event.downTime != staleVolumeDown) {
            staleVolumeDown = event.downTime
            DiagLog.i("key $name #${event.repeatCount} repeats a press that is over; dropped")
        }
        return true
    }

    private fun logWindow() {
        val m = resources.displayMetrics
        val modes = if (Build.VERSION.SDK_INT >= 23) display()?.let { d ->
            val alt = if (Build.VERSION.SDK_INT >= 31) d.mode.alternativeRefreshRates.joinToString() else "?"
            "mode ${d.mode.modeId} ${d.mode.physicalWidth}x${d.mode.physicalHeight}@${d.mode.refreshRate} (seamless: $alt) of " +
                d.supportedModes.joinToString { "${it.modeId}:${it.physicalWidth}x${it.physicalHeight}@${it.refreshRate}" }
        } else null
        DiagLog.i(
            "display ${m.widthPixels}x${m.heightPixels} ${m.densityDpi}dpi, canvas density ${canvasDensity(m)}, uhd ${UhdCanvas.scale(this)} (${UhdCanvas.why}); $modes; " +
                "hwui ${systemProperty("debug.hwui.renderer")}, soft_layer=${DiagLog.softLayer(this)}, hw_bitmaps=${DiagLog.hardwareBitmaps(this)}, soft_clock=${DiagLog.softClock(this)} (gles ${DiagLog.glesMajor(this)}), saver_fade_offscreen=${DiagLog.saverFadeOffscreen(this)}",
        )
        val listener = ViewTreeObserver.OnDrawListener {
            draws++
            if (draws <= 3) DiagLog.i("draw $draws: ${window.decorView.width}x${window.decorView.height}, hw=${window.decorView.isHardwareAccelerated}")
        }
        drawLogger = listener
        window.decorView.viewTreeObserver.addOnDrawListener(listener)
        // A heartbeat for the first two minutes: whether frames come at all, keys arrive and Home is in.
        for (s in 2..120 step 6) idleHandler.postDelayed({
            val asked = SystemClock.uptimeMillis()
            Choreographer.getInstance().postFrameCallback {
                DiagLog.i(
                    "${s}s: frame after ${SystemClock.uptimeMillis() - asked} ms, draws $draws, " +
                        "focus ${window.decorView.hasWindowFocus()}, shown ${window.decorView.isShown}, " +
                        "state ${lifecycle.currentState}, apps ${vm.apps.size} loaded ${vm.loaded}, " +
                        "screensaver ${vm.screensaverVisible}, overlay ${vm.overlay}",
                )
            }
        }, s * 1000L)
    }

    private fun display(): android.view.Display? =
        if (Build.VERSION.SDK_INT >= 30) display else @Suppress("DEPRECATION") windowManager.defaultDisplay

    private fun systemProperty(key: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, key) as String
    }.getOrNull()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        DiagLog.i("window focus $hasFocus")
        if (!hasFocus) SystemScreensaver.noteHomeHidden()
        // Not before the real start: the view model reads settings from credential storage, and a
        // locked start losing the focus to the firmware's boot screen crashed the process once a
        // boot (Vidda X75 Ultra, MT9653, Android 11, issue #1788, the reporter's stack).
        if (!realStarted) return
        // A window of the TV's over Aerial's screensaver, still resumed beneath it: a key of the
        // firmware's own was pressed. Coocaa C10's hotkey popup sometimes took focus before the
        // key's lift reached Aerial, and the screensaver went on under it (issue #915, the
        // reporter's WindowManager log).
        if (!hasFocus && vm.resumed && vm.screensaverVisible) {
            DiagLog.i("a window came over the screensaver; ending it")
            hideScreensaver()
        }
    }

    override fun dump(prefix: String, fd: java.io.FileDescriptor?, writer: java.io.PrintWriter, args: Array<out String>?) {
        super.dump(prefix, fd, writer, args)
        if (locked) return
        // `... MainActivity report`: what tools/report.sh pastes into an issue. The guard's state
        // names the app in front, so only in the plain dump, which stays on the computer.
        if (args?.contains("report") == true) {
            writer.print(Diagnostics.report(this))
        } else {
            writer.println(HomeGuardService.diagnosticState())
            writer.println(KidsWatch.diagnosticState())
            DiagLog.dump(writer)
        }
    }

    // ---- Screensaver: Aerial's own, before the firmware's ad-carrying one can start ----

    private val idleHandler = Handler(Looper.getMainLooper())
    private val showScreensaver = Runnable { if (vm.resumed) startScreensaver(asked = false) }
    /** Back on the top row, 150 ms after its lift. */
    private val startAsked = Runnable { if (vm.resumed) startScreensaver(asked = true) }

    /** The Dolby Vision screensaver's start, fetched to disk while Home is still up (AerialStart.prepareAhead). */
    private val prepareScreensaver = Runnable {
        if (vm.resumed && !vm.screensaverVisible) lifecycleScope.launch { AerialStart.prepareAhead(this@MainActivity, SAVER_AHEAD_MS) }
    }

    /** Home's bounce did not bring Aerial back in time: the film lets its decoder go as usual. */
    /**
     * Hisense: Home back in front with the firmware still on HDMI (HisenseSources.releaseToAndroid).
     * Asked twice after a resume: once the window is in, and again after the stock launcher, which
     * may flash up on the way back, has had its moment to select the input again.
     */
    private val releaseInput = Runnable {
        if (!vm.resumed || Wallpapers.sourceInput != null) return@Runnable
        val app = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            if (vm.resumed) HisenseSources.releaseToAndroid(app)
        }
    }

    private val endHomeBounce = Runnable {
        if (vm.homeBounce) DiagLog.i("not back from Home's bounce; the film lets go")
        vm.homeBounce = false
    }

    /**
     * [asked]: Back, or "Start now", rather than the idle timer.
     *
     * Where Aerial's dream is the TV's screensaver (TCL), that dream is the one shown either way:
     * Home's own screensaver was a second one, which the TV's timer then replaced with the dream
     * (in its own quality), and which never held it off (TCL MT5879). With "System" chosen, Aerial
     * starts nothing on the timer, and Back starts the firmware's.
     */
    private fun startScreensaver(asked: Boolean) {
        AerialSettings.relock()
        // A parent who left Kids mode has walked away.
        Restricted.rearm()
        if (Wallpapers.screensaver == ScreensaverMode.System) {
            if (!asked) return
            if (!firmwareSaverFails && SystemScreensaver.startFirmware(this)) {
                // Only a dream can fail to show without a word; Xiaomi's is an app that opens.
                if (!SystemScreensaver.firmwareIsApp(this)) {
                    firmwareSaverAsked = true
                    dreamAskedAt = SystemClock.uptimeMillis()
                }
                return
            }
            // Nothing of the TV's own to show: Back did nothing at all there (Hisense E7K, MT9653,
            // Android 11, issue #2184: the dream set is Google's clock, and none ever comes up).
            DiagLog.i("no system screensaver to start; Aerial's clock instead")
            showOwnScreensaver()
            return
        }
        // Standby instead of a screensaver (issue #1436), on the timer only: Back must not put the
        // TV to sleep. Where the guard cannot do it (it went off since), the clock shows instead.
        if (Wallpapers.screensaver == ScreensaverMode.Sleep && !asked) {
            if (HomeGuardService.sleep("screensaver")) return
            DiagLog.i("standby chosen, but the guard cannot put the TV to sleep; the clock instead")
        }
        // Aerials over the aerial wallpaper, or the owner's videos over their video wallpaper: Home
        // carries the wallpaper's film on, the same player in the same format, so there is no black
        // between them; the dream would be a new player in a new window, and showed black even in
        // 4K (TCL MT5879). Not with Dolby Vision chosen by hand, which the wallpaper does not play.
        // Photos over a picture wallpaper the same way, from the picture Home already shows.
        val carry = saverCarriesWallpaper(this) || saverCarriesPicture()
        if (!carry && !dreamFails(this) && SystemScreensaver.isAerials(this)) {
            // The dream's film needs the decoder the wallpaper's holds: TCL MT5879 failed Dolby
            // Vision beside it and the dream fell back to 4K HEVC.
            LiveFilm.onHome?.letDecoderGo()
            if (SystemScreensaver.startDream(this)) {
                DiagLog.i("screensaver starts as the system's dream")
                firmwareSaverAsked = false
                dreamAskedAt = SystemClock.uptimeMillis()
                SystemScreensaver.noteDreamAsked()
                return
            }
            LiveFilm.onHome?.goOn()
        }
        showOwnScreensaver()
    }

    /** "System" chosen and Back started the firmware's screensaver, which dreamCheck looks after. */
    private var firmwareSaverAsked = false

    /** It did not show: for the rest of the process Back shows Aerial's clock. */
    private var firmwareSaverFails = false

    /** Home's own screensaver; with "System" chosen, the clock. */
    private fun showOwnScreensaver() {
        DiagLog.i("screensaver starts (${Wallpapers.screensaver})")
        HdrStills.homeSaver = true
        vm.screensaverVisible = true
        SelfCompile.onScreensaver { vm.screensaverVisible }
        // Holding the screen on keeps the firmware's screensaver from starting over ours. After a
        // long stretch, let go so the TV's own power policy can still turn the panel off. Not
        // where the screen never goes off: letting go only handed it to the firmware's
        // screensaver, Xiaomi's a minute later, 4 h into Aerial's (MiTV-MFTR0, 2026-10-27 03:35).
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!screenNeverOff()) idleHandler.postDelayed(releaseScreen, SCREENSAVER_HOLD_MS)
        // Personalize's 屏保后待机 (standbyAfterScreensaver): after the chosen stretch of
        // screensaving, standby through the guard, as the power button would. Every end of the
        // screensaver cancels it (hideScreensaver), and the run re-checks the flag, so a key press
        // a minute before never puts the TV down under the user's hands.
        val standbyAfter = AerialSettings.standbyAfterScreensaver
        if (standbyAfter > 0) idleHandler.postDelayed(standbyAfterSaver, standbyAfter * 60_000L)
    }
    private val releaseScreen = Runnable { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }

    /** Personalize's 屏保后待机 (standbyAfterScreensaver): fires only while the screensaver still shows. */
    private val standbyAfterSaver = Runnable {
        if (isDestroyed || !vm.screensaverVisible) return@Runnable
        val minutes = AerialSettings.standbyAfterScreensaver
        if (minutes <= 0) return@Runnable
        DiagLog.i("screensaver: going to standby after $minutes m of screensaving")
        HomeGuardService.sleep("screensaver standby")
    }

    /**
     * When Aerial last asked the system for its dream. The dream's starter closes at once and Home
     * resumes; a dream that shows pauses it again within a moment. Hisense VIDAA (MT9655, Android
     * 14, issue #525; T963D4, Android 11, issue #533) never shows it, so Home stayed in front, its
     * wallpaper's film let go for nothing.
     */
    private var dreamAskedAt = Long.MIN_VALUE / 2
    private var dreamChecking = false
    private val dreamCheck = Runnable {
        dreamChecking = false
        // Up to Android 10 the dream is a window over Home, which stays resumed: the focus says.
        // Shown: whether it came in time is for its first frame to say (dreamShowedAfter).
        if (!vm.resumed || !hasWindowFocus()) return@Runnable
        SystemScreensaver.forgetDreamAsked()
        if (firmwareSaverAsked) {
            firmwareSaverAsked = false
            firmwareSaverFails = true
            DiagLog.i("the system's screensaver did not show; Aerial's clock instead")
            showOwnScreensaver()
            return@Runnable
        }
        noteDreamFails(this)
        DiagLog.i("the system's dream did not show; Aerial's own screensaver instead")
        LiveFilm.onHome?.goOn()
        startScreensaver(asked = false)
    }
    private var swallowKeyUp = -1

    /** Keys whose press reached Aerial and which have not been lifted yet; see dispatchKeyEvent. */
    private val keysDown = HashSet<Int>()

    /**
     * Until when every key only finishes waking the screensaver. An IR remote can send one press as
     * two (TCL MT5879: a Down that woke it, then another that moved focus into the grid); Xiaomi's
     * Bluetooth remote never did.
     */
    private var wakeQuietUntil = 0L
    private var swallowTouch = false

    /** An app (or the stock launcher) was opened from the grid and Home has not been pressed since. */
    private var openedAppSinceHome = false
        set(value) {
            if (field && !value) backFromAppAt = SystemClock.uptimeMillis()
            field = value
            if (value) openedAppAt = SystemClock.uptimeMillis()
        }
    private var openedAppAt = Long.MIN_VALUE / 2
    private var backFromAppAt = Long.MIN_VALUE / 2

    private fun restartIdleTimer() {
        vm.lastInputAt = SystemClock.uptimeMillis()
        idleHandler.removeCallbacks(showScreensaver)
        idleHandler.removeCallbacks(prepareScreensaver)
        // Not once paused: keys still reach Aerial between onPause and the opened app's window
        // taking focus (TCL MT5879: a press 18 ms after onPause, focus gone 400 ms later), and a
        // timer set then would start the screensaver over the app's video (issue #974).
        if (!vm.resumed) return
        val never = AerialSettings.screensaverMinutes == AerialSettings.NEVER
        if (!never) {
            val idle = idleBeforeScreensaver()
            idleHandler.postDelayed(showScreensaver, idle)
            if (idle > SAVER_AHEAD_MS) idleHandler.postDelayed(prepareScreensaver, idle - SAVER_AHEAD_MS)
        }
        // Not with "System": the firmware's screensaver is wanted then, and holding the screen on
        // held it off (Xiaomi's starts on its own timer, screen_saver_timeout).
        val keepOn = Wallpapers.screensaver != ScreensaverMode.System &&
            if (never) screenNeverOff() else holdsOffTheDream()
        val held = window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
        if (keepOn && !held) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Let go once it is no longer wanted, as when "System" is chosen after a delay that held
        // off the dream: the flag stayed until Aerial restarted, and neither the screen nor the
        // firmware's screensaver went off (issue #1609, read from the code). Not while Aerial's
        // own screensaver shows, which holds the screen itself until releaseScreen.
        else if (!keepOn && held && !vm.screensaverVisible) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /**
     * Aerial's screensaver has to start before the firmware's (ad-carrying) one. Xiaomi keeps its
     * delay in system/screen_saver_timeout: 120000 on some MiTV-MFTR0 units, 480000 on others, -1
     * when off. Start 15 s ahead of it when it is shorter than the delay chosen in Personalize.
     */
    /**
     * "Never" for the screensaver, on a TV whose screen itself never goes off: Home keeps the
     * screen on, which also holds off the firmware's own screensaver. Xiaomi's HyperOS one is not
     * the system's (screen_saver_timeout, 8 minutes on MiTV-MFTR0) and came up over Home anyway,
     * read as the screensaver "jumping back" to Xiaomi's. Where the screen does go off, that stays.
     */
    private fun screenNeverOff(): Boolean =
        runCatching { Settings.System.getLong(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) }.getOrDefault(0L) >= 24 * 60 * 60 * 1000L

    private fun idleBeforeScreensaver(): Long {
        val chosen = AerialSettings.screensaverMinutes * 60_000L
        // Where Aerial's dream is the TV's screensaver, the TV starts it on its own after
        // screen_off_timeout (TCL MT5879: 2 minutes); Home starts its own first, so that the
        // aerial wallpaper's film can carry on (startScreensaver).
        val firmware = firmwareScreensaverDelay() ?: dreamDelay()?.takeUnless { holdsOffTheDream() }
        return if (firmware != null && firmware > 0) minOf(chosen, maxOf(30_000L, firmware - 15_000L))
        else chosen
    }

    private fun firmwareScreensaverDelay(): Long? =
        runCatching { Settings.System.getLong(contentResolver, "screen_saver_timeout") }.getOrNull()?.takeIf { it > 0 }

    private fun dreamDelay(): Long? =
        if (SystemScreensaver.isAerials(this)) runCatching { Settings.System.getLong(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT) }.getOrNull()?.takeIf { it > 0 } else null

    /**
     * Where the TV's own delay for Aerial's dream is shorter than the one chosen in Personalize,
     * Home holds the screen on until its own screensaver starts, rather than starting 15 s ahead
     * of the TV: Coocaa C10 keeps screen_off_timeout at 60 s and its settings do not change it, so
     * every choice came out as 45 s (#732). Only Aerial's dream is held off this way; a firmware
     * screensaver of its own (screen_saver_timeout) is still beaten to it. The flag is the Home
     * window's, so it lets go as the dream covers Home and the TV's power policy goes on from there.
     */
    private fun holdsOffTheDream(): Boolean {
        if (firmwareScreensaverDelay() != null) return false
        val dream = dreamDelay() ?: return false
        return AerialSettings.screensaverMinutes * 60_000L > dream - 15_000L
    }

    private fun hideScreensaver() {
        if (vm.screensaverVisible) DiagLog.i("screensaver ends")
        HdrStills.homeSaver = false
        vm.screensaverVisible = false
        idleHandler.removeCallbacks(releaseScreen)
        idleHandler.removeCallbacks(standbyAfterSaver)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private val latePress = LatePress(ViewConfiguration.getLongPressTimeout().toLong())

    /** The late keys were looked into, once per Home; see HomeGuardService.keysComeLate. */
    private var lateKeysLooked = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (locked) return super.dispatchKeyEvent(event)
        if (event.keyCode == dreamWokeKey) {
            DiagLog.i("key ${KeyEvent.keyCodeToString(event.keyCode)} #${event.repeatCount} is the rest of the press that woke the dream")
            if (event.action == KeyEvent.ACTION_UP) { dreamWokeKey = -1; return true }
            if (event.repeatCount > 0) return true
            dreamWokeKey = -1 // a new press of the same key
        }
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (dropVolumeKey(event)) return true
        } else if (event.action == KeyEvent.ACTION_UP) {
            volumeAtLift = volumeNow()
        }
        if (keysLogged++ < 200) DiagLog.i("key ${KeyEvent.keyCodeToString(event.keyCode)} ${if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"} #${event.repeatCount} at ${event.eventTime}, view focused ${currentFocus != null}")
        if (latePress.drops(event.action, event.keyCode, event.repeatCount, event.eventTime, SystemClock.uptimeMillis())) return true
        if (latePress.inARow >= LATE_PRESSES && !lateKeysLooked &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN && event.keyCode != KeyEvent.KEYCODE_VOLUME_MUTE
        ) {
            lateKeysLooked = true
            HomeGuardService.keysComeLate(this)
        }
        restartIdleTimer()
        // A press after Back asked for the screensaver, before it came up, cancels it. Otherwise
        // Back pressed twice queued a second start, which brought the screensaver back 150 ms
        // after the next key had ended it: Back pressed to leave it toggled it on and off four
        // times in 1.5 s (XGIMI H6 4K, issue #1618, the reporter's diag log).
        if (event.action == KeyEvent.ACTION_DOWN) idleHandler.removeCallbacks(startAsked)
        // A lift whose press never reached Aerial: Coocaa C10's hotkey service takes the press of
        // its focus and settings keys and lets only the lift through (issue #915, the reporter's
        // WindowManager log). In the screensaver that lift ends it as a press would.
        val loneLift = event.action == KeyEvent.ACTION_UP && !event.isCanceled && event.keyCode !in keysDown
        if (event.action == KeyEvent.ACTION_DOWN) keysDown += event.keyCode else keysDown -= event.keyCode
        // The key that wakes the screensaver only wakes it, silently.
        if (!vm.screensaverVisible && event.keyCode != swallowKeyUp) Sounds.onKey(event)
        // Left / right step through the films or photos and keep the screensaver up.
        if (vm.screensaverVisible && vm.screensaverSkips.onKey(event)) return true
        if (vm.screensaverVisible && loneLift) {
            DiagLog.i("key ${KeyEvent.keyCodeToString(event.keyCode)} lifted with no press; ending the screensaver")
            hideScreensaver()
            wakeQuietUntil = SystemClock.uptimeMillis() + WAKE_QUIET_MS
            return true
        }
        if (vm.screensaverVisible && event.action == KeyEvent.ACTION_DOWN) {
            // The key that wakes the screen only wakes it; it does not also move focus or open an app.
            hideScreensaver()
            swallowKeyUp = event.keyCode
            wakeQuietUntil = SystemClock.uptimeMillis() + WAKE_QUIET_MS
            return true
        }
        // The waking key, repeats included, through to its lift; and anything else just after.
        if (event.keyCode == swallowKeyUp) {
            if (event.action == KeyEvent.ACTION_UP) swallowKeyUp = -1
            return true
        }
        if (event.eventTime < maxOf(wakeQuietUntil, dreamWokeAt + WAKE_QUIET_MS)) {
            DiagLog.i("key ${KeyEvent.keyCodeToString(event.keyCode)} right after waking, ignored")
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (locked) return super.dispatchTouchEvent(event)
        restartIdleTimer()
        // As with keys: the touch that ends the screensaver only ends it, through to the lift.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            idleHandler.removeCallbacks(startAsked)
            swallowTouch = vm.screensaverVisible
            if (swallowTouch) hideScreensaver()
        }
        if (swallowTouch) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) swallowTouch = false
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (locked) return
        // Who started it: a Home the recent apps start looks like the key's (issue #2098).
        val from = if (Build.VERSION.SDK_INT >= 22) referrer?.host else null
        DiagLog.i("onNewIntent ${intent.action} from $from${if (intent.hasCategory(Intent.CATEGORY_HOME)) " home" else ""}${if (intent.hasExtra(EXTRA_FROM_HOME_KEY)) " key" else ""}")
        if (intent.getBooleanExtra(EXTRA_WOKE, false)) openBootSource("brought back on wake")
        if (intent.getBooleanExtra(EXTRA_REOPEN_BOOT, false)) openBootSource("covered by the stock launcher", again = true)
        if (intent.action == ACTION_PREVIEW_SCREENSAVER) {
            idleHandler.post { startScreensaver(asked = true) }
            return
        }
        // Some Skyworth/Coocaa firmwares answer Home by starting persist.service.homepage.pkg/cls
        // themselves, with no action and no category: Home on Home never reset the focus
        // (7S77_M2, MStar M7221, Android 8.0, issue #1508; the reporter patched 1.95 with this
        // and checked it). Aerial's own starts of this activity all carry ACTION_MAIN.
        val homeByComponent = intent.action == null && intent.component?.packageName == packageName
        if (intent.hasCategory(Intent.CATEGORY_HOME) || intent.action == Intent.ACTION_MAIN || homeByComponent) {
            if (broughtBackByRecents(intent)) {
                DiagLog.i("Home started from the recent apps; it stays as it was left")
                openedAppSinceHome = false
                return
            }
            // Since 1.11 Home Guard answers Home from an app by bringing Aerial back with this same
            // intent, so the intent alone cannot tell Home-on-Home from coming back from an app.
            vm.onHomePressed(resetFocus = !openedAppSinceHome)
            openedAppSinceHome = false
        }
    }

    /**
     * Back in the recent apps, opened over Aerial, does not close them: SystemUI starts Home, with
     * the action and category the Home key starts it with. Taken for the key, it put Home back on
     * its first tile and shut the open folder (S905L3AB box, Android 9, issue #2098; the same on
     * the Android 9 emulator). SystemUI announces it as "homekey" too, but it is the caller, where
     * the key's start comes from the system itself with FROM_HOME_KEY. Not after standby, when
     * Home starts afresh.
     */
    private fun broughtBackByRecents(intent: Intent): Boolean = Build.VERSION.SDK_INT >= 22 &&
        intent.hasCategory(Intent.CATEGORY_HOME) && !intent.hasExtra(EXTRA_FROM_HOME_KEY) &&
        returnsFromRecents(referrer?.host, SystemClock.uptimeMillis(), awayFrom = pausedAt, screenOffAt = screenOffAt, recents = recentsPackage())

    private var pausedAt = Long.MIN_VALUE / 2
    private var screenOffAt = Long.MIN_VALUE / 2

    override fun onStart() {
        super.onStart()
        if (locked) return
        startWork()
    }

    /** What onStart does once the user is unlocked; also run by a start that was locked before. */
    private fun startWork() {
        DiagLog.i("onStart")
        SelfCompile.onHomeStarted(this)
        // The phone and computer page, at any time the TV is on (only once unlocked: its token is
        // in credential-protected storage).
        val appCtx = applicationContext
        lifecycleScope.launch(Dispatchers.IO) {
            PhoneServer.listen(appCtx)
            GuardSetup.ensureEnabled(appCtx)
        }
        idleHandler.postDelayed({ GuardSetup.rebindIfStalled(appCtx) }, 5_000)
        vm.reloadIfPackagesChanged()
        Receivers.register(
            this, packageReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            },
            ContextCompat.RECEIVER_EXPORTED,
        )
        Receivers.register(
            this, volumeReceiver,
            // Mute changes too: Sony BRAVIA VH21 (Android 12) mutes music at power-on and its
            // audio output service unmutes it a while later with no volume change, and Control
            // Center went on showing muted with sound playing (issue #1530: ADJUST_MUTE, then
            // ADJUST_UNMUTE 19 min later, both from com.sony.dtv.audiooutput).
            IntentFilter("android.media.VOLUME_CHANGED_ACTION").apply { addAction("android.media.STREAM_MUTE_CHANGED_ACTION") },
            ContextCompat.RECEIVER_EXPORTED,
        )
        Receivers.register(
            this, dayReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        getSystemService<ConnectivityManager>()?.let { cm ->
            if (Build.VERSION.SDK_INT >= 24) cm.registerDefaultNetworkCallback(networkCallback)
            // A request leaves VPNs out unless told otherwise; the status pill shows one coming up (issue #809).
            else cm.registerNetworkCallback(NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), networkCallback)
        }
        // Apps can change while Aerial is in the background without it hearing about it: the
        // package receiver above is unregistered in onStop, so nothing arrives then.
        // reloadIfPackagesChanged (above) already reloads when PackageManager's change counter has
        // moved (Android 8+), and reloads unconditionally on older Android, where there is none.
        // Reloading here as well threw that check away: every return to Home rebuilt all the tiles
        // for nothing (measured 100-380 ms, main thread held 204 ms at times), and on a cold start
        // it cancelled the load init() had begun and ran it again. On this TCL the guard brings
        // Aerial back several times a minute, so each bounce cost a full rebuild.
        Wallpapers.refreshDailyIfStale()
        Wallpapers.rotateIfDue()
        Weather.refreshIfStale()
        Updates.checkIfStale()
    }

    override fun onResume() {
        super.onResume()
        if (locked) return
        resumeWork()
    }

    /** The screen turned (to portrait, #1416) or resized: pictures follow the window's new shape. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (realStarted) Wallpapers.fitScreen(this)
    }

    /** What onResume does once the user is unlocked; also run by a start that was locked before. */
    private fun resumeWork() {
        vm.resumed = true
        // Where a screen-on broadcast was missed: the screen's own state.
        vm.screenOff = getSystemService<PowerManager>()?.isInteractive == false
        CecSwitch.register(this)
        if (!minuteReceiverOn) {
            // TIME_TICK is a protected system broadcast; it is only delivered to registered receivers.
            Receivers.register(this, minuteReceiver, IntentFilter(Intent.ACTION_TIME_TICK), ContextCompat.RECEIVER_NOT_EXPORTED)
            minuteReceiverOn = true
        }
        KidsWatch.homeInFront = true
        DroidlogicTvControl.homeInFront()
        Weather.whileShown(true)
        idleHandler.removeCallbacks(endHomeBounce)
        vm.homeBounce = false
        DiagLog.i("onResume; screensaver after ${idleBeforeScreensaver() / 1000} s")
        if (SystemClock.uptimeMillis() - dreamAskedAt < 1_000) {
            dreamChecking = true
            idleHandler.postDelayed(dreamCheck, 1_500)
        }
        restartIdleTimer()
        GuardSetup.setHomeInFront(this, true)
        HomeGuardService.onAerialResumed(this)
        Updates.onHomeResumed()
        vm.refreshSystem()
        if (!resumedInProcess) {
            resumedInProcess = true
            val age = if (Build.VERSION.SDK_INT >= 24) SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime() else -1L
            if (BootOpen.dueAfterColdWake(this, age)) openBootSource("first in front after a cold wake")
        }
        // Back in front by any route (Home was handled in onNewIntent, which runs first; Back from
        // the app lands here directly), so the next Home press is a Home-on-Home again. Not for an
        // app opened just now, in this resume or the onCreate / onNewIntent before it (what the TV
        // starts on opens from its own entry without suspending): cleared, the guard took that app
        // for a cover of Home and pulled Aerial over it (MiTV-MFTR0 wake, 2026-11-08).
        if (SystemClock.uptimeMillis() - openedAppAt > JUST_OPENED_MS) {
            openedAppSinceHome = false
            leftForAnApp = false
        }
        LaunchFallback.next()?.let { page ->
            // Only where the page truly closed: Hisense's network page (85E5N, MT9653, Android 11)
            // is a panel over Aerial, which resumes beneath it without window focus, and the next
            // page then opened beside the panel (issues #948 #976, the reporters' logs).
            idleHandler.postDelayed({
                if (vm.resumed && hasWindowFocus()) {
                    DiagLog.i("the page just opened closed at once; opening ${page.component ?: page.action}")
                    open(page)
                } else {
                    DiagLog.i("back in front under a window of the page just opened; not opening ${page.component ?: page.action}")
                }
            }, FALLBACK_FOCUS_MS)
        }
        GuardSetup.rebindForJmgoKeys(this)
        if (HisenseSources.switchesThroughTransition(this)) {
            idleHandler.removeCallbacks(releaseInput)
            idleHandler.postDelayed(releaseInput, 150)
            idleHandler.postDelayed(releaseInput, 850)
        }
    }

    override fun onPause() {
        super.onPause()
        if (locked) return
        vm.resumed = false
        pausedAt = SystemClock.uptimeMillis()
        if (minuteReceiverOn) { runCatching { unregisterReceiver(minuteReceiver) }; minuteReceiverOn = false }
        KidsWatch.homeInFront = false
        Weather.whileShown(false)
        Updates.onHomePaused()
        DiagLog.i("onPause")
        leftForAnApp = openedAppSinceHome
        GuardSetup.setHomeInFront(this, false)
        if (HomeGuardService.onAerialPaused()) {
            // Only Home's bounce: the film plays on, unless Aerial is not back soon after all
            // (Home pressed again and again, the recent apps opened).
            vm.homeBounce = true
            idleHandler.removeCallbacks(endHomeBounce)
            idleHandler.postDelayed(endHomeBounce, HOME_BOUNCE_MS)
        }
        idleHandler.removeCallbacks(showScreensaver)
        idleHandler.removeCallbacks(dreamCheck)
        idleHandler.removeCallbacks(releaseInput)
        // From Android 11 the dream is an activity: paused while waiting for it, it showed, and its
        // first frame says whether in time (dreamShowedAfter).
        dreamChecking = false
        hideScreensaver()
    }

    override fun onStop() {
        super.onStop()
        if (locked) return
        DiagLog.i("onStop")
        SelfCompile.onHomeStopped()
        // Out of sight after all: no bounce to wait out (homeBounce).
        idleHandler.removeCallbacks(endHomeBounce)
        vm.homeBounce = false
        // An app, the screensaver or standby in front: the PIN is asked again, as in Lite (#718).
        AerialSettings.relock()
        unregisterReceiver(packageReceiver)
        unregisterReceiver(volumeReceiver)
        unregisterReceiver(dayReceiver)
        runCatching { getSystemService<ConnectivityManager>()?.unregisterNetworkCallback(networkCallback) }
    }

    /** Opens an app, growing it out of its tile. */
    private fun launch(app: AppEntry, bounds: Rect?) {
        // Kids and Elders mode shows only its own tiles, and none while locked; this is the last word.
        if (Restricted.active && (app.key !in Restricted.allowed || Restricted.lock != null)) {
            DiagLog.i("kids: ${app.key} not opened")
            return
        }
        // The TV's settings app behind the parental PIN as well, not only Control Center's button.
        if (AerialSettings.locked && SystemProbe.isSettingsApp(this, app.packageName)) {
            vm.whenUnlocked { launch(app, bounds) }
            return
        }
        openedAppSinceHome = true
        SystemProbe.settingsTileIntent(this, app.packageName)?.let {
            open(it)
            return
        }
        // The stock launcher (Xiaomi's PatchWall, with the maker's own iQIYI / Mango content) opens
        // through the system Home action where it can; see HomeGuardService.openStockLauncher.
        if (HomeGuardService.isStockHome(app.packageName) &&
            HomeGuardService.openStockLauncher(app.packageName) { startStockLauncher(app) }
        ) return
        val options = bounds?.asFocusedTile()?.let {
            ActivityOptions.makeScaleUpAnimation(
                window.decorView, it.left.toInt(), it.top.toInt(), it.width.toInt(), it.height.toInt(),
            ).toBundle().apply {
                // The options name Aerial's package, and on TCL 65C6 (MStar m7221, Android 8) the
                // app opened with them ran as Aerial's: 云视听极光 failed its settings read for a
                // package not its own and 凤凰秀's packer refused to load; both opened from adb
                // (issue #590). A scale-up needs no package; not yet tried on that TV.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) remove("android:activity.packageName")
            }
        }
        // The guard not running: PatchWall's own home all the same (StandIn.homeBehind).
        if (openHomeBehind(app)) {
            HomeGuardService.allowStockLauncher(this)
            return
        }
        // Xiaomi's settings tile can close at once like Control Center's button (issue #834).
        LaunchFallback.arm(if (app.packageName == "com.xiaomi.mitv.settings") SystemProbe.settingsFallbacks(this) else emptyList())
        // Older Konka: an input tile switches like Control Center's list, the input first and then
        // its page; started directly it showed the input last used (Konka 828, Android 5.0.1, 1.83:
        // the list switched, the tiles did not; issue #710, the reporter's local build).
        if (app.source != null && KonkaSources.needsSwitch(app.launchIntent())) {
            open(app.launchIntent())
            return
        }
        try {
            FilmAfterInput.noteOpened(this, app.launchIntent())
            if (app.source != null) allowInputThroughHome(app.launchIntent())
            // Xiaomi's children's desk is a screen of PatchWall: the guard, which reads the
            // firmware's running_package_name, took com.mitv.tvhome coming up for a Home press and
            // brought Aerial back 0.2 s after the tile opened it (MiTV-MFFU0, issue #1918, the
            // reporter's log; MiTV-MFTR0 the same). Opened on purpose, like PatchWall's own tile.
            // The visit is for that screen alone: Back out of it uncovers PatchWall's home, which
            // then goes the way of any stock launcher (issue #2080).
            if (app.shortcut != null && isHomeApp(app.component.packageName)) {
                HomeGuardService.allowStockLauncher(this, place = app.component)
            }
            if (HisiliconTpvSources.open(this, app.launchIntent())) return
            if (DroidlogicTvControl.openHaier(this, app.launchIntent())) return
            if (HisenseSources.open(this, app.launchIntent())) return
            startActivity(settingsLaunchIntent(this, app.launchIntent()), options)
        } catch (e: Exception) {
            // XGIMI (GMUI): nothing answers the passthrough intent a source tile carries, so the tile
            // opens the source page of its settings service instead (issue #241).
            if (app.source != null && (SystemProbe.openXgimiInput(this, app.launchIntent()) || SystemProbe.openInputPicker(this))) return
            // PatchWall's entry needs its permission whether or not the guard runs, and with the
            // guard switched off its tile did nothing (MiTV-ANSP0, Android 9, issue #971).
            if (e is SecurityException && startStockLauncher(app)) {
                // Opened on purpose all the same. In a process the firmware had just killed the
                // guard had not bound yet, so isStockHome said no above, and once bound it took
                // PatchWall for one the TV raised (MiTV-ANSP0, Android 9, issue #971, PR #1216).
                if (isHomeApp(app.packageName)) HomeGuardService.allowStockLauncher(this)
                return
            }
            Toast.makeText(this, getString(R.string.launch_failed, app.label), Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * The stock launcher's own entry, or one of the same page Aerial may start (StandIn, issue
     * #971), or its component started with MAIN alone (startStockDirectly, Coocaa only).
     */
    private fun isHomeApp(pkg: String): Boolean = runCatching {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .any { it.activityInfo.packageName == pkg }
    }.getOrDefault(false)

    private fun startStockLauncher(app: AppEntry): Boolean {
        if (openHomeBehind(app)) return true
        val intent = app.launchIntent()
        return try {
            startActivity(intent)
            true
        } catch (e: SecurityException) {
            val standIn = StandIn.find(this, app.component)
            DiagLog.i("${app.component.className} needs a permission; opening ${standIn?.className ?: "nothing"} instead")
            standIn != null && runCatching {
                startActivity(Intent(Intent.ACTION_MAIN).setComponent(standIn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess || startStockDirectly(app)
        } catch (e: Exception) {
            startStockDirectly(app)
        }
    }

    /** PatchWall's home where its entry is another app's screen (StandIn.homeBehind, issue #2157). */
    private fun openHomeBehind(app: AppEntry): Boolean {
        if (app.source != null || app.shortcut != null) return false
        val home = StandIn.homeBehind(this, app.component) ?: return false
        DiagLog.i("${app.component.className} is not ${app.packageName}'s own page; opening ${home.className}")
        return runCatching {
            startActivity(Intent(Intent.ACTION_MAIN).setComponent(home).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
    }

    /**
     * The stock launcher by its component, with MAIN alone and no category. From Android 13 an
     * explicit start from an app that targets it has to match one of the target's intent filters,
     * and Coocaa's launchers declare only their own categories: on Skyworth 8R734_A7HP the
     * launcher-category start of the 原桌面 tile was "Access blocked" (Intent does not match
     * component's intent filter), and the Home press after it came back to Aerial, the Home the
     * firmware is set to. MAIN alone is what those filters take
     * (com.coocaa.aigc.home.home.rootpage.HomeActivity: MAIN +
     * coocaa.intent.category.MYAPP_DISMISS).
     */
    private fun startStockDirectly(app: AppEntry): Boolean {
        // Coocaa firmware from Android 12 only. On every other TV a failed stock-launcher start
        // used to end there; trying the component once more with MAIN alone would change what those
        // TVs do, so keep the extra attempt behind the same check bringBackIntent() uses.
        if (!hidesStandardTasks(this)) return false
        return runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN).setComponent(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
            )
        }.isSuccess
    }

    /**
     * An input opened through an activity that is also one of the TV's Homes, which the guard
     * would take for the stock launcher and close: JMGO H931's com.jmgo.tv/.MainActivity tunes the
     * input and is a Home candidate as well (issue #1481). Opened on purpose, like its tile. Also a
     * place inside the stock launcher (Apps.shortcuts), which names only the package.
     */
    private fun allowInputThroughHome(intent: Intent) {
        val pkg = intent.component?.packageName ?: intent.`package` ?: return
        if (pkg != packageName && isHomeApp(pkg)) HomeGuardService.allowStockLauncher(this)
    }

    private fun open(intent: Intent) {
        FilmAfterInput.noteOpened(this, intent)
        if (HisiliconTpvSources.open(this, intent)) return
        if (MstarSources.open(this, intent)) return
        if (intent.hasExtra("inputSrc")) allowInputThroughHome(intent)
        // Older Konka: the input first, then its page, which only shows what is on (issue #710).
        if (KonkaSources.needsSwitch(intent)) {
            val app = applicationContext
            kotlin.concurrent.thread(name = "AerialKonkaInput") {
                KonkaSources.switchTo(app, intent)
                runOnUiThread { startPage(intent) }
            }
            return
        }
        startPage(intent)
    }

    private fun startPage(intent: Intent) {
        try {
            SystemProbe.startSettingsIntent(this, bareOnRewritingFirmware(intent))
        } catch (e: Exception) {
            // XGIMI (GMUI): its inputs carry a passthrough intent that nothing answers, so switching
            // goes through the source page of its settings service (issue #241).
            if (intent.data?.host == "android.media.tv" &&
                (SystemProbe.openXgimiInput(this, intent) || SystemProbe.openInputPicker(this))
            ) return
            LaunchFallback.next()?.let { return open(it) }
            Toast.makeText(this, R.string.unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * An intent naming the activity it resolves to, on the firmware that hands every start the
     * launcher's own package: uninstall and app info carry `ACTION_DELETE` /
     * `ACTION_APPLICATION_DETAILS_SETTINGS` and die on the way in exactly like a tile does (#590, see
     * [app.orchard.tv.apps.AppEntry.launchIntent]). Extras go when the action does, so intents that
     * already name a component, and every firmware without the property, are returned untouched.
     */
    private fun bareOnRewritingFirmware(intent: Intent): Intent {
        if (!rewritesLauncher) return intent
        // A named activity started as MAIN dies the same way: TCL's settings (com.tcl.settings
        // .ui.MainActivity, Settings' gear and the settings key) came up and ended at once, while
        // the bare component opened it (75V2, sugarcane / m7221, Android 8, issue #2084, the
        // reporter's am start A/B). Its other actions (WIFISETTING) were left alone and opened.
        if (intent.component != null) {
            if (intent.action != Intent.ACTION_MAIN) return intent
            return Intent().setComponent(intent.component).setData(intent.data)
                .apply { intent.extras?.let { putExtras(it) } }
                .addFlags(intent.flags or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val target = runCatching { packageManager.resolveActivity(intent, 0)?.activityInfo }.getOrNull()
            ?: return intent
        return Intent().setComponent(ComponentName(target.packageName, target.name))
            .setData(intent.data)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    companion object {
        /** How long the film waits for Aerial to come back from Home's bounce (MFTR0: 120-290 ms). */
        private const val HOME_BOUNCE_MS = 500L

        /**
         * How long after coming back from a page that closed at once Aerial waits for its window's
         * focus before opening the next page (LaunchFallback). Focus followed onResume within
         * 50 ms on Xiaomi MiTV-MFFU0 (issue #984's log).
         */
        private const val FALLBACK_FOCUS_MS = 400L

        /**
         * How long before the screensaver its start is fetched: the moment's 6 MB took 1-2 s from
         * Apple on Xiaomi MiTV-MFTR0, after the index.
         */
        private const val SAVER_AHEAD_MS = 8_000L

        /**
         * The system's dream did not show when asked (see dreamCheck): for the rest of the process,
         * and from the second time on this firmware build also for later ones. Known only for the
         * process, every first screensaver after Aerial restarted waited on a dream that never came
         * and showed black meanwhile (Coocaa C10, Android 9, issue #915). Twice, so that one slow
         * start does not give up a dream that works; a dream that shows, or a firmware update,
         * starts the count again.
         */
        private var dreamFailsNow = false

        private fun dreamFails(context: Context): Boolean = dreamFailsNow || dreamFailCount(context) >= 2

        private fun dreamFailCount(context: Context): Int {
            val prefs = context.getSharedPreferences("system", MODE_PRIVATE)
            return if (prefs.getString(DREAM_FAILS_ON, null) == Build.FINGERPRINT) prefs.getInt(DREAM_FAILS, 0) else 0
        }

        private fun noteDreamFails(context: Context) {
            dreamFailsNow = true
            context.getSharedPreferences("system", MODE_PRIVATE).edit()
                .putString(DREAM_FAILS_ON, Build.FINGERPRINT).putInt(DREAM_FAILS, dreamFailCount(context) + 1).apply()
        }

        /**
         * The dream Home asked for showed its first frame [blackMs] after Home's window went. Slower
         * than Home's own screensaver would have been counts as not showing: Coocaa C10 (Android 9,
         * issue #915) cold-started SystemUI for every dream, 1.2 to 2.7 s of black each time, for
         * the first eight screensavers after every boot, since the dream did show in the end.
         */
        fun dreamShowedAfter(context: Context, blackMs: Long) {
            if (blackMs <= DREAM_BLACK_MS) return noteDreamShown(context)
            DiagLog.i("the system's dream showed after $blackMs ms of black; Aerial's own screensaver from now on")
            noteDreamFails(context)
        }

        private const val DREAM_BLACK_MS = 2_000L

        private fun noteDreamShown(context: Context) {
            if (dreamFailCount(context) > 0) context.getSharedPreferences("system", MODE_PRIVATE).edit().remove(DREAM_FAILS).apply()
        }

        /** An app opened this recently is still on its way to the front; see onResume. */
        private const val JUST_OPENED_MS = 1_000L
        private const val DREAM_FAILS_ON = "dream_fails_on"
        private const val DREAM_FAILS = "dream_fails"

        /**
         * Whether Aerial was last left for an app it opened itself, and has not been back since.
         * BootReceiver leaves such an app in front: Xiaomi MiTV-ANTL0 (Android 5.1.1) sent
         * BOOT_COMPLETED three minutes after Aerial had come up as Home, and Aerial then covered
         * the live TV or Bilibili the user had opened from it, once per boot (issue #1024's log).
         */
        @Volatile
        var leftForAnApp = false
            private set

        /** Whether Home has been resumed in this process yet (BootOpen.dueAfterColdWake). */
        private var resumedInProcess = false

        /** See handOverToFirmwareFallbackHome; for this process. */
        private var handedOverAtBoot = false

        /**
         * The firmware's FallbackHome Aerial left the locked boot to may never show: on XGIMI Z6X
         * (dragon_healthy, mt5889, Android 11, low RAM; com.android.newsettings' FallbackHome) the
         * boot sat 23 minutes with no window at all and sys.boot_completed unset, until Aerial was
         * started by hand; then the boot finished at once (issue #1126, the reporter's 1.82 log).
         * If the boot has not finished [HAND_OVER_WATCH_MS] after the hand-over, Aerial shows its
         * own locked screen after all (the hand-over is once per process). Long enough not to undo
         * the hand-over where the boot is slow but going (Redmi Projector, issues #684 #688).
         */
        private fun watchHandOver(context: Context) {
            Handler(Looper.getMainLooper()).postDelayed({
                val booted = runCatching {
                    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                        .invoke(null, "sys.boot_completed") as String
                }.getOrNull()
                if (booted == "1") return@postDelayed
                DiagLog.i("boot not finished ${HAND_OVER_WATCH_MS / 1000} s after leaving it to the firmware's FallbackHome; showing Aerial")
                runCatching {
                    context.startActivity(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }, HAND_OVER_WATCH_MS)
        }

        private const val HAND_OVER_WATCH_MS = 90_000L
        private val AOSP_FALLBACK_HOMES = setOf("com.android.settings.FallbackHome", "com.android.tv.settings.system.FallbackHome", "com.android.tv.settings.ui.activity.FallbackHome")

        /**
         * How Home Guard and the boot receiver bring Aerial back: the same task the launcher entry uses,
         * unless Aerial is the system's Home. Then it is a Home intent (CATEGORY_HOME, package only, no
         * component), so the system makes it a home-type task. On Skyworth 8R734_A7HP (titanite,
         * Android 13) a fresh standard task for MainActivity kept its task surface hidden in
         * SurfaceFlinger (flags 0x1) while WindowManager had it visible and focused: input found the
         * window NOT_VISIBLE and every key ended in an ANR, then a kill and the same again. That
         * firmware's Task.prepareSurfaces re-applies the visibility every frame only for home-type
         * root tasks, and Aerial started as Home showed and took keys at once. Where Aerial is not the
         * system's Home the category stays off: it made the system open a second, home-type task with
         * a fresh MainActivity every time (Xiaomi MiTV-MFTR0, 1.11). Only on Coocaa firmware from
         * Android 12 ([hidesStandardTasks]): other TVs with Aerial as their Home keep the start they had.
         */
        fun bringBackIntent(context: Context): Intent {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val intent = if ((hidesStandardTasks(context) && isSystemHome(context)) || jmgoHidesStandardTasks(context)) {
                home.setPackage(context.packageName)
            } else {
                Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
            }
            return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }

        /**
         * JMGO firmware from Android 13: a standard task's surface stays hidden as on Coocaa's
         * (window drawn, no visible region in SurfaceFlinger, keys NOT_VISIBLE), and a Home intent
         * for Aerial's package made a home-type task that showed at once (JMGO N1 Air 4th gen
         * K637CN, firmware 1.1.31.15, issue #1924, the reporter's dumpsys of both starts; S621
         * the same, docs/devices/jmgo-s621.md). There Aerial is never the system's Home, since
         * JmgoWmHook sets JMGO's launcher back as preferred on every Home, so the Home start is
         * not tied to [isSystemHome] as on Coocaa. Known by JMGO's launcher being installed.
         */
        internal fun jmgoHidesStandardTasks(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 33 &&
                runCatching { context.packageManager.getPackageInfo("com.jmgo.launcher", 0) }.isSuccess

        /**
         * Coocaa firmware (com.tianci.system) from Android 12, where a standard task's surface can stay
         * hidden (see [bringBackIntent]). Seen on Skyworth 8R734_A7HP and 8R721_A5FP (titanite,
         * Android 13, PR #992), and on 85A6F Ultra 8H723_A6FU (Android 12, issue #1933): the window
         * stayed visible=false / NOT_VISIBLE after the boot start and every Home press, and the
         * reporter's `am start -c HOME -p app.orchard.tv -f 0x10200000` showed it and took keys at once.
         */
        internal fun hidesStandardTasks(context: Context): Boolean =
            Build.VERSION.SDK_INT >= 31 &&
                runCatching { context.packageManager.getPackageInfo("com.tianci.system", 0) }.isSuccess

        /**
         * Whether the system's Home is Aerial. Also when no Home is chosen yet but Aerial is one of
         * them (the system's resolver comes back): early in a boot, or with a second Home such as
         * Dangbei's launcher installed next to it.
         */
        fun isSystemHome(context: Context): Boolean = runCatching {
            val pm = context.packageManager
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            resolved == context.packageName ||
                (resolved == "android" &&
                    pm.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.packageName == context.packageName })
        }.getOrDefault(false)

        const val SCREENSAVER_HOLD_MS = 4 * 60 * 60 * 1000L

        /** How often an open Control Center looks again at what it shows. */
        private const val PANEL_REFRESH_MS = 3_000L

        /** How long the app the TV starts on waits for a network at most. */
        private const val BOOT_APP_NETWORK_WAIT_MS = 20_000L
        /** The pre-mute came 2.4–2.8 s after the reopen on MiTV4-ANSM0 (issue #1337). */
        private const val REOPEN_VOLUME_NUDGE_MS = 4_000L

        /** `adb shell am start -a app.orchard.tv.PREVIEW_SCREENSAVER -n app.orchard.tv/.MainActivity` */
        const val ACTION_PREVIEW_SCREENSAVER = "app.orchard.tv.PREVIEW_SCREENSAVER"

        /** Set by Home Guard when it brings Aerial back after standby or a boot. */
        const val EXTRA_WOKE = "app.orchard.tv.WOKE"

        /**
         * Set by Home Guard when the stock launcher covered what the TV starts on just after it
         * opened: its boot screen, or its home activity that comes before it (issue #963).
         */
        const val EXTRA_REOPEN_BOOT = "app.orchard.tv.REOPEN_BOOT"

        /** Presses in a row 450 ms late before Home Guard looks at why; see LatePress. */
        private const val LATE_PRESSES = 3

        /** How long after the key that woke a screensaver other keys are still taken as waking it. */
        const val WAKE_QUIET_MS = 400L

        /**
         * When the system's screensaver (AerialDream) last ended on a key, in uptime: a second press
         * the remote sent with it reaches Home, which takes it as waking too.
         */
        @Volatile
        var dreamWokeAt = 0L

        /**
         * The key that woke AerialDream, until its lift. The rest of that press (its repeats and its
         * lift) comes to Home once the dream is gone; on TCL MT5879 the dream's teardown can hold
         * the lift back long enough for Android to repeat the key, and one Down moved focus several
         * rows. Set by AerialDream.
         */
        @Volatile var dreamWokeKey = -1
    }
}
