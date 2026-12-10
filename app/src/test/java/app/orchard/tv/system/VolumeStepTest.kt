package app.orchard.tv.system

import android.content.Context
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioManager

/**
 * Wanbo WPB81 (Hi3751V553, Android 9) rejects ADJUST_RAISE / ADJUST_LOWER with
 * IllegalArgumentException("Bad direction ±1"), which crashed Control Center at the first step
 * (issue #1955). The step falls back to setting the level, as for TCL's SecurityException.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], shadows = [VolumeStepTest.BadDirectionAudioManager::class])
class VolumeStepTest {
    @Implements(AudioManager::class)
    class BadDirectionAudioManager : ShadowAudioManager() {
        @Implementation
        override fun adjustStreamVolume(streamType: Int, direction: Int, flags: Int) {
            throw IllegalArgumentException("Bad direction $direction")
        }
    }

    private val context: Context = RuntimeEnvironment.getApplication()
    private val am = context.getSystemService(AudioManager::class.java)

    @Test fun aRejectedDirectionSetsTheLevelInstead() {
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 5, 0)
        SystemProbe.adjustVolume(context, -1)
        assertEquals(4, am.getStreamVolume(AudioManager.STREAM_MUSIC))
        SystemProbe.adjustVolume(context, 1)
        SystemProbe.adjustVolume(context, 1)
        assertEquals(6, am.getStreamVolume(AudioManager.STREAM_MUSIC))
    }
}
