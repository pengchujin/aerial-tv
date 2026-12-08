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
}
