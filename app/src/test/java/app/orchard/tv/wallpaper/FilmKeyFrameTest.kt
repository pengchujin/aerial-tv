package app.orchard.tv.wallpaper

import org.junit.Assert.assertEquals
import org.junit.Test

class FilmKeyFrameTest {
    private val avc = "video/avc"

    @Test fun knownNamesFirstWhereListed() {
        val listed = mapOf(
            "OMX.google.h264.decoder" to setOf(avc),
            "OMX.amlogic.avc.decoder.awesome" to setOf(avc),
        )
        assertEquals(listOf("OMX.google.h264.decoder"), FilmKeyFrame.softwareDecoders(avc, listed))
    }

    /** Letv X4-50, Android 6 (issue #1945): only Google's ffmpeg H.264 decoder. */
    @Test fun otherAospSoftwareDecodersForTheType() {
        val listed = mapOf(
            "OMX.MS.AVC.Decoder" to setOf(avc),
            "OMX.google.ffh264.decoder" to setOf(avc),
            "OMX.google.aac.decoder" to setOf("audio/mp4a-latm"),
        )
        assertEquals(listOf("OMX.google.ffh264.decoder"), FilmKeyFrame.softwareDecoders(avc, listed))
    }

    @Test fun nothingListedForTheType() =
        assertEquals(emptyList<String>(), FilmKeyFrame.softwareDecoders(avc, mapOf("OMX.MS.AVC.Decoder" to setOf(avc))))

    @Test fun unreadableListTriesTheKnownNames() =
        assertEquals(listOf("c2.android.avc.decoder", "OMX.google.h264.decoder"), FilmKeyFrame.softwareDecoders(avc, null))

    /** MiTV-MTEQ0 (issue #2132): 206 tries in 27 minutes, each reading the film first. */
    @Test fun threeMissesRunningPauseTheReading() {
        var now = 1_000L
        val pause = FilmKeyFrame.DecoderPause { now }
        pause.missed(); pause.missed()
        assertEquals(false, pause.active)
        pause.missed()
        assertEquals(true, pause.active)
        now += 10 * 60_000L
        assertEquals(false, pause.active)
    }

    @Test fun aDecoderFoundStartsTheCountAgain() {
        val pause = FilmKeyFrame.DecoderPause { 1_000L }
        pause.missed(); pause.missed(); pause.found(); pause.missed(); pause.missed()
        assertEquals(false, pause.active)
    }
}
