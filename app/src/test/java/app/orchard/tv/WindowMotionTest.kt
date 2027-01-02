package app.orchard.tv

import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.animation.AnimationUtils
import android.view.animation.Transformation
import app.orchard.tv.settings.AerialSettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 30, 34])
class WindowMotionTest {
    private class Host : ContextWrapper(RuntimeEnvironment.getApplication()) {
        val starts = mutableListOf<Bundle>()
        var reject = false
        override fun startActivity(intent: Intent, options: Bundle?) {
            if (reject) throw IllegalArgumentException("Unsupported animation")
            starts.add(requireNotNull(options))
        }
    }

    @Test fun optsInAndFallsBackWhenTheSystemDisablesOrRejectsMotion() {
        val host = Host()
        AerialSettings.init(host)
        assertFalse(AerialSettings.pairedMotion)
        assertFalse(WindowMotion.tryStart(host, Intent(), returning = false))
        AerialSettings.choosePairedMotion(true)
        assertTrue(WindowMotion.tryStart(host, Intent(), returning = false))
        assertTrue(WindowMotion.tryStart(host, Intent(), returning = true))
        host.reject = true
        assertFalse(WindowMotion.tryStart(host, Intent(), returning = true))
        host.reject = false
        Settings.Global.putFloat(host.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 0f)
        assertFalse(WindowMotion.tryStart(host, Intent(), returning = false))
        assertEquals(2, host.starts.size)
    }

    @Test @Config(sdk = [27]) fun legacyHomeHoldAndScaleUpKeepTheirOriginalOptions() {
        val host = Host()
        AerialSettings.init(host)
        AerialSettings.choosePairedMotion(true)
        assertFalse(WindowMotion.tryStart(host, Intent(), returning = true))
        assertFalse(WindowMotion.tryStart(host, Intent(), returning = false))
        assertTrue(host.starts.isEmpty())
    }

    private fun sample(id: Int, start: Float, end: Float, a0: Float, a1: Float): List<Float> {
        val animation = AnimationUtils.loadAnimation(RuntimeEnvironment.getApplication(), id)
        animation.initialize(1920, 1080, 1920, 1080)
        assertEquals(320L, animation.computeDurationHint())
        animation.startTime = 1000L
        var previous = start
        var opacity = a0
        return (0..320).map { ms ->
            val tr = Transformation()
            animation.getTransformation(1000L + ms, tr)
            val matrix = FloatArray(9).also { tr.matrix.getValues(it) }
            val scale = matrix[0]
            assertEquals(scale, matrix[4], 0.00001f)
            assertEquals(960f, 960f * scale + matrix[2], 0.01f)
            assertEquals(540f, 540f * scale + matrix[5], 0.01f)
            assertTrue((scale - previous) * (end - start) >= -0.000001f)
            assertTrue((tr.alpha - opacity) * (a1 - a0) >= -0.000001f)
            if (a0 == a1) assertEquals(1f, tr.alpha, 0f)
            if (ms == 0 || ms == 320) {
                assertEquals(if (ms == 0) start else end, scale, 0.0001f)
                assertEquals(if (ms == 0) a0 else a1, tr.alpha, 0.0001f)
            }
            previous = scale
            opacity = tr.alpha
            opacity
        }
    }

    @Test fun desktopStaysOpaqueAndCentered() {
        sample(R.anim.paired_home_enter, 1.018f, 1f, 1f, 1f)
        sample(R.anim.paired_home_exit, 1f, 1.018f, 1f, 1f)
    }

    @Test fun appFadesAreTimeReversalsWithoutAnAbruptCut() {
        val enter = sample(R.anim.paired_app_enter, .92f, 1f, 0f, 1f)
        val exit = sample(R.anim.paired_app_exit, 1f, .92f, 1f, 0f)
        for (ms in 0..320) {
            assertEquals(enter[ms], exit[320 - ms], .002f)
            if (ms >= 17) assertTrue(exit[ms - 17] - exit[ms] < .12f)
        }
    }
}
