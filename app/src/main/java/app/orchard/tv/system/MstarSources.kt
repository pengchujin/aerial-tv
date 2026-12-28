package app.orchard.tv.system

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
 * source's intent is never started as an Activity.
 */
internal object MstarSources {
    private const val TAG = "AerialMstarSources"
    private const val MANAGER = "com.mstar.android.tv.TvCommonManager"
    private const val SOURCE_ENUM = "com.mstar.android.tvapi.common.vo.TvOsType\$EnumInputSource"
    private const val SWITCH_ACTION = "app.orchard.tv.action.MSTAR_SET_SOURCE"
    private const val ORDINAL_EXTRA = "mstarOrdinal"

    /** Range boundaries and placeholders in TvOsType.EnumInputSource, not real ports. */
    private val BOUNDARY = Regex(".*_(MAX|NUM)$|^E_INPUT_SOURCE_NONE$")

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
            ports.distinct().mapNotNull { ordinal ->
                val entry = constants.getOrNull(ordinal) ?: return@mapNotNull null
                if (BOUNDARY.containsMatchIn(entry.name)) return@mapNotNull null
                val (label, kind) = describe(entry.name) ?: return@mapNotNull null
                TvSource(
                    id = "mstar:${entry.name}",
                    label = label,
                    kind = kind,
                    connected = connected?.getOrNull(ordinal) == true,
                    deviceName = null,
                    intent = Intent(SWITCH_ACTION).putExtra(ORDINAL_EXTRA, ordinal),
                )
            }.distinctBy { it.id }.sortedWith(compareBy({ it.kind.ordinal }, { it.label }))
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
        Thread({ switchTo(ordinal) }, "AerialMstarInput").start()
        return true
    }

    private fun switchTo(ordinal: Int) {
        runCatching {
            val managerClass = Class.forName(MANAGER)
            val sourceClass = Class.forName(SOURCE_ENUM)
            val source = sourceClass.enumConstants?.getOrNull(ordinal) ?: error("no input $ordinal")
            val manager = managerClass.getMethod("getInstance").invoke(null)
            val switched = managerClass.getMethod("setInputSource", sourceClass).invoke(manager, source)
            DiagLog.i("mstar: switched to $source: $switched")
        }.onFailure { Log.w(TAG, "Could not switch the MStar input to $ordinal", it) }
    }
}
