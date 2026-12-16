package app.orchard.tv.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** XGIMI's feature file telling a model without a light engine (issue #1822). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class XgimiLumensTest {
    @Test
    fun xk03uHidesLumens() {
        val ini = """
            "support_laser_device": "false",
            "hide_lumens_performance": "true",
            "support_eye_protect_brightness_mode": "true"
        """.trimIndent()
        assertTrue(SystemProbe.xgimiFeaturesHideLumens(ini))
    }

    @Test
    fun shownOrAbsentKeepsTheSlider() {
        assertFalse(SystemProbe.xgimiFeaturesHideLumens("\"hide_lumens_performance\": \"false\""))
        assertFalse(SystemProbe.xgimiFeaturesHideLumens("\"support_laser_device\": \"true\""))
        assertFalse(SystemProbe.xgimiFeaturesHideLumens(""))
    }
}
