package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File

/**
 * Philips / Tencent "极光桌面" Android TVs on HiSilicon (e.g. Philips 50PUF7093/T3,
 * Hi3751V620, Android 7.0) expose HDMI through the launcher's private source manager
 * instead of TvInputManager. [SystemProbe.sources] therefore finds no framework input and
 * Aerial's signal-source list stays empty, so the tile does nothing.
 *
 * That launcher registers a static receiver for `com.tencent.changeSignal`; sending it with
 * a `signal` extra naming the port ("HDMI1".."HDMI3") switches the firmware, which reports
 * the change back through the same path. Verified on Philips 50PUF7093/T3: the HiMW source
 * id changed to 9/10/11 for HDMI1/2/3 immediately.
 *
 * Which port is plugged in comes from `/proc/hisi/msp/hdmirx`, a world-readable proc file
 * that lists, per HDMI RX controller, `OffLineDetStatus: portN:On/Off` and the active timing.
 * On this model HDMI1 and HDMI2 hang off the 1.4 controller (port0/port1) and HDMI3 off the
 * 2.0 controller (port0), verified by selecting each source and watching `CurPort`. The
 * active port's `Width`/`Height`/`FrameRate` become the device name (e.g. "3840×2160@30").
 *
 * Only Philips/Tencent sets carry the source receiver, so the presence of that component
 * gates the whole integration and other bigfish TVs (Hisense, etc.) keep their own adapters.
 */
internal object HisiliconTpvSources {
    private const val TAG = "AerialTpvSources"
    private const val LAUNCHER_PACKAGE = "com.ktcp.launcher"
    private const val RECEIVER_CLASS = "com.ktcp.launcher.receiver.SignalSourceReceiver"
    private const val SWITCH_ACTION = "com.tencent.changeSignal"
    private const val SIGNAL_EXTRA = "signal"
    private const val RX_STATUS = "/proc/hisi/msp/hdmirx"

    /** signal extra -> the RX controller/port its picture comes from (verified on this model). */
    private val ports = listOf(
        Port("HDMI1", "1.4", 0),
        Port("HDMI2", "1.4", 1),
        Port("HDMI3", "2.0", 0),
    )

    private class Port(val signal: String, val ctrl: String, val index: Int)
    private class Rx(val connected: Boolean, val timing: String?)

    /**
     * Whether this firmware is the Philips/Tencent launcher with its source receiver, on a TV with
     * HiSilicon HDMI receivers. The same launcher package runs Tencent's 极光盒子 boxes (Amlogic,
     * no HDMI in; see docs/devices/tencent-aurora-box.md): there a receiver of that name would
     * otherwise list three HDMI ports that don't exist.
     */
    fun supported(context: Context): Boolean = runCatching {
        if (!File(RX_STATUS).exists()) return@runCatching false
        val info = context.packageManager.getReceiverInfo(
            ComponentName(LAUNCHER_PACKAGE, RECEIVER_CLASS), 0,
        )
        info.enabled && info.applicationInfo.enabled
    }.getOrDefault(false)

    fun load(context: Context): List<TvSource> {
        if (!supported(context)) return emptyList()
        val rx = readRx()
        return ports.mapIndexed { i, port ->
            val state = rx["${port.ctrl}:${port.index}"]
            val connected = state?.connected == true
            TvSource(
                id = "tpv:${port.signal}",
                label = "HDMI ${i + 1}",
                kind = SourceKind.Hdmi,
                connected = connected,
                deviceName = if (connected) state?.timing else null,
                intent = Intent(SWITCH_ACTION)
                    .setPackage(LAUNCHER_PACKAGE)
                    .putExtra(SIGNAL_EXTRA, port.signal),
            )
        }
    }

    /** Sends the switch broadcast. Returns true when it consumed the intent. */
    fun open(context: Context, intent: Intent): Boolean {
        if (intent.action != SWITCH_ACTION) return false
        val signal = intent.getStringExtra(SIGNAL_EXTRA) ?: return false
        if (intent.`package` != null && intent.`package` != LAUNCHER_PACKAGE) return false
        Log.i(TAG, "switch source $signal")
        context.sendBroadcast(
            Intent(SWITCH_ACTION).setPackage(LAUNCHER_PACKAGE).putExtra(SIGNAL_EXTRA, signal),
        )
        return true
    }

    /**
     * Reads `/proc/hisi/msp/hdmirx` and keys the result by "controller:port". The file has one
     * section per controller ("--------------- Ctrl 1.4 ---------------"); each lists
     * `OffLineDetStatus: port0:On port1:Off` and, for the active port, its timing. A controller
     * that cannot be read (permission, SELinux) simply yields nothing and the ports report
     * unknown, as before.
     */
    private fun readRx(): Map<String, Rx> {
        val text = runCatching { File(RX_STATUS).readText() }.getOrNull() ?: return emptyMap()
        val out = HashMap<String, Rx>()
        for (section in text.split(Regex("(?=--------------- Ctrl )"))) {
            val ctrl = Regex("Ctrl\\s+([0-9.]+)").find(section)?.groupValues?.get(1) ?: continue
            val onPorts = Regex("port(\\d+):On").findAll(section)
                .mapNotNull { it.groupValues.getOrNull(1)?.toIntOrNull() }
                .toSet()
            val stable = Regex("CurPortState\\s*:\\s*signal stable").containsMatchIn(section)
            val width = Regex("Width\\s*:\\s*(\\d+)").find(section)?.groupValues?.get(1)
            val height = Regex("Height\\s*:\\s*(\\d+)").find(section)?.groupValues?.get(1)
            val fps = Regex("FrameRate\\s*:\\s*(\\d+)").find(section)?.groupValues?.get(1)
            val timing = if (stable && width != null && height != null) {
                buildString {
                    append(width).append('×').append(height)
                    if (fps != null) append('@').append(fps)
                }
            } else null
            for (index in 0..3) {
                val on = index in onPorts
                out["$ctrl:$index"] = Rx(on, if (on) timing else null)
            }
        }
        return out
    }
}
