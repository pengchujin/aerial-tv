package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * MStar chip TVs that register no framework input and have no vendor settings app Aerial can
 * start for a port (Coocaa 5S21 / sky638_5s21, monet, Android 5.1.1: no com.skyworth.tv, no
 * com.mstar.tvsetting, and none of [SystemProbe.openInputPicker]'s dialogs name a single port;
 * the private ContentProvider at mstar.tv.usersetting needs com.mstar.android.permissionn.
 * ACCESS_TV_DATA, which an ordinary app would have to request at runtime). TvCommonManager
 * reads the real port list and connection flags with no added permission - already used
 * read-only by [XgimiMstarSources] on an XGIMI MStar projector - and switches the same way, as
 * [KonkaSources]'s own note records from a diagnostic build on Konka's MStar set ("all three
 * calls ... switched there": KKCommonManager, MStar's TvCommonManager and TvManager).
 *
 * There being no vendor page left to open afterward, [open] does the whole job itself and the
 * source's intent is never started as an Activity. It returning true still leaves Aerial's own
 * window in front, which hides whatever the switch should show (issue reported 2026-12-29 on the
 * Coocaa 5S21 above: the register moved, nothing visible changed); the caller (MainActivity.open)
 * is the one that steps Aerial's window aside afterward.
 *
 * [open] used to hand the native call to a detached thread and return at once, trusting it to
 * land on its own. On this low-memory Android 5.1.1 set, the caller backgrounding Aerial right
 * after (to step its window aside, above) could get Aerial's whole process reclaimed before that
 * thread's reflection call ran - the switch was then lost with no trace, not even a failure log
 * (confirmed 2026-12-29 on the Coocaa 5S21 above: HDMI2 selected, the stock launcher came to
 * front as designed, but still read "HDMI1 no signal" - [switchTo] never logged a line either
 * way). [open] now waits for it, bounded by [SWITCH_TIMEOUT_MS] so one hung vendor call cannot
 * hang Aerial's main thread forever, and returns whether it actually switched.
 */
internal object MstarSources {
    private const val TAG = "AerialMstarSources"
    private const val MANAGER = "com.mstar.android.tv.TvCommonManager"
    private const val SOURCE_ENUM = "com.mstar.android.tvapi.common.vo.TvOsType\$EnumInputSource"
    private const val SWITCH_ACTION = "app.orchard.tv.action.MSTAR_SET_SOURCE"
    private const val ORDINAL_EXTRA = "mstarOrdinal"
    private const val SWITCH_TIMEOUT_MS = 1500L

    /**
     * The stock launcher a caller of [open] should bring to front afterward, on a no-vendor-page
     * MStar TV where the chip-level switch alone leaves nothing visible (see the class doc, and
     * MainActivity.open's call site for the full reasoning). Also Apps.UNLISTED_ENTRIES' "电视服务"
     * tile. Shared so every caller of [open] steps Aerial's window aside the same way; ConfigReceiver's
     * `open_source` debug command used to skip this and so looked like a dead switch (issue, Coocaa
     * 5S21, 2026-12-29: ADB open_source left mResumedActivity on MainActivity even though the native
     * register had moved).
     */
    val STOCK_LAUNCHER = ComponentName("com.tianci.tv", "com.tianci.tv.SkyLauncher")

    /** Range boundaries and placeholders in TvOsType.EnumInputSource, not real ports. */
    private val BOUNDARY = Regex(".*_(MAX|NUM)$|^E_INPUT_SOURCE_NONE$")

    /**
     * Coocaa 5S21 / sky638_5s21 (Android 5.1.1, firmware 018.012.100): getSourceList() never
     * returns the HDMI or HDMI2 ordinal, on or off the port, confirmed with the mstar_probe
     * diagnostic build (2026-12-29) - raw_ports only ever held CVBS/ATV/VGA ordinals, never 23
     * or 24. The TV's own TV_INPUT panel lists HDMI1, HDMI2/MHL, 视频 (CVBS), 模拟电视 (ATV) and
     * 地面数字 (DTV); VGA is not one of its ports despite showing up from getSourceList(), and
     * GetInputSourceStatus() reports every port as disconnected whether or not it truly exists,
     * so it cannot stand in either. No vendor settings app to read a real port list from instead
     * (see the class doc below), hence this fixed list for this one device.
     */
    private val SKY638_5S21_PORTS = setOf(
        "E_INPUT_SOURCE_HDMI", "E_INPUT_SOURCE_HDMI2", "E_INPUT_SOURCE_CVBS",
        "E_INPUT_SOURCE_ATV", "E_INPUT_SOURCE_DTV",
    )

    fun load(context: Context): List<TvSource> {
        return runCatching {
            val managerClass = Class.forName(MANAGER)
            val sourceClass = Class.forName(SOURCE_ENUM)
            val manager = managerClass.getMethod("getInstance").invoke(null)
            val ports = managerClass.getMethod("getSourceList").invoke(manager) as? IntArray
                ?: return emptyList()
            val connected = runCatching {
                managerClass.getMethod("GetInputSourceStatus").invoke(manager) as? BooleanArray
            }.getOrNull()
            val constants = sourceClass.enumConstants.orEmpty().filterIsInstance<Enum<*>>()
            fun build(ordinal: Int): TvSource? {
                val entry = constants.getOrNull(ordinal) ?: return null
                if (BOUNDARY.containsMatchIn(entry.name)) return null
                val (label, kind) = describe(entry.name) ?: return null
                return TvSource(
                    id = "mstar:${entry.name}",
                    label = label,
                    kind = kind,
                    connected = connected?.getOrNull(ordinal) == true,
                    deviceName = null,
                    intent = Intent(SWITCH_ACTION).putExtra(ORDINAL_EXTRA, ordinal),
                )
            }
            val fromPorts = ports.distinct().mapNotNull(::build)
            // Only steps in where this firmware's own list left out every HDMI port: a future
            // build that fixes getSourceList() upstream goes back to reporting its own list as is.
            val fallback = if (fromPorts.none { it.kind == SourceKind.Hdmi } && android.os.Build.DEVICE == "sky638_5s21") {
                SKY638_5S21_PORTS.mapNotNull { name -> constants.indexOfFirst { it.name == name }.takeIf { it >= 0 }?.let(::build) }
            } else {
                emptyList()
            }
            (fromPorts + fallback).distinctBy { it.id }.sortedWith(compareBy({ it.kind.ordinal }, { it.label }))
        }.onFailure { Log.w(TAG, "Could not read the native MStar input list", it) }.getOrDefault(emptyList())
    }

    /** Friendly label and [SourceKind] for one TvOsType.EnumInputSource constant, or null to skip it. */
    private fun describe(name: String): Pair<String, SourceKind>? {
        val n = name.removePrefix("E_INPUT_SOURCE_")
        val digit = Regex("\\d+$").find(n)?.value
        val base = if (digit != null) n.removeSuffix(digit) else n
        return when (base) {
            "HDMI" -> "HDMI ${digit ?: "1"}" to SourceKind.Hdmi
            "DVI" -> "DVI${digit?.let { " $it" } ?: ""}" to SourceKind.Hdmi
            "VGA" -> "VGA${digit?.let { " $it" } ?: ""}" to SourceKind.Av
            "CVBS" -> "AV${digit?.let { " $it" } ?: ""}" to SourceKind.Av
            "SVIDEO" -> "S-Video${digit?.let { " $it" } ?: ""}" to SourceKind.Av
            "YPBPR" -> "YPbPr${digit?.let { " $it" } ?: ""}" to SourceKind.Av
            "SCART" -> "SCART${digit?.let { " $it" } ?: ""}" to SourceKind.Av
            "ATV" -> "ATV" to SourceKind.Tuner
            "DTV" -> "DTV" to SourceKind.Tuner
            "STORAGE" -> "USB" to SourceKind.Usb
            // KTV, JPEG, SCALER_OP, RVU and anything the SDK adds later: not a switchable port.
            else -> null
        }
    }

    /** Consumes [SWITCH_ACTION] fully: there is no page left to open after the native switch. */
    fun open(context: Context, intent: Intent): Boolean {
        if (intent.action != SWITCH_ACTION) return false
        val ordinal = intent.getIntExtra(ORDINAL_EXTRA, -1)
        if (ordinal < 0) return false
        // Waits for switchTo on its own thread rather than firing it and returning at once (see
        // the class doc for why): the caller only steps Aerial's window aside once this returns,
        // so by the time it does the switch has either genuinely landed or given up, never left
        // mid-flight for Aerial's own process to be reclaimed under.
        var result = false
        val worker = Thread({ result = switchTo(ordinal) }, "AerialMstarInput")
        worker.start()
        worker.join(SWITCH_TIMEOUT_MS)
        return result
    }

    /** The native switch itself; true only if the call went through with no exception. */
    private fun switchTo(ordinal: Int): Boolean = runCatching {
        val managerClass = Class.forName(MANAGER)
        val sourceClass = Class.forName(SOURCE_ENUM)
        val source = sourceClass.enumConstants?.getOrNull(ordinal) ?: error("no input $ordinal")
        val manager = managerClass.getMethod("getInstance").invoke(null)
        val switched = managerClass.getMethod("setInputSource", sourceClass).invoke(manager, source)
        DiagLog.i("mstar: switched to $source: $switched")
    }.onFailure { Log.w(TAG, "Could not switch the MStar input to $ordinal", it) }.isSuccess
}
