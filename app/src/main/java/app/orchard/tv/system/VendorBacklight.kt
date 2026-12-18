package app.orchard.tv.system

import android.util.Log
import java.lang.reflect.Method

/**
 * The panel backlight through the TV middleware's own Java API on the boot class path, for TVs whose
 * profile says screen_brightness leaves the panel alone (DeviceProfile.ignoresScreenBrightness).
 * Only there: the same classes ship on many other TVs, where the existing paths are the ones that
 * were tried. Looked up once per process; a TV without either class pays one Class.forName each.
 * Shared with Lite (lite/build.gradle.kts copies it): plain reflection, nothing past Android 4.0.
 *
 * - HiSilicon HiMW: `com.hisilicon.android.tvapi.HitvManager.getInstance().getPicture()`,
 *   getBacklight() 0..100 and setBacklight(level, writeDb, execute) returning 0 on success — what
 *   the system's own brightness slider and its picture page call. Konka 9652 (kkm7642, ME柚OS,
 *   Android 9): the reporter's logcat shows both doing exactly this, and writing five different
 *   settings keys moved nothing (issue #2033). Not tried from an app on that TV yet.
 * - MStar tvapi: `com.mstar.android.tvapi.common.TvManager.getInstance().getPictureManager()`,
 *   setBacklight(0..100) and getBacklight() in the range getBacklightMinValue..MaxValue. Coocaa
 *   5S09_A3 (Tianci, MStar maserati, Android 6): from a plain unsigned process, setBacklight(40)
 *   dimmed the panel and read back 279 of 199..399, setBacklight(100) read back 399 (issue #2021,
 *   the reporter's test). The runtime class takes an int (its service stub a byte).
 */
internal object VendorBacklight {
    private interface Backend {
        fun read(): Int?
        fun write(percent: Int): Boolean
    }

    private class Hitv(private val picture: Any, private val get: Method, private val set: Method) : Backend {
        override fun read(): Int? = (get.invoke(picture) as? Int)?.takeIf { it in 0..100 }
        override fun write(percent: Int): Boolean = (set.invoke(picture, percent, true, true) as? Int) == 0
    }

    private class Mstar(
        private val manager: Any,
        private val get: Method,
        private val set: Method,
        private val min: Int,
        private val max: Int,
    ) : Backend {
        override fun read(): Int? {
            val raw = get.invoke(manager) as? Int ?: return null
            if (raw < min || raw > max) return null
            return Math.round((raw - min) * 100f / (max - min))
        }

        override fun write(percent: Int): Boolean {
            set.invoke(manager, percent)
            return true
        }
    }

    @Volatile private var looked = false
    private var backend: Backend? = null

    @Synchronized
    private fun backend(): Backend? {
        if (looked) return backend
        looked = true
        backend = runCatching { hitv() }.getOrNull() ?: runCatching { mstar() }.getOrNull()
        backend?.let { Log.i("AerialBrightness", "middleware backlight ${it.javaClass.simpleName}") }
        return backend
    }

    private fun hitv(): Backend? {
        val managerClass = Class.forName("com.hisilicon.android.tvapi.HitvManager")
        val manager = managerClass.getMethod("getInstance").invoke(null) ?: return null
        val picture = managerClass.getMethod("getPicture").invoke(manager) ?: return null
        val get = picture.javaClass.getMethod("getBacklight")
        val set = picture.javaClass.getMethod("setBacklight", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
        return Hitv(picture, get, set).takeIf { it.read() != null }
    }

    private fun mstar(): Backend? {
        val tvClass = Class.forName("com.mstar.android.tvapi.common.TvManager")
        if (mstarServiceMissing()) {
            Log.i("AerialBrightness", "MStar tvapi present, its service not published; not asked")
            return null
        }
        val tv = tvClass.getMethod("getInstance").invoke(null) ?: return null
        val manager = tvClass.getMethod("getPictureManager").invoke(tv) ?: return null
        val c = manager.javaClass
        val min = c.getMethod("getBacklightMinValue").invoke(manager) as? Int ?: return null
        val max = c.getMethod("getBacklightMaxValue").invoke(manager) as? Int ?: return null
        if (max <= min) return null
        return Mstar(manager, c.getMethod("getBacklight"), c.getMethod("setBacklight", Int::class.javaPrimitiveType), min, max)
            .takeIf { it.read() != null }
    }

    /**
     * Whether the binder service TvManager's native setup waits for is surely not there. Asked
     * anyway, it waited 100 ms at a time for 16 s and then failed, holding this object's lock all
     * along (Coocaa 6S58_K6S, sky358_5s58, Android 6: com.mstar.android.jar on the class path, no
     * mstar.TvManager service; its list had TVService, mstar.miPWM, mstar.midisplay; issue #2021,
     * the reporter's logcat). Missing means no service named like it at all, so a firmware that
     * names it a little differently is still asked. Listing does not wait. False where the list
     * cannot be read, as before.
     */
    private fun mstarServiceMissing(): Boolean = runCatching {
        @Suppress("UNCHECKED_CAST")
        val names = Class.forName("android.os.ServiceManager").getMethod("listServices").invoke(null) as Array<String>
        names.none { it.contains("tvmanager", ignoreCase = true) }
    }.getOrDefault(false)

    /** The panel's backlight as 0..100, or null where neither middleware answers. */
    fun level(): Int? = runCatching { backend()?.read() }.getOrNull()

    /** Sets it, 1..100; false where it was not taken. */
    fun setLevel(percent: Int): Boolean = runCatching { backend()?.write(percent.coerceIn(1, 100)) }.getOrNull() == true
}
