package app.orchard.tv.system

import android.content.Context
import android.os.Parcel
import android.util.Log
import java.io.File

/**
 * Hisense VIDAA panels on the MStar middleware: the panel backlight itself, 0..30, through the
 * firmware's exported `com.jamdeo.tv.service/.ConfigurationService` — no permission, no
 * WRITE_SECURE_SETTINGS. screen_brightness changes nothing on these sets (see Brightness.isVidaa),
 * so until now Control Center opened the picture settings instead of a slider.
 *
 * The middleware (`HsEnergy::SetBacklightUserValue` in libhs_dtv_middleware.so) refuses anything
 * above 30 and refuses a write unless the backlight mode is 0 (user), so a write selects mode 0
 * first, as the TV's own slider does; 0 still keeps a minimum PWM and never blanks the panel. The
 * scale is the TV's own 31 notches (its 图像 → 背光 slider is 0..30), shown as is, like the laser
 * sets' 0..10 (HisenseLaserPanel).
 *
 * Detected by that middleware library being on the system together with the service, rather than
 * by model: other VIDAA builds ship the service with options of their own scale, and this is the
 * library whose 0..30 limit the scale comes from. Reported by the owner of a Hisense H43E3A
 * (VIDAA_TV, MSD6A648, Android 6), who drove these transactions from an app of their own and logged
 * the PWM following within 22–91 ms (25 → pwm 138, 30 → 255), 2026-12-08.
 */
internal object VidaaBacklight {
    const val LEVEL_MAX = 30

    private const val OPTION_BACKLIGHT_MODE = 0x03000016
    private const val OPTION_CUSTOM_BACKLIGHT = 0x03000017
    private const val MODE_USER = 0

    /** IConfigurationRemoteService: setConfig(source, option, ConfigValue): boolean. */
    private const val TX_SET_CONFIG = 1
    /** IConfigurationRemoteService: getConfig(source, option, ...): ConfigValue. */
    private const val TX_GET_CONFIG = 2

    /** Config values the middleware reports as an int in its second field. */
    private val INT_TYPES = setOf(1, 7, 14, 128)
    private const val TYPE_INT = 1

    /** Android's custom source: the one Home runs on (see HisenseSources.releaseToAndroid). */
    private const val ANDROID_SOURCE = 0x0A02

    /** The library the 0..30 limit comes from; a test points it elsewhere. */
    @Volatile internal var middleware = File("/system/lib/hsmwlibs/libhs_dtv_middleware.so")
        set(value) { field = value; hasMiddleware = null }

    @Volatile private var hasMiddleware: Boolean? = null

    /** True once a level was read here; lets the UI pick its scale without a binder call. */
    @Volatile var active = false
        private set

    private fun candidate(context: Context): Boolean {
        val found = hasMiddleware ?: runCatching { middleware.exists() }.getOrDefault(false).also { hasMiddleware = it }
        return found && JamdeoBinder.configuration.present(context)
    }

    /**
     * Starts binding the services, so a level read on the main thread (Lite's Control Center) finds
     * them; the full app reads off the main thread, where the read itself waits for them.
     */
    fun warm(context: Context) {
        if (!candidate(context)) return
        JamdeoBinder.configuration.prepare(context)
        JamdeoBinder.source.prepare(context)
    }

    /** The source the picture settings apply to: the current one, or Android's own. */
    private fun source(context: Context): Int =
        JamdeoBinder.currentSource(context)?.takeIf { it > 0 } ?: ANDROID_SOURCE

    private fun get(context: Context, source: Int, option: Int): Int? =
        JamdeoBinder.configuration.call(context, TX_GET_CONFIG, {
            writeInt(source); writeInt(option); writeInt(1)
        }) { readConfigInt(this) }

    private fun readConfigInt(reply: Parcel): Int? {
        if (reply.readInt() == 0) return null
        val type = reply.readInt()
        val value = reply.readInt()
        return value.takeIf { type in INT_TYPES }
    }

    private fun set(context: Context, source: Int, option: Int, value: Int): Boolean =
        JamdeoBinder.configuration.call(context, TX_SET_CONFIG, {
            writeInt(source); writeInt(option); writeInt(1); writeInt(TYPE_INT); writeInt(value)
        }) { readInt() != 0 } ?: false

    /** The raw 0..30 level, or null where this set does not answer as one of these. */
    private fun rawLevel(context: Context): Int? {
        if (!candidate(context)) return null
        return get(context, source(context), OPTION_CUSTOM_BACKLIGHT)?.takeIf { it in 0..LEVEL_MAX }
            ?.also { active = true }
    }

    /** Current level as 0..1, or null where this set has no such backlight. */
    fun level(context: Context): Float? = rawLevel(context)?.let { it / LEVEL_MAX.toFloat() }

    /** One notch up or down from [current] (0..1), stopping at either end. */
    fun step(current: Float, direction: Int): Float {
        val now = Math.round(current * LEVEL_MAX)
        return (now + if (direction > 0) 1 else -1).coerceIn(0, LEVEL_MAX) / LEVEL_MAX.toFloat()
    }

    /** Writes [level] (0..1), choosing the user backlight mode first if a preset holds it. */
    fun setLevel(context: Context, level: Float): Boolean {
        val source = source(context)
        val target = Math.round(level.coerceIn(0f, 1f) * LEVEL_MAX)
        if (get(context, source, OPTION_BACKLIGHT_MODE) != MODE_USER) set(context, source, OPTION_BACKLIGHT_MODE, MODE_USER)
        val ok = set(context, source, OPTION_CUSTOM_BACKLIGHT, target)
        Log.i("AerialVidaaBacklight", "backlight $target/$LEVEL_MAX on source $source (ok=$ok)")
        return ok
    }
}
