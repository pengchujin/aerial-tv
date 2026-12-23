package app.orchard.tv.system

import android.view.KeyEvent.ACTION_DOWN
import android.view.KeyEvent.ACTION_UP
import android.view.KeyEvent.KEYCODE_DPAD_LEFT
import android.view.KeyEvent.KEYCODE_DPAD_RIGHT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LatePressTest {
    private val late = LatePress(holdMs = 400)

    /** One press of the log in issue #2091: down at 39092675, seen at 39093181. */
    @Test fun repeatsOfAPressThatCameLateAreDropped() {
        assertFalse(late.drops(ACTION_DOWN, KEYCODE_DPAD_RIGHT, 0, 39092675, 39093181))
        assertTrue(late.drops(ACTION_DOWN, KEYCODE_DPAD_RIGHT, 1, 39093179, 39093198))
        assertTrue(late.drops(ACTION_DOWN, KEYCODE_DPAD_RIGHT, 2, 39093230, 39093237))
        assertFalse(late.drops(ACTION_UP, KEYCODE_DPAD_RIGHT, 0, 39092742, 39093263))
        assertEquals(1, late.inARow)
    }

    @Test fun aLateKeyReallyHeldRepeatsAfterTheUsualWait() {
        late.drops(ACTION_DOWN, KEYCODE_DPAD_LEFT, 0, 1_000, 1_505)
        assertTrue(late.drops(ACTION_DOWN, KEYCODE_DPAD_LEFT, 5, 1_890, 1_900))
        assertFalse(late.drops(ACTION_DOWN, KEYCODE_DPAD_LEFT, 6, 1_940, 1_950))
    }

    @Test fun aPressInTimeKeepsItsRepeats() {
        late.drops(ACTION_DOWN, KEYCODE_DPAD_LEFT, 0, 1_000, 1_505)
        late.drops(ACTION_UP, KEYCODE_DPAD_LEFT, 0, 1_070, 1_580)
        assertFalse(late.drops(ACTION_DOWN, KEYCODE_DPAD_LEFT, 0, 3_000, 3_005))
        assertFalse(late.drops(ACTION_DOWN, KEYCODE_DPAD_LEFT, 1, 3_400, 3_405))
        assertEquals(0, late.inARow)
    }
}
