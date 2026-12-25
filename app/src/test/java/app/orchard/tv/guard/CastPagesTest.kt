package app.orchard.tv.guard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CastPagesTest {
    private val xiaomi = "com.xiaomi.mitv.smartshare"

    /** The player a phone's picture comes up on, not the receiver's own menu (#2120). */
    @Test fun onlyThePlayers() {
        assertTrue(CastPages.isPage(xiaomi, "$xiaomi.mairplay.AirPlayerActivity"))
        assertFalse(CastPages.isPage(xiaomi, "$xiaomi.MainActivity"))
        assertFalse(CastPages.isPage("com.example", "$xiaomi.mairplay.AirPlayerActivity"))
        assertFalse(CastPages.isPage(xiaomi, null))
        assertFalse(CastPages.isPage(null, null))
        assertTrue(CastPages.isReceiver(xiaomi))
        assertFalse(CastPages.isReceiver("com.example"))
    }
}
