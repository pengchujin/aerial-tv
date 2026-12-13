package app.orchard.tv.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HisenseArcVolumeTest {
    class Audio(var output: Int) { fun getAudioOutputDevice(): Int = output }
    class BrokenAudio { fun getAudioOutputDevice(): Int = error("Service disconnected") }

    @Test fun routeSwitchesBetweenArcAndSpeakers() {
        val audio = Audio(2)
        assertEquals(true, HisenseArcVolume.readRoute(audio, 2, 0))
        audio.output = 0
        assertEquals(false, HisenseArcVolume.readRoute(audio, 2, 0))
        audio.output = 2
        assertEquals(true, HisenseArcVolume.readRoute(audio, 2, 0))
    }

    @Test fun usesTheFirmwareArcEnum() {
        assertEquals(true, HisenseArcVolume.readRoute(Audio(9), 9, 42))
        assertNull(HisenseArcVolume.readRoute(Audio(2), 9, 42))
    }

    @Test fun unknownOutputsLeaveExistingDetectionInCharge() {
        assertNull(HisenseArcVolume.readRoute(Audio(-1), 2, 0))
        assertNull(HisenseArcVolume.readRoute(Audio(3), 2, 0))
    }

    @Test fun missingOrFailedApiLeavesExistingDetectionInCharge() {
        assertNull(HisenseArcVolume.readRoute(Any(), 2, 0))
        assertNull(HisenseArcVolume.readRoute(BrokenAudio(), 2, 0))
    }
}
