package app.orchard.tv.wallpaper

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HdrStillsTest {
    /** Only a screensaver that may play in HDR keeps stills from being decoded (#2200). */
    @Test fun screensaversInHdr() {
        assertTrue(HdrStills.mayBeHdr(ScreensaverMode.Videos) { AerialQuality.Hd })
        assertTrue(HdrStills.mayBeHdr(ScreensaverMode.Aerial) { AerialQuality.DolbyVision })
        assertFalse(HdrStills.mayBeHdr(ScreensaverMode.Aerial) { AerialQuality.Uhd })
        assertFalse(HdrStills.mayBeHdr(ScreensaverMode.Photos) { AerialQuality.DolbyVision })
        assertFalse(HdrStills.mayBeHdr(ScreensaverMode.Clock) { AerialQuality.DolbyVision })
    }
}
