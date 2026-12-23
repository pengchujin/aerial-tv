package app.orchard.tv.system

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import app.orchard.tv.MainActivity
import app.orchard.tv.R
import app.orchard.tv.guard.GuardSetup
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.Restricted
import java.util.concurrent.Executors

/** Exported only for the firmware. A resume of our mode never writes the mode again. */
class CoocaaModeActivity : NativeModePage()

/** Only the PIN-checked Control Center can reach this non-exported management page. */
class CoocaaModeSetupActivity : NativeModePage()

abstract class NativeModePage : Activity(), ServiceConnection {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0
    @Volatile private var closed = false
    @Volatile private var foreground = false
    private var restoring = false
    private var bound = false
    private var dialog: AlertDialog? = null
    private var deadline = 0L
    private val timeout = Runnable { fail("TIMEOUT") }
    private val awaitUnlock = object : Runnable {
        override fun run() {
            if (closed) return
            if (SystemClock.elapsedRealtime() >= deadline) {
                fail("UNLOCK_TIMEOUT")
            } else if (GuardSetup.isUserUnlocked(this@NativeModePage)) {
                bindNative()
            } else {
                main.postDelayed(this, 1500)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "ENTRY_STARTED")
        deadline = SystemClock.elapsedRealtime() + 60_000
        main.post(awaitUnlock)
    }

    private fun bindNative() {
        // The target service is not direct-boot-aware. Probe it only after unlock.
        if (!CoocaaMode.available(this)) {
            fail("UNSUPPORTED", R.string.coocaa_mode_unavailable)
            return
        }
        AerialSettings.init(this)
        Restricted.init(this)
        bound = runCatching {
            bindService(CoocaaMode.bindIntent(), this, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
        if (!bound) fail("BIND_FAILED") else main.postDelayed(timeout, 15_000)
    }

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        if (closed) return
        main.removeCallbacks(timeout)
        val setup = this is CoocaaModeSetupActivity
        val marker = intent.getStringExtra(CoocaaMode.MARKER) == "1"
        async({ active ->
            val client = CoocaaMode.Client(service, packageName)
            client to client.ready(active)
        }) { (client, state) ->
            if (setup) {
                when {
                    state.canSelect(packageName) -> confirm(R.string.coocaa_mode_select_confirm) {
                        async({ active -> client.select(state.current, active) }) {
                            if (it) {
                                Log.i(TAG, "SELECT_REQUESTED")
                                finish() // The firmware launches a new entry with its selection marker.
                            } else fail("SELECT_REJECTED")
                        }
                    }
                    state.isOwn(packageName) -> confirm(R.string.coocaa_mode_restore_confirm) {
                        restoring = true
                        // NormalMode opens its own activity. Allow only the readback to finish
                        // after our page loses focus, never a queued write or foreground launch.
                        async({ live -> client.restore({ live() && foreground }, live) }) {
                            if (it) {
                                Log.i(TAG, "NORMAL_CURRENT_CONFIRMED")
                                Toast.makeText(this, R.string.coocaa_mode_restore_check, Toast.LENGTH_LONG).show()
                                finish()
                            } else fail("RESTORE_UNCONFIRMED")
                        }
                    }
                    else -> fail("UNRECOGNIZED_MODE")
                }
            } else {
                when (CoocaaMode.entryAction(state, packageName, marker)) {
                    CoocaaMode.EntryAction.OPEN -> openAerial()
                    // The exported Activity can receive an externally constructed Intent. A marker
                    // alone is not authorization to change the user's selected mode.
                    CoocaaMode.EntryAction.CONFIRM -> confirm(R.string.coocaa_mode_enter_confirm) {
                        async({ active -> client.enter(componentName, state.current, active) }) {
                            if (it) {
                                Log.i(TAG, "NATIVE_ACCEPTED")
                                openAerial()
                            } else fail("ENTER_UNCONFIRMED")
                        }
                    }
                    CoocaaMode.EntryAction.IGNORE -> {
                        Log.i(TAG, "NO_ACTIVE_MODE")
                        finish()
                    }
                }
            }
        }
    }

    private fun confirm(message: Int, accept: () -> Unit) {
        if (closed || isFinishing) return
        if (Restricted.active || AerialSettings.locked) {
            fail("SETTINGS_LOCKED")
            return
        }
        dialog?.dismiss()
        dialog = AlertDialog.Builder(this)
            .setTitle(R.string.coocaa_mode_title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (foreground && !closed && !isFinishing && !Restricted.active && !AerialSettings.locked) {
                    accept()
                } else finish()
            }
            .setOnCancelListener { finish() }
            .create()
        dialog?.show()
    }

    private fun <T> async(work: (() -> Boolean) -> T, done: (T) -> Unit) {
        if (closed || isFinishing) return
        val token = ++generation
        val verifyInBackground = restoring
        val active = { !closed && generation == token && (foreground || verifyInBackground) }
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 15_000)
        worker.execute {
            val result = runCatching { work(active) }
            main.post {
                if (!active() || isFinishing) return@post
                main.removeCallbacks(timeout)
                result.fold(done) { fail("TRANSACTION_FAILED") }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        foreground = true
    }

    override fun onPause() {
        foreground = false
        if (!restoring) {
            ++generation
            main.removeCallbacksAndMessages(null)
            finish()
        }
        super.onPause()
    }

    private fun openAerial() {
        if (!foreground || isFinishing) return
        Log.i(TAG, "CURRENT_CONFIRMED")
        // Native mode entry is also used by paths other than waking. Don't fabricate a boot/wake
        // extra here: the existing BootOpen logic remains separate from native mode restoration.
        if (runCatching { startActivity(MainActivity.bringBackIntent(this)) }.isSuccess) {
            Log.i(TAG, "AERIAL_REQUESTED")
            finish()
        } else fail("AERIAL_START_FAILED")
    }

    private fun fail(reason: String, message: Int = R.string.coocaa_mode_failed) {
        if (closed || isFinishing) return
        ++generation
        Log.w(TAG, reason)
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onServiceDisconnected(name: ComponentName) = fail("SERVICE_DISCONNECTED")

    override fun onDestroy() {
        closed = true
        ++generation
        main.removeCallbacksAndMessages(null)
        dialog?.dismiss()
        if (bound) runCatching { unbindService(this) }
        worker.shutdownNow()
        super.onDestroy()
    }

    private companion object { const val TAG = "AerialCoocaaMode" }
}
