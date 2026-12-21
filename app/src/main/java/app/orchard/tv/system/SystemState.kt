package app.orchard.tv.system

import androidx.core.net.toUri

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import app.orchard.tv.BuildConfig
import app.orchard.tv.R
import app.orchard.tv.guard.HomeGuardService

enum class NetKind { Wifi, Ethernet, Offline }

/** The network apps use by default. ConnectivityManager.activeNetwork only exists from Android 6.0. */
fun ConnectivityManager.currentNetwork(): Network? {
    if (Build.VERSION.SDK_INT >= 23) return activeNetwork
    @Suppress("DEPRECATION")
    val type = activeNetworkInfo?.takeIf { it.isConnected }?.type ?: return null
    @Suppress("DEPRECATION")
    return allNetworks.firstOrNull { getNetworkInfo(it)?.type == type }
}

/** [vpn]: a VPN is up, shown beside the network as iOS does (issue #809). */
data class NetworkStatus(val kind: NetKind = NetKind.Offline, val name: String? = null, val level: Float = 1f, val vpn: Boolean = false)

/** [external]: the steps go to a sound system over HDMI-CEC and [level] says nothing (issue #1562). */
data class VolumeStatus(val level: Int = 0, val max: Int = 100, val muted: Boolean = false, val external: Boolean = false, val hdmiArc: Boolean = false) {
    val fraction: Float get() = if (max == 0) 0f else level / max.toFloat()
}

enum class SourceKind { Hdmi, DisplayPort, Tuner, Av, Usb, Other }

data class TvSource(
    val id: String,
    val label: String,
    val kind: SourceKind,
    val connected: Boolean,
    /** What HDMI-CEC says is plugged in, e.g. "Apple TV". */
    val deviceName: String?,
    val intent: Intent,
    /** The hardware id a framework input ends in (`.../HW5`), which DeviceProfile keys on. */
    val hardware: Int? = null,
    /** The framework's own label, before DeviceProfile renames it. */
    val firmwareLabel: String? = null,
    /** Hidden by DeviceProfile; only in [SystemProbe.inputsToCheck]. */
    val hidden: Boolean = false,
) {
    /** The Xiaomi tvplayer source id this input opens, or null when it does not go through it. */
    val xiaomiInput: Int? get() = intent.takeIf { it.component?.packageName == SystemProbe.XIAOMI_PLAYER && it.hasExtra("input") }?.getIntExtra("input", 0)
}

enum class HomeStatus { Default, Guarded, NotDefault }

object SystemProbe {

    fun network(context: Context): NetworkStatus {
        val cm = context.getSystemService<ConnectivityManager>() ?: return NetworkStatus()
        var caps = cm.getNetworkCapabilities(cm.currentNetwork() ?: return NetworkStatus()) ?: return NetworkStatus()
        // Also one that leaves Aerial out (a proxy app's per-app list), which is not the default here.
        @Suppress("DEPRECATION")
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || runCatching {
            cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true && cm.getNetworkInfo(it)?.isConnected == true }
        }.getOrDefault(false)
        // Under a VPN the default network is the VPN's, which carries no Wi-Fi or Ethernet
        // transport on Android 8, and was shown as Ethernet over Wi-Fi (Hisense H55E9A, issue #435).
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) {
            @Suppress("DEPRECATION")
            val physicalNetworks = runCatching { cm.allNetworks }.getOrDefault(emptyArray()).mapNotNull { network ->
                runCatching {
                    cm.getNetworkCapabilities(network)?.takeIf {
                        !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                            (it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) || it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) &&
                            cm.getNetworkInfo(network)?.isConnected == true
                    }
                }.getOrNull()
            }
            // Match the display priority below, independent of enumeration order. This does not
            // identify the VPN's actual uplink when both physical transports are connected.
            caps = physicalNetworks.firstOrNull { it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) }
                ?: physicalNetworks.firstOrNull() ?: caps
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkStatus(NetKind.Ethernet, vpn = vpn)
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                val wm = context.applicationContext.getSystemService<WifiManager>()
                @Suppress("DEPRECATION")
                val info = wm?.connectionInfo
                val ssid = info?.ssid?.trim('"')?.takeUnless { it.isBlank() || it == "unknown ssid" || it == "<unknown ssid>" }
                val level = if (info == null) 1f else if (Build.VERSION.SDK_INT >= 30) {
                    wm.calculateSignalLevel(info.rssi) / wm.maxSignalLevel.coerceAtLeast(1).toFloat()
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.calculateSignalLevel(info.rssi, 4) / 3f
                }
                NetworkStatus(NetKind.Wifi, ssid, level, vpn)
            }
            else -> NetworkStatus(NetKind.Ethernet, vpn = vpn)
        }
    }

    fun volume(context: Context): VolumeStatus {
        val am = context.getSystemService<AudioManager>() ?: return VolumeStatus()
        val hdmiArc = HisenseArcVolume.active(context)
        val level = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return VolumeStatus(
            level = level,
            max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
            muted = if (Build.VERSION.SDK_INT >= 23) am.isStreamMute(AudioManager.STREAM_MUSIC) else legacyMuted && (mutedAtLevel == null || level == 0),
            external = hdmiArc ?: externalVolume,
            hdmiArc = hdmiArc == true,
        )
    }

    /** Steps in a row that left the level where it was; see [stuckStep]. */
    private var stuckSteps = 0
    @Volatile private var externalVolume = false

    /**
     * Whether a step from [before] to [after] went somewhere else: the level stayed though it was
     * not at the end it moved towards and not muted. Sony BRAVIA AE2 (Android 14) with an eARC
     * soundbar under System Audio Control turns each step into a CEC volume key and keeps
     * STREAM_MUSIC at 7, so the row showed 7 while the soundbar moved (issue #1562, the reporter's
     * TV: three steps, three CEC "Volume up", the level still 7).
     */
    internal fun stuckStep(before: Int, after: Int, max: Int, muted: Boolean, direction: Int): Boolean =
        before == after && !muted && (if (direction > 0) before < max else before > 0)

    /** Android 5.x has no way to read the mute state, so remember what Aerial last set. */
    private var legacyMuted = false

    /**
     * Control Center's slider asks for no volume UI: it is its own, and with FLAG_SHOW_UI TCL's
     * volume bar came up beside it (issue #288). TCL's SystemUI writes the amplifier on every
     * volume change, shown or not: tsdkNative.setVolumeForDevice ran for a change without the flag
     * on MT5879 (Android 11, 1.41), as on the reporter's m7221 (Android 8). Up to 1.40 the flag was
     * there for MT5879, where it had seemed that only a shown bar reached the amplifier.
     * [fromKey]: the guard repeating a held volume key (HomeGuardService.takeVolumeKey), which
     * shows TCL's bar as the key itself does. [showUi]: a step for a key the firmware did nothing
     * with, which would have shown Android's bar (issue #1498).
     */
    private fun volumeFlags(context: Context, fromKey: Boolean, showUi: Boolean = false) =
        if (showUi || (fromKey && isInstalled(context, "com.tcl.settings"))) AudioManager.FLAG_SHOW_UI else 0

    /**
     * TCL tcl_m7642 (雷鸟 65S515D, Android 9) has adjustStreamVolume note the change in battery stats,
     * which needs a system permission: it threw and Control Center crashed at the first step (issue
     * #15). Setting the level is the way left there. Wanbo WPB81 (Hi3751V553, Android 9) rejects
     * ADJUST_RAISE / ADJUST_LOWER with IllegalArgumentException("Bad direction ±1"), which crashed
     * Control Center the same way (issue #1955, the reporter's logcat).
     */
    fun adjustVolume(context: Context, direction: Int, fromKey: Boolean = false, showUi: Boolean = false) {
        val am = context.getSystemService<AudioManager>() ?: return
        val flags = volumeFlags(context, fromKey, showUi)
        val before = runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        stepVolume(am, direction, flags)
        if (before != null) runCatching {
            val after = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val muted = Build.VERSION.SDK_INT >= 23 && am.isStreamMute(AudioManager.STREAM_MUSIC)
            // Two in a row, so one step the firmware held back for its own reasons does not count.
            stuckSteps = if (stuckStep(before, after, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), muted, direction)) stuckSteps + 1 else 0
            val external = stuckSteps >= 2 || (externalVolume && before == after)
            if (external != externalVolume) DiagLog.i("volume: steps ${if (external) "go to a sound system; the level stays at $after" else "move the level again"}")
            externalVolume = external
        }
    }

    private fun stepVolume(am: AudioManager, direction: Int, flags: Int) {
        try {
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (direction > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                flags,
            )
        } catch (e: RuntimeException) {
            if (e !is SecurityException && e !is IllegalArgumentException) throw e
            runCatching {
                val level = am.getStreamVolume(AudioManager.STREAM_MUSIC) + if (direction > 0) 1 else -1
                am.setStreamVolume(AudioManager.STREAM_MUSIC, level.coerceIn(0, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), flags)
            }
        }
    }

    fun toggleMute(context: Context) {
        val am = context.getSystemService<AudioManager>() ?: return
        if (Build.VERSION.SDK_INT >= 23) {
            // See adjustVolume: no other way to mute there.
            runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, volumeFlags(context, fromKey = false)) }
        } else {
            // Not left to throw: an exception here ended Aerial, and the app before it came to the
            // front, which is what MiTV-ANTL0 (Android 5.1.1, issue #1857) did on OK at the volume
            // row; adjustVolume met firmware throwing on the same calls (#15, #1955). Unconfirmed
            // there: the reporter's log was cut off before the press.
            // A level raised by the keys since Aerial muted by level ends that mute.
            mutedAtLevel?.let { if (runCatching { am.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrDefault(0) > 0) { mutedAtLevel = null; legacyMuted = false } }
            mutedAtLevel?.let { saved ->
                runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0) }
                    .onFailure { DiagLog.i("mute: restoring level $saved threw ${it.javaClass.simpleName}") }
                mutedAtLevel = null
                legacyMuted = false
                return
            }
            val want = !legacyMuted
            runCatching {
                @Suppress("DEPRECATION")
                am.setStreamMute(AudioManager.STREAM_MUSIC, want)
                legacyMuted = want
            }.onFailure {
                DiagLog.i("mute: setStreamMute($want) threw ${it.javaClass.simpleName}: ${it.message}")
                // MiTV-ANTL0 (Android 5.1.1, issue #1857, 2.28's log): SecurityException, the
                // service writing a setting for user -2 as the caller. Steps work there, so mute
                // by setting the level to 0 and put the level back on the next press.
                if (want) runCatching {
                    val level = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                    if (level > 0) {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                        mutedAtLevel = level
                        legacyMuted = true
                    }
                }.onFailure { e -> DiagLog.i("mute: level 0 threw ${e.javaClass.simpleName}") }
            }
        }
    }

    /** The level before a mute done by setting the level to 0, where setStreamMute throws (#1857). */
    @Volatile private var mutedAtLevel: Int? = null

    fun homeStatus(context: Context): HomeStatus {
        val resolved = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName
        return when {
            resolved == context.packageName -> HomeStatus.Default
            HomeGuardService.isRunning -> HomeStatus.Guarded
            else -> HomeStatus.NotDefault
        }
    }

    // ---- Settings entries: the TV maker's own settings app where there is one ----

    /** Whether [pkg] is the TV's settings app (behind the parental PIN when one is set). */
    fun isSettingsApp(context: Context, pkg: String): Boolean =
        pkg in SETTINGS_PACKAGES ||
            context.packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.activityInfo?.packageName == pkg

    private val SETTINGS_PACKAGES = setOf("com.android.settings", "com.android.tv.settings", "com.android.newsettings", "com.xiaomi.mitv.settings", "com.tcl.settings", "com.helios.setting", "com.haier.tv.menusetting", "cn.formovie.fengos.settings", SKYWORTH_DIGITAL_SETTINGS, BAOFENG_SETTINGS, ChanghongSettings.PACKAGE)

    /**
     * Skyworth Digital's settings, the settings app of the boxes it builds: Tencent Aurora Box 7
     * (BA102, Amlogic, Android 14) answers ACTION_SETTINGS with AOSP's TV Settings, which lack the
     * box's wired-network page (issues #1597 #1614, both reporters named the package; the main and
     * Ethernet activities from the second's adb).
     */
    private const val SKYWORTH_DIGITAL_SETTINGS = "com.skyworthdigital.settings"

    /**
     * Baofeng TV's settings (AML_T962, Android 9): nothing on the firmware answers ACTION_SETTINGS,
     * and its network page is a fragment inside this activity (issue #1339, opened with am start
     * by the reporter).
     */
    private const val BAOFENG_SETTINGS = "com.baofengtv.settings"

    fun settingsTileIntent(context: Context, pkg: String): Intent? =
        if (pkg in setOf("com.android.settings", "com.android.tv.settings", ChanghongSettings.PACKAGE)) {
            ChanghongSettings.intent(context)
        } else null

    /** Inputs remain usable with a PIN; the OEM settings service also hosts protected pages. */
    internal fun isSettingsIntent(context: Context, intent: Intent): Boolean =
        if (intent.component == XGIMI_SETTINGS) intent.getStringExtra("data") != XGIMI_SOURCE_PAGE
        else (intent.component?.packageName ?: context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName)
            ?.let { isSettingsApp(context, it) } == true

    fun settingsIntent(context: Context): Intent =
        ChanghongSettings.intent(context)
            ?: fengOsSettingsIntent(context)
            ?: xgimiSettingsIntent(context, "Settings://com.xgimi.misckey.main/mainPage")
            ?: smartisanSettingsIntent(context)
            ?: konkaSettingsIntent(context)
            ?: haierSettingsPanel(context)
            ?: settingsActivityIntent(context)

    /**
     * Haier's settings menu (picture, sound, energy, system) is a floating window its menusetting.ui
     * app shows from a service, the one the remote's menu key brings up. Haier HRA982_ALI7G_A (YunOS,
     * Amlogic, Android 9): settings went to com.haier.tv.menusetting/.RootActivity, which there is
     * the HDMI / no-signal page; this service, started with command 0 while Aerial was in front,
     * drew the menu over Aerial (issue #2041, the reporter's agent with adb). Only an exported one.
     */
    private fun haierSettingsPanel(context: Context): Intent? {
        val intent = Intent(HAIER_SETTINGS_ACTION).setComponent(HAIER_SETTINGS_PANEL).putExtra("command", 0)
        val info = runCatching { context.packageManager.resolveService(intent, 0)?.serviceInfo }.getOrNull() ?: return null
        return intent.takeIf {
            info.exported && info.enabled && info.applicationInfo.enabled &&
                (info.permission.isNullOrEmpty() || context.checkCallingOrSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
        }
    }

    private const val HAIER_SETTINGS_ACTION = "com.haier.settings.intent.action.SettingsService"
    private val HAIER_SETTINGS_PANEL = ComponentName("com.haier.tv.menusetting.ui", "com.haier.tv.menusetting.ui.SettingsService")

    /**
     * Konka 9652 (kkm7642, Android 9) runs Smartisan TNT (ME柚OS): Konka's settings service is
     * there but started, it shows nothing, and Control Center's Settings did nothing; the system's
     * settings page answers ACTION_SETTINGS with Smartisan's own activity and opens (issue #2004,
     * the reporter's adb on the TV). Known by that activity.
     */
    private fun smartisanSettingsIntent(context: Context): Intent? =
        Intent(Settings.ACTION_SETTINGS).takeIf { i ->
            runCatching {
                context.packageManager.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.name
                    ?.startsWith("com.smartisan.settings.") == true
            }.getOrDefault(false)
        }

    /**
     * Konka's full settings menu (picture, sound and the rest) is a panel its settings app shows as
     * a service, the one Konka's own launcher starts (LiveLauncher's ToolBarView). The activity
     * below in settingsActivityIntent only routes to second-level pages and opens on Network
     * without a known page (Konka V563, Android 9, found by the reporter of issue #771 on the TV).
     */
    private val KONKA_SETTINGS = ComponentName("com.konka.tvsettings", "com.konka.service.SettingService")

    /**
     * Xiaomi's settings menu as the popup its settings app shows on a broadcast, for where its
     * activity closes at once. On Android 6 (Mi TV 4 MiTV4-ANSM0, issue #834; Mi Box 3S, the
     * comment there by recall350) entry.MainActivity only hosts that popup over PatchWall and
     * finishes with any other Home in front, no crash; the broadcast showed it over Aerial with the
     * remote working. MiTV-MFTR0 (Android 14) has the receiver too, but its activity opens.
     */
    private val XIAOMI_SETTINGS_POPUP = Intent("com.xiaomi.intent.action.show.globalsetting").setPackage("com.xiaomi.mitv.settings")

    /** What to open when the settings page just opened closes at once (LaunchFallback). */
    fun settingsFallbacks(context: Context): List<Intent> =
        listOfNotNull(
            XIAOMI_SETTINGS_POPUP.takeIf { i ->
                runCatching { context.packageManager.queryBroadcastReceivers(i, 0).any { it.activityInfo.exported } }.getOrDefault(false)
            }?.let(::Intent),
        )

    /**
     * FengOS (Formovie / Xiaomi projectors) keeps its own settings panel, the one its remote and
     * launcher open for 设置, while android.settings.SETTINGS lands in the AOSP pages left in the
     * firmware (Xiaomi Q3 Pro, device peppa, Android 9; issue #1438, the reporter's patch, tried on
     * that projector). Known by the panel being there.
     */
    private val FENGOS_SETTINGS = ComponentName("cn.formovie.fengos.settings", "cn.formovie.fengos.settings.ui.activity.MainActivity")

    private fun fengOsSettingsIntent(context: Context): Intent? =
        resolvable(context, Intent(Intent.ACTION_MAIN).setComponent(FENGOS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    /**
     * FengOS's own network page is the floating panel its settings open with the Wi-Fi action; the
     * AOSP NetworkActivity, which networkSettingsActivityIntents tries first, is a leftover there
     * (Q3 Pro, issue #1438). Only where FengOS's settings panel is.
     */
    private fun fengOsNetworkIntent(context: Context): Intent? =
        if (fengOsSettingsIntent(context) == null) null else resolvable(context, Intent(Settings.ACTION_WIFI_SETTINGS))

    /**
     * FengOS projectors: no brightness anywhere in their own settings, and a screen_brightness
     * other than the framework default (102) leaves the DLP light engine dark after the next
     * standby, even after Aerial is gone (Xiaomi Q3 Pro, device peppa, Android 9: the Lights HAL
     * clamps 2 to 10 and refuses it, `bl_enable` stays 0; issue #1668, the reporter's patch and
     * logs). So Aerial shows no brightness row there and never writes the setting. Known by the
     * FengOS settings panel being there, as for the settings and network buttons above, or by
     * Fengmi's own launcher: Q1 Pro (device olaf, Amlogic, Android 9) has no such panel but goes
     * dark the same way with 255 written (issue #1661, 102 brought it back).
     */
    fun hidesBrightness(context: Context): Boolean =
        fengOs ?: (fengOsSettingsIntent(context) != null || installed(context, FENGMI_LAUNCHER)).also { fengOs = it }

    private const val FENGMI_LAUNCHER = "com.tvfengmi.launcher"

    private fun installed(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    /** A system panel: looked for once a process, as Brightness.level asks on every poll. */
    @Volatile
    private var fengOs: Boolean? = null

    private fun konkaSettingsIntent(context: Context): Intent? {
        val intent = Intent("com.konka.settings.action.SETTING_MAIN_VIEW").setComponent(KONKA_SETTINGS)
        return intent.takeIf { context.packageManager.resolveService(it, 0)?.serviceInfo?.exported == true }
    }

    private fun settingsActivityIntent(context: Context): Intent =
        firstResolvable(
            context,
            Intent("com.xiaomi.mitv.settings.SETTINGS").setComponent(ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.entry.MainActivity")),
            // Haier 65U2 (YunOS 9, Android 9) answers ACTION_SETTINGS with a Bluetooth page that
            // crashes as it opens; its own settings are here (the reporter opened them, issue #458).
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.haier.tv.menusetting", "com.haier.tv.menusetting.RootActivity")),
            // Konka V563 (Hi3751V563, Android 9) answers no ACTION_SETTINGS; the reporter opened its
            // settings panel here by component (issue #771).
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.konka.tvsettings", "com.konka.settingcenter.settings.view.MainSettingsActivity")),
            // Hisense VIDAA_TV (NOVA72691, Android 9): ACTION_SETTINGS goes to AOSP's
            // com.android.settings (priority 1) over Hisense's own page, which declares it too and
            // is what the TV's System Settings tile opens (issue #1085, the reporter's adb).
            Intent(Settings.ACTION_SETTINGS).setComponent(ComponentName("com.android.tv.settings", "com.hisense.systemsettings.MainActivity")),
            // LeTV Max4-55 (MStar, Android 6, Dangbei's slimmed firmware): ACTION_SETTINGS lands in
            // AOSP's empty MainSettings; LeTV's own settings have no launcher entry and answer no
            // settings action (the reporter opened them by component, issue #1528).
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.stv.globalsetting", "com.stv.globalsetting.activity.SettingActivity")),
            // Tencent Aurora Box 7 (issues #1597 #1614): see SKYWORTH_DIGITAL_SETTINGS.
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName(SKYWORTH_DIGITAL_SETTINGS, "$SKYWORTH_DIGITAL_SETTINGS.activity.MainActivity")),
            // Baofeng AML_T962 (issue #1339): see BAOFENG_SETTINGS.
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName(BAOFENG_SETTINGS, "$BAOFENG_SETTINGS.MainActivity")),
            // Fire OS 8 (Amazon AFTTOR001, Panasonic-built, Android 11): ACTION_SETTINGS lands on a
            // CTS stub (com.amazon.tv.settings.v2/.compliance.CTSDummySettingsHandler) that sends
            // Home to Amazon's launcher, which the guard then took back to Aerial in 0.27 s, so
            // Settings never showed. The real page is the launcher's MainSettingsActivity, exported
            // for LEANBACK_SETTINGS; opened that way it stayed in front (issue #1947, the reporter's
            // adb on the TV). Not one of the launcher's Home activities, so the guard leaves it.
            Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.LEANBACK_SETTINGS")
                .setComponent(ComponentName("com.amazon.tv.launcher", "com.amazon.tv.launcher.ui.MainSettingsActivity")),
            Intent(Settings.ACTION_SETTINGS),
            // Konka Android TV 553 (Hi3751V553, Android 5.1.1) has neither of the above: its settings
            // are a second app, opened by component on the TV by the reporter (issue #918).
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.konka.systemsetting", "com.konka.systemsetting.MainActivity")),
            // Redmi Projector Lite (Projector_10, CVTE/ASU Android 9): no activity answers
            // ACTION_SETTINGS; the vendor's main activity is still directly launchable.
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName(
                "com.android.settings", "com.asu.settings.TvMainActivity")),
            // TCL MT5879 (China): nothing answers ACTION_SETTINGS; MAIN opens TCL's full settings panel.
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.ui.MainActivity")),
            // TCL 50P8 (sugarcane_mi, MStar m7221, Android 8): neither of those; its settings app's
            // main activity sits in the package root (issue #1405, the reporter's dumpsys).
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.MainActivity")),
            // PPTV K55U27 (MStar, Android 6): its settings app answers no standard action (issue #264).
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.pptv.setting", "com.pptv.setting.root.SettingsActivity")),
            // XGIMI GMUI (Z7X, Android 9) neither; its settings open by link (issue #241).
            Intent(Intent.ACTION_VIEW, Uri.parse("Settings://com.xgimi.misckey.main/mainPage")),
            // XGIMI XK03U (ironman, m7221, Android 8) neither; this activity of its settings app
            // opens them (issue #1822, the reporter's adb on the TV).
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.android.newsettings", "com.xgimi.newsettings.mock.MockActivity")),
            // Huawei smart screen V65 (HEGE-560, honghu818, Android 10) neither; its settings app
            // takes tvsetting:// links (issue #1394, the reporter's dumpsys package).
            Intent(Intent.ACTION_VIEW, Uri.parse("tvsetting://com.huawei.homevision.settings/main")),
            WHALEY_SETTINGS,
        )

    // TCL MT5879 answers ACTION_WIFI_SETTINGS with its Wi-Fi side panel.
    /**
     * Where a viewer who installed only the APK (from a USB stick, issue #213) can make Aerial Home
     * without a computer, or null where the TV has no such page: Accessibility for Home Guard
     * (Xiaomi MiTV-MFTR0 has it, TCL MT5879 not), the Home picker (only the standard build is a
     * Home; Xiaomi's firmware ignores the choice), and notification access, which brings Aerial
     * back after a standby kill.
     */
    fun guardSettingsIntent(context: Context): Intent? = resolvable(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    fun homeSettingsIntent(context: Context): Intent? =
        if (BuildConfig.FLAVOR == "standard") resolvable(context, Intent(Settings.ACTION_HOME_SETTINGS)) else null

    fun revivalSettingsIntent(context: Context): Intent? =
        resolvable(context, Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))

    private fun resolvable(context: Context, intent: Intent): Intent? =
        intent.takeIf { startable(context, it) }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Whether [intent] resolves to an activity Aerial may start: exported, and any permission it
     * asks for held. Haier's settings (com.haier.tv.menusetting/.RootActivity) resolve on the
     * Huanglong-based 统帅 L65F8 (Android 12) but ask for com.huanglong.permission.COMMON_PERMISSION,
     * signature|privileged, so the start threw and Control Center said the TV had no settings,
     * though candidates after it were there (issue #1388, the reporter's dexdump and adb).
     */
    private fun startable(context: Context, intent: Intent): Boolean {
        val info = context.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return false
        if (info.packageName == context.packageName) return true
        if (!info.exported) return false
        val permission = info.permission ?: return true
        return context.checkCallingOrSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * The network page and, after it, the ones to try if it closes at once. Xiaomi MiTV-ANSP0
     * (Android 9) starts MitvWifiActivity and its MitvActivityManagerService destroys it 0.2 s later,
     * while TV Settings' own network page opens fine (issue #331; MiTV-MFTP0 "flashes", #335).
     * XGIMI's settings service first where it has one (see xgimiSettingsIntent). On a wired
     * connection Xiaomi's Ethernet page comes first: the Wi-Fi page with Wi-Fi off is what a
     * MiTV-MFTP0 (Android 9) viewer saw "crash" (issue #369); MiTV-MFTR0 has the page too.
     */
    fun networkSettingsIntents(context: Context, ethernet: Boolean = false): List<Intent> =
        listOfNotNull(fengOsNetworkIntent(context), ChanghongSettings.intent(context, ChanghongSettings.NETWORK), xgimiSettingsIntent(context, XGIMI_NETWORK_PAGE)) +
            networkSettingsActivityIntents(context, ethernet)

    private fun networkSettingsActivityIntents(context: Context, ethernet: Boolean = false): List<Intent> {
        val wired = listOfNotNull(
            Intent("com.xiaomi.mitv.settings.ETHERNET_SETTINGS").setPackage("com.xiaomi.mitv.settings").takeIf { ethernet },
            // Tencent Aurora Box 7 (issue #1614): its wired page, with DHCP or static, gateway and
            // DNS, is only in Skyworth Digital's settings; AOSP's network page has none of it.
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName(SKYWORTH_DIGITAL_SETTINGS, "$SKYWORTH_DIGITAL_SETTINGS.activity.EthernetSettingActivity")).takeIf { ethernet },
        )
        return allResolvable(
            context,
            // LeTV X3-50 (EUI, Android 5.0.1): its own network page, action
            // com.letv.setting.NETWORK, exported and verified on the TV.
            Intent("com.letv.setting.NETWORK").setComponent(ComponentName("com.stv.globalsetting", "com.stv.globalsetting.activity.NetworkActivity")),
            *listOfNotNull(hisenseNetworkSettingsIntent(context)).toTypedArray(),
            *wired.toTypedArray(),
            Intent("com.xiaomi.mitv.settings.WIFI_SETTINGS").setComponent(ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.wifi.MitvWifiActivity")),
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.android.tv.settings", "com.android.tv.settings.connectivity.NetworkActivity")),
            Intent(Settings.ACTION_WIFI_SETTINGS),
            // PPTV K55U27 and XGIMI Z7X answer no standard Wi-Fi action (issues #264, #241).
            Intent("com.pptv.intent.action.WIFI_ACTIVITY").setComponent(ComponentName("com.pptv.setting", "com.pptv.setting.wifi.WifiWorkActivity")),
            Intent(Intent.ACTION_VIEW, Uri.parse("Settings://com.xgimi.settings.net/wifi_misckey")),
            // Huawei V65 (issue #1394): see settingsActivityIntent.
            Intent(Intent.ACTION_VIEW, Uri.parse("tvsetting://com.huawei.homevision.settings/network")),
            // Baofeng AML_T962 (issue #1339): the network page is inside its settings.
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName(BAOFENG_SETTINGS, "$BAOFENG_SETTINGS.MainActivity")),
            Intent(Settings.ACTION_SETTINGS),
            // TCL tcl_m7642 (Android 9) answers neither Wi-Fi nor settings actions (issue #15).
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.ui.MainActivity")),
            // TCL 50P8 (sugarcane_mi, Android 8) answers only its own Wi-Fi action (issue #1405).
            Intent("android.intent.action.WIFISETTING").setPackage("com.tcl.settings"),
            Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.MainActivity")),
            WHALEY_SETTINGS,
        )
    }

    // Hisense H55E9A (Android 8): the OEM connection panel works, while the leftover AOSP
    // NetworkActivity can crash in its subpages (#760). Other TVs keep their existing order.
    // Use the OEM network category action, not WIFI_SETTINGS which opens the Wi-Fi list directly.
    // NETWORK_SETTINGS opens the sidebar focused on Network, verified from a plain app on H55E9A.
    private fun hisenseNetworkSettingsIntent(context: Context): Intent? {
        val intent = Intent("android.settings.NETWORK_SETTINGS").setComponent(
            ComponentName("com.android.tv.settings", "com.hisense.systemsettings.MainActivity"),
        )
        val info = runCatching { context.packageManager.resolveActivity(intent, 0)?.activityInfo }.getOrNull()
        return intent.takeIf { info != null && info.exported && info.enabled && info.applicationInfo.enabled }
    }

    private val XGIMI_SETTINGS = ComponentName("com.android.newsettings", "com.xgimi.newsettings.SettingService")
    private const val XGIMI_NETWORK_PAGE = "Settings://com.xgimi.settings.net/wifi_misckey"
    private const val XGIMI_SOURCE_PAGE = "Settings://com.xgimi.settings.signalSource/hdmi_misckey"
    private const val XGIMI_PICTURE_PAGE = "Settings://com.xgimi.settings.brightness/brightness_misckey"

    internal fun isXgimiSettingsIntent(intent: Intent): Boolean = intent.component == XGIMI_SETTINGS

    internal fun hasXgimiSettings(context: Context): Boolean =
        xgimiSettingsIntent(context, XGIMI_PICTURE_PAGE) != null

    /**
     * The DLP light-engine levels XGIMI's HAL steps through (1..10, 10 being full); measured on a Z7X
     * (GMUI 6.11) and a `pig_chivalrous` (GMUI 9). The HAL has no getter for the range, and other
     * light engines may use a wider one.
     */
    private const val XGIMI_DLP_LUMENS_MAX = 10

    /**
     * XGIMI's real brightness as 0..1, read from the DLP light-engine HAL
     * `com.xgimi.gmpf.api.DisplayManager.getDlpLumensLevel()` (a byte). The class ships only on the
     * device, in com.xgimi.api.jar, so it is reached by reflection and is absent everywhere else.
     * The system `screen_brightness` setting does not follow this value — which is why Control
     * Center reads it here to show the level the light engine is actually at. Writing goes through
     * the same class; see [setXgimiBrightnessLevel].
     */
    fun xgimiBrightnessLevel(): Float? = runCatching {
        if (xgimiHidesLumens) return@runCatching null
        val dm = xgimiDisplayManager() ?: return@runCatching null
        val get = xgimiDisplayManagerClass()?.getMethod("getDlpLumensLevel") ?: return@runCatching null
        val raw = (get.invoke(dm) as? Number)?.toInt() ?: return@runCatching null
        ((raw and 0xFF) / XGIMI_DLP_LUMENS_MAX.toFloat()).coerceIn(0f, 1f)
    }.getOrNull()

    /**
     * Whether XGIMI's own feature file for this product hides the lumens setting: the light-engine
     * calls are in its SDK on every model, light engine or not. Z6X 4th gen XK03U (MStar m7221,
     * Android 8, product Product_zm02): getDlpLumensLevel / setDlpLumensLevel are there, so
     * Control Center showed a slider that moved nothing, and the file says
     * "hide_lumens_performance": "true" (issue #1822, the reporter read it on the TV). Read once.
     */
    private val xgimiHidesLumens: Boolean by lazy {
        runCatching {
            java.io.File("/vendor/etc/xgimiconfig/feature_${Build.PRODUCT}.ini").takeIf { it.length() in 1..256_000 }?.readText()
                ?.let(::xgimiFeaturesHideLumens) == true
        }.getOrDefault(false)
    }

    internal fun xgimiFeaturesHideLumens(features: String): Boolean = XGIMI_HIDE_LUMENS.containsMatchIn(features)

    private val XGIMI_HIDE_LUMENS = Regex("\"hide_lumens_performance\"\\s*[:=]\\s*\"?true\"?", RegexOption.IGNORE_CASE)

    /**
     * The class, only on devices that have XGIMI's SDK in their boot class path. Looked up once:
     * every other TV asks for the brightness on each Control Center open and would throw here each time.
     */
    private val xgimiDisplayManagerClassOnce by lazy {
        runCatching { Class.forName("com.xgimi.gmpf.api.DisplayManager") }.getOrNull()
    }
    private fun xgimiDisplayManagerClass(): Class<*>? = xgimiDisplayManagerClassOnce

    /**
     * Whether this is XGIMI's Chinese GMUI firmware, where a plain app may reach the light-engine
     * HAL (Z7X on GMUI 6.11, `pig_chivalrous` on GMUI 9). The overseas Android TV firmware of the
     * Halo (Amlogic tl1, Android 9) ships the same com.xgimi.api.jar, but SELinux denies an app the
     * HAL and DisplayManager's native setup dereferences the missing service: a SIGSEGV no
     * runCatching can catch, one second into every start of Aerial (issue #1867, the reporter's
     * tombstone). That firmware has neither of GMUI's own packages. Null until a context told.
     */
    @Volatile internal var xgimiGmui: Boolean? = null
    private val XGIMI_GMUI_PACKAGES = listOf("com.xgimi.home", "com.android.newsettings")

    /** Looks once whether this is GMUI; see [xgimiGmui]. Called where a context is at hand. */
    fun noteXgimiFirmware(context: Context) {
        if (xgimiGmui != null) return
        xgimiGmui = XGIMI_GMUI_PACKAGES.any { isInstalled(context, it) }
    }

    internal fun xgimiDisplayManager(): Any? {
        if (xgimiGmui != true) return null
        val c = xgimiDisplayManagerClass() ?: return null
        return runCatching { c.getMethod("getInstance").invoke(null) }.getOrNull()
            ?: runCatching { c.getDeclaredConstructor().also { it.isAccessible = true }.newInstance() }.getOrNull()
    }

    /**
     * Sets the DLP light-engine level, 1..[XGIMI_DLP_LUMENS_MAX]. Returns false where the class or
     * the setter is missing, and true once the call went through — the light engine applies it off
     * the caller's thread, so the level is not read back here: Control Center polls the HAL while its
     * row is up, and shows what the light engine settled at, including where a TV drops the write.
     *
     * Issue #241 took this for read-only on a Z7X, where the native setter was said to drop a
     * third-party call. On the GMUI 9 firmware of `pig_chivalrous` it goes through from a plain app:
     * `setDlpLumensLevel` changes what `getDlpLumensLevel` answers, across processes. So it is tried
     * rather than assumed broken.
     */
    fun setXgimiBrightnessLevel(level: Int): Boolean {
        val c = xgimiDisplayManagerClass() ?: return false
        val dm = xgimiDisplayManager() ?: return false
        // X7 Max's 10+ Boost ignores ordinary DLP writes. Exit only the detected Boost mode;
        // other XGIMI light engines keep their existing path.
        if (XgimiBoost.enabled() == true && !XgimiBoost.disable()) return false
        val target = level.coerceIn(1, XGIMI_DLP_LUMENS_MAX)
        return runCatching { c.getMethod("setDlpLumensLevel", java.lang.Byte.TYPE).invoke(dm, target.toByte()) }.isSuccess
    }

    /** The DLP levels on this light engine, as the top step Control Center steps through. */
    val xgimiBrightnessMax: Int get() = XGIMI_DLP_LUMENS_MAX

    /** Whether this TV's brightness is the light engine's (see [xgimiBrightnessLevel]). */
    val hasXgimiBrightness: Boolean get() = xgimiBrightnessLevel() != null

    // XGIMI Z7X (GMUI 6.11) opens these pages through an exported service rather than an activity;
    // the reporter of issue #241 opened settings, network, inputs and picture through it on a Z7X.
    private fun xgimiSettingsIntent(context: Context, page: String): Intent? {
        val intent = Intent("com.xgimi.settings.SETTINGS").setComponent(XGIMI_SETTINGS)
            .putExtra("data", page)
            .putExtra("packageName", "com.xgimi.misckey")
            .putExtra("unlocked", false)
        val info = context.packageManager.resolveService(intent, 0)?.serviceInfo ?: return null
        return intent.takeIf {
            info.exported && info.enabled && info.applicationInfo.enabled &&
                (info.permission == null || ContextCompat.checkSelfPermission(context, info.permission) == PackageManager.PERMISSION_GRANTED)
        }
    }

    private fun openXgimiPage(context: Context, page: String): Boolean =
        xgimiSettingsIntent(context, page)?.let { intent ->
            runCatching { context.startService(intent) }.getOrNull() != null
        } ?: false

    fun startSettingsIntent(context: Context, intent: Intent) {
        if (HisiliconTpvSources.open(context, intent)) return
        if (DroidlogicTvControl.openHaier(context, intent)) return
        if (HisenseSources.open(context, intent)) return
        if (intent.component == ChanghongSettings.component) {
            if (ChanghongSettings.open(context, intent)) return
            val fallback = if (intent.getBooleanExtra(ChanghongSettings.NETWORK, false)) {
                networkSettingsActivityIntents(context).first()
            } else {
                settingsActivityIntent(context)
            }
            context.startActivity(settingsLaunchIntent(context, fallback))
            return
        }
        if (intent.action == XIAOMI_SETTINGS_POPUP.action && intent.`package` == XIAOMI_SETTINGS_POPUP.`package`) {
            context.sendBroadcast(intent)
            return
        }
        if (intent.component == HAIER_SETTINGS_PANEL) {
            val shown = runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            }.getOrNull() != null
            if (shown) return
            context.startActivity(settingsLaunchIntent(context, settingsActivityIntent(context)))
            return
        }
        if (intent.component == KONKA_SETTINGS) {
            if (runCatching { context.startService(intent) }.getOrNull() != null) return
            context.startActivity(settingsLaunchIntent(context, settingsActivityIntent(context)))
            return
        }
        val activity = if (intent.component == XGIMI_SETTINGS) {
            val shown = runCatching { context.startService(intent) }.getOrNull() != null
            if (shown) return
            when (intent.getStringExtra("data")) {
                XGIMI_NETWORK_PAGE -> networkSettingsActivityIntents(context).first()
                XGIMI_SOURCE_PAGE -> {
                    // A failed input switch must not silently open the general settings page.
                    if (openInputPicker(context)) return
                    throw ActivityNotFoundException("The TV input service could not be opened")
                }
                else -> settingsActivityIntent(context)
            }
        } else intent
        context.startActivity(settingsLaunchIntent(context, activity))
    }

    /**
     * Whaley (WTV55K1J, Android 5.0) answers no settings action; its network page is not exported,
     * so the network button opens its settings too (issue #292).
     */
    private val WHALEY_SETTINGS
        get() = Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.helios.setting", "com.helios.activity.StartActivity"))

    /**
     * Coocaa/Skyworth keep the panel level in their picture middleware and ignore the standard
     * screen_brightness setting (75A7D, 8R134_A7D, Android 11, CCOS 9.0). Their picture page is a
     * side panel the settings app opens by starting SkySetting's exported HalfScreenService with
     * Key = "android.settings.PICTURE_SETTINGS"; the system display settings action resolves to
     * nothing there. See swaiotos.sal.impl.ccos.setting.SettingImpl.startPictureSetting.
     */
    private val SKYWORTH_PICTURE_PANEL = ComponentName(
        "com.skyworth.setting",
        "com.skyworth.setting.service.HalfScreenService",
    )

    private val TIANCI_PICTURE = ComponentName("com.tianci.setting", "com.tianci.setting.activity.PictureSoundSetting")

    fun skyworthPicturePanel(context: Context): Boolean =
        runCatching { context.packageManager.getServiceInfo(SKYWORTH_PICTURE_PANEL, 0) }.isSuccess

    /**
     * Opens the TV's own picture settings where brightness lives, for TVs whose backlight Aerial
     * cannot set itself. TCL keeps it in a side panel that its settings app shows as a service;
     * Skyworth/Coocaa too (see [SKYWORTH_PICTURE_PANEL]).
     * Xiaomi's settings app shows its backlight slider on a broadcast: older Xiaomi TVs have no
     * picture_backlight setting and no display settings screen to open (MiTV-ASTP0, Android 9,
     * found in PR #85; MiTV-MFTP0, Mi TV 4A, #23, #130, #185), and MiTV-MFTR0 has the receiver too.
     */
    /**
     * TCL's settings panel, asked for the way the remote's settings key asks: TCL's
     * TclShortCutKeyManager.keySetShortPress puts Type=Settings and flag="1" (read from
     * tcl-service.jar of TCL MT5879, Android 11). Sent bare, the panel came up on MT5879 but not on
     * TCL r34a0 (T968, Android 5.1.1, com.tcl.settings 4.7): there ShowWindowService started, showed
     * nothing and stayed, and every later settings key went to it unseen until Home (issue #1625,
     * the reporter's dumpsys). With these extras MT5879 still opens on its picture page.
     */
    private fun tclSettingsWindow(): Intent =
        Intent("com.tcl.settings.SHOW_WINDOW").setPackage("com.tcl.settings")
            .putExtra("Type", "Settings")
            .putExtra("flag", "1")

    fun openPictureSettings(context: Context): Boolean {
        ChanghongSettings.intent(context, ChanghongSettings.PICTURE)?.let {
            if (ChanghongSettings.open(context, it)) return true
        }
        if (openXgimiPage(context, XGIMI_PICTURE_PAGE)) return true
        val backlight = Intent("com.xiaomi.mitv.settings.BACKLIGHT_POPUP")
            .setComponent(ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.SettingsBroadcastReceiver"))
        if (context.packageManager.queryBroadcastReceivers(backlight, 0).any { it.activityInfo.exported }) {
            val shown = runCatching { context.sendBroadcast(backlight) }.isSuccess
            if (shown) return true
        }
        if (isInstalled(context, "com.tcl.settings")) {
            // TCL's picture page first where it has one: on G06 (mt5867, Android 11) SHOW_WINDOW without
            // an EXTRA_TYPE threw in TCL's ShowWindowService, yet startService returned as if it had
            // opened, so the page was never tried (PR #1231, checked by its author on that TV). TCL
            // MT5879 (Android 11) has no PictureActivity and goes on to SHOW_WINDOW as before.
            val activityShown = runCatching {
                val intent = Intent(Settings.ACTION_DISPLAY_SETTINGS)
                    .setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.PictureActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }.isSuccess
            if (activityShown) return true

            val shown = runCatching { context.startService(tclSettingsWindow()) }.getOrNull() != null
            if (shown) return true
        }
        if (skyworthPicturePanel(context)) {
            val shown = runCatching {
                context.startService(
                    Intent().setComponent(SKYWORTH_PICTURE_PANEL)
                        .putExtra("Key", "android.settings.PICTURE_SETTINGS"),
                )
            }.getOrNull() != null
            if (shown) return true
        }
        return runCatching {
            context.startActivity(
                firstResolvable(
                    context,
                    // Older Coocaa (Tianci, MStar, Android 6: 5S09_A3, 6S58_K6S): picture and sound,
                    // its brightness one step in; opened by component on the TV (issue #895). Before
                    // the display action, which those TVs answer with the settings' main page.
                    Intent(Intent.ACTION_MAIN).setComponent(TIANCI_PICTURE),
                    // Hisense VIDAA_TV (75E8H, m7642, Android 9): the picture page, its brightness
                    // one step in; the display action opens screensaver and calibration there
                    // (issue #1025, the reporter tried both). Not a standard action, so only where
                    // a firmware declares it.
                    Intent("android.settings.IMAGE_SETTINGS"),
                    // LeTV: its own settings have the picture. Zero65 MAX5-65 (EUI, Android 6)
                    // answers the display action with AOSP's display page, which crashes at its
                    // brightness test (issue #1567, the reporter's agent opened both); X3-50
                    // (Android 5.0.1) has no AOSP settings and LeTV's DisplayActivity is not
                    // exported (PR #1540, its author on the TV). Only where it is installed.
                    Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.stv.globalsetting", "com.stv.globalsetting.activity.SettingActivity")),
                    Intent(Settings.ACTION_DISPLAY_SETTINGS),
                    // PPTV K55U27: picture and sound, where its brightness is (issue #264).
                    Intent("com.pptv.intent.action.PICTUREAUDIO_ACTIVITY")
                        .setComponent(ComponentName("com.pptv.setting", "com.pptv.setting.media.PictureAudioSettingActivity")),
                    settingsActivityIntent(context),
                ),
            )
        }.isSuccess
    }

    /**
     * LeTV X3-50: prime DesktopManager's enabled-desktop tags before launching
     * SignalSourceManager, mirroring Dangbei's reflection workaround (decompiled
     * com.dangbei.leradlauncher.rom.util.k / SignalSourceUtil.a()). Without this,
     * SignalSourceManager's SourceBase.enableSignalDesktop() iterates
     * DesktopManager.getEnabledDesktopTags() and crashes with NPE — either the
     * array is null (never set, SourceBase.java:1300) or it contains a null
     * element (the stock deskplatform's DataModel writes an array with a null
     * slot when findPackage returns -1, SourceBase.java:1301). Dangbei calls
     * letv.desktop.DesktopManager.setEnabledDesktopTags(["signal"]) first so
     * getEnabledDesktopTags() returns ["signal"] and enableSignalDesktop()
     * succeeds. This lives inside [openInputPicker] (not in the TV_INPUT key
     * handler) so every caller — the upstream key handler, the source tile, the Control
     * Center inputs button — primes before launching, exactly as Dangbei's
     * only LeTV entry point always primes first. Safe to call even if
     * DesktopManager is absent: catches and logs, then proceeds. `set` is
     * last-writer-wins, so the tags are read back once and a mismatch is
     * logged (deskplatform rewrites them on plugin refresh).
     */
    private fun primeDesktopTags(): Boolean = runCatching {
        val managerClass = Class.forName("letv.desktop.DesktopManager")
        val manager = managerClass.getMethod("get").invoke(null)
        managerClass.getMethod("setEnabledDesktopTags", Array<String>::class.java)
            .invoke(manager, arrayOf("signal") as Any)
        val readBack = runCatching {
            managerClass.getMethod("getEnabledDesktopTags").invoke(manager) as? Array<*>
        }.getOrNull()
        val ok = readBack != null && readBack.size == 1 && readBack[0] == "signal"
        if (ok) DiagLog.i("primed DesktopManager tags=[signal]")
        else DiagLog.i("primed tags read-back mismatch: ${readBack?.joinToString() ?: "null"}")
        ok
    }.onFailure {
        DiagLog.i("prime DesktopManager tags failed: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrDefault(false)

    /**
     * Opens the TV's own input picker, for TVs whose inputs Android does not list. TCL MT5879 keeps
     * its inputs in its own middleware (TvInputManager has none) and its remote's input key opens a
     * side panel: SystemUI's status bar service where the firmware has the custom source panel,
     * TCL settings' otherwise (TclShortCutKeyManager.startTVInputService).
     */
    private val XGIMI_PLAYER = ComponentName("com.xgimi.xhplayer", "com.xgimi.xhplayer.InputActivity")
    private const val XGIMI_HDMI_ACTION = "com.xgimi.action.hdmiPlayer"
    private val XGIMI_HDMI_INPUT = Regex("""^com\.xgimi\.tvinput/\.inputservice\.Hdmi(\d)TvInputService/HW\d+$""")

    /** Still an input if its explicit player stops being launchable after the ports were listed. */
    internal fun isXgimiInputIntent(intent: Intent): Boolean =
        intent.component == XGIMI_PLAYER && intent.action == XGIMI_HDMI_ACTION

    /**
     * XGIMI GMUI on Android 14 (RS20 Pro Max, DOHKO): the passthrough intent of an HDMI input has
     * no taker, and the source page [openInputPicker] opens asks for the port again, always on
     * HDMI 1, wherever two are plugged in. Its player switches straight to a port named in "sw"
     * (HDMI1, HDMI2), the field of GimiConfigManager's signal list (issue #1483, the reporter's adb;
     * the "launcher_start_source" extra of Android 8, XgimiMstarSources, does nothing there). Only
     * from Android 14, the one version it was tried on. False when it does not apply.
     */
    fun openXgimiInput(context: Context, passthrough: Intent): Boolean {
        val intent = xgimiInputIntent(context, passthrough) ?: return false
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    internal fun xgimiInputIntent(context: Context, passthrough: Intent): Intent? {
        if (Build.VERSION.SDK_INT < 34 || passthrough.data?.host != "android.media.tv") return null
        val id = passthrough.data?.lastPathSegment ?: return null
        val port = XGIMI_HDMI_INPUT.matchEntire(id)?.groupValues?.get(1) ?: return null
        val info = runCatching { context.packageManager.getActivityInfo(XGIMI_PLAYER, 0) }.getOrNull() ?: return null
        if (!info.exported || !info.enabled || !info.applicationInfo.enabled || info.permission != null) return null
        return Intent(XGIMI_HDMI_ACTION).setComponent(XGIMI_PLAYER)
            .putExtra("sw", "HDMI$port").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun openInputPicker(context: Context): Boolean {
        val pm = context.packageManager
        changhongInputPanel(context)?.let { intent ->
            if (runCatching { context.startService(intent) }.getOrNull() != null) return true
        }
        // XGIMI (GMUI): TvInputManager does list the inputs here, but nothing on the firmware answers
        // the passthrough intent they carry - `am start` cannot resolve it - so a source tile and the
        // inputs page of Control Center both end at "this TV does not support it" (issue #241, and
        // again on a `pig_chivalrous`, GMUI 9). Its settings service opens the source page instead.
        xgimiSettingsIntent(context, XGIMI_SOURCE_PAGE)?.let { intent ->
            if (runCatching { context.startService(intent) }.getOrNull() != null) return true
        }
        // Hisense VIDAA_TV (MT9653, Android 11) lists no inputs either; its input panel is a
        // foreground service (issue #261, tried on the reporter's TV).
        val hisense = Intent("com.hisense.tv.start_inputs")
            .setComponent(ComponentName("com.hisense.tv.inputs", "com.hisense.tv.InputsUIService"))
        if (pm.resolveService(hisense, 0) != null) {
            val shown = runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(hisense) else context.startService(hisense)
            }.getOrNull() != null
            if (shown) return true
        }
        tclInputPanel(context)?.let { intent ->
            if (runCatching { context.startService(intent) }.getOrNull() != null) return true
        }
        // Older Coocaa firmware (Skyworth 5H51S_N6 and 8A20 V8E, Android 5.1) keeps its inputs in
        // the TV middleware with no provider, but any app may open its source dialog, which the
        // remote's input key also shows (issues #519, #582, tried by both reporters with adb).
        val coocaa = Intent("coocaa.intent.action.SOURCE_DIALOG").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(coocaa, 0) }.getOrNull() != null &&
            runCatching { context.startActivity(coocaa) }.isSuccess
        ) return true
        // Coocaa C10 projector (CCOS, no inputs in TvInputManager): its AI launcher's source picker
        // is an activity any app may open, and the older SkyMovie launcher shows its source page on
        // an exported broadcast; both switch through the firmware's own path (issue #779, both
        // tried by the reporter with adb, the guard leaving them in front).
        val aigc = Intent("coocaa.intent.aigc.home.tvsource").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(aigc, 0) }.getOrNull() != null &&
            runCatching { context.startActivity(aigc) }.isSuccess
        ) return true
        val skyMovie = Intent("com.coocaa.action.SOURCE")
            .setComponent(ComponentName("com.tianci.movieplatform", "com.ccos.cooui.homepage.receiver.LaunchSourceReceiver"))
        if (runCatching { pm.queryBroadcastReceivers(skyMovie, 0) }.getOrNull().orEmpty().any { it.activityInfo.exported }) {
            return runCatching { context.sendBroadcast(skyMovie) }.isSuccess
        }
        // Dangbei DBF6 (Huanglong, Android 12): its own chooser, which switches by itself when only
        // one port has a signal (issue #1477, the reporter opened it with adb).
        val dangbei = Intent(DANGBEI_INPUT_CHOOSER).setPackage(HUANGLONG_TVUI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(dangbei, 0) }.getOrNull()?.activityInfo?.exported == true &&
            runCatching { context.startActivity(dangbei) }.isSuccess
        ) return true
        // LeTV eUI (X3-55, MStar, Android 5.0.1) has no tv_input service at all; its signal source
        // app switches to the input last used, and takes no port (issues #818 #998: both reporters
        // opened it with adb, sourceId ignored). The remote's input key picks another from there.
        // Prime the desktop tags first (see primeDesktopTags) so enableSignalDesktop()
        // does not NPE, then launch it the way Dangbei does — no action,
        // NEW_TASK | CLEAR_TASK — so each launch is a fresh task, not a leftover
        // crashed one.
        primeDesktopTags()
        val letv = Intent().setComponent(LETV_SOURCES)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (runCatching { pm.getActivityInfo(LETV_SOURCES, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(letv) }.isSuccess
        ) return true
        // Sharp's Foxconn-built MStar firmware (CVTM648, Android 6) lists no inputs either; its own
        // source panel, the one the remote's input key shows, picks one and switches through
        // MStar's player (issue #1048, the reporter opened it with adb). Only where it is exported.
        val sharp = Intent(Intent.ACTION_MAIN).setComponent(FOXCONN_SOURCES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.getActivityInfo(FOXCONN_SOURCES, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(sharp) }.isSuccess
        ) return true
        // Skyworth 42X5 (8S40, Android 4.4.4, Aerial Lite's issue #1419): the framework turns the
        // remote's input key into a "com.android.sky.SendHotKey" broadcast that ccosservice's exported
        // HotKeyReceiver answers with the input panel. The key goes in an int extra "specialKey"
        // (the reporter read it from the firmware's PhoneWindowManager; sent so with am broadcast,
        // the panel came up; a KeyEvent in EXTRA_KEY_EVENT reached the receiver and was ignored).
        // Its HomeService below is there but ignores the key, so this goes first; sent only to an
        // exported receiver for it.
        val skyHotKey = Intent("com.android.sky.SendHotKey")
        runCatching { pm.queryBroadcastReceivers(skyHotKey, 0) }.getOrNull().orEmpty()
            .firstOrNull { it.activityInfo.exported && it.activityInfo.enabled }?.activityInfo?.let { r ->
                val key = Intent(skyHotKey).setComponent(ComponentName(r.packageName, r.name))
                    .putExtra("specialKey", android.view.KeyEvent.KEYCODE_TV_INPUT)
                if (runCatching { context.sendBroadcast(key) }.isSuccess) return true
            }
        // Baofeng TV (Android 4.4, Aerial Lite's issue #1225): the remote's source key is the
        // broadcast "baofengtv.action.SOURCE_SWITCH", which the system app BFTVSourceSwitch's
        // exported TVEventReceiver answers with its source overlay (read from the APK the reporter
        // sent). Only where that receiver is there and exported; not seen on a full-app Baofeng yet.
        val baofeng = Intent("baofengtv.action.SOURCE_SWITCH")
            .setComponent(ComponentName("com.baofengtv.sourceswitch", "com.baofengtv.sourceswitch.receiver.TVEventReceiver"))
        if (runCatching { pm.queryBroadcastReceivers(baofeng, 0) }.getOrNull().orEmpty().any { it.activityInfo.exported } &&
            runCatching { context.sendBroadcast(baofeng) }.isSuccess
        ) return true
        // Baofeng AML_T962 (Android 9) has no BFTVSourceSwitch; its source bar (HDMI 1-3, ATV,
        // DTMB, AV) is FUI's FRowActivity, which declares no intent filter and opens by component
        // (issue #1339, the reporter's am start). Only an exported one.
        val bftvRow = ComponentName("com.bftv.fui.biu", "com.bftv.fui.biu.views.activity.FRowActivity")
        if (runCatching { pm.getActivityInfo(bftvRow, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(Intent(Intent.ACTION_MAIN).setComponent(bftvRow).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        ) return true
        // Older Coocaa with none of the above (Skyworth 8S61, MStar, Android 4.4.2, Aerial Lite's
        // issue #1272): the system answers the remote's input key by starting its launcher's
        // HomeService with the key, which shows the input page. The extra is read from the
        // reporter's logcat and the dex, not tried from an app; last, so no other TV is touched.
        val coocaaHome = ComponentName("com.tianci.movieplatform", "com.coocaa.homepage.vast.service.HomeService")
        if (runCatching { pm.getServiceInfo(coocaaHome, 0) }.getOrNull()?.exported == true) {
            val key = Intent("coocaa.intent.action.SOURCE_SERVICE").setComponent(coocaaHome)
                .putExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_TV_INPUT))
            if (runCatching { context.startService(key) }.getOrNull() != null) return true
        }
        // Cultraview's own source list, the panel the remote's input key shows (Guomei TV, HiSilicon
        // huanglong, Android 15, issue #1910: the reporter found it in the activity history, and
        // the player's action below did nothing there). Opened by component, only an exported one.
        val cultraviewList = Intent(Intent.ACTION_MAIN).setComponent(CULTRAVIEW_SOURCE_LIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.getActivityInfo(CULTRAVIEW_SOURCE_LIST, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(cultraviewList) }.isSuccess
        ) return true
        // Cultraview's TV player (com.cultraview.livetv), what the firmware's source menu and the
        // remote's input key open on boards that register no inputs with Android: its MainActivity
        // answers this action (Guomei TV, issue #1712; the reporter read it from the APK, the TV
        // has no ADB, so not tried). Without a sourceId it plays the input in use, and the remote's
        // input key picks another there. Only an exported one, after every other panel.
        val cultraview = Intent(CULTRAVIEW_SIGNAL_SOURCE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(cultraview, 0)?.activityInfo }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(cultraview) }.isSuccess
        ) return true
        // MStar's tvsetting has the panel the remote's input key shows (Philips 75PUF6393/T3, TV838,
        // MStar maxim, Android 6: no inputs in TvInputManager, and SOURCE_INFO below is only a
        // one-line banner there; the reporter's agent opened this with adb, issue #1580). Before
        // SOURCE_INFO, only an exported one.
        val mstarList = Intent(Intent.ACTION_MAIN).setComponent(MSTAR_SOURCE_LIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.getActivityInfo(MSTAR_SOURCE_LIST, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(mstarList) }.isSuccess
        ) return true
        // MStar's own TV player keeps a source panel behind a custom action, on firmware that
        // registers no inputs with Android (Sharp LCD_xxSFFOC470A, MStar mooney, Android 6: the
        // reporter opened it with adb, issue #1342). Only an exported one, as `am start` was, and
        // after every other panel, so no TV that opened one of those changes.
        val mstar = Intent(MSTAR_SOURCE_INFO).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(mstar, 0)?.activityInfo }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(mstar) }.isSuccess
        ) return true
        // HiSilicon YunOS (喜瑞 HS350, bigfish, Android 9): TvInputManager lists the inputs, but
        // nothing answers their passthrough intent; the system TVSource app's source list does
        // (the reporter's agent opened it with this link, issue #1527). Only an exported one.
        val yunos = Intent(Intent.ACTION_VIEW, Uri.parse("alliance://start_signal")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(yunos, 0)?.activityInfo }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(yunos) }.isSuccess
        ) return true
        // Haier YunOS: its source page, where the remote's input key turns to the list of inputs
        // (see haierSourcePage). Last, so no TV that opened one of the panels above changes.
        haierSourcePage(context)?.let { page ->
            if (runCatching { context.startActivity(page) }.isSuccess) return true
        }
        return false
    }

    private const val MSTAR_SOURCE_INFO = "com.mstar.tv.tvplayer.ui.intent.action.SOURCE_INFO"
    private const val CULTRAVIEW_SIGNAL_SOURCE = "com.cultraview.common.signalsource"
    private val CULTRAVIEW_SOURCE_LIST = ComponentName("com.cultraview.setting", "com.cultraview.setting.SourceActivity")
    private val LETV_SOURCES = ComponentName("com.stv.signalsourcemanager", "com.stv.signalsourcemanager.MainActivity")
    private val MSTAR_SOURCE_LIST = ComponentName("com.mstar.tvsetting", "com.mstar.tvsetting.hotkey.InputSourceListViewActivity")
    private val FOXCONN_SOURCES = ComponentName("com.mstar.tvsetting", "com.foxconn.etvg.inputsource.FxcInputSourceActitvity")

    /** ChangHong mt5520_ll (Android 5.1): 2001 shows the menu; 3006 also starts the last input. */
    private fun changhongInputPanel(context: Context): Intent? {
        val intent = Intent("CH_MENU_SOURCE")
            .setComponent(ComponentName("com.changhong.SourceMenu", "com.changhong.source.SourceMenuService"))
            .putExtra("MenuSource", "menuSource")
            .putExtra("keyCode", 2001)
        return intent.takeIf {
            runCatching {
                val info = context.packageManager.resolveService(it, 0)?.serviceInfo
                info != null && info.exported && info.enabled && info.applicationInfo.enabled &&
                    (info.permission.isNullOrEmpty() || context.checkCallingOrSelfPermission(info.permission) == PackageManager.PERMISSION_GRANTED)
            }.getOrDefault(false)
        }
    }

    /**
     * TCL's own input panel, where the firmware has one. The remote's input key opens it by itself,
     * before Home sees the key (TCL MT5879, PR #334; issue #108).
     */
    fun tclInputPanel(context: Context): Intent? {
        val pm = context.packageManager
        if (pm.hasSystemFeature("com.tcl.software.systemui_custom_tv_source")) {
            return Intent("com.tcl.tvstatusbar.action.SHOW_WINDOW").setPackage("com.android.systemui")
                .putExtra("TvStatusBar_Type", "Source")
                .putExtra("TvStatusBar_StartFrom", "input")
                .takeIf { runCatching { pm.resolveService(it, 0) }.getOrNull() != null }
        }
        // TCL 65C715 (RT51, Realtek RTD2851, Android 11) keeps the service in its TV app instead
        // (com.tcl.sourcemenu.insrc.ShowWindowService); missed, the key opened both panels at once
        // (issue #2047, the reporter's pm query-services). After TCL settings, so no TV that found
        // it there changes.
        return TCL_INPUT_PANEL_PACKAGES.asSequence()
            .map { Intent("com.tcl.insrc.SHOW_WINDOW").setPackage(it) }
            .firstOrNull { runCatching { pm.resolveService(it, 0) }.getOrNull() != null }
    }

    private val TCL_INPUT_PANEL_PACKAGES = listOf("com.tcl.settings", "com.tcl.tv")

    /**
     * TCL's source manager on older Amlogic boards (TCL 55L2, "AOSP on p34a5", Android 5.1.1): the
     * firmware shows its 信源选择 window on the remote's input key with Aerial in front, and lets
     * the key through as well, so Aerial's Inputs page came up under it (issue #1612, the reporter's
     * dumpsys window: the focused window was com.tcl.sourcemananger, sic). Known by the package.
     */
    fun tclSourceManagerPanel(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo("com.tcl.sourcemananger", 0) }.isSuccess

    /**
     * TCL's Quick Panel on its Google TV sets (TCL G10 "Smart TV Pro", Android 12, STT2.230203.001):
     * on the remote's input key the firmware (TclShortCutKeyManager.startTVInputService) starts
     * com.tcl.suspension/.DismissService with action com.tcl.quickpanel.show.window and openInput=true,
     * whatever is in front, so Aerial's Inputs page came up under it. Only while the Quick Panel is
     * enabled: owners who disabled it get no firmware panel at all and keep Aerial's page.
     */
    fun tclQuickPanel(context: Context): Boolean = runCatching {
        val info = context.packageManager.getServiceInfo(
            ComponentName("com.tcl.suspension", "com.tcl.suspension.DismissService"),
            0,
        )
        info.enabled && info.applicationInfo.enabled
    }.getOrDefault(false)

    /**
     * Coocaa's Quick Panel (Skyworth 75A7D, 8R134_A7D, Android 11): the firmware opens its own
     * signal-source panel on the remote's input key, from a window of com.coocaa.os.ccosservice,
     * and lets the key through as well, so Aerial's Inputs page was drawn under it.
     */
    fun coocaaInputPanel(context: Context): Boolean = runCatching {
        context.packageManager.getServiceInfo(
            ComponentName(
                "com.coocaa.os.ccosservice",
                "com.coocaa.os.controlcenter.quicksettings.service.FeatureService",
            ),
            0,
        )
    }.isSuccess

    /**
     * Tianci's system service, which answers the remote's input key with the firmware's own source
     * page and lets the key through to Aerial too: both pages came up (Panasonic TH-55HX560C, a
     * Skyworth build, m7221, Android 8, issue #1468; older Coocaa show their SOURCE_DIALOG on the
     * same key, #519 #582).
     */
    fun tianciInputPanel(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo("com.tianci.system", 0)
    }.isSuccess

    private fun firstResolvable(context: Context, vararg intents: Intent): Intent {
        // Not Intent.resolveActivity: it returns an explicit component unchecked, so Xiaomi's
        // component was picked on TCL too, where it does not exist.
        return (intents.firstOrNull { startable(context, it) } ?: intents.last())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .let { settingsLaunchIntent(context, it) }
    }

    /** Every one of [intents] that resolves, each to a different activity; the last one if none does. */
    private fun allResolvable(context: Context, vararg intents: Intent): List<Intent> {
        val pm = context.packageManager
        val seen = HashSet<String>()
        return intents
            .filter { intent ->
                val info = pm.resolveActivity(intent, 0)?.activityInfo ?: return@filter false
                if (!startable(context, intent)) return@filter false
                seen.add("${info.packageName}/${info.name}")
            }
            .ifEmpty { listOf(intents.last()) }
            .map { settingsLaunchIntent(context, Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---- Inputs ----

    const val XIAOMI_PLAYER = "com.xiaomi.mitv.tvplayer"
    private const val DROIDLOGIC_PLAYER = "com.droidlogic.tvsource"

    /** CEC logical-device placeholders some input services report instead of the device's name. */
    private val GENERIC_CEC_NAME = Regex("^(Playback|Recorder|Tuner|Audio ?System|Audio|TV|Reserved)[ _]?\\d*$", RegexOption.IGNORE_CASE)

    /** Lists framework inputs first, then known manufacturer-specific input integrations. */
    fun sources(context: Context): List<TvSource> = frameworkSources(context)
        .let { listed -> (listed + xiaomiSources(context, listed)).sortedWith(compareBy({ it.kind.ordinal }, { it.label })) }
        .ifEmpty { XgimiMstarSources.load(context) }
        .ifEmpty { HisenseSources.load(context) }
        .ifEmpty { VidaaSiloSources.load(context) }
        .ifEmpty { KonkaSources.load(context) }
        .ifEmpty { HisiliconTpvSources.load(context) }
        .ifEmpty { tclSources(context) }
        .ifEmpty { whaleySources(context) }
        .ifEmpty { dangbeiHuanglongSources(context) }
        .ifEmpty { skyworthSources(context) } + listOfNotNull(usbSource(context))

    /**
     * The TV's own player for USB drives, offered as one more input: owners switch the TV on to
     * watch what is on a drive, and look for it with the HDMI ports. Xiaomi's 高清播放器 (verified on
     * MiTV-MFTR0) and TCL's 媒体中心 (MT5879) both list the drives plugged in on their first page.
     */
    private fun usbSource(context: Context): TvSource? {
        val player = USB_PLAYERS.firstOrNull { runCatching { context.packageManager.getActivityInfo(it, 0) }.isSuccess } ?: return null
        return TvSource(
            id = USB_SOURCE_ID,
            label = "USB",
            kind = SourceKind.Usb,
            // Whether a drive is in is not followed: the list is read once with the apps.
            connected = false,
            deviceName = null,
            intent = Intent(Intent.ACTION_MAIN).setComponent(player)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
        )
    }

    const val USB_SOURCE_ID = "usb"

    private val USB_PLAYERS = listOf(
        ComponentName("com.xiaomi.mitv.mediaexplorer", "com.xiaomi.mitv.mediaexplorer.NewScraperMainEntryActivity"),
        ComponentName("com.tcl.ui_mediaCenter", "com.tcl.ui_mediaCenter.main.MainActivity"),
    )

    /**
     * Every framework input with a hardware id, hidden ones too: what DeviceProfile can correct
     * (ConfigReceiver list_sources and open_source, for agents adapting a TV).
     */
    fun inputsToCheck(context: Context): List<TvSource> =
        frameworkSources(context, withHidden = true).filter { it.hardware != null }

    private fun frameworkSources(context: Context, withHidden: Boolean = false): List<TvSource> {
        val tim = context.getSystemService<TvInputManager>() ?: return emptyList()
        val infos = runCatching { tim.tvInputList }.getOrNull() ?: return emptyList()
        val xiaomi = isInstalled(context, XIAOMI_PLAYER)
        val tclPlayer = tclPlayer(context)
        val profile = DeviceProfile.current(context)

        return infos
            .filter { it.parentId == null && (it.isPassthroughInput || it.type == TvInputInfo.TYPE_TUNER && fromSystem(it)) }
            .filter { Build.VERSION.SDK_INT < 24 || runCatching { !it.isHidden(context) }.getOrDefault(true) }
            .filter { info -> withHidden || hw(info.id).let { it == null || it !in profile.hiddenHardware } }
            .mapNotNull { info ->
                val kind = when (info.type) {
                    TvInputInfo.TYPE_HDMI -> SourceKind.Hdmi
                    TvInputInfo.TYPE_DISPLAY_PORT -> SourceKind.DisplayPort
                    TvInputInfo.TYPE_TUNER -> SourceKind.Tuner
                    TvInputInfo.TYPE_COMPOSITE, TvInputInfo.TYPE_SVIDEO, TvInputInfo.TYPE_COMPONENT -> SourceKind.Av
                    else -> SourceKind.Other
                }
                val label = runCatching { info.loadLabel(context).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val state = runCatching { tim.getInputState(info.id) }.getOrDefault(TvInputManager.INPUT_STATE_DISCONNECTED)
                // CEC devices register as child inputs of the port they are plugged into. Opening
                // the device's input rather than the port's has the TV select the device over CEC,
                // which wakes it from standby as picking it in the TV's own list does; the port's
                // only switches the picture (Sony BRAVIA XR90 with an Apple TV and a PS5, issue #259).
                val cec = infos.firstOrNull { it.parentId == info.id }
                val generic = toTheTvApp(context, genericRoute(cec ?: info, kind))
                // Mi TV 4's droidlogic ports, numbered by the firmware itself (see droidlogicSource).
                val firmwareSource = if (xiaomi && kind == SourceKind.Hdmi) droidlogicSource(info.id, label, ::xiaomiHdmiOrder) else null
                // XGIMI GMUI lists these ports, but nothing plays the passthrough VIEW. A file
                // manager can still resolve content://, the same way Solid Explorer did on TCL
                // (#1107), so the tile must not follow that resolve. The settings service opens
                // the source page (Z7X, issue #241).
                val xgimiPage = xgimiSettingsIntent(context, XGIMI_SOURCE_PAGE)
                val intent = (if (xiaomi) xiaomiRoute(info, kind, label, profile, firmwareSource)?.takeIf { resolves(context, it) } else null)
                    // TCL's own inputs go to TCL's player before the generic intent: a file manager
                    // answers any content:// VIEW (with the provider's cursor type), so the
                    // passthrough intent "resolved" and every source tile opened Solid Explorer
                    // (TCL 75Q10L, MT9655, Android 14, issue #1107, the reporter's adb).
                    ?: tclPlayer?.takeIf { info.id.startsWith(TCL_INPUTS) }?.let { tclRoute(it, kind, label, hw(info.id)) }
                    // New GMUI switches a specific port; do not replace it with the old GMUI picker.
                    ?: xgimiInputIntent(context, generic)
                    ?: generic.takeIf { !passthroughLeftToVendor(it, xgimiPage) && resolves(context, it) }
                    ?: droidLogicRoute(context, info)
                    ?: jmgoRoute(context, info, label)
                    ?: haierRoute(context, info)
                    ?: tclPlayer?.let { tclRoute(it, kind, label, hw(info.id)) }
                    ?: xgimiPage
                    ?: generic
                val device = cec
                    ?.let { runCatching { it.loadLabel(context).toString() }.getOrNull() }
                    ?.takeIf { it.isNotBlank() && !GENERIC_CEC_NAME.matches(it) }
                TvSource(
                    id = info.id,
                    label = firmwareSource?.let { "HDMI ${it - 22}" } ?: hw(info.id)?.let { profile.labels[it] } ?: label,
                    kind = kind,
                    connected = device != null || state == TvInputManager.INPUT_STATE_CONNECTED && kind != SourceKind.Tuner,
                    deviceName = device,
                    intent = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    hardware = hw(info.id),
                    firmwareLabel = label,
                    hidden = hw(info.id)?.let { it in profile.hiddenHardware } == true,
                )
            }
            .let { tunersApart(context, it) }
            .sortedWith(compareBy({ it.kind.ordinal }, { it.label }))
    }

    /**
     * Whether a tuner input belongs to the TV rather than to an app the owner installed. VLC
     * registers a tuner-type input for its preview channels; listed as the only input, it kept
     * the Xiaomi player's HDMI ports from showing (MiTV-MFTP0, Android 9, issue #882). Hardware
     * inputs come from system packages on every TV seen.
     */
    private fun fromSystem(info: TvInputInfo): Boolean = runCatching {
        info.serviceInfo.applicationInfo.flags and
            (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    }.getOrDefault(true)

    /**
     * Two tuners under one name, told apart by their services: Sony BRAVIA 4K AE2 (Android 14) has
     * a DVB tuner and MediaTek's analog one, both labelled 电视, and listed two the same (issue #433).
     */
    private fun tunersApart(context: Context, sources: List<TvSource>): List<TvSource> {
        val shared = sources.filter { it.kind == SourceKind.Tuner }.groupBy { it.label }.filterValues { it.size > 1 }.keys
        if (shared.isEmpty()) return sources
        return sources.map { source ->
            if (source.kind != SourceKind.Tuner || source.label !in shared) return@map source
            val service = source.id.substringBefore("/HW").lowercase()
            when {
                "analog" in service || "atv" in service -> source.copy(label = context.getString(R.string.input_antenna))
                "dvb" in service || "dtv" in service || "dtmb" in service || "digital" in service ->
                    source.copy(label = context.getString(R.string.input_digital))
                else -> source
            }
        }
    }

    /**
     * Amlogic's DroidLogic player, for firmware where nothing handles the framework's passthrough
     * VIEW intent: it takes the input id as an extra. OBE_NEW X7 projector (Android 9): HDMI2 opened
     * with its HW id. Only the port's id is verified there, not a CEC child's.
     */
    private fun droidLogicRoute(context: Context, info: TvInputInfo): Intent? {
        if (info.type != TvInputInfo.TYPE_HDMI) return null
        val intent = Intent(Intent.ACTION_MAIN).setComponent(
            ComponentName(DROIDLOGIC_PLAYER, "$DROIDLOGIC_PLAYER.DroidLogicTv"),
        ).putExtra("id", info.id)
        val activity = context.packageManager.resolveActivity(intent, 0)?.activityInfo ?: return null
        return intent.takeIf {
            activity.exported && activity.enabled && activity.applicationInfo.enabled &&
                (activity.permission == null || ContextCompat.checkSelfPermission(context, activity.permission) == PackageManager.PERMISSION_GRANTED)
        }
    }

    /**
     * JMGO's TV app, for its projectors where nothing answers the passthrough VIEW intent: it tunes
     * the port named in the "inputSrc" extra (HDMI2, HDMI3), which DroidLogic's service is named
     * after. JMGO S60 (Amlogic T968, Android 5.1.1): HDMI3 opened, the reporter's patched build and
     * `am start` (issue #1347).
     */
    private fun jmgoRoute(context: Context, info: TvInputInfo, label: String): Intent? {
        if (info.type != TvInputInfo.TYPE_HDMI) return null
        JMGO_PORT.find(info.id)?.groupValues?.get(1)?.let { return jmgoActivity(context, "AmlogicTvActivity", it) }
        // JMGO H931 (MediaTek mt5889, Android 11): MediaTek's .hdmi.HDMIInputService/HW5-8, and the
        // TV app's MainActivity takes the same extra, then tunes the port's CEC child in its
        // TvActivity, which is not exported (issue #1481, the reporter's agent with adb). The port
        // is the digit in the firmware's label (HDMI 2), else MediaTek's HW5 for HDMI 1.
        if (!info.id.startsWith(MTK_HDMI)) return null
        val port = HDMI_DIGIT.find(label)?.groupValues?.get(1)
            ?: hw(info.id)?.minus(4)?.takeIf { it in 1..4 }?.toString()
            ?: return null
        return jmgoActivity(context, "MainActivity", port)
    }

    private fun jmgoActivity(context: Context, activityName: String, port: String): Intent? {
        val intent = Intent().setComponent(ComponentName(JMGO_TV, "$JMGO_TV.$activityName"))
            .putExtra("inputSrc", "HDMI$port")
        val activity = runCatching { context.packageManager.getActivityInfo(intent.component!!, 0) }.getOrNull() ?: return null
        return intent.takeIf {
            activity.exported && activity.enabled && activity.applicationInfo.enabled &&
                (activity.permission == null || ContextCompat.checkSelfPermission(context, activity.permission) == PackageManager.PERMISSION_GRANTED)
        }
    }

    /**
     * Haier's own source switch, for its YunOS TVs where nothing answers the passthrough VIEW
     * intent: RootActivity tunes the DroidLogic input whose HW number is the int "sourceid" when
     * "isNewSource" is 1, which is how the TV's own source menu starts it. Haier_T966_4Gen (YunOS
     * 4.1, Android 5.1, Amlogic): HDMI 1 and 2 opened from a third-party app, the reporter's agent
     * with adb and logcat (issue #1677). The Huanglong 统帅 L65F8 guards the same activity with a
     * signature permission, so it is only used where Aerial may start it.
     */
    private fun haierRoute(context: Context, info: TvInputInfo): Intent? {
        if (info.type != TvInputInfo.TYPE_HDMI || !info.id.startsWith(DROIDLOGIC_INPUTS)) return null
        val hw = hw(info.id) ?: return null
        if (!haierRootStartable(context)) return null
        // A new task each time: RootActivity is the TV's player and usually still running, and a
        // start that matched its task only brought that task to the front, extras dropped, so
        // every HDMI tile stayed on the input last played (Haier HRA982_ALI7G_A, Android 9, issue
        // #2041: `am start` there answered "its current task has been brought to the front").
        return Intent().setComponent(HAIER_ROOT)
            .putExtra("isNewSource", 1)
            .putExtra("sourceid", hw)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    /**
     * Haier's source page (the input playing, or "no signal"), where the remote's input key turns
     * to the list of inputs; null where Aerial may not start it. Haier HRA982_ALI7G_A (YunOS,
     * Amlogic, Android 9): the input key did nothing with Aerial in front, and the reporter's agent
     * opened this page and the key's second press showed the list (issue #2041).
     */
    fun haierSourcePage(context: Context): Intent? =
        if (haierRootStartable(context)) Intent().setComponent(HAIER_ROOT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else null

    private fun haierRootStartable(context: Context): Boolean {
        val activity = runCatching { context.packageManager.getActivityInfo(HAIER_ROOT, 0) }.getOrNull() ?: return false
        return activity.exported && activity.enabled && activity.applicationInfo.enabled &&
            (activity.permission == null || ContextCompat.checkSelfPermission(context, activity.permission) == PackageManager.PERMISSION_GRANTED)
    }

    private val HAIER_ROOT = ComponentName("com.haier.tv.menusetting", "com.haier.tv.menusetting.RootActivity")

    private const val DROIDLOGIC_INPUTS = "com.droidlogic.tvinput/"

    private const val JMGO_TV = "com.jmgo.tv"
    private val JMGO_PORT = Regex("""\.Hdmi(\d)InputService/""")
    private const val MTK_HDMI = "com.mediatek.tvinput/.hdmi.HDMIInputService/"
    private val HDMI_DIGIT = Regex("""^HDMI\s*(\d)""", RegexOption.IGNORE_CASE)

    private fun resolves(context: Context, intent: Intent) =
        runCatching { context.packageManager.resolveActivity(intent, 0) != null }.getOrDefault(false)

    /**
     * The passthrough VIEW is not a switch on this TV: a vendor page replaces it. True for XGIMI
     * GMUI, where TvInputManager lists HDMI and the VIEW either resolves to nothing or to whatever
     * app claims content:// (issue #241).
     */
    internal fun passthroughLeftToVendor(intent: Intent, vendorPage: Intent?): Boolean =
        vendorPage != null && intent.data?.host == "android.media.tv"

    /** Every listed input opens XGIMI's source page, so Control Center should open that page. */
    internal fun listedInputsNeedVendorPage(sources: List<TvSource>): Boolean {
        val switched = sources.filter { it.id != USB_SOURCE_ID }
        if (switched.isEmpty()) return false
        return switched.all {
            it.intent.component == XGIMI_SETTINGS && it.intent.getStringExtra("data") == XGIMI_SOURCE_PAGE
        }
    }

    private const val TCL_PLAYER = "com.tcl.tv"

    /** The input service TCL registers its inputs with in the framework (Q9L Pro, 75Q10L, T966D5). */
    private const val TCL_INPUTS = "com.tcl.tvinput/"

    private fun tclPlayer(context: Context): ComponentName? =
        ComponentName(TCL_PLAYER, "$TCL_PLAYER.TVActivity")
            .takeIf { runCatching { context.packageManager.getActivityInfo(it, 0) }.isSuccess }

    /**
     * [name] is the input's name in TCL's middleware (HDMI1, DTV, AV1), which the player on TCL
     * Smart TV Pro (BeyondTV4, Android 11, firmware V8-R51MT02-LF1R006) reads as `targetSource`,
     * ignoring `targetSourceId`: every tile opened the player on the input it was last on (issue
     * #1878, the reporter's adb: `--es targetSource HDMI2` switched, the ids did not). Players that
     * read the id ignore the extra they don't know.
     */
    private fun tclIntent(player: ComponentName, ordinal: Int, name: String?): Intent = Intent().setComponent(player)
        .putExtra("targetSourceId", ordinal)
        .apply { if (name != null) putExtra("targetSource", name) }
        .putExtra("referer", "com.tcl.settings.module_source")

    /** The middleware's name for an input of [kind] labelled [label]; see [tclIntent]. */
    internal fun tclSourceName(kind: SourceKind, label: String): String? = when (kind) {
        SourceKind.Hdmi -> HDMI_DIGIT.find(label.trim())?.groupValues?.get(1)?.let { "HDMI$it" }
        SourceKind.Tuner -> "DTV"
        SourceKind.Av -> "AV1"
        else -> null
    }

    /**
     * FFALCON/TCL T966D5 (Android 14) lists its inputs in the framework, but nothing there opens
     * the passthrough intent: every input said this TV could not switch to it (issue #395). TCL's
     * player takes the input's hardware id: on TCL Q9L Pro (Android 14) HDMI 1-4 are HW15-18 and
     * `targetSourceId` 15-18 switch to them, while MT5879's 8-11 gave "device_id:0 is invalid" and
     * no picture (issue #792, the reporter's adb); the same on TCL 75Q10L (MT9655, Android 14,
     * 16-18 switched to HDMI 2-4, issue #1107); TV and AV, HW2 and HW3, are 2 and 3 on MT5879
     * too. Without a hardware id, the MT5879 ordinals by the input's name (see tclSources).
     */
    private fun tclRoute(player: ComponentName, kind: SourceKind, label: String, hw: Int?): Intent? {
        val name = tclSourceName(kind, label)
        if (hw != null && kind != SourceKind.Other) return tclIntent(player, hw, name)
        val ordinal = when (kind) {
            SourceKind.Hdmi -> Regex("(\\d)").find(label)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..4 }?.let { 7 + it }
            SourceKind.Tuner -> 2
            SourceKind.Av -> 3
            else -> null
        } ?: return null
        return tclIntent(player, ordinal, name)
    }

    /**
     * TCL keeps its inputs in its own middleware, so the framework lists none (MT5879, China). Its
     * player switches to any of them when started with the input's EnTCLInputSource ordinal, which
     * is what TCL's own input panel does (SystemUI's ShareUtils.startLiveTV). The ports are the ones
     * MT5879 has; the firmware does not tell an app which are connected or what is plugged in.
     */
    private fun tclSources(context: Context): List<TvSource> {
        val player = tclPlayer(context) ?: return emptyList()
        fun source(name: String, ordinal: Int, kind: SourceKind, label: String) = TvSource(
            id = "tcl:$name",
            label = label,
            kind = kind,
            connected = false,
            deviceName = null,
            intent = tclIntent(player, ordinal, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return listOf(
            source("HDMI1", 8, SourceKind.Hdmi, "HDMI 1"),
            source("HDMI2", 9, SourceKind.Hdmi, "HDMI 2"),
            source("HDMI3", 10, SourceKind.Hdmi, "HDMI 3"),
            source("HDMI4", 11, SourceKind.Hdmi, "HDMI 4"),
            source("DTV", 2, SourceKind.Tuner, context.getString(R.string.input_live_tv)),
            source("AV1", 3, SourceKind.Av, context.getString(R.string.input_av)),
        )
    }

    /**
     * Xiaomi TVs whose framework lists no HDMI input, switched through the firmware's own player.
     * Old firmwares with no tv_input service at all (MiTV4C / L32M5-AD, MStar "mainz", Android 6,
     * issue #665): its source ids there are 23 = HDMI 1 and 24 = HDMI 2, as the reporter found
     * port by port. Mi TV 3 (MiTV3, MStar "inception", Android 5.1.1) has the service but lists
     * nothing; 23–25 are its HDMI 1–3 (#309, #787, switched with adb by the reporters). Mi TV 2
     * (MiTV2-55, MStar, Android 5.1.1) the same: 23 opened HDMI 1, 24 and 25 were accepted (#599).
     * Mi TV 4 on firmware 20.3.6 (MiTV4-ANSM0, Amlogic, Android 6.0.1) lists only its ATV and DTV
     * tuners (#874); the device profile's numbers come first where it has them, else 23 counts up
     * from HDMI 1 as on the others. Not the player's hdmiN_order: it numbers droidlogic's ports
     * (HdmiNInputService), which run the other way round from the panel's on Mi TV 4 boards, so
     * hdmi1_order was 25 and the tile for HDMI 1 opened HDMI 3 (20.3.9.2061, #874; 22.8.15, #923).
     * Not on boxes, which have no HDMI inputs, and only for the ports the TV can have: two on
     * MiTV4C, three elsewhere.
     * CLEAR_TOP: a player task left in the background is otherwise only brought to the front, and
     * the new `input` is dropped, so going from one port to the other seemed to do nothing.
     */
    private fun xiaomiSources(context: Context, framework: List<TvSource>): List<TvSource> {
        if (framework.any { it.kind == SourceKind.Hdmi } || !isInstalled(context, XIAOMI_PLAYER)) return emptyList()
        if (isBox()) return emptyList()
        val player = ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.ExternalSourceActivity")
        if (runCatching { context.packageManager.getActivityInfo(player, 0) }.isFailure) return emptyList()
        val ports = if (Build.MODEL == "MiTV4C") 2 else 3
        val profile = DeviceProfile.current(context)
        return (1..ports).map { port ->
            val known = profile.labels.entries.firstOrNull { it.value == "HDMI $port" }
                ?.let { profile.xiaomiSourceIds[it.key] }
            val input = known ?: (22 + port)
            TvSource(
                // The id home-screen tiles keep: the player's number, as in 1.68.
                id = "xiaomi:$input",
                label = "HDMI $port",
                kind = SourceKind.Hdmi,
                connected = false,
                deviceName = null,
                intent = Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                    .setComponent(player)
                    .putExtra("input", input)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            )
        }
    }

    /** A set-top box rather than a TV: no panel and no HDMI inputs of its own. */
    fun isBox(): Boolean = prop("ro.build.characteristics").orEmpty().let { "stb" in it || "mbx" in it }

    private fun prop(key: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, key) as String
    }.getOrNull()

    private const val WHALEY_PLAYER = "com.whaley.tv.tvplayer.ui"

    /**
     * Whaley (微鲸 WTV55K1J, MStar, Android 5.0) registers no inputs either. Its player switches when
     * started with the input's ordinal, which the reporter of issue #292 found port by port: HDMI 1–3
     * are 4–6 and AV is 7 (0–3 are the tuners, which that TV has no hardware for). Not tried here.
     */
    private fun whaleySources(context: Context): List<TvSource> {
        val player = ComponentName(WHALEY_PLAYER, "com.whaley.tv.tvplayer.ui.RootActivity")
        if (runCatching { context.packageManager.getActivityInfo(player, 0) }.isFailure) return emptyList()
        fun source(ordinal: Int, kind: SourceKind, label: String) = TvSource(
            id = "whaley:$ordinal",
            label = label,
            kind = kind,
            connected = false,
            deviceName = null,
            intent = Intent("com.whaley.tv.tvplayer.ui.START_TV_PLAYER").setComponent(player)
                .putExtra("inputSrc", ordinal)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return listOf(
            source(4, SourceKind.Hdmi, "HDMI 1"),
            source(5, SourceKind.Hdmi, "HDMI 2"),
            source(6, SourceKind.Hdmi, "HDMI 3"),
            source(7, SourceKind.Av, context.getString(R.string.input_av)),
        )
    }

    private const val HUANGLONG_TVUI = "com.huanglong.tvui"
    private const val DANGBEI_INPUT_CHOOSER = "com.dangbei.action.INPUTSOURCE_CHOOSER_ACTIVITY"

    /**
     * Dangbei's Huanglong projectors (DBF6, tv_hi3751v811, Android 12) list no framework inputs.
     * Their TV app switches when its MainActivity is started with an int "SourceName", 9 for HDMI 1
     * and 10 for HDMI 2, which is what its own source chooser does (issue #1477: the reporter read
     * it from the APK and switched both ports with adb). Known by that chooser being there under
     * Dangbei's action, so other Huanglong TVs (Haier, #1311), whose tvui may number differently,
     * are left alone.
     */
    private fun dangbeiHuanglongSources(context: Context): List<TvSource> {
        val pm = context.packageManager
        val chooser = Intent(DANGBEI_INPUT_CHOOSER).setPackage(HUANGLONG_TVUI)
        if (runCatching { pm.resolveActivity(chooser, 0) }.getOrNull() == null) return emptyList()
        val player = ComponentName(HUANGLONG_TVUI, "$HUANGLONG_TVUI.MainActivity")
        val info = runCatching { pm.getActivityInfo(player, 0) }.getOrNull() ?: return emptyList()
        if (!info.exported) return emptyList()
        fun hdmi(port: Int, sourceName: Int) = TvSource(
            id = "huanglong:$sourceName",
            label = "HDMI $port",
            kind = SourceKind.Hdmi,
            connected = false,
            deviceName = null,
            intent = Intent(Intent.ACTION_MAIN).setComponent(player)
                .putExtra("SourceName", sourceName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return listOf(hdmi(1, 9), hdmi(2, 10))
    }

    private const val SKYWORTH_PLAYER = "com.skyworth.tv"
    private val SKYWORTH_SOURCES = "content://com.skyworth.tv.sdk.provider/system/source_list".toUri()

    /**
     * Skyworth's Coocaa firmware (75A7D, RTD2885N, Android 11) lists no framework inputs either.
     * Its TV SDK provider keeps the ports (a projection is required or it returns no cursor), and
     * its TV activity switches when started with the source's name and index in a "source" bundle
     * (SkyTVMainActivity.p hands it to SkyTVManager.J2).
     */
    private fun skyworthSources(context: Context): List<TvSource> {
        val player = ComponentName(SKYWORTH_PLAYER, "$SKYWORTH_PLAYER.activity.SkyTVMainActivity")
        val activity = runCatching { context.packageManager.getActivityInfo(player, 0) }.getOrNull()
            ?: return emptyList()
        if (!activity.exported || !activity.enabled || !activity.applicationInfo.enabled) return emptyList()
        return runCatching {
            val sources = mutableListOf<TvSource>()
            context.contentResolver.query(
                SKYWORTH_SOURCES,
                arrayOf("sourceName", "sourceIndex", "displayName", "signalState"),
                null,
                null,
                null,
            )?.use { cursor ->
                val name = cursor.getColumnIndexOrThrow("sourceName")
                val index = cursor.getColumnIndexOrThrow("sourceIndex")
                val display = cursor.getColumnIndexOrThrow("displayName")
                val signal = cursor.getColumnIndexOrThrow("signalState")
                while (cursor.moveToNext()) {
                    val sourceName = cursor.getString(name)?.takeIf { it.isNotBlank() }
                    if (sourceName != null) {
                        val sourceIndex = cursor.getInt(index)
                        val label = cursor.getString(display)?.takeIf { it.isNotBlank() } ?: sourceName
                        sources += TvSource(
                            id = "skyworth:$sourceName:$sourceIndex",
                            label = label,
                            kind = skyworthKind(sourceName),
                            // signalState is 1 for every listed port, connected or not.
                            connected = false,
                            deviceName = null,
                            intent = Intent().setComponent(player)
                                .putExtra("source", Bundle().apply {
                                    putString("name", sourceName)
                                    putString("displayname", label)
                                    putInt("index", sourceIndex)
                                    putInt("signal", cursor.getInt(signal))
                                })
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
            }
            sources.distinctBy { it.id }.sortedWith(compareBy({ it.kind.ordinal }, { it.label }))
        }.getOrDefault(emptyList())
    }

    /** VOD is Skyworth's name for the tuner source its TV activity opens as 电视. */
    private fun skyworthKind(name: String): SourceKind = when {
        name.startsWith("HDMI") -> SourceKind.Hdmi
        name == "DP" -> SourceKind.DisplayPort
        name == "VOD" || name.startsWith("DTV") || name.startsWith("ATV") || name.startsWith("DVB") ||
            name == "DTMB" -> SourceKind.Tuner
        name.startsWith("AV") || name.startsWith("YUV") || name.startsWith("YPBPR") || name.startsWith("VGA") ||
            name.startsWith("SVIDEO") -> SourceKind.Av
        else -> SourceKind.Other
    }

    fun hw(id: String): Int? = Regex("/HW(\\d+)$").find(id)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * The player's source id for one of droidlogic's HDMI inputs on a Xiaomi TV, from the
     * firmware's own hdmiN_order for the port the input's service names (Hdmi1InputService,
     * labelled "HDMI1"), or null. Mi TV 4 boards wire droidlogic's ports to the panel's in
     * different orders, even on one firmware: Hdmi3InputService/HW7 is panel HDMI 1 (source 23)
     * on 22.8.15 and 22.11 (#592 #584 #514), Hdmi1InputService/HW5 is on a 22.10.20.3354 board
     * (MiTV4-ANSM0, #1906: hdmi1_order 23, source 23 shows that port's picture, the profile's 25
     * found nothing), and hdmi1_order was 25 = panel HDMI 3 on 20.3.9 and 22.8.15 (#874 #923).
     * Every one of those agrees with the order, so it goes ahead of the model's profile. Only
     * 23–25, the three ports these TVs have.
     */
    internal fun droidlogicSource(id: String, label: String, order: (Int) -> String?): Int? {
        if (!id.startsWith("com.droidlogic.tvinput/") || hw(id) == null) return null
        val port = Regex("HDMI\\s*(\\d+)", RegexOption.IGNORE_CASE).find(label)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return order(port)?.trim()?.toIntOrNull()?.takeIf { it in 23..25 }
    }

    private fun xiaomiRoute(info: TvInputInfo, kind: SourceKind, label: String, profile: DeviceProfile, firmwareSource: Int? = null): Intent? {
        val n = hw(info.id) ?: return null
        return when (kind) {
            // MediaTek hardware ids HW5.. map onto Xiaomi's source ids 23.. for HDMI. Models whose
            // numbers were found on the TV have them in their profile (MiTV-ANTL0, #64); else the
            // firmware's own hdmiN_order, where it has one, beats the general rule (PR #571).
            SourceKind.Hdmi -> Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                .setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.ExternalSourceActivity"))
                .putExtra(
                    "input",
                    firmwareSource ?: profile.xiaomiSourceIds[n] ?: xiaomiConfiguredSource(label)
                        ?: profile.xiaomiFallbackSourceIds[n] ?: (n + 18),
                )
            // DP and USB-C numbers do not follow the HDMI ones (#62), so only models whose numbers
            // are known get a route; the rest fall back to the generic intent.
            SourceKind.DisplayPort -> profile.xiaomiSourceIds[n]?.let {
                Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                    .setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.ExternalSourceActivity"))
                    .putExtra("input", it)
            }
            SourceKind.Av -> Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY")
                .setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.ExternalSourceActivity"))
                .putExtra("input", 2)
            // MediaTek has the digital tuner at HW0 and the analogue one at HW1 (MiTV-MFTP0 labels
            // them "Tuner(DTV)" and "Tuner(ATV)"); Amlogic has "ATV" at HW0 and "DTV" at HW10
            // (MiTV4-ANSM0, issue #291), so the label decides where it names one.
            SourceKind.Tuner -> if (isDigitalTuner(label, n)) {
                Intent("com.xiaomi.mitv.tvplayer.DTMB_PLAY").setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.dtmb.DTMBActivity"))
            } else {
                Intent("com.xiaomi.mitv.tvplayer.ATV_PLAY").setComponent(ComponentName(XIAOMI_PLAYER, "$XIAOMI_PLAYER.AtvActivity"))
            }
            SourceKind.Usb, SourceKind.Other -> null
        }
    }

    /**
     * Some Xiaomi firmwares number the sources by board, even within one model: their own player
     * asks mitv.common.ConfigurationManager for hdmiN_order (MiTV4-ANSM0 8.9.19.854: hdmi3_order
     * is 25, and source 25 opens HDMI 3; PR #571, #492). Read by reflection, so TVs without the
     * vendor framework return null. [label] is the framework's own label, which names the port.
     */
    private fun xiaomiConfiguredSource(label: String): Int? {
        val port = Regex("HDMI\\s*(\\d+)", RegexOption.IGNORE_CASE)
            .find(label)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return xiaomiHdmiOrder(port)?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    }

    /**
     * The firmware's raw hdmiN_order, or null without the vendor framework. Diagnostics print it so
     * boards of one model can be told apart (MiTV4-ANSM0 22.10.20.3354 numbers its ports the other
     * way round from 22.8.15 and 22.11, #943).
     */
    fun xiaomiHdmiOrder(port: Int): String? = runCatching {
        val configuration = Class.forName("mitv.common.ConfigurationManager")
        val manager = configuration.getMethod("getInstance").invoke(null)
        configuration.getMethod("queryTvConfigByKey", String::class.java)
            .invoke(manager, "hdmi${port}_order") as? String
    }.getOrNull()

    private fun isDigitalTuner(label: String, hw: Int): Boolean = when {
        label.contains("ATV", ignoreCase = true) -> false
        label.contains("DTV", ignoreCase = true) || label.contains("DTMB", ignoreCase = true) -> true
        // Novatek's framework label names the standard instead: "NovatekDVBT" at HW1 is the
        // digital tuner the profile shows as DTMB (Redmi X50 MiTV-NSOP0, #738).
        label.contains("DVB", ignoreCase = true) -> true
        else -> hw == 0
    }

    /**
     * The TV's own app for [intent] where an installed app answers it too: a file manager takes
     * any content:// VIEW, so the tuners' channel link asked which app to use, the firmware's
     * 信源播放 or ES File Explorer (OPPO OPPOCNM632, Android 9, issue #1908, the reporter's
     * screenshots). Only where exactly one of those answering is a system app; unchanged otherwise.
     */
    private fun toTheTvApp(context: Context, intent: Intent): Intent {
        val all = runCatching { context.packageManager.queryIntentActivities(intent, 0) }.getOrNull().orEmpty()
        if (all.size < 2) return intent
        val system = all.map { it.activityInfo.applicationInfo }.filter { it.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 }
            .map { it.packageName }.distinct()
        return if (system.size == 1) intent.setPackage(system.single()) else intent
    }

    private fun genericRoute(info: TvInputInfo, kind: SourceKind): Intent =
        if (kind == SourceKind.Tuner) {
            Intent(Intent.ACTION_VIEW, TvContract.buildChannelsUriForInput(info.id))
        } else {
            Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(info.id))
        }

    private fun isInstalled(context: Context, pkg: String) =
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
}
