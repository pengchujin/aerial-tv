package app.orchard.tv.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * ContextCompat.registerReceiver, but not ending Aerial where a firmware loses the permission
 * AndroidX stands in for RECEIVER_NOT_EXPORTED with before Android 13
 * (app.orchard.tv.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION, signature level). The Unionman
 * UNT403HS3_GS_3 box (Hi3798MV320, Android 9) granted it at install and dropped it at every
 * reboot: ContextCompat threw SecurityException in MainActivity.onCreate and Aerial crashed on
 * each start (issue #1999, the reporter's logcat and packages.xml). There the receiver is
 * registered without it, as every receiver was before Android 13.
 */
object Receivers {
    fun register(context: Context, receiver: BroadcastReceiver, filter: IntentFilter, flags: Int): Intent? = try {
        ContextCompat.registerReceiver(context, receiver, filter, flags)
    } catch (e: SecurityException) {
        if (Build.VERSION.SDK_INT >= 33) throw e
        Log.w("AerialReceivers", "receiver permission missing; registered without it", e)
        if (!loggedMissing) {
            loggedMissing = true
            DiagLog.i("receivers: ${e.message}; registered without it")
        }
        @Suppress("UnspecifiedRegisterReceiverFlag")
        context.registerReceiver(receiver, filter)
    }

    @Volatile private var loggedMissing = false
}
