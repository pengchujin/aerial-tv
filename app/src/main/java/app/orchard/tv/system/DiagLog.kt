package app.orchard.tv.system

import androidx.core.content.edit

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import app.orchard.tv.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A log of its own for firmwares whose logcat shows nothing from apps (Skyworth 7T631_T60,
 * Android 13: black Home, remote did nothing, no app line in logcat). Every line also goes to
 * logcat. The last lines are kept in memory and printed by
 *   adb shell dumpsys activity app.orchard.tv/.MainActivity
 * and, in a diagnostic build (`./gradlew -Pdiag ...`) or after
 *   adb shell am broadcast -a app.orchard.tv.CONFIG -n app.orchard.tv/.guard.ConfigReceiver --ez diag true
 * also written privately; export with:
 *   adb exec-out content read --uri content://app.orchard.tv.diagnostics/log/current
 */
object DiagLog {
    private const val TAG = "AerialDiag"
    private const val KEEP = 600
    private const val FILE_LIMIT = 1 shl 20
    private const val MAX_LINE_CHARS = 4096
    private const val MAX_BUFFERED_CHARS = 128 * 1024

    private val lines = ArrayDeque<String>()
    private var bufferedChars = 0
    // Made on the first line written to the file, so a release build without diag has no thread.
    private val writer by lazy { DiagnosticWriter() }
    private val stamp = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    @Volatile private var file: File? = null

    /** Whether lines go to the file as well; set from ConfigReceiver, on in a diagnostic build. */
    fun enabled(context: Context): Boolean = BuildConfig.DIAG || prefs(context).getBoolean("diag", false)

    fun setEnabled(context: Context, on: Boolean) {
        setOption(context, "diag", on)
        if (on) init(context) else file = null
    }

    /**
     * Experiments for a black Home, set over ADB (ConfigReceiver) and read when Home starts:
     * mode_switch lets Home change the display's refresh rate (off in a diagnostic build, the only
     * Android 12+ display change Aerial makes); soft_layer draws Home in software, past the GPU.
     */
    fun modeSwitch(context: Context): Boolean = prefs(context).getBoolean("mode_switch", !BuildConfig.DIAG)
    fun softLayer(context: Context): Boolean = prefs(context).getBoolean("soft_layer", false)

    /**
     * Whether pictures drawn on Home (tiles, the plate, screensaver photos, the wallpaper) may be
     * kept in graphics memory as HARDWARE bitmaps (Android 8+, since 2.27); hw_bitmaps false over
     * ADB keeps them in the app's memory as before, for a TV where 2.27 brought a garbled screen
     * and restarts (Hisense VIDAA T963D4, Amlogic T5M, Android 11, issue #1958). Read when Home starts.
     */
    fun hardwareBitmaps(context: Context): Boolean = prefs(context).getBoolean("hw_bitmaps", true)

    /**
     * Whether Home's large clock is drawn from a picture made on the CPU (issue #1658): by default
     * on a GPU with OpenGL ES 2 only, where the large digits came out jagged (ZTE W152D, Mali-450);
     * soft_clock over ADB says yes or no on any TV.
     */
    fun softClock(context: Context): Boolean = prefs(context).let { p ->
        if (p.contains("soft_clock")) p.getBoolean("soft_clock", false) else glesMajor(context) in 1..2
    }

    /**
     * Whether a moving wallpaper's frames are decoded in the app only, never copied off the screen
     * or read by the media server's retriever, when film_in_app is set over ADB; null to let the
     * TV's video decoder decide (issue #1759, see FilmFrames.inAppOnly).
     */
    fun filmInApp(context: Context): Boolean? = prefs(context).let { p ->
        if (p.contains("film_in_app")) p.getBoolean("film_in_app", false) else null
    }

    /** The OpenGL ES major version the device declares, 0 when unknown. */
    fun glesMajor(context: Context): Int =
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)
            ?.deviceConfigurationInfo?.reqGlEsVersion?.let { it shr 16 } ?: 0

    /**
     * An experiment for issue #654 (Redmi X50, MiTV-NSOP0, Novatek): the apps fading into the
     * screensaver each in a buffer of their own rather than with their alpha laid on every drawing.
     * Their frame and shadow are cut to the tile while they fade.
     */
    fun saverFadeOffscreen(context: Context): Boolean = prefs(context).getBoolean("saver_fade_offscreen", false)
    fun setOption(context: Context, key: String, on: Boolean) = prefs(context).edit().putBoolean(key, on).apply()
    fun clearOption(context: Context, key: String) = prefs(context).edit().remove(key).apply()
    private fun prefs(context: Context) = context.getSharedPreferences("system", Context.MODE_PRIVATE)

    fun init(context: Context) {
        if (file != null || !enabled(context)) return
        val dir = File(context.filesDir, "diagnostics").apply { mkdirs() }
        val f = File(dir, "aerial-diag.log")
        // The lines from before the file: a boot's while the user was still locked, when the
        // preference saying the file is wanted cannot be read yet. XGIMI RS Pro 2 (Android 9) stayed
        // black at boot, logcat cannot be read there, and the file began at the rescue (issue #1391).
        file = f
        val earlier = synchronized(lines) { lines.toList() }
        if (earlier.isNotEmpty()) {
            writer.execute {
                runCatching {
                    if (file != f) return@execute
                    if (f.length() > FILE_LIMIT) f.renameTo(File(f.parentFile, "aerial-diag.old.log"))
                    f.appendText(earlier.joinToString("\n", prefix = "-- earlier in this process:\n", postfix = "\n"))
                }
            }
        }
        i("log file ${f.absolutePath}")
    }

    fun i(message: String) {
        val bounded = message.take(MAX_LINE_CHARS)
        Log.i(TAG, bounded)
        // SimpleDateFormat is not thread-safe; lines come from the main thread and the player's.
        val line = synchronized(lines) {
            "${stamp.format(Date())} +${SystemClock.uptimeMillis()} $bounded".also {
                lines.addLast(it)
                bufferedChars += it.length
                while (lines.size > KEEP || bufferedChars > MAX_BUFFERED_CHARS) {
                    bufferedChars -= lines.removeFirst().length
                }
            }
        }
        val f = file ?: return
        writer.execute {
            if (file != f) return@execute
            runCatching {
                if (f.length() > FILE_LIMIT) f.renameTo(File(f.parentFile, "aerial-diag.old.log"))
                f.appendText(line + "\n")
            }
        }
    }

    fun e(message: String, error: Throwable) = i("$message: ${Log.getStackTraceString(error)}")

    /** Logs whatever kills the process before it goes. */
    fun catchCrashes() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is Crashes) return
        Thread.setDefaultUncaughtExceptionHandler(Crashes(previous))
    }

    private class Crashes(val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            val f = file
            val line = "${synchronized(lines) { stamp.format(Date()) }} crash on ${t.name}: ${Log.getStackTraceString(e)}"
            Log.e(TAG, line)
            if (f != null) runCatching { f.appendText(line + "\n") }
            previous?.uncaughtException(t, e)
        }
    }

    fun device(): String =
        "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}, ${Build.HARDWARE}, ${Build.BOARD}), " +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.FINGERPRINT}, " +
            "Aerial ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    /** The last [n] lines, oldest first. */
    fun recent(n: Int): List<String> = synchronized(lines) { lines.toList().takeLast(n) }

    fun dump(writer: PrintWriter) {
        writer.println("Aerial log (${device()}):")
        synchronized(lines) { lines.forEach { writer.println("  $it") } }
    }
}
