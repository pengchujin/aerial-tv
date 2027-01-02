package app.orchard.tv.lite

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.KeyEvent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings

/**
 * The TV's own pages, found as the full app's SystemProbe finds them (each line verified on the
 * TV it names there): the first that answers wins, the standard action last.
 */
object SystemIntents {
    fun settings(context: Context): Intent = first(
        context,
        // TCL MS901 / Android 4.2.1 (MStar edison): this firmware's settings app is
        // com.tcl.mstar.settings; none of the pages below exist on it. Only where its two
        // activities are present (TclMs901Pages) do they go first; elsewhere this spreads an
        // empty array and the original list, in its original order, decides as before.
        *TclMs901Pages.settings(context),
        // Letv (S40 Air and other eUI sets): its own settings, the only one some stripped Letv
        // firmwares ship — com.android.settings is absent there, so the standard action resolved to
        // nothing and the panel's gear did nothing (S40 Air, Android 4.3, 2026-11-02).
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.stv.t2.globalsetting", "com.stv.t2.globalsetting.GlobalSettingActivity")),
        Intent("com.xiaomi.mitv.settings.SETTINGS").setComponent(ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.entry.MainActivity")),
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.haier.tv.menusetting", "com.haier.tv.menusetting.RootActivity")),
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.konka.tvsettings", "com.konka.settingcenter.settings.view.MainSettingsActivity")),
        // Hisense VIDAA_TV: its own page before AOSP's, as in the full app (#1085).
        Intent(Settings.ACTION_SETTINGS).setComponent(ComponentName("com.android.tv.settings", "com.hisense.systemsettings.MainActivity")),
        // LeTV Max4-55 (Android 6): its own settings before AOSP's empty page, as in the full app (#1528).
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.stv.globalsetting", "com.stv.globalsetting.activity.SettingActivity")),
        // Baofeng TV's own settings, which answer no settings action (AML_T962, Android 9, the full
        // app's issue #1339); not verified on Baofeng's Android 4.x.
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.baofengtv.settings", "com.baofengtv.settings.MainActivity")),
        // Huawei and Honor boxes: their own settings before AOSP's, as in the full app (#2207, found
        // on Android 5.1); not verified on one with Android 4.x.
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.huawei.settings", "com.huawei.settings.SettingsMainActivity")),
        Intent(Settings.ACTION_SETTINGS),
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.konka.systemsetting", "com.konka.systemsetting.MainActivity")),
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.ui.MainActivity")),
        // TCL 50P8 (MStar m7221): the main activity in the package root, as in the full app (#1405).
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.MainActivity")),
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.pptv.setting", "com.pptv.setting.root.SettingsActivity")),
        Intent(Intent.ACTION_VIEW, Uri.parse("Settings://com.xgimi.misckey.main/mainPage")),
        // Whaley (Android 5.0) answers no settings action, as in the full app (#292).
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.helios.setting", "com.helios.activity.StartActivity")),
    )

    fun network(context: Context, ethernet: Boolean): Intent = first(
        context,
        // TCL MS901 / Android 4.2.1 (MStar edison): its network page is a separate activity in
        // com.tcl.mstar.settings, and no standard Wi-Fi/SETTINGS action resolves on this set.
        // Empty on every other TV, which keeps the original candidates below untouched.
        *TclMs901Pages.network(context),
        // Letv: the network page is a tab inside its own settings, and com.android.settings is not
        // installed at all, so Settings.ACTION_WIFI_SETTINGS went nowhere (S40 Air, Android 4.3).
        // openNetworkPanel shows that page itself where the TV has it.
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.stv.t2.globalsetting", "com.stv.t2.globalsetting.GlobalSettingActivity")),
        *listOfNotNull(hisenseNetworkSettingsIntent(context)).toTypedArray(),
        *listOfNotNull(Intent("com.xiaomi.mitv.settings.ETHERNET_SETTINGS").setPackage("com.xiaomi.mitv.settings").takeIf { ethernet }).toTypedArray(),
        Intent("com.xiaomi.mitv.settings.WIFI_SETTINGS").setComponent(ComponentName("com.xiaomi.mitv.settings", "com.xiaomi.mitv.settings.wifi.MitvWifiActivity")),
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.android.tv.settings", "com.android.tv.settings.connectivity.NetworkActivity")),
        Intent(Settings.ACTION_WIFI_SETTINGS),
        Intent("com.pptv.intent.action.WIFI_ACTIVITY").setComponent(ComponentName("com.pptv.setting", "com.pptv.setting.wifi.WifiWorkActivity")),
        // Baofeng: the network page is inside its settings (full app, #1339).
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.baofengtv.settings", "com.baofengtv.settings.MainActivity")),
        Intent(Settings.ACTION_SETTINGS),
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.ui.MainActivity")),
        Intent("android.intent.action.WIFISETTING").setPackage("com.tcl.settings"),
        Intent(Intent.ACTION_MAIN).setComponent(ComponentName("com.tcl.settings", "com.tcl.settings.MainActivity")),
        // Whaley: the exported entry of its settings opens the page named in "Data" (full app, #2159).
        Intent("heliossetting.action.applaunch").setComponent(ComponentName("com.helios.setting", "com.helios.activity.StartActivity"))
            .putExtra("Data", "page=network"),
    )

    // Same OEM network category as SystemProbe (#760), not the direct Wi-Fi list.
    // Sidebar focus verified on H55E9A / Android 8; Android 4.x Lite still needs device verification.
    private fun hisenseNetworkSettingsIntent(context: Context): Intent? {
        val intent = Intent("android.settings.NETWORK_SETTINGS").setComponent(
            ComponentName("com.android.tv.settings", "com.hisense.systemsettings.MainActivity"),
        )
        val info = runCatching { context.packageManager.resolveActivity(intent, 0)?.activityInfo }.getOrNull()
        return intent.takeIf { info != null && info.exported && info.enabled && info.applicationInfo.enabled }
    }

    /**
     * HDMI 1-3, AV and the antenna through Xiaomi's player, which takes the port as its `input` number: 23-25 for HDMI, the
     * full app's xiaomiSources. Mi TV 2 (49", Android 4.3) lists no inputs, and its owner opened
     * them this way from another launcher (issue #1094); Mi TV 2 and 3 on Android 5.1 did the same
     * in the full app (#599 #309). Not on boxes, which have the player but no HDMI inputs, and
     * only before Android 5, where no TV lists its inputs: later Mi TV 4 boards number them
     * otherwise, which the full app knows.
     * CLEAR_TOP: a player task in the background is otherwise only brought back, its input unchanged.
     */
    fun xiaomiInputs(context: Context): List<Pair<String, Intent>> {
        if (Build.VERSION.SDK_INT >= 21) return emptyList()
        // TCL MStar 4.x with the TV manager: list the ports the firmware says this board has,
        // not the fixed Xiaomi HDMI 1-3 set. Only where getSourceList() can be read; the
        // Intents carry an enum name, which HomeActivity.open switches through the firmware
        // instead of starting as an Activity. Every other 4.x TV falls through unchanged.
        TclMs901Sources.inputs(context).takeIf { it.isNotEmpty() }?.let { return it }
        val player = ComponentName("com.xiaomi.mitv.tvplayer", "com.xiaomi.mitv.tvplayer.ExternalSourceActivity")
        if (runCatching { context.packageManager.getActivityInfo(player, 0) }.isFailure) return emptyList()
        val traits = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "ro.build.characteristics") as String
        }.getOrNull().orEmpty()
        if ("stb" in traits || "mbx" in traits) return emptyList()
        fun play(input: Int) = Intent("com.xiaomi.mitv.tvplayer.EXTSRC_PLAY").setComponent(player)
            .putExtra("input", input)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        // AV is 2 and the antenna 1, DTMB its own page where the player has it (MiTV2-49, the
        // owner's list, issue #1094). VGA (0) is left out: not every Mi TV of these years has one,
        // and nothing tells which.
        val dtmb = ComponentName("com.xiaomi.mitv.tvplayer", "com.xiaomi.mitv.tvplayer.dtmb.DTMBActivity")
        val digital = if (runCatching { context.packageManager.getActivityInfo(dtmb, 0) }.isSuccess) {
            listOf("DTMB" to Intent("com.xiaomi.mitv.tvplayer.DTMB_PLAY").setComponent(dtmb).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        } else emptyList()
        return (1..3).map { port -> "HDMI $port" to play(22 + port) } +
            listOf("AV" to play(2), context.getString(R.string.input_antenna) to play(1)) + digital
    }

    /**
     * The TV's own input panel where Android lists no inputs (every 4.x TV): Hisense's service,
     * TCL's panel, Coocaa's source dialog. False when the TV has none of them.
     */
    fun openInputPicker(context: Context): Boolean {
        val pm = context.packageManager
        val hisense = Intent("com.hisense.tv.start_inputs").setComponent(ComponentName("com.hisense.tv.inputs", "com.hisense.tv.InputsUIService"))
        if (pm.resolveService(hisense, 0) != null) {
            val shown = runCatching { if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(hisense) else context.startService(hisense) }.getOrNull() != null
            if (shown) return true
        }
        val tcl = if (pm.hasSystemFeature("com.tcl.software.systemui_custom_tv_source")) {
            Intent("com.tcl.tvstatusbar.action.SHOW_WINDOW").setPackage("com.android.systemui")
                .putExtra("TvStatusBar_Type", "Source").putExtra("TvStatusBar_StartFrom", "input")
        } else {
            Intent("com.tcl.insrc.SHOW_WINDOW").setPackage("com.tcl.settings")
        }
        if (runCatching { pm.resolveService(tcl, 0) }.getOrNull() != null && runCatching { context.startService(tcl) }.getOrNull() != null) return true
        val coocaa = Intent("coocaa.intent.action.SOURCE_DIALOG").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(coocaa, 0) }.getOrNull() != null && runCatching { context.startActivity(coocaa) }.isSuccess) return true
        // Coocaa C10's AI launcher picker and the older SkyMovie broadcast (issue #779).
        val aigc = Intent("coocaa.intent.aigc.home.tvsource").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(aigc, 0) }.getOrNull() != null && runCatching { context.startActivity(aigc) }.isSuccess) return true
        val skyMovie = Intent("com.coocaa.action.SOURCE")
            .setComponent(ComponentName("com.tianci.movieplatform", "com.ccos.cooui.homepage.receiver.LaunchSourceReceiver"))
        if (runCatching { pm.queryBroadcastReceivers(skyMovie, 0) }.getOrNull().orEmpty().any { it.activityInfo.exported }) {
            return runCatching { context.sendBroadcast(skyMovie) }.isSuccess
        }
        // Cultraview's own source list, the panel the remote's input key shows (Guomei TV, the full
        // app's issue #1910; the player's action below did nothing there). Only an exported one.
        // Before LeTV's, as in the full app: some of these boards carry LeTV's launcher (#2166 #2197).
        val cultraviewList = ComponentName("com.cultraview.setting", "com.cultraview.setting.SourceActivity")
        if (runCatching { pm.getActivityInfo(cultraviewList, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(Intent(Intent.ACTION_MAIN).setComponent(cultraviewList).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        ) return true
        // Letv eUI shows its panels on its own remote's keys; its signal source app answers but
        // never comes up on this firmware (S40 Air, Android 4.3, verified with am broadcast).
        if (openInputsPanel(context)) return true
        // LeTV eUI's signal source app, back to the input last used (X3-55, Android 5.0.1, the full
        // app's issues #818 #998); not verified on LeTV's Android 4.x.
        val letv = ComponentName("com.stv.signalsourcemanager", "com.stv.signalsourcemanager.MainActivity")
        if (runCatching { pm.getActivityInfo(letv, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(Intent(Intent.ACTION_MAIN).setComponent(letv).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        ) return true
        // Sharp's Foxconn-built MStar source panel (CVTM648, Android 6, the full app's issue #1048).
        val sharp = ComponentName("com.mstar.tvsetting", "com.foxconn.etvg.inputsource.FxcInputSourceActitvity")
        if (runCatching { pm.getActivityInfo(sharp, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(Intent(Intent.ACTION_MAIN).setComponent(sharp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        ) return true
        // Skyworth 42X5 (8S40, Android 4.4.4, issue #1419): the framework turns the remote's input
        // key into a "com.android.sky.SendHotKey" broadcast that ccosservice's exported HotKeyReceiver
        // answers with the input panel, the key in an int extra "specialKey" (the reporter read it
        // from the firmware's PhoneWindowManager and brought the panel up with am broadcast; 1.24's
        // KeyEvent in EXTRA_KEY_EVENT reached the receiver and was ignored). Its HomeService below
        // is there but ignores the key, so this goes first; sent only to an exported receiver.
        if (sendSkyHotKey(context)) return true
        // Baofeng TV (Android 4.4, issue #1225): the remote's source key is the broadcast
        // "baofengtv.action.SOURCE_SWITCH", which the system app BFTVSourceSwitch's exported
        // TVEventReceiver answers with its source overlay (read from the APK the reporter sent;
        // its own launcher entry sends just this). Only where that receiver is there and exported.
        val baofeng = Intent("baofengtv.action.SOURCE_SWITCH")
            .setComponent(ComponentName("com.baofengtv.sourceswitch", "com.baofengtv.sourceswitch.receiver.TVEventReceiver"))
        if (runCatching { pm.queryBroadcastReceivers(baofeng, 0) }.getOrNull().orEmpty().any { it.activityInfo.exported } &&
            runCatching { context.sendBroadcast(baofeng) }.isSuccess
        ) return true
        // Cultraview's TV player, what the firmware's source menu opens where no inputs are
        // registered (Guomei TV, the full app's issue #1712, read from the APK, not tried).
        val cultraview = Intent("com.cultraview.common.signalsource").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(cultraview, 0)?.activityInfo }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(cultraview) }.isSuccess
        ) return true
        // Baofeng boards without BFTVSourceSwitch: FUI's source bar, opened by component (AML_T962,
        // Android 9, the full app's issue #1339); not verified on Baofeng's Android 4.x.
        val bftvRow = ComponentName("com.bftv.fui.biu", "com.bftv.fui.biu.views.activity.FRowActivity")
        if (runCatching { pm.getActivityInfo(bftvRow, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(Intent(Intent.ACTION_MAIN).setComponent(bftvRow).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        ) return true
        // Older Coocaa (Skyworth 8S61, MStar, Android 4.4.2) has none of the above: on the remote's
        // input key the system starts its launcher's HomeService with the key, which shows the
        // input page ("HomeService onStartCommand ##, keyCode=178"; issue #1272, the reporter's
        // logcat). The extra is read from that log and the dex, not tried from an app; last, so
        // TVs that switch some other way are not touched.
        val coocaaHome = ComponentName("com.tianci.movieplatform", "com.coocaa.homepage.vast.service.HomeService")
        if (runCatching { pm.getServiceInfo(coocaaHome, 0) }.getOrNull()?.exported == true) {
            val key = Intent("coocaa.intent.action.SOURCE_SERVICE").setComponent(coocaaHome)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_TV_INPUT))
            if (runCatching { context.startService(key) }.getOrNull() != null) return true
        }
        // MStar tvsetting's input list, the panel the remote's input key shows (Philips TV838,
        // Android 6, the full app's issue #1580); not verified on MStar's Android 4.x.
        val mstarList = ComponentName("com.mstar.tvsetting", "com.mstar.tvsetting.hotkey.InputSourceListViewActivity")
        if (runCatching { pm.getActivityInfo(mstarList, 0) }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(Intent(Intent.ACTION_MAIN).setComponent(mstarList).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        ) return true
        // MStar's own TV player keeps a source panel behind a custom action (Sharp
        // LCD_xxSFFOC470A, MStar mooney, Android 6, the full app's issue #1342, opened with adb);
        // not verified on MStar's Android 4.x. Last, so no TV that opened one above changes.
        val mstar = Intent("com.mstar.tv.tvplayer.ui.intent.action.SOURCE_INFO").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { pm.resolveActivity(mstar, 0)?.activityInfo }.getOrNull()?.exported == true &&
            runCatching { context.startActivity(mstar) }.isSuccess
        ) return true
        // Konka's TV page, on the input last used; the remote's source key switches there. What
        // Konka TV348 (MStar, Android 4.4) showed when its owner opened the inputs (the full app's
        // issue #1938, the reporter's dumpsys); the full app's KonkaSources opens it the same way.
        // Not verified from Lite on that TV. Last, so no TV that opened one above changes.
        val konka = ComponentName("com.konka.tvsettings", "com.konka.tvsettings.RootActivity")
        if (runCatching { pm.getActivityInfo(konka, 0) }.getOrNull()?.exported == true &&
            runCatching {
                context.startActivity(Intent("com.konka.tvsettings.intent.action.RootActivity").setComponent(konka)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
        ) return true
        return false
    }

    private fun sendSkyHotKey(context: Context): Boolean {
        val probe = Intent("com.android.sky.SendHotKey")
        val receiver = runCatching { context.packageManager.queryBroadcastReceivers(probe, 0) }.getOrNull().orEmpty()
            .firstOrNull { it.activityInfo.exported && it.activityInfo.enabled }?.activityInfo ?: return false
        val key = Intent(probe).setComponent(ComponentName(receiver.packageName, receiver.name))
            .putExtra("specialKey", KeyEvent.KEYCODE_TV_INPUT)
        return runCatching { context.sendBroadcast(key) }.isSuccess
    }

    /**
     * Letv's own network page — 无线网络 / 有线网络 — shown as its remote's network key shows it
     * (S40 Air, Android 4.3, verified). False where the TV has no such panel, which is where
     * [network] is the answer.
     */
    fun openNetworkPanel(context: Context): Boolean = letvPanel(context, "com.letv.action.network")

    /**
     * Letv's input list — 模拟电视 / 数字电视 / 视频 / HDMI1 — shown as its remote's source key
     * shows it (S40 Air, Android 4.3, verified). [openInputPicker] tries it too; a caller that
     * closes its own panel on success asks first, so it knows which panel it must not close.
     */
    fun openInputsPanel(context: Context): Boolean = letvPanel(context, "com.letv.action.source")

    /**
     * A panel Letv's own settings app shows on a broadcast — its GlobalReceiver takes these, which
     * are what its remote's network, source and settings keys send — for the stripped firmwares
     * that ship no com.android.settings at all, so the standard actions lead nowhere, and whose
     * signal source app resolves but does not come up (S40 Air, Android 4.3, 2026-11-02). False
     * where nothing listens: no such set, no such panel.
     */
    private fun letvPanel(context: Context, action: String): Boolean {
        val listening = runCatching { context.packageManager.queryBroadcastReceivers(Intent(action).setPackage(LETV_SETTINGS), 0) }
            .getOrNull().orEmpty().any { it.activityInfo.exported }
        if (!listening) return false
        return runCatching { context.sendBroadcast(Intent(action).setPackage(LETV_SETTINGS)) }.isSuccess
    }

    /**
     * Konka's full settings menu, a panel its settings app shows as a service (Konka V563, issue
     * #771); false where the TV has no such service.
     */
    fun openSettingsPanel(context: Context): Boolean {
        val konka = Intent("com.konka.settings.action.SETTING_MAIN_VIEW")
            .setComponent(ComponentName("com.konka.tvsettings", "com.konka.service.SettingService"))
        if (runCatching { context.packageManager.resolveService(konka, 0) }.getOrNull()?.serviceInfo?.exported == true) {
            return runCatching { context.startService(konka) }.getOrNull() != null
        }
        // Haier's settings menu, a floating window its menusetting.ui app shows from a service; its
        // RootActivity in settings() is the HDMI / no-signal page there (full app, Haier
        // HRA982_ALI7G_A, Android 9, issue #2041). Not verified on Haier's Android 4.x.
        val haier = Intent("com.haier.settings.intent.action.SettingsService")
            .setComponent(ComponentName("com.haier.tv.menusetting.ui", "com.haier.tv.menusetting.ui.SettingsService"))
            .putExtra("command", 0)
        val info = runCatching { context.packageManager.resolveService(haier, 0) }.getOrNull()?.serviceInfo
        if (info == null || !info.exported || info.permission != null) return false
        return runCatching { if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(haier) else context.startService(haier) }.getOrNull() != null
    }

    /**
     * Xiaomi's settings menu as the popup its settings app shows on a broadcast, for where its
     * activity closes at once: on Android 6 (Mi TV 4, Mi Box 3S, the full app's issue #834) it only
     * hosts that popup over PatchWall and finishes over any other Home. Older Xiaomi firmwares are
     * not verified. Armed when settings open, sent if Home is back within a moment (onResume).
     */
    private var settingsOpenedAt = 0L

    fun noteSettingsOpened(intent: Intent) {
        settingsOpenedAt = if (intent.component?.packageName == XIAOMI_SETTINGS) SystemClock.uptimeMillis() else 0L
    }

    /** Whether the Xiaomi settings just opened closed at once; asked once, on resume. */
    fun settingsBounced(context: Context): Boolean {
        val at = settingsOpenedAt
        settingsOpenedAt = 0L
        if (at == 0L || SystemClock.uptimeMillis() - at > 800L) return false
        val popup = Intent("com.xiaomi.intent.action.show.globalsetting").setPackage(XIAOMI_SETTINGS)
        return runCatching { context.packageManager.queryBroadcastReceivers(popup, 0) }.getOrNull().orEmpty().any { it.activityInfo.exported }
    }

    fun showXiaomiSettingsPopup(context: Context) {
        runCatching { context.sendBroadcast(Intent("com.xiaomi.intent.action.show.globalsetting").setPackage(XIAOMI_SETTINGS)) }
    }

    private const val XIAOMI_SETTINGS = "com.xiaomi.mitv.settings"
    /** LeTV eUI's settings app, which holds the panels its remote's keys show ([letvPanel]). */
    private const val LETV_SETTINGS = "com.stv.t2.globalsetting"

    /** Not Intent.resolveActivity: it returns an explicit component unchecked. */
    private fun first(context: Context, vararg intents: Intent): Intent {
        return (intents.firstOrNull { startable(context, it) } ?: intents.last())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * Resolves to an activity Lite may start: exported, any permission it asks for held. Haier's
     * settings resolve on Huanglong firmware but ask for a signature permission, and the start
     * threw (full app, issue #1388).
     */
    private fun startable(context: Context, intent: Intent): Boolean {
        val info = runCatching { context.packageManager.resolveActivity(intent, 0)?.activityInfo }.getOrNull() ?: return false
        if (info.packageName == context.packageName) return true
        if (!info.exported) return false
        val permission = info.permission ?: return true
        return context.checkCallingOrSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
}
