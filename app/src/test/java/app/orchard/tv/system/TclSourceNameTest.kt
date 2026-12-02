package app.orchard.tv.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Issue #1878: TCL's player on BeyondTV4 switches by the middleware's input name (`targetSource`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TclSourceNameTest {
    @Test fun namesTheReporterSwitchedWith() {
        assertEquals("HDMI1", SystemProbe.tclSourceName(SourceKind.Hdmi, "HDMI 1"))
        assertEquals("HDMI2", SystemProbe.tclSourceName(SourceKind.Hdmi, "HDMI2"))
        assertEquals("DTV", SystemProbe.tclSourceName(SourceKind.Tuner, "TV"))
        assertEquals("AV1", SystemProbe.tclSourceName(SourceKind.Av, "AV"))
    }

    @Test fun noNameWhereThereIsNone() {
        assertNull(SystemProbe.tclSourceName(SourceKind.Hdmi, "Game console"))
        assertNull(SystemProbe.tclSourceName(SourceKind.Other, "Google Play 電影"))
    }
}
