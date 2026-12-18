package app.orchard.tv.system

import android.util.Log

/**
 * Amlogic's own source switching, `com.droidlogic.app.tv.TvControlManager` in
 * /vendor/framework/droidlogic-tv.jar, a shared library (droidlogic.tv.software.core) the manifest
 * asks for, optionally. Haier HRA962X2_2G_ALI6G_A (tl1, Android 9, issue #1786): its input page
 * (com.haier.tv.menusetting/.RootActivity) ignores every extra and data an intent carries and
 * tunes whatever input is current, so every tile reopened the same one; the page itself switches
 * with SetSourceInput(SourceInput) through the tvserver HAL, and the jar checks no caller. Its
 * page runs as system; whether an ordinary app may switch this way is what [switchTo] finds out.
 * Only run from ADB for now (ConfigReceiver droidlogic_probe / droidlogic_source), on a worker:
 * getInstance() connects to the HAL.
 */
internal object DroidlogicTvControl {
    private const val TAG = "AerialDroidlogic"
    private const val CLASS = "com.droidlogic.app.tv.TvControlManager"

    /** Whether the library's class is on Aerial's class path (cheap: no connection). */
    fun present(): Boolean = runCatching { Class.forName(CLASS) }.isSuccess

    /** What the manager says about the inputs, as one line for a person to read. */
    fun probe(): String = runCatching {
        val type = Class.forName(CLASS)
        val manager = type.getMethod("getInstance").invoke(null) ?: return "getInstance() returned null"
        val parts = mutableListOf<String>()
        fun call(name: String) {
            parts += "$name=" + runCatching { type.getMethod(name).invoke(manager) }.fold({ "$it" }, { cause(it) })
        }
        call("GetSourceInputList")
        call("GetCurrentSourceInput")
        call("GetLastSourceInput")
        call("SSMReadLastSelectSourceInput")
        parts += "SourceInput=" + runCatching { sourceType(type).enumConstants?.joinToString(",") { "$it" } }.getOrElse { cause(it) }
        parts.joinToString("; ")
    }.getOrElse { "TvControlManager: ${cause(it)}" }.also { Log.i(TAG, it) }

    /**
     * Switches the TV's input to [name], one of SourceInput's constants ("HDMI2"), and says what
     * came back. The picture shows once the TV's own player tunes the current input.
     */
    fun switchTo(name: String): String = runCatching {
        val type = Class.forName(CLASS)
        val manager = type.getMethod("getInstance").invoke(null) ?: return "getInstance() returned null"
        val sourceType = sourceType(type)
        val input = sourceType.enumConstants?.firstOrNull { "$it".equals(name, ignoreCase = true) }
            ?: return "no SourceInput $name (${sourceType.enumConstants?.joinToString(",")})"
        val before = runCatching { type.getMethod("GetCurrentSourceInput").invoke(manager) }.getOrNull()
        val result = type.getMethod("SetSourceInput", sourceType).invoke(manager, input)
        val after = runCatching { type.getMethod("GetCurrentSourceInput").invoke(manager) }.getOrNull()
        "SetSourceInput($input)=$result; current $before -> $after"
    }.getOrElse { "SetSourceInput($name): ${cause(it)}" }.also {
        Log.i(TAG, it)
        DiagLog.i("droidlogic: $it")
    }

    private fun sourceType(type: Class<*>): Class<*> = Class.forName("$CLASS\$SourceInput", false, type.classLoader)

    private fun cause(e: Throwable): String {
        val root = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
        return "${root.javaClass.simpleName}: ${root.message}"
    }
}
