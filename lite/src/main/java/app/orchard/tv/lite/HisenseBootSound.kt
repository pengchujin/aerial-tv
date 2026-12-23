package app.orchard.tv.lite

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import java.io.File

/**
 * Hisense TVs that boot without sound when their own launcher is not Home (DeviceProfile
 * bootSourceVia, HZ32E35A, issue #1880): once per boot, switch to a real source and back to
 * Android's, through Hisense's SourceService, which a plain app may bind. The source shows for
 * about three seconds. Bringing the stock launcher or LiveTv up did not bring the sound back, a
 * switch did every time (the reporter's tests on the TV; the whole trip from Lite is untested here).
 */
object HisenseBootSound {
    private const val TAG = "AerialLite"
    /** Android's own source in Hisense's numbering ("OnDemand"). */
    private const val ANDROID_SOURCE = 2562
    /** Its launcher takes about a minute to give way at boot (the same reporter). */
    private const val BOOT_MS = 5 * 60_000L
    /** The reporter stayed this long on the source each time the sound came back. */
    private const val STAY_MS = 3_000L
    private const val SERVICE_WAIT_MS = 30_000L

    /**
     * Starts the trip where this TV needs it and this boot has not had it; [done] is then called on
     * the main thread at its end. False when there is nothing to do.
     */
    fun start(context: Context, handler: Handler, done: () -> Unit): Boolean {
        val via = DeviceProfile.current(context).bootSourceVia
        if (via <= 0 || SystemClock.elapsedRealtime() > BOOT_MS) return false
        if (!JamdeoBinder.source.present(context)) return false
        val boot = runCatching { File("/proc/sys/kernel/random/boot_id").readText().trim() }.getOrNull()
        if (boot.isNullOrEmpty()) return false
        val prefs = context.getSharedPreferences("boot_open", Context.MODE_PRIVATE)
        if (prefs.getString("sound_boot", null) == boot) return false
        // Marked first: should the switch end Lite, its next start must not switch again.
        prefs.edit().putString("sound_boot", boot).commit()
        val app = context.applicationContext
        Thread({
            runCatching { trip(app, via) }.onFailure { Log.w(TAG, "boot sound", it) }
            handler.post(done)
        }, "boot-sound").start()
        return true
    }

    private fun trip(context: Context, via: Int) {
        val until = SystemClock.elapsedRealtime() + SERVICE_WAIT_MS
        var current = JamdeoBinder.currentSource(context)
        while ((current == null || current <= 0) && SystemClock.elapsedRealtime() < until) {
            SystemClock.sleep(1_000)
            current = JamdeoBinder.currentSource(context)
        }
        // Another source: the viewer is watching it, and coming back from it opens the sound anyway.
        if (current != ANDROID_SOURCE) {
            Log.i(TAG, "boot sound: source $current, left alone")
            return
        }
        val there = set(context, via)
        if (there != true) {
            Log.i(TAG, "boot sound: source $via refused ($there)")
            return
        }
        SystemClock.sleep(STAY_MS)
        // Only from the source this went to: the viewer may have picked another meanwhile.
        val now = JamdeoBinder.currentSource(context)
        val back = if (now == null || now == via) set(context, ANDROID_SOURCE) else null
        Log.i(TAG, "boot sound: $ANDROID_SOURCE -> $via -> ${if (back == true) ANDROID_SOURCE else now}")
    }

    private fun set(context: Context, source: Int): Boolean? =
        JamdeoBinder.source.call(context, JamdeoBinder.TX_SET_CURRENT_INPUT_SOURCE, { writeInt(source) }) { readInt() != 0 }
}
