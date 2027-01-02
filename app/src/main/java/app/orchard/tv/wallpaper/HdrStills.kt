package app.orchard.tv.wallpaper

import android.content.Context
import android.os.Build
import app.orchard.tv.dream.AerialDream
import app.orchard.tv.system.DiagLog
import app.orchard.tv.system.SystemScreensaver

/**
 * Whether decoding a still of the wallpaper's film now would take the TV out of Dolby Vision or HDR
 * while the screensaver plays in it. Hisense VIDAA_TV (MT9653, hisense_m7642_cn, Android 11, issue
 * #2200, the reporter's logs): the firmware's HDR state follows the last decoder opened, a software
 * one decoding to memory too. The H.264 key frame for Home's picture (FilmKeyFrame) put it back to
 * SDR (u32TmpHdrType 0x2 to 0x0) a moment after the screensaver's film had gone Dolby Vision, and the
 * film stayed grey. Home then comes back on the picture from before, with the film going on from
 * where the screensaver was (LiveWallpaper): gone on from that picture, as where a frame merely came
 * late, wallpaper and screensaver both went back to the same moment each time, the one picture made
 * in that process (the reporter's log on 2.41: 82175C1F at 129847 ms five times over).
 *
 * Only Hisense with MStar's Dolby Vision decoder; the reporter's H55E3A stays in Dolby Vision with it.
 */
object HdrStills {
    /** Home's own screensaver is up (MainActivity); the dream says so itself. */
    @Volatile var homeSaver = false

    private val followsLastDecoder by lazy {
        Build.MANUFACTURER.equals("Hisense", ignoreCase = true) && FilmKeyFrame.lists("OMX.MS.DOLBY_VISION")
    }

    @Volatile private var said = false

    /** Whether stills wait for the whole of the chosen screensaver on this TV: it leaves no picture of its own. */
    fun waitOut(context: Context): Boolean =
        mayBeHdr(Wallpapers.screensaver) { AerialFormats.forScreensaver(context, Wallpapers.selectedId == Wallpapers.LIVE) } &&
            followsLastDecoder

    fun shut(context: Context): Boolean {
        val shut = (homeSaver || AerialDream.showing || SystemScreensaver.dreamComing) && waitOut(context)
        if (shut && !said) DiagLog.i("wallpaper stills wait while the screensaver may play in HDR")
        said = shut
        return shut
    }

    /** What the owner's videos are in is not known before they play, so they count. */
    internal fun mayBeHdr(mode: ScreensaverMode, aerials: () -> AerialQuality): Boolean = when (mode) {
        ScreensaverMode.Videos -> true
        ScreensaverMode.Aerial -> aerials() == AerialQuality.DolbyVision
        else -> false
    }
}
