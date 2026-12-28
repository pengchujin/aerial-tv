package app.orchard.tv.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StandInTest {
    private val patchWall = listOf(
        "com.mitv.tvhome.MainActivity",
        "com.mitv.tvhome.ErrorActivity",
        "com.mitv.videoplayer.VideoPlayerActivity",
        "com.mitv.tvhome.SearchActivity",
    )

    @Test
    fun userModeFallsToMainActivity() {
        assertEquals("com.mitv.tvhome.MainActivity", StandIn.pick("com.mitv.tvhome.MainActivityUserMode", patchWall))
    }

    @Test
    fun noRelatedEntryMeansNone() {
        assertNull(StandIn.pick("com.mitv.tvhome.HomeActivity", patchWall))
    }

    @Test
    fun theBlockedEntryItselfIsNotTaken() {
        assertNull(StandIn.pick("com.mitv.tvhome.MainActivity", listOf("com.mitv.tvhome.MainActivity")))
    }

    @Test
    fun aBundledAppsWelcomePageIsNotPatchWall() {
        val homes = listOf("com.mitv.tvhome.MainActivityUserMode")
        // MiTV-ANTL0's TV entry (issue #2157).
        assertTrue(StandIn.foreign("com.dangbei.dbmusic.model.welcome.ui.WelcomeActivity", "com.mitv.tvhome", homes))
        // MiTV-MFTR0's entry is the Home itself; its other pages are its own.
        assertFalse(StandIn.foreign("com.mitv.tvhome.MainActivityUserMode", "com.mitv.tvhome", homes))
        assertFalse(StandIn.foreign("com.mitv.tvhome.MainActivity", "com.mitv.tvhome", homes))
        // No Home known: the entry is all there is.
        assertFalse(StandIn.foreign("com.dangbei.dbmusic.model.welcome.ui.WelcomeActivity", "com.mitv.tvhome", emptyList()))
    }

    @Test
    fun theClosestNameWins() {
        assertEquals(
            "a.MainActivityUser",
            StandIn.pick("a.MainActivityUserMode", listOf("a.Main", "a.MainActivityUser", "a.MainActivity")),
        )
    }
}
