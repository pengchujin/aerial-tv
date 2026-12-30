package app.orchard.tv.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class MstarSourcesTest {
    private val names = listOf("VGA", "ATV", "CVBS", "CVBS2", "CVBS_MAX", "HDMI", "HDMI2", "HDMI_MAX", "DTV", "STORAGE", "NONE")
        .map { "E_INPUT_SOURCE_$it" }
    private fun at(vararg ports: String) = ports.map { names.indexOf("E_INPUT_SOURCE_$it") }.toIntArray()
    private fun ids(listed: IntArray, profile: List<String> = emptyList()) =
        MstarSources.sourcesOf(names, listed, profile, null).map { it.id }

    /** Coocaa 5S21 lists VGA, which it has not, and never HDMI (#2171). */
    @Test fun theProfilesPortsReplaceTheFirmwaresList() {
        val sources = MstarSources.sourcesOf(
            names, at("CVBS", "ATV", "VGA"), listOf("HDMI", "HDMI2", "CVBS", "ATV", "DTV"),
            BooleanArray(names.size) { it == names.indexOf("E_INPUT_SOURCE_HDMI2") },
        )
        assertEquals(setOf("HDMI 1", "HDMI 2", "AV", "ATV", "DTV"), sources.map { it.label }.toSet())
        assertEquals(listOf("HDMI 1", "HDMI 2"), sources.take(2).map { it.label })
        assertEquals(listOf("mstar:HDMI2"), sources.filter { it.connected }.map { it.id })
    }

    @Test fun aListWithoutHdmiIsNotShown() {
        assertTrue(ids(at("CVBS", "ATV", "VGA")).isEmpty())
        assertTrue(ids(intArrayOf()).isEmpty())
    }

    @Test fun aListWithHdmiIsShownWithoutPlaceholders() {
        assertEquals(setOf("mstar:HDMI", "mstar:CVBS2"), ids(at("HDMI", "HDMI", "HDMI_MAX", "CVBS2", "STORAGE", "NONE") + 99).toSet())
    }
}
