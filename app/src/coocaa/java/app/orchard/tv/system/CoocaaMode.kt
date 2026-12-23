package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import app.orchard.tv.BuildConfig

/**
 * Narrow, opt-in adapter for the Coocaa multi-mode service on 8N32_S81.
 * The registered entry is an Activity, not a HOME replacement or a resident process.
 * The protocol is vendor-specific; never guess transaction IDs on another firmware.
 */
internal object CoocaaMode {
    const val MODE = "OrchardAerialMode"
    const val MARKER = "app.orchard.tv.NATIVE_MODE_SELECTED"
    private const val ENTRY = "app.orchard.tv.system.CoocaaModeActivity"
    private const val DESCRIPTOR = "com.coocaa.os.multimodel.IMultiModelManagerAidl"
    private const val SERVICE_VERSION = "1.7.70(rel_2506031349)"
    private val service get() = ComponentName(
        "com.coocaa.os.ccosservice", "com.coocaa.os.multimodel.service.MultiModelService",
    )

    fun available(context: Context): Boolean {
        if (Build.VERSION.SDK_INT != 26 ||
            !Build.MODEL.equals("8N32_S81", ignoreCase = true)) return false
        val pm = context.packageManager
        return runCatching {
            val info = pm.getServiceInfo(service, 0)
            val version = pm.getPackageInfo(service.packageName, 0).versionName
            val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            info.exported && info.enabled && info.applicationInfo.enabled &&
                (info.applicationInfo.flags and systemFlags) != 0 &&
                version?.removePrefix("V") == SERVICE_VERSION &&
                (info.permission == null ||
                    pm.checkPermission(info.permission, context.packageName) == PackageManager.PERMISSION_GRANTED)
        }.getOrDefault(false)
    }

    fun bindIntent(): Intent = Intent("com.coocaa.os.multimodel.NOTIFY").setComponent(service)

    data class Mode(val name: String?, val pkg: String?, val cls: String?, val locked: Boolean)

    private val normal = Mode("NormalMode", "com.tianci.movieplatform", "com.coocaa.homepage.vast.HomePageActivity", false)
    fun own(pkg: String) = Mode(MODE, pkg, ENTRY, false)

    private val paired = BuildConfig.COOCAA_PEER.split('|').takeIf { it.size == 3 }?.let {
        Mode(it[0], it[1], it[2], false)
    }

    data class State(val list: List<Mode>, val current: Mode?, val default: Mode?) {
        fun valid(pkg: String): Boolean =
            default == normal && list.count { it.name == normal.name } == 1 &&
                list.count { it.name == MODE } == 1 && normal in list && own(pkg) in list
        fun isNormal(pkg: String) = valid(pkg) && current == normal
        fun isOwn(pkg: String) = valid(pkg) && current == own(pkg)

        fun canSelect(pkg: String, peer: Mode? = paired): Boolean {
            if (isNormal(pkg)) return true
            return peer != null && !peer.locked && current == peer && valid(pkg) &&
                list.singleOrNull { it.name == peer.name } == peer &&
                peer.name != MODE && peer.name != normal.name && peer.pkg != pkg
        }

        fun accepts(pkg: String, source: Mode?, persisted: Saved): Boolean =
            current == source && canSelect(pkg) &&
                if (current == normal) persisted.cleared() else persisted.matches(source)

        // The service initializes the model list on an executor. Retry incomplete read-only
        // snapshots for a bounded period. A foreign selection always ends the attempt.
        fun initializing(pkg: String): Boolean {
            if (current != null && current != normal && current != own(pkg) && current != paired) return false
            if (default != null && default != normal) return false
            return list.isEmpty() || current == null || default == null
        }
    }

    enum class EntryAction { OPEN, CONFIRM, IGNORE }
    fun entryAction(state: State, pkg: String, marker: Boolean): EntryAction = when {
        state.isOwn(pkg) -> EntryAction.OPEN
        marker && state.canSelect(pkg) -> EntryAction.CONFIRM
        else -> EntryAction.IGNORE
    }

    // The controller changes its in-memory mode before the asynchronous property write.
    // Missing read access never counts as a successful restore.
    data class Saved(val pkg: String?, val cls: String?, val name: String?) {
        fun cleared() = pkg == "" && cls == "" && name == ""
        fun matches(source: Mode?) = source != null && pkg != null && cls != null && name != null &&
            pkg == source.pkg && cls == source.cls && name == source.name
        fun matches(owner: String) = pkg == owner && cls == ENTRY && name == MODE
    }

    private fun saved() = Saved(
        CoocaaHome.property("persist.service.model.pkg"),
        CoocaaHome.property("persist.service.model.cls"),
        CoocaaHome.property("persist.service.model.name"),
    )

    internal class Client(private val binder: IBinder, private val pkg: String) {
        init { check(binder.interfaceDescriptor == DESCRIPTOR) }

        private inline fun <T> call(code: Int, send: (Parcel) -> Unit = {}, read: (Parcel) -> T): T {
            val request = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                request.writeInterfaceToken(DESCRIPTOR)
                send(request)
                check(binder.transact(code, request, reply, 0))
                reply.readException()
                return read(reply)
            } finally {
                reply.recycle()
                request.recycle()
            }
        }

        private fun readMode(p: Parcel): Mode {
            val name = p.readString()
            p.readString() // Localized label is not an identity.
            val packageName = p.readString()
            val className = p.readString()
            p.readBundle()
            return Mode(name, packageName, className, p.readByte().toInt() != 0)
        }

        private fun nullableMode(p: Parcel): Mode? = when (p.readInt()) {
            0 -> null
            1 -> readMode(p)
            else -> error("Invalid mode presence flag")
        }

        fun state(): State {
            val modes = call(4) { p ->
                val count = p.readInt()
                check(count in -1..100)
                List(count.coerceAtLeast(0)) { nullableMode(p) }.filterNotNull()
            }
            val default = call(6, read = ::nullableMode)
            val current = call(5, read = ::nullableMode)
            return State(modes, current, default)
        }

        fun ready(active: () -> Boolean): State {
            var snapshot = state()
            repeat(16) {
                if (!snapshot.initializing(pkg) || !active()) return snapshot
                Thread.sleep(250)
                snapshot = state()
            }
            return snapshot
        }

        // Wait for two matching samples. Never issue another switch to resolve a mismatch.
        private fun verify(entering: Boolean, source: Mode?, active: () -> Boolean): Boolean {
            var matches = 0
            repeat(24) {
                if (!active()) return false
                val snapshot = state()
                val persisted = saved()
                val ours = snapshot.isOwn(pkg)
                val original = snapshot.isNormal(pkg)
                if (!ours && !original && !(entering && snapshot.current == source && snapshot.canSelect(pkg))) return false
                val matched = if (entering) ours && persisted.matches(pkg)
                              else original && persisted.cleared()
                matches = if (matched) matches + 1 else 0
                if (matches == 2) return true
                Thread.sleep(250)
            }
            return false
        }

        // All writes use the native switching/entry protocol, and recheck state immediately before
        // the transaction. The user must still be leaving the mode shown at confirmation.
        fun select(source: Mode?, stillActive: () -> Boolean): Boolean {
            if (!state().accepts(pkg, source, saved()) || !stillActive()) return false
            return call(8, { it.writeString(MODE) }) { it.readString() } == "TYPE_SWITCH_SUCCESS"
        }

        fun enter(component: ComponentName, source: Mode?, stillActive: () -> Boolean): Boolean {
            if (component != ComponentName(pkg, ENTRY) ||
                !state().accepts(pkg, source, saved()) || !stillActive()) return false
            return call(1, {
                it.writeInt(1)
                component.writeToParcel(it, 0)
                it.writeString(MODE)
            }) { it.readInt() == 1 } && verify(true, source, stillActive)
        }

        fun restore(stillActive: () -> Boolean, canVerify: () -> Boolean): Boolean {
            // Require a positive read before interpreting empty values after the switch.
            if (!state().isOwn(pkg) || !saved().matches(pkg) || !stillActive()) return false
            val result = call(8, { it.writeString(normal.name) }) { it.readString() }
            return result == "TYPE_SWITCH_SUCCESS" && verify(false, null, canVerify)
        }
    }
}
