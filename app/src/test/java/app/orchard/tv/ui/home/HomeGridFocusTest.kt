package app.orchard.tv.ui.home

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeGridFocusTest {
    @Test
    fun horizontalFocusMovesAcrossRowsAndWrapsAtGridEnds() {
        val targets = (0 until 10).map { homeGridFocusTargets(it, itemCount = 10, columns = 4) }

        assertEquals(HomeGridFocusTargets(left = 9, right = 1), targets[0])
        assertEquals(HomeGridFocusTargets(left = 2, right = 4), targets[3])
        assertEquals(HomeGridFocusTargets(left = 3, right = 5), targets[4])
        assertEquals(HomeGridFocusTargets(left = 6, right = 8), targets[7])
        assertEquals(HomeGridFocusTargets(left = 8, right = 0), targets[9])
    }

    @Test
    fun partialLastRowWrapsFromItsLastTileToTheFirstTile() {
        assertEquals(
            HomeGridFocusTargets(left = 4, right = 0),
            homeGridFocusTargets(index = 5, itemCount = 6, columns = 4),
        )
    }

    @Test
    fun aSingleTileKeepsFocusOnItself() {
        assertEquals(
            HomeGridFocusTargets(left = 0, right = 0),
            homeGridFocusTargets(index = 0, itemCount = 1, columns = 4),
        )
    }
}
