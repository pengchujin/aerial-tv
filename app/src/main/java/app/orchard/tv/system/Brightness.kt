package app.orchard.tv.system

import androidx.core.content.edit

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Panel brightness. TVs keep it in different places:
 *
 * - Xiaomi (MediaTek, China firmware): Settings.Global "picture_backlight", 0–100, applied by the
 *   firmware's TV menu service as soon as it changes. Writing it needs WRITE_SECURE_SETTINGS.
 * - MiTV China firmware without "picture_backlight" (MiTV-ASTP0, Mi TV 4A, recent Redmi): the
 *   panel is driven by the mitv middleware, which keeps the level in Settings.System
 *   "backLightForNormal" (0–100). The setting alone does not move the backlight: the value has to
 *   be pushed to TvService as well, and only once [MitvPanel.usable] has found that the
 *   transactions match this firmware (issues #23, #346).
 * - TCL: TTvPictureManager in TCL's framework (see TclPicture), or on newer MT9655 firmware
 *   TvBacklightManager (see TclPq); where neither answers, Control Center opens TCL's picture panel.
 * - Sony BRAVIA: the screen brightness setting changes but the backlight does not (no backlight in
 *   the display config); Control Center opens Sony's picture settings, which DISPLAY_SETTINGS
 *   resolves to. Reported on a BRAVIA VH1, Android 12 (GitHub issue #2).
 * - Skyworth/Coocaa: the panel is driven by the TV's picture middleware, and Settings.System
 *   screen_brightness does not move it (75A7D, 8R134_A7D, Android 11, CCOS 9.0: the setting sat at
 *   2/255 with the screen at full brightness). Control Center opens the firmware's picture panel
 *   instead (SystemProbe.skyworthPicturePanel).
 * - XGIMI (GMUI): the real brightness is the DLP light engine's level, in a private HAL class
 *   (com.xgimi.gmpf.api.DisplayManager, see SystemProbe.xgimiBrightnessLevel); the system setting
 *   does not follow it. Issue #241 took the level for read-only on a Z7X, but a `pig_chivalrous` on
 *   GMUI 9 takes a write from a plain app, so Control Center steps the light engine's own levels.
 * - Hisense VIDAA laser sets: the light source's own 0..10 level, through PictureManager in the
 *   firmware's framework (see HisenseLaserPanel); screen_brightness changes there without moving
 *   the light source, so the row would otherwise open the picture settings (#1025 on a 75E8H).
 * - JMGO / VIMGO projectors (VIMGO C1 Pro, mt5862, Android 9): the picture is the DLP light
 *   engine, whose level the firmware's middleware keeps in its own settings table (see JmgoDlp);
 *   screen_brightness is written and the picture stays where it was (issue #1887).
 * - Others: the standard Settings.System screen brightness, 0–255. Writing it needs the "modify
 *   system settings" app-op. Both are granted by tools/install.sh; without them Control Center
 *   opens the TV's own picture settings instead.
 */
object Brightness {
    private const val XIAOMI_BACKLIGHT = "picture_backlight"

    /**
     * Where Xiaomi's own picture panel keeps the level on newer firmware. Redmi G Pro 27U
     * (MiTV-MFFU1, Android 14, OS3) keeps picture_backlight at 100 and follows only this one, 0–100
     * (issue #1752: the owner's panel moved it and backLightForNormal, and mirroring Aerial's write
     * into it moved the backlight). MiTV-MFTR0 has both keys at the same level and follows
     * picture_backlight, which does not copy itself into this one. So where it exists it is read,
     * and both are written, as Xiaomi's panel leaves them.
     */
    private const val XIAOMI_PANEL_BACKLIGHT = "xiaomi_picture_backlight"

    // MiTV-MFTP0 keeps picture_backlight without following it: DeviceProfile.ignoresPictureBacklight.

    private fun usesXiaomiBacklight(context: Context) =
        !DeviceProfile.current(context).ignoresPictureBacklight &&
            Settings.Global.getString(context.contentResolver, XIAOMI_BACKLIGHT) != null

    // TCL's Google TV firmware has no com.tcl.settings (its settings are com.android.tv.settings),
    // yet TCL's picture library answers there: TCL Smart TV Pro G10_4K_GB (Realtek rtd6748,
    // Android 12) has com.tcl.tv.display with TvBacklightManager, and without this the slider
    // wrote Settings.System screen_brightness, which that panel ignores.
    private fun isTcl(context: Context) =
        runCatching { context.packageManager.getPackageInfo("com.tcl.settings", 0) }.isSuccess ||
            TclPq.backlight(context) != null

    private fun isXiaomi(context: Context) =
        runCatching { context.packageManager.getPackageInfo("com.xiaomi.mitv.settings", 0) }.isSuccess

    // LeTV X3-50 (EUI, Android 5.0.1): its own settings app drives the backlight and Aerial
    // cannot set it, so Control Center shows the picture settings row instead of a slider.
    private fun isLetv(context: Context) =
        runCatching { context.packageManager.getPackageInfo("com.stv.globalsetting", 0) }.isSuccess

    // Sony's own settings app, or Sony's name on a set with Dangbei's China firmware instead of it:
    // BRAVIA BF1 (mt5896, Android 12) drew the slider and the panel did not follow (issue #1355).
    private fun isSony(context: Context) =
        runCatching { context.packageManager.getPackageInfo("com.sony.dtv.configsettings", 0) }.isSuccess ||
            Build.MANUFACTURER.equals("Sony", ignoreCase = true)

    /**
     * Hisense VIDAA: screen_brightness takes Aerial's writes and the panel stays as it was; the
     * backlight is the vendor middleware's (com.jamdeo.flow), which apps cannot reach. Seen on four
     * VIDAA_TV builds: 75E8H (m7642, Android 9, #1025), 85E3H (Android 9, #1130), MT9653
     * (Android 11, #1133) and E3S Pro+ (Amlogic, Android 11, #1141). Known by its launcher or its
     * assistant being installed, as the guard knows VIDAA.
     */
    private fun isVidaa(context: Context) =
        listOf("com.jamdeo.tv.vod", "com.hisense.vidaaassistant").any {
            runCatching { context.packageManager.getPackageInfo(it, 0) }.isSuccess
        }

    /**
     * Level Aerial last pushed to the MiTV panel. The middleware's getter reports animated values
     * and the firmware refuses third-party writes to its own setting, so Aerial tracks the level it
     * set, seeded once per process from the panel itself when it has none.
     */
    @Volatile private var mitvLevel: Int? = null

    private const val PREFS = "aerial"
    private const val KEY_MITV_LEVEL = "mitv_backlight"

    private fun storedLevel(context: Context): Int? {
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_MITV_LEVEL, -1)
        return if (value in 1..100) value else null
    }

    private fun stepPercent(percent: Int, direction: Int): Int =
        (if (direction > 0) (percent / 5 + 1) * 5 else ((percent + 4) / 5 - 1) * 5).coerceIn(1, 100)

    /** Current level as 0..1, or null when Aerial cannot change it on this TV. */
    fun level(context: Context): Float? = level(context, probeSkyworth = true)

    /**
     * Where the row shows the TV's own level rather than a percentage: how many notches that level
     * has (a Hisense laser set's 0..10, a VIDAA panel's 0..30); null for a percentage.
     * [VidaaBacklight.active] is set by the level read that runs before Control Center opens.
     */
    fun notches(context: Context): Int? = when {
        HisenseLaserPanel.active -> HisenseLaserPanel.LEVEL_MAX
        VidaaBacklight.active -> VidaaBacklight.LEVEL_MAX
        else -> null
    }

    private fun level(context: Context, probeSkyworth: Boolean): Float? {
        SystemProbe.noteXgimiFirmware(context)
        // FengOS projectors: never read or write it (SystemProbe.hidesBrightness, issue #1668).
        if (SystemProbe.hidesBrightness(context)) return null
        // Hisense laser: the light source's own level, which screen_brightness does not touch.
        HisenseLaserPanel.level(context)?.let { return it }
        // Hisense VIDAA on the MStar middleware: the panel's own 0..30 backlight (VidaaBacklight).
        VidaaBacklight.level(context)?.let { return it }
        // XGIMI: the real brightness is the DLP light-engine level; the system screen_brightness
        // setting does not follow it (issue #241).
        SystemProbe.xgimiBrightnessLevel()?.let { return it }
        // JMGO projectors: the light engine's level from the firmware middleware. Writing
        // screen_brightness there is accepted and the picture does not move (issue #1887).
        JmgoDlp.level(context)?.let { return it / 100f }
        // XGIMI without that HAL: screen_brightness moves nothing, so Control Center opens XGIMI's
        // own brightness page instead (openPictureSettings).
        if (SystemProbe.hasXgimiSettings(context)) return null
        // ChangHong TVOS panel backlight (mt5520_ll, Android 5.1). Only a TV with the TVOS class
        // enters this block: there a refused write switches the slider off, and a level it cannot
        // read keeps the existing path below. Every other TV goes straight on as before.
        if (ChanghongPicture.available(context)) {
            if (ChanghongPicture.failed) return null
            ChanghongPicture.backlight(context)?.let { return it / 100f }
        }
        val r = context.contentResolver
        if (isTcl(context)) TclPicture.backlight(context)?.let { return it / 100f }
        return when {
            usesXiaomiBacklight(context) -> {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return null
                Settings.Global.getString(r, XIAOMI_PANEL_BACKLIGHT)?.toIntOrNull()?.let { return it.coerceIn(0, 100) / 100f }
                Settings.Global.getInt(r, XIAOMI_BACKLIGHT, 50) / 100f
            }
            // The MiTV middleware is driven over its own binder and Aerial keeps the level in its own
            // preferences, so this path does not need WRITE_SETTINGS.
            MitvPanel.usable(context) -> (mitvLevel ?: MitvPanel.level(context) ?: storedLevel(context) ?: 50) / 100f
            // A Xiaomi TV where neither place works: open the TV's own backlight slider rather than
            // show one that changes nothing (issue #346).
            isXiaomi(context) -> null
            // Where the profile says screen_brightness moves nothing, the middleware's own backlight
            // if it answers (Konka 9652 #2033, Coocaa 5S09_A3 #2021; see VendorBacklight).
            DeviceProfile.current(context).ignoresScreenBrightness && VendorBacklight.level() != null ->
                VendorBacklight.level()?.let { it / 100f }
            // TCL, Sony, Hisense VIDAA, LeTV and Skyworth/Coocaa drive the backlight through
            // their own TV services and ignore the system setting; Control Center opens their
            // picture panels. Before Android 6.0 WRITE_SETTINGS is granted at install.
            isTcl(context) || isSony(context) || isVidaa(context) || isLetv(context) || SystemProbe.skyworthPicturePanel(context) ||
                DeviceProfile.current(context).ignoresScreenBrightness || xgimiWithoutLightEngine() ||
                Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(context) -> null
            else -> {
                // Only extend the standard path; existing native controls and picture panels win.
                if (probeSkyworth) {
                    TianciBacklight.backlight(context)?.let { return it / 100f }
                    // A previously matched native backend must not turn into an Android slider.
                    if (TianciBacklight.supported) return null
                }
                val skyworth = if (probeSkyworth) SkyworthPicture.backlight(context) else null
                skyworth?.let { it / 100f } ?: Settings.System.getInt(r, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
            }
        }
    }

    /**
     * An XGIMI on the MStar `ironman` platform (its GimiConfigManager is there) without the DLP
     * light-engine HAL: nothing a third-party app can write changes the picture. Z6X 4th gen XK03U
     * (m7221, Android 8): the slider sprang back to 102, the panel never changed, no backlight node
     * under /sys, and the light HAL's CPU time stayed flat while it was dragged; its only brightness
     * is a picture setting for video playback (issue #1822, the reporter's adb). The model string is
     * "XGIMI TV" on other XGIMIs too, so the platform tells, not the model.
     */
    private fun xgimiWithoutLightEngine(): Boolean =
        !SystemProbe.hasXgimiBrightness && runCatching { Class.forName("com.xgimi.clients.GimiConfigManager") }.isSuccess

    /**
     * XGIMI's light-engine level one notch from [current], or null on a TV without the engine.
     * [current] comes from the caller rather than from the HAL: the engine applies a write a moment
     * later, so a level read back between the repeats of a held key names the previous notch again
     * and the row would stick while the picture moves on.
     */
    fun xgimiStep(current: Float, direction: Int): Float? {
        if (!SystemProbe.hasXgimiBrightness) return null
        val max = SystemProbe.xgimiBrightnessMax
        val now = Math.round(current * max)
        val next = (now + if (direction > 0) 1 else -1).coerceIn(1, max)
        return next / max.toFloat()
    }

    /**
     * Steps brightness one notch up or down and returns the new level. Never to 0: Xiaomi turns the
     * backlight off at picture_backlight 0 and the screen goes black, with Control Center still open
     * on it (HyperOS, issue #174); its own slider stops at 1. So the lowest notch is 1, and the steps
     * stay on multiples of 5 above it (1, 5, 10 ...).
     *
     * On XGIMI the level is the DLP light engine's, stepped by its own single levels (1..10) through
     * the HAL class (see [SystemProbe.setXgimiBrightnessLevel]).
     */
    fun adjust(context: Context, direction: Int): Float? {
        if (SystemProbe.hidesBrightness(context)) return null
        SystemProbe.noteXgimiFirmware(context)
        // Hisense laser: 11 notches of the TV's own level, not the 5% steps below — 5% would land
        // on the same notch twice and the row would seem to stick. The notch asked for is reported
        // rather than read back: the write goes through the picture service, so the row moves with
        // the picture instead of a poll later.
        HisenseLaserPanel.level(context)?.let { current ->
            val next = HisenseLaserPanel.step(current, direction)
            HisenseLaserPanel.setLevel(context, next)
            return next
        }
        // Hisense VIDAA backlight: one of the panel's own 31 notches a step, for the same reason.
        VidaaBacklight.level(context)?.let { current ->
            val next = VidaaBacklight.step(current, direction)
            return if (VidaaBacklight.setLevel(context, next)) next else current
        }
        SystemProbe.xgimiBrightnessLevel()?.let { current ->
            val next = xgimiStep(current, direction) ?: return current
            val level = Math.round(next * SystemProbe.xgimiBrightnessMax)
            // The light engine applies it off this thread, so the new level is reported as asked and
            // Control Center's poll shows what it settled at — including where a TV drops the write.
            return if (SystemProbe.setXgimiBrightnessLevel(level)) next else current
        }
        // JMGO: the projector's own ten notches, kept by its middleware as 0, 11, 22 ... 88, 100 —
        // the levels its settings slider writes. Step those rather than 5%, which would land between
        // two of them; the notch asked for is reported for the same reason as on XGIMI.
        JmgoDlp.level(context)?.let { current ->
            val notch = (current / 11 + 1).coerceIn(1, 10)
            val next = (notch + direction).coerceIn(1, 10)
            val value = if (next == 10) 100 else (next - 1) * 11
            JmgoDlp.setLevel(context, value)
            return value / 100f
        }
        if (DeviceProfile.current(context).ignoresScreenBrightness && !isXiaomi(context) && !isTcl(context)) {
            VendorBacklight.level()?.let { current ->
                VendorBacklight.setLevel(stepPercent(current, direction))
                return VendorBacklight.level()?.let { it / 100f }
            }
        }
        val current = level(context, probeSkyworth = false) ?: return null
        val percent = Math.round(current * 100)
        val next = stepPercent(percent, direction)
        val r = context.contentResolver
        val changhong = ChanghongPicture.usable(context)
        // The same order as level(): TCL's SDK and picture_backlight come first, so a Xiaomi that
        // has both never has its panel probed or moved this way.
        if (!changhong && !isTcl(context) && !usesXiaomiBacklight(context) && MitvPanel.usable(context)) {
            runCatching {
                // Start the relative step from the level Aerial set last: the middleware's getter is
                // animated, so a panel reading taken mid-step is only the seed of the first step
                // after a restart.
                val from = mitvLevel ?: MitvPanel.level(context) ?: storedLevel(context) ?: percent
                MitvPanel.setBacklight(context, from, next)
                mitvLevel = next
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit { putInt(KEY_MITV_LEVEL, next) }
            }
            // Return what was asked for rather than reading it back: the MiTV middleware animates
            // the panel and its getter reports the transient level, which made the slider jump.
            return next / 100f
        }
        runCatching {
            if (changhong) {
                ChanghongPicture.setBacklight(context, next)
            } else if (isTcl(context)) {
                TclPicture.setBacklight(context, next)
            } else if (usesXiaomiBacklight(context)) {
                if (Settings.Global.getString(r, XIAOMI_PANEL_BACKLIGHT) != null) Settings.Global.putInt(r, XIAOMI_PANEL_BACKLIGHT, next)
                Settings.Global.putInt(r, XIAOMI_BACKLIGHT, next)
            } else {
                // Reached only after the original native and picture-settings paths were ruled out.
                val tianci = TianciBacklight.backlight(context)
                if (tianci != null) {
                    TianciBacklight.setBacklight(context, stepPercent(tianci, direction))
                    return TianciBacklight.backlight(context)?.let { it / 100f }
                }
                if (TianciBacklight.supported) return null
                val skyworth = SkyworthPicture.backlight(context)
                if (skyworth != null) {
                    SkyworthPicture.setBacklight(context, stepPercent(skyworth, direction))
                    // A void vendor setter may reject a write; never fall through to Android.
                    return SkyworthPicture.backlight(context)?.let { it / 100f }
                }
                Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(r, Settings.System.SCREEN_BRIGHTNESS, (next * 255 / 100).coerceAtLeast(1))
            }
        }
        return level(context, probeSkyworth = false)
    }
}

/**
 * JMGO / VIMGO projectors' light engine. com.jmgo.middleware.projector.JmGODlpManager is on the
 * boot class path, and get(512) / set(512, value) is exactly what the projector's own settings do
 * for 投影亮度 (LightBean.setSeekLight in com.jmgo.setting.x): a ten-step level kept as
 * 0, 11, 22 ... 88, 100, where 0 is the dimmest step and not a black screen — measured on a VIMGO
 * C1 Pro (mt5862, Android 9, firmware 1.1.31.19) by stepping it both ways and watching the picture.
 * The system screen_brightness is written there and the picture never moves (issue #1887).
 *
 * A plain app reaches it: the write was made from a locally signed APK with no permission, root or
 * system signature, and moved the light engine. The firmware does refuse third-party writes to its
 * own enabled_accessibility_services, but not to this service.
 *
 * Looked up once: a TV without the class must not pay a Class.forName per poll, and the middleware
 * does not appear after boot.
 */
private object JmgoDlp {
    /** The light engine's level in the middleware's settings table, as the projector writes it. */
    private const val LEVEL = 512

    private class Api(val manager: Any, val get: java.lang.reflect.Method, val set: java.lang.reflect.Method)

    @Volatile private var failed = false
    private var cached: Api? = null

    @Synchronized
    private fun api(context: Context): Api? {
        if (failed) return null
        cached?.let { return it }
        val api = runCatching {
            val clazz = Class.forName("com.jmgo.middleware.projector.JmGODlpManager")
            val manager = clazz.getMethod("getInstance", Context::class.java)
                .invoke(null, context.applicationContext) ?: return@runCatching null
            Api(
                manager = manager,
                get = clazz.getMethod("get", Int::class.javaPrimitiveType),
                set = clazz.getMethod("set", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType),
            )
        }.getOrNull()
        if (api == null) failed = true else cached = api
        return api
    }

    fun level(context: Context): Int? {
        val api = api(context) ?: return null
        return runCatching { api.get.invoke(api.manager, LEVEL) as Int }.getOrNull()?.takeIf { it in 0..100 }
    }

    fun setLevel(context: Context, value: Int) {
        val api = api(context) ?: return
        runCatching { api.set.invoke(api.manager, LEVEL, value.coerceIn(0, 100)) }
    }
}

/**
 * TCL's picture SDK, com.tcl.tvmanager.TTvPictureManager, on the boot class path and open to any
 * app: no permission, root or system signature (issue #363, measured on a TCL 75V2, m7221,
 * Android 8). MT5879 (Android 11) has the class too but answers 0; see [backlight]. The graphic
 * backlight is the one for the TV's own screen, where Control Center is; the video one
 * (getBacklight) is for HDMI and tuner pictures, which the owner may have set apart in TCL's
 * panel, so it is left alone. Scale 0–100, as TCL's slider. Looked up on every call, not once:
 * just after boot the SDK may not answer yet, and a TV taken for one without it would keep no
 * slider all day.
 */
private object TclPicture {
    private fun manager(context: Context): Any? = runCatching {
        Class.forName("com.tcl.tvmanager.TTvPictureManager")
            .getMethod("getInstance", Context::class.java)
            .invoke(null, context.applicationContext)
    }.getOrNull()

    private fun graphicBacklight(context: Context): Int? {
        val pm = manager(context) ?: return null
        return runCatching { pm.javaClass.getMethod("getGraphicBacklight").invoke(pm) as Int }
            // MT5879 (Android 11) answers 0 with the screen lit: there the graphic backlight is
            // not what drives the panel, and a slider would start from nothing and set it to 5.
            // A real 0 is a black screen, where nobody sees Control Center to use the slider.
            .getOrNull()?.takeIf { it in 1..100 }
    }

    fun backlight(context: Context): Int? = graphicBacklight(context) ?: TclPq.backlight(context)

    fun setBacklight(context: Context, percent: Int) {
        if (graphicBacklight(context) == null && TclPq.backlight(context) != null) {
            TclPq.setBacklight(context, percent.coerceIn(1, 100))
            return
        }
        val pm = manager(context) ?: return
        pm.javaClass.getMethod("setGraphicBacklight", Int::class.javaPrimitiveType).invoke(pm, percent.coerceIn(1, 100))
    }
}

/**
 * The newer TCL picture interface, com.tcl.tv.pq.TvBacklightManager in the shared library
 * com.tcl.tv.display (/system_ext/framework), which the manifest asks for as optional. Found and
 * checked by a user on a TCL 85T7MPRO (MT9655, Android 14), whose TTvPictureManager does not
 * drive the panel: from a local build of Aerial, setBacklight(EN_APPLY_CURRENT, level,
 * EN_TCL_ACT_EXEC_SAVE) moved the panel 38 → 39 → 38 and read back the same, no permission
 * needed (issue #656). Scale 1–100, as TCL's slider. A write that fails or does not read back
 * gives it up for the process, and Control Center opens TCL's picture panel as before.
 * Not on TCL MT5879, which has no such library.
 */
private object TclPq {
    private class Api(val manager: Any, val get: java.lang.reflect.Method, val set: java.lang.reflect.Method, val current: Any, val save: Any)

    @Volatile private var failed = false

    private fun api(context: Context): Api? {
        if (failed) return null
        return runCatching {
            val loader = context.applicationContext.classLoader
            val managerClass = Class.forName("com.tcl.tv.pq.TvBacklightManager", true, loader)
            val applyClass = Class.forName("com.tcl.tv.pq.EnApplyType", true, loader)
            val actClass = Class.forName("com.tcl.tv.pq.EnTclActType", true, loader)
            Api(
                manager = managerClass.getMethod("getInstance").invoke(null) ?: return null,
                get = managerClass.getMethod("getBacklight"),
                set = managerClass.getMethod("setBacklight", applyClass, Int::class.javaPrimitiveType, actClass),
                current = applyClass.getField("EN_APPLY_CURRENT").get(null)!!,
                save = actClass.getField("EN_TCL_ACT_EXEC_SAVE").get(null)!!,
            )
        }.getOrNull()
    }

    fun backlight(context: Context): Int? {
        val api = api(context) ?: return null
        return runCatching { api.get.invoke(api.manager) as Int }.getOrNull()?.takeIf { it in 1..100 }
    }

    fun setBacklight(context: Context, percent: Int) {
        val api = api(context) ?: return
        val ok = runCatching {
            api.set.invoke(api.manager, api.current, percent, api.save) == true && api.get.invoke(api.manager) as Int == percent
        }.getOrDefault(false)
        if (!ok) failed = true
    }
}

/**
 * Legacy Skyworth / Coocaa picture interface, retained for firmware without the Binder backend.
 * TCHotelApi lives in the firmware APKs; only this fallback loads vendor code.
 */
private object SkyworthPicture {
    private class Api(val api: Any, val get: java.lang.reflect.Method, val set: java.lang.reflect.Method)
    @Volatile private var failed = false
    private var cached: Api? = null

    fun isSkyworth(context: Context): Boolean =
        android.os.Build.MANUFACTURER.equals("Skyworth", ignoreCase = true) ||
            android.os.Build.BRAND.equals("Skyworth", ignoreCase = true) ||
            runCatching { context.packageManager.getPackageInfo("com.tianci.system", 0) }.isSuccess

    @Synchronized
    private fun api(context: Context): Api? {
        if (failed) return null
        cached?.let { return it }
        return runCatching {
            val paths = listOf(
                "/system/app/SkySystemService/SkySystemService.apk",
                "/system/app/SkySetting/SkySetting.apk",
            ).filter { java.io.File(it).exists() }
            check(paths.isNotEmpty()) { "No Tianci system APK found" }
            val dexPath = paths.joinToString(":")
            val loader = dalvik.system.PathClassLoader(dexPath, context.classLoader)
            val clazz = Class.forName("com.tianci.system.api.TCHotelApi", true, loader)
            val instance = runCatching {
                clazz.getMethod("getInstance", Context::class.java).invoke(null, context.applicationContext)
            }.getOrNull() ?: clazz.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context.applicationContext)
            val get = clazz.getMethod("getBacklightAdjust")
            val set = clazz.getMethod("setBacklightAdjust", Int::class.javaPrimitiveType)
            Api(instance, get, set).also {
                cached = it
                android.util.Log.i("SkyworthPicture", "TCHotelApi initialized successfully from $dexPath")
            }
        }.getOrElse { e ->
            android.util.Log.w("SkyworthPicture", "API initialization failed: ${(e.cause ?: e).javaClass.simpleName}")
            failed = true
            null
        }
    }
    fun backlight(context: Context): Int? {
        if (!isSkyworth(context)) return null
        val a = api(context) ?: return null
        return runCatching {
            val v = a.get.invoke(a.api) as Int
            v.takeIf { it in 1..100 }
        }.getOrNull()
    }

    fun setBacklight(context: Context, percent: Int) {
        val a = api(context) ?: return
        runCatching { a.set.invoke(a.api, percent.coerceIn(1, 100)) }
    }
}
