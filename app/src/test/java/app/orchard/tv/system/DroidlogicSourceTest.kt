package app.orchard.tv.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Issue #1906: Mi TV 4's droidlogic HDMI inputs go by the firmware's own hdmiN_order. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DroidlogicSourceTest {
    private val hdmi1 = "com.droidlogic.tvinput/.services.Hdmi1InputService/HW5"
    private val hdmi3 = "com.droidlogic.tvinput/.services.Hdmi3InputService/HW7"

    @Test fun theReportersBoard() {
        // 22.10.20.3354: hdmi1_order 23, and source 23 is the port with the picture.
        assertEquals(23, SystemProbe.droidlogicSource(hdmi1, "HDMI1") { if (it == 1) "23" else null })
    }

    @Test fun boardsTheOtherWayRound() {
        // 20.3.9 / 22.8.15: hdmi1_order 25 (panel HDMI 3); HW7 is panel HDMI 1.
        val order = mapOf(1 to "25", 2 to "24", 3 to "23")
        assertEquals(25, SystemProbe.droidlogicSource(hdmi1, "HDMI1") { order[it] })
        assertEquals(23, SystemProbe.droidlogicSource(hdmi3, "HDMI3") { order[it] })
    }

    @Test fun nothingWithoutAnOrderOrOutsideDroidlogic() {
        assertNull(SystemProbe.droidlogicSource(hdmi1, "HDMI1") { null })
        assertNull(SystemProbe.droidlogicSource(hdmi1, "HDMI1") { " " })
        assertNull(SystemProbe.droidlogicSource(hdmi1, "HDMI1") { "9" })
        assertNull(SystemProbe.droidlogicSource(hdmi1, "Playback_1") { "23" })
        assertNull(SystemProbe.droidlogicSource("com.mediatek.tvinput/.hdmi.HDMIInputService/HW5", "HDMI 1") { "23" })
        // A CEC device's child input has no HW id; its port's is the one that opens.
        assertNull(SystemProbe.droidlogicSource("com.droidlogic.tvinput/.services.Hdmi1InputService/HDMI100004", "HDMI1") { "23" })
    }
}
