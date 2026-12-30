package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import app.orchard.tv.guard.HomeGuardService

/**
 * Skyworth / Coocaa sets on an MStar chip that register no framework input and have no vendor
 * input app to start: Coocaa 5S21 (sky638_5s21, monet, Android 5.1.1), PR #2171, tested by its
 * author on the TV. MStar's TvCommonManager names the ports and switches them with no added
 * permission. The picture is only seen once the TV's own [LAUNCHER] is in front: Aerial's window
 * covers it, and moving Aerial's task back brought Aerial up again, as it is Home there.
 *
 * Only where [LAUNCHER] exists, and asked last ([SystemProbe.sources]), so MStar sets with a list
 * of their own (Hisense, Konka, XGIMI) keep it.
 */
internal object MstarSources {
    private const val TAG = "AerialMstarSources"
    private const val MANAGER = "com.mstar.android.tv.TvCommonManager"
    private const val SOURCE_ENUM = "com.mstar.android.tvapi.common.vo.TvOsType\$EnumInputSource"
    private const val PREFIX = "E_INPUT_SOURCE_"
    private const val SWITCH_ACTION = "app.orchard.tv.action.MSTAR_SET_SOURCE"
    private const val ORDINAL_EXTRA = "mstarOrdinal"
    private val LAUNCHER = ComponentName("com.tianci.tv", "com.tianci.tv.SkyLauncher")

    fun load(context: Context): List<TvSource> {
        val activity = runCatching { context.packageManager.getActivityInfo(LAUNCHER, 0) }.getOrNull()
            ?: return emptyList()
        if (!activity.exported || !activity.enabled || !activity.applicationInfo.enabled) return emptyList()
        return runCatching {
            val managerClass = Class.forName(MANAGER)
            val manager = managerClass.getMethod("getInstance").invoke(null)
            val names = Class.forName(SOURCE_ENUM).enumConstants.orEmpty().map { (it as Enum<*>).name }
            val listed = managerClass.getMethod("getSourceList").invoke(manager) as? IntArray ?: IntArray(0)
            val connected = runCatching {
                managerClass.getMethod("GetInputSourceStatus").invoke(manager) as? BooleanArray
            }.getOrNull()
            sourcesOf(names, listed, DeviceProfile.current(context).mstarPorts, connected)
        }.onFailure { Log.w(TAG, "Could not read the native MStar input list", it) }.getOrDefault(emptyList())
    }

    /**
     * The inputs to show. [profile] (DeviceProfile.mstarPorts) wins over the firmware's [listed]
     * ordinals: the 5S21 lists a VGA port it does not have and never its two HDMI ones. A list
     * without any HDMI is wrong the same way, so without a profile it is not shown.
     */
    internal fun sourcesOf(names: List<String>, listed: IntArray, profile: List<String>, connected: BooleanArray?): List<TvSource> {
        val ordinals = if (profile.isNotEmpty()) profile.map { names.indexOf(PREFIX + it) } else listed.toList()
        val sources = ordinals.distinct().mapNotNull { ordinal ->
            val name = names.getOrNull(ordinal)?.removePrefix(PREFIX) ?: return@mapNotNull null
            val (label, kind) = describe(name) ?: return@mapNotNull null
            TvSource(
                id = "mstar:$name",
                label = label,
                kind = kind,
                connected = connected?.getOrNull(ordinal) == true,
                deviceName = null,
                intent = Intent(SWITCH_ACTION).putExtra(ORDINAL_EXTRA, ordinal),
            )
        }.sortedWith(compareBy({ it.kind.ordinal }, { it.label }))
        return if (profile.isEmpty() && sources.none { it.kind == SourceKind.Hdmi }) emptyList() else sources
    }

    /** Label and kind of an EnumInputSource constant; null for one that is no port (CVBS_MAX, KTV, STORAGE). */
    private fun describe(name: String): Pair<String, SourceKind>? {
        val base = name.trimEnd { it.isDigit() }
        val number = name.removePrefix(base)
        fun label(text: String) = if (number.isEmpty()) text else "$text $number"
        return when (base) {
            "HDMI" -> "HDMI ${number.ifEmpty { "1" }}" to SourceKind.Hdmi
            "DVI" -> label("DVI") to SourceKind.Hdmi
            "VGA" -> label("VGA") to SourceKind.Av
            "CVBS" -> label("AV") to SourceKind.Av
            "SVIDEO" -> label("S-Video") to SourceKind.Av
            "YPBPR" -> label("YPbPr") to SourceKind.Av
            "SCART" -> label("SCART") to SourceKind.Av
            "ATV", "DTV" -> name to SourceKind.Tuner
            else -> null
        }
    }

    /**
     * Switches to the input of [intent], then brings [LAUNCHER] in front to show it. In that order
     * and on one thread: with Aerial sent to the back first, this 1 GB TV could reclaim its process
     * before the switch was made (PR #2171).
     */
    fun open(context: Context, intent: Intent): Boolean {
        if (intent.action != SWITCH_ACTION) return false
        val app = context.applicationContext
        val ordinal = intent.getIntExtra(ORDINAL_EXTRA, -1)
        kotlin.concurrent.thread(name = "AerialMstarInput") {
            runCatching {
                val managerClass = Class.forName(MANAGER)
                val sourceClass = Class.forName(SOURCE_ENUM)
                val source = sourceClass.enumConstants?.getOrNull(ordinal) ?: error("no input $ordinal")
                val manager = managerClass.getMethod("getInstance").invoke(null)
                val switched = managerClass.getMethod("setInputSource", sourceClass).invoke(manager, source)
                DiagLog.i("mstar: switched to $source: $switched")
            }.onFailure { DiagLog.i("mstar: could not switch to $ordinal: $it") }
            // The guard would take it for the stock launcher and close it.
            HomeGuardService.allowStockLauncher(app, place = LAUNCHER)
            runCatching { app.startActivity(Intent().setComponent(LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { DiagLog.i("mstar: $LAUNCHER did not open: $it") }
        }
        return true
    }
}
