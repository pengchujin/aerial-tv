package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A bound binder to one of Hisense's exported `com.jamdeo.tv.service` services, talked to with raw
 * transactions under its AIDL descriptor.
 *
 * Bound by Aerial itself rather than through `com.jamdeo.tv.TvManager`: that wrapper shares one
 * connected flag between all its managers, and a second manager read while the first was binding
 * answered "not connected" on the Hisense H43E3A (MSD6A648, Android 6) where these calls were
 * measured. The services are exported with no permission on that firmware.
 *
 * A firmware whose service has another descriptor answers every call with an exception, which
 * [call] reports as null, so a transaction code can never land on some other method there.
 */
internal class JamdeoBinder(private val component: ComponentName, private val descriptor: String) {
    @Volatile private var appContext: Context? = null
    @Volatile private var binder: IBinder? = null
    @Volatile private var bound = false
    @Volatile private var ready = CountDownLatch(1)

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            binder = service
            ready.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(this@JamdeoBinder) {
                binder = null
                if (android.os.Build.VERSION.SDK_INT < 26) {
                    resetLocked()
                } else {
                    ready = CountDownLatch(1)
                }
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            synchronized(this@JamdeoBinder) { resetLocked() }
        }

        override fun onNullBinding(name: ComponentName?) {
            synchronized(this@JamdeoBinder) { resetLocked() }
        }
    }

    private fun resetLocked() {
        binder = null
        bound = false
        ready.countDown()
        appContext?.let { ctx -> runCatching { ctx.unbindService(connection) } }
    }

    /** Whether the firmware has this service, enabled and open to any app. */
    fun present(context: Context): Boolean = runCatching {
        val info = context.packageManager.getServiceInfo(component, 0)
        info.exported && info.enabled && info.applicationInfo.enabled && info.permission == null
    }.getOrDefault(false)

    /** Starts binding, once; the callback arrives on the main thread. */
    fun prepare(context: Context) {
        if (bound) return
        synchronized(this) {
            if (bound) return
            if (!present(context)) return
            val app = context.applicationContext
            appContext = app
            ready = CountDownLatch(1)
            bound = runCatching {
                app.bindService(Intent().setComponent(component), connection, Context.BIND_AUTO_CREATE)
            }.onFailure { Log.w(TAG, "Could not bind ${component.className}", it) }.getOrDefault(false)
            if (!bound) {
                runCatching { app.unbindService(connection) }
                ready.countDown()
            }
        }
    }

    /**
     * The binder, waiting for it off the main thread only: the connection is delivered on the main
     * thread, so the main thread gets one only once it has come.
     */
    private fun binder(context: Context): IBinder? {
        binder?.takeIf { it.isBinderAlive }?.let { return it }
        prepare(context)
        if (Looper.myLooper() != Looper.getMainLooper()) ready.await(1_500, TimeUnit.MILLISECONDS)
        return binder?.takeIf { it.isBinderAlive }
    }

    /** One transaction; null when the service is missing, refuses it, or throws. */
    fun <T> call(context: Context, code: Int, write: Parcel.() -> Unit, read: Parcel.() -> T): T? {
        val target = binder(context) ?: return null
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(descriptor)
            data.write()
            if (!target.transact(code, data, reply, 0)) return null
            reply.readException()
            reply.read()
        } catch (e: Exception) {
            Log.w(TAG, "${component.className} #$code failed", e)
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    companion object {
        private const val TAG = "AerialJamdeoBinder"
        private const val PACKAGE = "com.jamdeo.tv.service"

        val source = JamdeoBinder(
            ComponentName(PACKAGE, "$PACKAGE.SourceService"),
            "com.jamdeo.tv.service.ISourceRemoteService",
        )
        val configuration = JamdeoBinder(
            ComponentName(PACKAGE, "$PACKAGE.ConfigurationService"),
            "com.jamdeo.tv.service.IConfigurationRemoteService",
        )
        /** On the Hisense HZ32E35A (MSD6A348, Android 4.4.4) exported to any app too (issue #1880). */
        val audio = JamdeoBinder(
            ComponentName(PACKAGE, "$PACKAGE.AudioService"),
            "com.jamdeo.tv.service.IAudioRemoteService",
        )

        /** IAudioRemoteService: getMuteFlag(): boolean, the viewer's mute. */
        const val TX_GET_MUTE_FLAG = 1
        /** IAudioRemoteService: setAudioMuteType(int type, boolean mute): boolean. */
        const val TX_SET_AUDIO_MUTE_TYPE = 9

        /** ISourceRemoteService: setCurrentInputSource(int): boolean. */
        const val TX_SET_CURRENT_INPUT_SOURCE = 1
        /** ISourceRemoteService: getCurrentInputSource(): int. */
        const val TX_GET_CURRENT_INPUT_SOURCE = 2

        /** The source Aerial's own picture runs on, read on the firmware; null where unknown. */
        fun currentSource(context: Context): Int? =
            source.call(context, TX_GET_CURRENT_INPUT_SOURCE, {}) { readInt() }
    }
}
