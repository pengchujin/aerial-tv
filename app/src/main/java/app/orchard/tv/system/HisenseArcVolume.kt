package app.orchard.tv.system

import android.content.Context
import android.os.SystemClock
import java.util.concurrent.Executors

/**
 * Hisense 75E3F (Android 9) with a Xiaomi TV Speaker 2.1 on HDMI 2 ARC: both Android
 * and the vendor getVolume stay at 11 while the soundbar moves from 32 to 30.
 * Read the current output, not cable presence. The existing external-volume UI can then
 * avoid displaying the TV's unrelated level. All vendor IPC stays off the UI/key thread.
 */
internal object HisenseArcVolume {
    private val tvClass by lazy { runCatching { Class.forName("com.jamdeo.tv.TvManager") }.getOrNull() }
    private val outputs by lazy {
        runCatching {
            val cls = Class.forName("com.jamdeo.tv.common.EnumConstants\$AudioOutputDevice")
            cls.getField("TIL_AUDIO_HDMI_ARC").getInt(null) to
                cls.getField("TIL_AUDIO_OUTPUT_DEVICE_TV").getInt(null)
        }.getOrNull()
    }
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var route: Boolean? = null
    private var pending = false
    private var lastReadAt = -1_000L
    private var audio: Any? = null

    /** Null leaves other firmwares and unknown outputs with the existing volume detection. */
    fun active(context: Context): Boolean? {
        val cls = tvClass ?: return null
        val ids = outputs ?: return null
        synchronized(this) {
            val now = SystemClock.elapsedRealtime()
            if (pending || now - lastReadAt < 1_000) return route
            pending = true
            lastReadAt = now
        }
        val app = context.applicationContext
        worker.execute {
            try {
                route = runCatching {
                    val manager = audio ?: cls.getMethod("getAudioManager", Context::class.java)
                        .invoke(cls.getMethod("getInstance").invoke(null), app)?.also { audio = it }
                    manager?.let { readRoute(it, ids.first, ids.second) }
                }.getOrNull()
                if (route == null) audio = null
            } finally {
                synchronized(this) { pending = false }
            }
        }
        return route
    }

    internal fun readRoute(manager: Any, arc: Int, tv: Int): Boolean? = runCatching {
        when (manager.javaClass.getMethod("getAudioOutputDevice").invoke(manager) as? Int) {
            arc -> true
            tv -> false
            else -> null
        }
    }.getOrNull()
}
