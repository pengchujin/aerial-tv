package app.orchard.tv.guard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JmgoPlayerTest {
    @Test
    fun theInputPlayersAreLeftInFront() {
        assertTrue(HomeGuardService.isJmgoPlayer("com.jmgo.tv", "com.jmgo.tv.AmlogicTvActivity"))
        assertTrue(HomeGuardService.isJmgoPlayer("com.jmgo.tv", "com.jmgo.tv.TvActivity"))
    }

    @Test
    fun itsHomeAndOtherPackagesAreNot() {
        assertFalse(HomeGuardService.isJmgoPlayer("com.jmgo.tv", "com.jmgo.tv.MainActivity"))
        assertFalse(HomeGuardService.isJmgoPlayer("com.jmgo.launcher", "com.jmgo.os.home.HomeActivity"))
        assertFalse(HomeGuardService.isJmgoPlayer("com.example.tv", "com.example.tv.TvActivity"))
    }
}
