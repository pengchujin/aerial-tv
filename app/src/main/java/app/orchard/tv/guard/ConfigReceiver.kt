package app.orchard.tv.guard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.orchard.tv.apps.TileSheet
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.Restricted
import app.orchard.tv.settings.Effects
import app.orchard.tv.system.DeviceProfile
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.DroidlogicTvControl
import app.orchard.tv.system.HisenseSources
import app.orchard.tv.system.MstarSources
import app.orchard.tv.system.SystemProbe
import app.orchard.tv.update.Updates
import app.orchard.tv.ui.components.DiagLayers
import app.orchard.tv.ui.components.UhdCanvas
import app.orchard.tv.wallpaper.AerialQuality
import app.orchard.tv.wallpaper.ScreensaverMode
import app.orchard.tv.wallpaper.Wallpapers
import kotlinx.coroutines.launch

/**
 * Options set from a computer over ADB, e.g.
 *   adb shell am broadcast -a app.orchard.tv.CONFIG -n app.orchard.tv/.guard.ConfigReceiver --ez keep_adb true
 *   ... --ez own_screensaver true   (keep Aerial as the system screensaver; see GuardSetup)
 *   ... --ez guard_off_in_standby true  (Home Guard leaves at screen off, back at screen on;
 *                                   for TVs that do not wake with it enabled, issue #371)
 *   ... --ez clear_pin true         (turn the parental PIN off, for an owner who forgot it; Kids
 *                                   and Elders mode goes off with it, as it cannot be left without)
 *   ... --ez kids_off true          (turn Kids and Elders mode off, PIN kept)
 *   ... --ei kids_used_minutes 55   (count that many minutes as watched today, for trying the
 *                                   limits and their warnings without waiting)
 *   ... --ei kids_continuous_minutes 28  (that many minutes watched since the last break)
 *   ... --ez large_clock true --ez clock_right false --ez one_row_home true
 *       --ez peek_next_row false --ez home_plate true --ez show_all_names false --ei home_columns 6
 *                                   (Home's layout, as in Personalize; for screenshots of each)
 *   ... --ez screensaver_clock false --ez screensaver_caption false
 *                                   (the time and the place name over the aerial and photo
 *                                   screensavers, as in Personalize; past the parental PIN, as ADB is)
 *   ... --ei preview_apps 3         (Home shows only its first 3 tiles until Aerial restarts, or 0;
 *                                   nothing is saved, for trying a nearly empty Home)
 *   ... --ez check_update true      (look for a new version now, not within three hours)
 *   ... --ez update_test true       ("Download and Install" takes files/update-test.apk instead,
 *                                   until Aerial restarts; for trying an update before a release)
 *   ... --ez update_test_self true  (the same with the APK Aerial runs from: a reinstall, for TVs whose
 *                                   shell cannot write Android/data, as TCL MT5879's)
 *   ... --ez forget_input_crash true  (forget that a mouse or gamepad took the system down on this
 *                                   firmware, so the guard filters keys with one in again; for a
 *                                   TV where something else restarted it, see HomeGuardService)
 * The manifest requires the sender to hold WRITE_SECURE_SETTINGS, which the ADB shell has and
 * ordinary apps cannot get, so no other app on the TV can flip these.
 */
class ConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // ... --es export_tiles <name>   (every tile on one picture; see TileSheet)
        // Runs on past the broadcast's time limit; Home keeps the process alive. Look for the file.
        intent.getStringExtra("export_tiles")?.takeIf { Regex("^[A-Za-z0-9_-]+$").matches(it) }?.let { name ->
            val app = context.applicationContext
            @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
            kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                runCatching { TileSheet.export(app, name) }.onFailure { android.util.Log.e("AerialTiles", "Export failed", it) }
            }
            resultData = "exporting $name"
            return
        }
        // ... --es device_profile '{"hidden":[8],"labels":{"6":"HDMI 2"},"xiaomiSources":{"6":24}}'
        //                                 (this TV's own corrections, see DeviceProfile; replaces
        //                                 the built-in entry; "default" goes back to it. Home
        //                                 lists the inputs again the next time it comes to front)
        intent.getStringExtra("device_profile")?.let { json ->
            val ok = DeviceProfile.setOwn(context, json.takeUnless { it.trim() == "default" })
            if (ok) HomeGuardService.profileChanged()
            val profile = DeviceProfile.current(context).toJson()
            resultData = if (ok) "device_profile=$profile (${DeviceProfile.origin(context)})" else "device_profile not valid JSON; kept $profile"
            return
        }
        // ... --ez list_sources true      (the inputs as JSON: what Home shows, and the hidden ones
        //                                 the profile can bring back, with the Xiaomi source ids)
        if (intent.getBooleanExtra("list_sources", false)) {
            val shown = SystemProbe.sources(context).map { it.id }.toSet()
            val all = (SystemProbe.sources(context) + SystemProbe.inputsToCheck(context).filter { it.hidden }).distinctBy { it.id }
            resultData = org.json.JSONArray(all.map { s ->
                org.json.JSONObject().put("id", s.id).put("label", s.label).put("kind", s.kind.name)
                    .put("shown", s.id in shown).apply {
                        s.hardware?.let { put("hw", it) }
                        s.firmwareLabel?.let { put("firmwareLabel", it) }
                        s.xiaomiInput?.let { put("xiaomiInput", it) }
                    }
            }).toString()
            return
        }
        // ... --es open_source <input id>  (open an input the way its tile does, with this TV's
        //                                 profile; ids are in the diagnostics' Inputs. For
        //                                 tools/selftest.sh and agents checking a profile)
        intent.getStringExtra("open_source")?.let { id ->
            val source = (SystemProbe.inputsToCheck(context) + SystemProbe.sources(context)).firstOrNull { it.id == id }
            resultData = if (source == null) "open_source: no input $id" else runCatching {
                // Hisense's inputs switch by broadcast (HisenseSources.open) and need nothing more
                // (same as the real tile, MainActivity.open: no step-aside after it either) - the
                // switch is a hardware mux, visible whichever app stays resumed. MStar's switches
                // natively (MstarSources.open) but, on a no-vendor-page set, leaves Aerial's own
                // window sitting over the port with nothing to replace it; MstarSources.open()
                // consumes its own intent fully and never starts an Activity, so the tile's own code
                // path (MainActivity.open) steps Aerial's window aside itself afterward. This debug
                // command must do the same or the switch looks dead end-to-end even though the
                // native register moved (confirmed 2026-12-29, Coocaa 5S21: ADB open_source left
                // mResumedActivity on MainActivity with no error).
                if (HisenseSources.open(context, source.intent)) {
                    "open_source: ${source.label} -> native switch (broadcast)"
                } else if (MstarSources.open(context, source.intent)) {
                    HomeGuardService.allowStockLauncher(context, place = MstarSources.STOCK_LAUNCHER)
                    val stepped = runCatching {
                        context.startActivity(
                            Intent().setComponent(MstarSources.STOCK_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.isSuccess
                    "open_source: ${source.label} -> native switch" +
                        (if (stepped) " (${MstarSources.STOCK_LAUNCHER.flattenToShortString()} brought to front)" else " (no stock launcher to step Aerial aside; still in front)")
                } else {
                    context.startActivity(source.intent)
                    "open_source: ${source.label} -> ${source.intent.component?.flattenToShortString() ?: source.intent.data}" +
                        (source.xiaomiInput?.let { " input=$it" } ?: "")
                }
            }.getOrElse {
                // As the tile does when nothing answers the passthrough intent: the TV's own picker
                // (XGIMI DOHKO, Android 14: the tile switched, this said ActivityNotFoundException;
                // issue #1483, the reporter's selftest).
                if (it is android.content.ActivityNotFoundException && source.intent.data?.host == "android.media.tv" &&
                    SystemProbe.openInputPicker(context)
                ) "open_source: ${source.label} -> the TV's input picker (nothing answers ${source.intent.data})"
                else "open_source: ${it.javaClass.simpleName} ${it.message}"
            }
            return
        }
        // ... --ez droidlogic_probe true   (what Amlogic's TvControlManager says about the inputs)
        // ... --es droidlogic_source HDMI2 (switch with it; issue #1786, see DroidlogicTvControl)
        if (intent.hasExtra("droidlogic_probe") || intent.hasExtra("droidlogic_source")) {
            val pending = goAsync()
            val name = intent.getStringExtra("droidlogic_source")
            Thread {
                try {
                    pending.resultData = if (!DroidlogicTvControl.present()) "droidlogic: TvControlManager not on the class path"
                    else name?.let { DroidlogicTvControl.switchTo(it) } ?: DroidlogicTvControl.probe()
                } finally {
                    pending.finish()
                }
            }.start()
            return
        }
        if (intent.getBooleanExtra("clear_pin", false)) {
            AerialSettings.init(context)
            AerialSettings.choosePin(null)
            Restricted.init(context)
            Restricted.turnOff()
        }
        if (intent.getBooleanExtra("kids_off", false)) {
            Restricted.init(context)
            Restricted.turnOff()
        }
        if (intent.hasExtra("kids_used_minutes")) {
            Restricted.init(context)
            Restricted.saveUsage(Restricted.usage.copy(usedMs = intent.getIntExtra("kids_used_minutes", 0) * 60_000L, continuousMs = 0, breakUntil = 0, allowUntil = 0))
        }
        if (intent.hasExtra("kids_continuous_minutes")) {
            Restricted.init(context)
            Restricted.saveUsage(Restricted.usage.copy(continuousMs = intent.getIntExtra("kids_continuous_minutes", 0) * 60_000L, breakUntil = 0, allowUntil = 0))
        }
        if (listOf("kids_off", "kids_used_minutes", "kids_continuous_minutes", "clear_pin").any(intent::hasExtra)) KidsWatch.poke()
        val layout = mapOf<String, (Boolean) -> Unit>(
            "large_clock" to AerialSettings::chooseLargeClock,
            "clock_right" to AerialSettings::chooseClockRight,
            "one_row_home" to AerialSettings::chooseOneRowHome,
            "peek_next_row" to AerialSettings::choosePeekNextRow,
            "home_plate" to AerialSettings::chooseHomePlate,
            "show_all_names" to AerialSettings::chooseShowAllNames,
            "screensaver_clock" to AerialSettings::chooseScreensaverClock,
            "screensaver_caption" to AerialSettings::chooseScreensaverCaption,
        ).filterKeys { intent.hasExtra(it) }
        if (layout.isNotEmpty()) {
            AerialSettings.init(context)
            layout.forEach { (key, choose) -> choose(intent.getBooleanExtra(key, false)) }
        }
        if (intent.hasExtra("preview_apps")) AerialSettings.previewApps = intent.getIntExtra("preview_apps", 0).coerceAtLeast(0)
        if (intent.hasExtra("home_columns")) {
            AerialSettings.init(context)
            AerialSettings.chooseHomeColumns(intent.getIntExtra("home_columns", 5))
        }
        // ... --ez diag true / --ez mode_switch false / --ez soft_layer true   (see DiagLog;
        //                                 the last two apply the next time Home starts)
        if (intent.hasExtra("diag")) DiagLog.setEnabled(context, intent.getBooleanExtra("diag", false))
        // ... --ez saver_fade_offscreen true   (issue #654, see DiagLog.saverFadeOffscreen)
        // ... --ez soft_clock true|false   (issue #1658, see DiagLog.softClock; --es soft_clock auto
        //                                 goes back to deciding by the GPU)
        if (intent.extras?.get("soft_clock") is String) DiagLog.clearOption(context, "soft_clock")
        // ... --ez film_in_app true|false   (issue #1759, see FilmFrames.inAppOnly; --es film_in_app
        //                                 auto goes back to deciding by the video decoder; applies
        //                                 the next time Aerial starts)
        if (intent.extras?.get("film_in_app") is String) DiagLog.clearOption(context, "film_in_app")
        // ... --ez hw_bitmaps false   (issue #1958, see DiagLog.hardwareBitmaps; the next time Home starts)
        for (key in listOf("mode_switch", "soft_layer", "hw_bitmaps", "saver_fade_offscreen", "soft_clock", "film_in_app")) {
            if (intent.extras?.get(key) is String) continue
            if (intent.hasExtra(key)) DiagLog.setOption(context, key, intent.getBooleanExtra(key, false))
        }
        // ... --ez uhd_canvas true|false / --es uhd_canvas auto   (Home at the panel's resolution,
        //                                 see UhdCanvas; applies the next time Home starts)
        if (intent.hasExtra("uhd_canvas")) {
            UhdCanvas.choose(context, intent.extras?.get("uhd_canvas") as? Boolean)
        }
        if (intent.hasExtra("update_test")) {
            Updates.testApk = if (intent.getBooleanExtra("update_test", false)) {
                java.io.File(context.getExternalFilesDir(null) ?: context.filesDir, "update-test.apk")
            } else null
        }
        if (intent.getBooleanExtra("update_test_self", false)) Updates.testApk = java.io.File(context.applicationInfo.sourceDir)
        // ... --ez self_compile true   (reinstall the running APK with its dex metadata now, SelfCompile)
        if (intent.getBooleanExtra("self_compile", false)) app.orchard.tv.update.SelfCompile.runNow(context)
        // ... --ez system_compile true   (Android 7-11: have the package manager compile Aerial now, SelfCompile)
        if (intent.getBooleanExtra("system_compile", false)) app.orchard.tv.update.SelfCompile.askSystemNow(context)
        if (intent.getBooleanExtra("check_update", false)) {
            Updates.init(context)
            Updates.checkIfStale(force = true)
        }
        if (intent.hasExtra("keep_adb")) GuardSetup.setKeepAdb(context, intent.getBooleanExtra("keep_adb", false))
        // ... --ei adb_probe_port <port>   (verify the keep_adb toggle without closing a working
        //                                 link, until Aerial restarts; issue #454)
        if (intent.hasExtra("adb_probe_port")) GuardSetup.adbProbePort = intent.getIntExtra("adb_probe_port", 5555)
        if (intent.hasExtra("guard_off_in_standby")) GuardSetup.setOffInStandby(context, intent.getBooleanExtra("guard_off_in_standby", false))
        if (intent.hasExtra("own_screensaver")) GuardSetup.setOwnScreensaver(context, intent.getBooleanExtra("own_screensaver", false))
        // aerial, photos, clock, videos or system.
        intent.getStringExtra("screensaver")?.let { key ->
            Wallpapers.init(context)
            ScreensaverMode.entries.firstOrNull { it.key == key }?.let { Wallpapers.chooseScreensaver(it) }
        }
        // ... --es wallpaper aerial:live   (choose a wallpaper by id, as the phone page does, for
        //                                 measuring with a film; the reply names the one before
        //                                 and the aerial quality, to put the owner's back. ""
        //                                 only reports them.)
        intent.getStringExtra("wallpaper")?.let { id ->
            Wallpapers.init(context)
            AerialSettings.init(context)
            val before = Wallpapers.selectedId
            if (id.isNotEmpty()) Wallpapers.select(id)
            resultData = "wallpaper_before=$before aerial_quality=${AerialSettings.aerialQuality.key}"
            return
        }
        // ... --es skip_layers picture,plate   (parts of Home left undrawn until Aerial restarts, to
        //                                 find what a slow TV's frames cost; see DiagLayers)
        intent.getStringExtra("skip_layers")?.let { list ->
            resultData = "skip_layers=" + DiagLayers.skip(list).joinToString(",")
            return
        }
        // ... --es effects auto|full|lite / --es aerial_quality auto|1080p|4k|dolby_vision
        //                                 (as in Personalize; for comparing frame times of each)
        intent.getStringExtra("effects")?.let { key ->
            AerialSettings.init(context)
            Effects.entries.firstOrNull { it.key == key }?.let(AerialSettings::chooseEffects)
        }
        intent.getStringExtra("aerial_quality")?.let { key ->
            AerialSettings.init(context)
            AerialQuality.entries.firstOrNull { it.key == key }?.let(AerialSettings::chooseAerialQuality)
        }
        // Opt-in for an input ("*" = any recognized Apple TV input). Empty input disables.
        // Optional player and current-input setting key allow testing other firmware routes.
        val cecKeys = listOf("cec_home_input", "cec_home_player", "cec_home_input_setting").filter { intent.hasExtra(it) }
        if (cecKeys.isNotEmpty()) {
            val edit = context.getSharedPreferences("system", Context.MODE_PRIVATE).edit()
            for (key in cecKeys) edit.putString(key, intent.getStringExtra(key)?.takeIf { it.isNotBlank() })
            edit.commit()
            HomeGuardService.refreshCecHome()
        }
        val forgot = intent.getBooleanExtra("forget_input_crash", false) && HomeGuardService.forgetMotionCrash(context)
        GuardSetup.ensureEnabled(context)
        resultData = "keep_adb=${GuardSetup.keepAdb(context)}${GuardSetup.keepAdbNote(context)} guard_off_in_standby=${GuardSetup.offInStandby(context)}" +
            (GuardSetup.keepAdbEnded(context)?.let { " keep_adb_ended=($it)" } ?: "") +
            (if (intent.hasExtra("forget_input_crash")) " forget_input_crash=$forgot" else "")
    }
}
