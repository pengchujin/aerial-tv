package app.orchard.tv.lite

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import java.io.File

/**
 * Hisense TVs that boot without sound when their own launcher is not Home (DeviceProfile
 * bootUnmute, HZ32E35A, Android 4.4.4, issue #1880). Hisense's SystemUI waits at boot for its own
 * launcher to have come up once ("DefaultHomeActivity has not been launched, wait until it gets
 * up!", every 2 s), holds the boot picture meanwhile, and only then lifts the mute it set. So once
 * per boot its launcher is brought up for a moment, behind that boot picture, and Lite again after;
 * then the mute is lifted through Hisense's AudioService, which a plain app may bind, a few times
 * over in case the TV sets it again. All of it is the reporter's recipe, tried on the TV with a
 * test app over two cold boots; from Lite it ran only on an emulator with stand-ins for both apps.
 *
 * 1.55 switched to a source and back instead, and only where the source read 2562 (Android's): in
 * the silent state it reads 2304, so it did nothing, and the switch alone left the mute on.
 */
object HisenseBootSound {
    private const val TAG = "AerialLite"
    private val STOCK_HOME = ComponentName("com.jamdeo.tv.vod", "com.ju.main.launcher.LauncherActivity")
    /** Its launcher takes about a minute to give way at boot (the same reporter). */
    private const val BOOT_MS = 5 * 60_000L
    private const val BOOTED_WAIT_MS = 60_000L
    /** After the boot has completed, and the stock launcher's turn: as the reporter timed both. */
    private const val STEP_MS = 3_000L
    private const val ROUND_MS = 15_000L
    private const val ROUNDS = 8
    /** setAudioMuteType's kinds; the reporter's log had kind 2 lift it, and all of them do no harm. */
    private const val MUTE_TYPES = 10

    /**
     * Starts where this TV needs it and this boot has not had it; [done] is then called on the main
     * thread once Lite is up again. False when there is nothing to do.
     */
    fun start(context: Context, handler: Handler, done: () -> Unit): Boolean {
        if (!DeviceProfile.current(context).bootUnmute || SystemClock.elapsedRealtime() > BOOT_MS) return false
        if (!JamdeoBinder.audio.present(context)) return false
        val boot = runCatching { File("/proc/sys/kernel/random/boot_id").readText().trim() }.getOrNull()
        if (boot.isNullOrEmpty()) return false
        val prefs = context.getSharedPreferences("boot_open", Context.MODE_PRIVATE)
        if (prefs.getString("sound_boot", null) == boot) return false
        // Marked first: should Lite be ended meanwhile, its next start must not do it again.
        prefs.edit().putString("sound_boot", boot).commit()
        val app = context.applicationContext
        // A child must not land in the stock launcher; the mute alone is lifted then.
        val showStock = !Kids.active
        Thread({
            runCatching { if (showStock) stockHomeOnce(app) }.onFailure { Log.w(TAG, "boot sound", it) }
            runCatching { unmute(app) }.onFailure { Log.w(TAG, "boot sound", it) }
            handler.post(done)
            repeat(ROUNDS - 1) {
                SystemClock.sleep(ROUND_MS)
                runCatching { unmute(app) }
            }
        }, "boot-sound").apply { isDaemon = true }.start()
        return true
    }

    /** Hisense's launcher up for a moment, then Lite again: what its SystemUI waits for. */
    private fun stockHomeOnce(context: Context) {
        val until = SystemClock.elapsedRealtime() + BOOTED_WAIT_MS
        while (!booted() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(500)
        SystemClock.sleep(STEP_MS)
        val shown = runCatching {
            context.startActivity(Intent().setComponent(STOCK_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Log.w(TAG, "boot sound: stock launcher not opened: ${it.javaClass.simpleName}") }.isSuccess
        if (!shown) return
        SystemClock.sleep(STEP_MS)
        // As the Home key starts it.
        context.startActivity(
            Intent(context, HomeActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        Log.i(TAG, "boot sound: stock launcher shown once, Lite again")
    }

    private fun booted(): Boolean = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "sys.boot_completed") == "1"
    }.getOrDefault(true)

    private fun unmute(context: Context) {
        val audio = JamdeoBinder.audio
        // The viewer's own mute stays. In the silent state this reads false, so it does not tell
        // that one apart, and the mute is lifted unseen.
        if (audio.call(context, JamdeoBinder.TX_GET_MUTE_FLAG, {}) { readInt() != 0 } == true) {
            Log.i(TAG, "boot sound: muted by the viewer, left alone")
            return
        }
        val lifted = (0 until MUTE_TYPES).count { type ->
            audio.call(context, JamdeoBinder.TX_SET_AUDIO_MUTE_TYPE, { writeInt(type); writeInt(0) }) { readInt() != 0 } == true
        }
        Log.i(TAG, "boot sound: mute lifted, $lifted of $MUTE_TYPES answered")
    }
}
