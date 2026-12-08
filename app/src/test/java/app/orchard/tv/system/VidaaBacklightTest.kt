package app.orchard.tv.system

import android.content.ComponentName
import android.content.Context
import android.os.Binder
import android.os.Looper
import android.os.Parcel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * The VIDAA backlight against stand-ins for Hisense's two services, speaking the transactions the
 * H43E3A's owner measured (see VidaaBacklight): the level is read on the current source, a write
 * outside the user backlight mode selects that mode first, and the scale is the panel's 0..30.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class VidaaBacklightTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val delta = 0.0001f

    /** ConfigurationService: (source, option) -> int value, recording every set. */
    private class FakeConfiguration : Binder() {
        val values = mutableMapOf<Pair<Int, Int>, Int>()
        val sets = mutableListOf<Triple<Int, Int, Int>>()

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jamdeo.tv.service.IConfigurationRemoteService")
            val source = data.readInt()
            val option = data.readInt()
            assertEquals(1, data.readInt())
            reply!!.writeNoException()
            when (code) {
                1 -> {
                    assertEquals(1, data.readInt())
                    val value = data.readInt()
                    // The middleware's own limits: 0..30, and only in the user mode (0).
                    val ok = option != 0x03000017 || (value in 0..30 && values[source to 0x03000016] == 0)
                    if (ok) values[source to option] = value
                    sets += Triple(source, option, value)
                    reply.writeInt(if (ok) 1 else 0)
                }
                2 -> {
                    val value = values[source to option]
                    if (value == null) reply.writeInt(0) else { reply.writeInt(1); reply.writeInt(1); reply.writeInt(value) }
                }
                else -> return false
            }
            return true
        }
    }

    private class FakeSource(var current: Int) : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            data.enforceInterface("com.jamdeo.tv.service.ISourceRemoteService")
            reply!!.writeNoException()
            when (code) {
                2 -> reply.writeInt(current)
                1 -> { current = data.readInt(); reply.writeInt(1) }
                else -> return false
            }
            return true
        }
    }

    @After fun restore() {
        VidaaBacklight.middleware = File("/system/lib/hsmwlibs/libhs_dtv_middleware.so")
    }

    @Test fun noMiddlewareNoSlider() {
        VidaaBacklight.middleware = File("/nonexistent/libhs_dtv_middleware.so")
        assertNull(VidaaBacklight.level(context))
    }

    @Test fun readsAndWritesThePanelsOwnLevel() {
        val lib = File.createTempFile("libhs_dtv_middleware", ".so").apply { deleteOnExit() }
        VidaaBacklight.middleware = lib
        val configuration = FakeConfiguration().apply {
            values[2562 to 0x03000016] = 3 // a preset mode
            values[2562 to 0x03000017] = 25
        }
        val source = FakeSource(2562)
        val pm = shadowOf(context.packageManager)
        val app = shadowOf(RuntimeEnvironment.getApplication())
        for ((name, binder) in listOf("ConfigurationService" to configuration, "SourceService" to source)) {
            val component = ComponentName("com.jamdeo.tv.service", "com.jamdeo.tv.service.$name")
            pm.addServiceIfNotPresent(component).exported = true
            app.setComponentNameAndServiceForBindServiceForIntent(android.content.Intent().setComponent(component), component, binder)
        }
        VidaaBacklight.warm(context)
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(25 / 30f, VidaaBacklight.level(context)!!, delta)
        assertTrue(VidaaBacklight.active)
        assertEquals(30, Brightness.notches(context))

        assertTrue(VidaaBacklight.setLevel(context, VidaaBacklight.step(25 / 30f, 1)))
        assertEquals(
            listOf(Triple(2562, 0x03000016, 0), Triple(2562, 0x03000017, 26)),
            configuration.sets,
        )
        // Already in the user mode: the next write is the level alone.
        configuration.sets.clear()
        assertTrue(VidaaBacklight.setLevel(context, 1f))
        assertEquals(listOf(Triple(2562, 0x03000017, 30)), configuration.sets)
        assertEquals(1f, VidaaBacklight.level(context)!!, delta)
    }

    @Test fun oneStepIsOneOfThirtyOneNotches() {
        assertEquals(11 / 30f, VidaaBacklight.step(10 / 30f, 1), delta)
        assertEquals(9 / 30f, VidaaBacklight.step(10 / 30f, -1), delta)
        assertEquals(0f, VidaaBacklight.step(0f, -1), delta)
        assertEquals(1f, VidaaBacklight.step(1f, 1), delta)
    }
}
