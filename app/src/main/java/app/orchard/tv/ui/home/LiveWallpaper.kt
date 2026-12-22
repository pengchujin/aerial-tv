package app.orchard.tv.ui.home

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Handler
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.orchard.tv.ui.components.FilmSlot
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.system.DiagLog
import app.orchard.tv.ui.theme.Motion
import app.orchard.tv.wallpaper.Aerial
import app.orchard.tv.wallpaper.AerialFormats
import app.orchard.tv.wallpaper.AerialQuality
import app.orchard.tv.wallpaper.AerialSet
import app.orchard.tv.wallpaper.AerialStream
import app.orchard.tv.wallpaper.Aerials
import app.orchard.tv.wallpaper.ScreensaverMode
import app.orchard.tv.wallpaper.Wallpapers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** How long Home sits still before the owner's videos start moving, unless set to keep moving. */
internal const val START_AFTER_MS = 10_000L

/** A stopped film keeps its player this long, so it moves on again without loading. */
internal const val KEEP_STOPPED_MS = 2 * 60 * 1000L

/**
 * Runs [letGo] the moment Aerial stops (an app, a dream or standby in front) and returns how many
 * times it let something go, a key for the film's LaunchedEffect so it starts again on Home.
 * LaunchedEffect(play) lets the player go only at the next recomposition, and none comes once the
 * activity is stopped (Compose pauses its frame clock): on TCL MT5879, with no frame between
 * onPause and onStop, the 4K film went on decoding behind Quark's player, which lost its hardware
 * decoder to it and stuttered in software; the film's error retry then took a decoder again.
 */
@Composable
internal fun rememberStops(letGo: () -> Boolean): Int {
    var stops by remember { mutableIntStateOf(0) }
    val letGoNow by rememberUpdatedState(letGo)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && letGoNow()) stops++
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return stops
}

/**
 * The film behind Home, for the screensaver that carries it on instead of starting its own
 * (HomeScreen): which film is showing, how far in, and stepping to the next or previous one.
 */
class LiveFilm {
    var film by mutableStateOf<Aerial?>(null); internal set
    internal var player: ExoPlayer? = null

    /**
     * Stopped on a frame that is not yet the wallpaper's picture, with the glass for it ready
     * (Wallpapers.useLiveFrost): the paused film is what shows, and the plate stands over it.
     */
    var stopped by mutableStateOf(false); internal set

    /** Playing on Home now, so in a few seconds it will be a few seconds on. */
    val moving: Boolean get() = player?.isPlaying == true

    /** The film has shown a frame since it was opened, so where it is now may be past the picture. */
    internal var moved = false
    val positionMs: Long get() = player?.currentPosition ?: 0L

    /** Adds a film after the one playing and goes to it; set by the player that has the film. */
    internal var insert: ((Aerial) -> Unit)? = null

    /**
     * The viewer's left and right in the screensaver carrying this film: right brings in a new
     * film (AerialSet.addNew), left goes back to one kept.
     */
    fun skip(context: android.content.Context, step: Int) {
        val p = player ?: return
        if (step < 0) p.seekToPreviousMediaItem() else insert?.invoke(AerialSet.addNew(context))
    }

    /** The film and the moment showing now, while a player has it. */
    fun spot(): Pair<String, Long>? = film?.id?.takeIf { player != null }?.let { it to positionMs }

    /**
     * Lets the decoder go, keeping the film and its place: these TVs have one 4K decoder, and a
     * screensaver of its own needs it (Xiaomi MiTV-MFTR0, TCL MT5879: a second film failed to open
     * beside the wallpaper's). The film plays again from here when Home asks for it.
     */
    fun letDecoderGo() {
        player?.run { pause(); stop() }
    }

    /** After [letDecoderGo], when nothing else came to need it: the film goes on. */
    fun goOn() {
        player?.run { if (playbackState == Player.STATE_IDLE) prepare(); play() }
    }

    companion object {
        /** Home's film, for MainActivity to hand the moment on to a screensaver it starts elsewhere. */
        var onHome: LiveFilm? = null
    }
}

/**
 * The aerial wallpaper (issue #216): Apple's film plays behind the tiles while Home is on the top
 * row (in two rows, either row: both are on the shelf, #810), keys and all; going down into the
 * grid stops it on the frame it was showing. That frame
 * becomes the wallpaper's picture (Wallpapers.useLiveFrame), so the glass plate, the grid's frosted
 * background and the next start all match what was on screen. The film starts again from that
 * frame (Wallpapers.liveSpot), even after its player has gone, so still and moving are one shot.
 *
 * The film sits in a SurfaceView under the window; [cover] is how far it shows through. While it
 * plays, HomeBackground draws neither the picture nor the plate, so Compose draws nothing full-screen
 * and the frame budget is the same as on a still Home. Kept to SDR even where the screensaver plays
 * Dolby Vision: a TV in Dolby Vision mode shows the tiles over it with Dolby's picture settings.
 */
@Composable
fun LiveWallpaper(
    moving: Boolean,
    /** False once the screensaver is up or Home is behind an app: the player's decoder goes at once. */
    keep: Boolean,
    cover: Animatable<Float, *>,
    /** The screensaver carries the film on: it keeps moving whatever the keys do. */
    hold: Boolean,
    /** Nothing over Home that blurs it: a stopped film may stand in for its picture. */
    standIn: Boolean,
    /** A panel is over Home (a menu, Control Center): what it opens on waits for it to be in. */
    panel: Boolean = false,
    /** A screensaver is up in another format than the film's (Dolby Vision chosen): the TV goes black between them. */
    otherFormatSaver: Boolean,
    /** When a key was last pressed (uptimeMillis): a slow copy of the stopped film waits for quiet. Read, not observed. */
    lastInputAt: () -> Long = { 0L },
    live: LiveFilm,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var surface by remember { mutableStateOf<SurfaceView?>(null) }
    // Frames are reaching the screen: the first one has been drawn and the film is not stopped.
    var showing by remember { mutableStateOf(false) }
    // The player's video decoder, and whether it has put out a frame since it was set up
    // (settleDecoder).
    var decoderName by remember { mutableStateOf<String?>(null) }
    var decoderHasFrame by remember { mutableStateOf(false) }
    val reader = remember { FilmFrames.load(context); FrameReader(context) }
    // Plays as soon as Home shows it, and keys do not stop it (Wallpapers.keepsMoving).
    val play = moving || hold
    val inSaver by rememberUpdatedState(hold && !moving)
    val keepNow by rememberUpdatedState(keep)
    val standInNow by rememberUpdatedState(standIn)
    val panelNow by rememberUpdatedState(panel)
    val otherFormatNow by rememberUpdatedState(otherFormatSaver)
    val lastInputNow by rememberUpdatedState(lastInputAt)
    // Back from a screensaver in another format: the TV goes black as it changes mode whatever
    // shows. The film goes on from the screensaver's film and moment (owner, 2026-10-29), on black:
    // the picture, from before the screensaver, would show another shot first.
    var fresh by remember { mutableStateOf(false) }
    // The same for Home's black: read once Home is back, after the film's start has used [fresh].
    var blackForFilm by remember { mutableStateOf(false) }
    // Let go into an app with no frame of that moment, on a TV where none can be had later either
    // (a slow PixelCopy, or the film's file stuck): the picture is whatever the film last stopped
    // on, a day old on Sony BRAVIA UR2 (MT5893, Android 9) with the film always moving, and Home
    // came back to it, then black, then the film (issue #941). Back on black then (owner,
    // 2026-10-29), 1-3 s each time on TCL MT5879 (issue #1238); now the frame is decoded behind the
    // app (catchUp), and where it is not in time the film goes on from the picture (goOnFromPicture).
    var pictureStale by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var preparation by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    var returning by remember { mutableStateOf<AerialReturn?>(null) }
    fun smoothReturn() = AerialSettings.smoothAerialReturn && surface != null && AerialFormats.forWallpaper(context) == AerialQuality.Hd

    fun release() {
        reader.close()
        // Let go somewhere past its picture with no frame taken (into an app, or the screensaver's
        // own films): the film goes on from there next time, and the picture catches up then.
        player?.takeIf { live.moved }?.let { p -> p.currentMediaItem?.mediaId?.let { Wallpapers.leaveLiveFilm(it, p.currentPosition) } }
        live.moved = false
        player?.release()
        player = null
        live.player = null
        live.insert = null
        live.film = null
        live.stopped = false
        showing = false
        ready = false
        decoderName = null
        decoderHasFrame = false
        Wallpapers.dropFilmFrost()
    }

    /**
     * Before the player is let go into an app: MStar's own video decoders (OMX.MS.*) let go before
     * their first frame leaked the TV's only main video stream in the kernel, and every app's
     * video stayed buffering until the TV was restarted (Hisense Vidda, MT9669 / m7642, Android 9,
     * issue #2056: the reporter's media.resource_manager shows Aerial's codec removed 4 s after
     * the cold start, before any frame, and the player opened 15 s later still refused with
     * "Not Support Multi Main Stream"; let go after 377 frames, the same app played). The paused
     * player still draws that first frame, so it is let go once it has, or after
     * MSTAR_FIRST_FRAME_MS. Only these decoders: elsewhere the app's own decoder comes first.
     */
    fun decoderSetUp(name: String) {
        decoderName = name
        decoderHasFrame = false
    }

    fun decoderUnsettled(): Boolean = player != null && !decoderHasFrame && decoderName?.startsWith("OMX.MS.") == true

    suspend fun settleDecoder() {
        val p = player ?: return
        if (!decoderUnsettled()) return
        val name = decoderName
        p.playWhenReady = false
        val started = android.os.SystemClock.elapsedRealtime()
        val drawn = withTimeoutOrNull(MSTAR_FIRST_FRAME_MS) { snapshotFlow { decoderHasFrame || player !== p }.first { it } } != null
        DiagLog.i("wallpaper film: $name let go ${if (drawn) "after its first frame" else "with no frame"}, held ${android.os.SystemClock.elapsedRealtime() - started} ms")
    }

    fun open(still: AerialReturn?): ExoPlayer {
        val quality = AerialFormats.forWallpaper(context)
        // Where it was let go (into an app, or a screensaver's films), else the picture's own
        // moment; then the other films kept (AerialSet), in the order the screensaver plays them.
        val spot = Wallpapers.liveSpot()
        fresh = false
        val films = AerialSet.playlist(context, spot?.first)
        val resume = films.first().takeIf { it.id == spot?.first }
        var failures = 0
        var rendered = false
        return AerialStream.player(context, quality).apply {
            // Home is drawn over the film: it keeps the display's rate. Left to ask for the film's
            // (Media3's default, only where the change is seamless), TCL MT5879 went from 60 to
            // 120 Hz for a 29.97 fps film, and every frame of Home had 8.3 ms instead of 16.7.
            videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
            still?.prepared?.let { target ->
                // Media3 calls this on the playback thread. Only latch the very first PTS.
                setVideoFrameMetadataListener { pts, _, _, _ -> target.noteFirst(pts) }
            }
            decoderName = null
            decoderHasFrame = false
            addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                override fun onVideoDecoderInitialized(
                    eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                    decoderName: String,
                    initializedTimestampMs: Long,
                    initializationDurationMs: Long,
                ) {
                    decoderSetUp(decoderName)
                }
            })
            addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    ready = playbackState == Player.STATE_READY
                }

                override fun onRenderedFirstFrame() {
                    decoderHasFrame = true
                    rendered = true
                    live.moved = true
                    showing = isPlaying
                    failures = 0
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    showing = isPlaying && rendered
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    live.film = Aerials.all(context).firstOrNull { it.id == mediaItem?.mediaId }
                    if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) DiagLog.i("wallpaper film now ${mediaItem?.mediaId} (reason $reason)")
                }

                override fun onPlayerError(error: PlaybackException) {
                    DiagLog.i("wallpaper film failed (${error.errorCodeName})")
                    // Behind an app or another screensaver the decoder is theirs: no retry.
                    if (!keepNow) return
                    // The same film again, from where it was: going on to the next one on any error
                    // left the screensaver on another film (TCL MT5879, DECODING_FAILED three times
                    // in a minute). The next one only after three; after six Apple's host is out
                    // of reach, and the picture stays as it is.
                    if (++failures >= 6) return
                    if (failures % 3 == 0) seekToNextMediaItem()
                    prepare()
                }
            })
            live.insert = { film ->
                addMediaItem(currentMediaItemIndex + 1, AerialStream.mediaItem(film, quality))
                seekTo(currentMediaItemIndex + 1, 0L)
                if (playbackState == Player.STATE_IDLE) prepare()
            }
            setMediaItems(films.map { AerialStream.mediaItem(it, quality) }, 0, if (resume != null) spot?.second ?: 0L else 0L)
            surface?.let { setVideoSurfaceView(it) }
            prepare()
            live.player = this
            live.film = films.first()
        }
    }

    /**
     * The film was let go at [left], past its picture (Wallpapers.leftLiveSpot): the key frame
     * there becomes the picture, so Home does not show the same one every time, and the picture is
     * again the frame the film starts from. Not once the film shows over it, unless [underFilm]:
     * the film playing from the picture's moment hides the picture changing beneath it.
     */
    suspend fun catchUp(left: Pair<String, Long>, underFilm: Boolean = false, inApp: Boolean = true, clearsStale: Boolean = false): Boolean {
        // Said, for a TV that reads no frame at all: Sony BRAVIA UR2 (MT5893, Android 9, issue
        // #941) came back to a picture a minute before the film, and its log had no line of why.
        // Where the media server may not read the file (fileFramesShut), the key frame is read
        // and decoded in this process instead (FilmKeyFrame; TCL MT5879, issue #1238).
        val frame = withTimeoutOrNull(CATCH_UP_MS) {
            when {
                !fileFramesShut(context) -> reader.frame(left.first, left.second, Wallpapers.screenW, Wallpapers.screenH, exact = false, nearest = true)
                inApp -> reader.keyFrameInApp(left.first, left.second, Wallpapers.screenW, Wallpapers.screenH)
                else -> null
            }
        }
        if (frame == null) {
            DiagLog.i("wallpaper picture did not catch up (copy ${pixelCopy}, file frames stuck ${FileFramesStuck.now(context)})")
            return false
        }
        if ((cover.value > 0f && !underFilm) || Wallpapers.leftLiveSpot() != left) return false
        DiagLog.i("wallpaper picture catches up with where the film was let go")
        // Whole or not at all (JPEG and frost first, 0.3 s and more on TCL MT5879): cancelled by
        // Home coming back, the black wait for the film was still set.
        withContext(kotlinx.coroutines.NonCancellable) {
            val started = android.os.SystemClock.elapsedRealtime()
            Wallpapers.useLiveFrame(frame, left.first, left.second)
            if (clearsStale) DiagLog.i("wallpaper picture caught up in ${android.os.SystemClock.elapsedRealtime() - started} ms")
            if (clearsStale && pictureStale) {
                // The picture is where the film was let go: no black wait for the film on the way
                // back (TCL MT5879, issue #1238).
                pictureStale = false
                if (!keepNow && player == null) cover.snapTo(0f)
            }
        }
        return true
    }

    /**
     * Back on Home with the picture older than where the film was let go, and no frame of that
     * moment (pictureStale): the film goes on from the picture's own moment instead, so what
     * shows is the film moving on from the picture on screen. Black until the film came in from
     * the later moment took 1-3 s each time on TCL MT5879 (issue #1238); going on from the
     * picture plays a stretch of the film again, which nobody sees as such. Once a frame was
     * decoded behind the app (catchUp), the flag is down and the film goes on from where it was.
     */
    suspend fun goOnFromPicture() {
        // Back from a screensaver in another format (Dolby Vision chosen): the film goes on from the
        // picture rather than on black from the screensaver's moment (2.3 s of black on TCL MT5879,
        // issue #1238; 1.1 s on Xiaomi MiTV-MFTR0). Mostly a picture taken from the screensaver's
        // film a little before (saverPictures); back before the first, the picture from before the
        // screensaver, as from an app.
        if (blackForFilm && Wallpapers.moves()) {
            blackForFilm = false
            pictureStale = false
            val left = Wallpapers.leftLiveSpot()
            val pick = left?.let { SaverFrames.nearest(it) }
            if (pick != null && Wallpapers.applyLiveFrame(pick.prepared, pick.film, pick.atMs)) {
                DiagLog.i("wallpaper: back from the screensaver onto its picture (${pick.atMs - left.second} ms from where it was); the film goes on from it")
            } else {
                DiagLog.i("wallpaper: back from the screensaver before a picture of it; the film goes on from the picture from before")
            }
            SaverFrames.clear()
            Wallpapers.dropLeftLiveSpot()
            cover.snapTo(0f)
            return
        }
        if (!pictureStale) return
        pictureStale = false
        DiagLog.i("wallpaper: the picture is older than where the film was let go; the film goes on from the picture")
        Wallpapers.dropLeftLiveSpot()
    }

    /**
     * Under a screensaver in another format: every SAVER_PICTURE_EVERY_MS the key frame of where
     * the screensaver's film is becomes the picture, so Home comes back on it. Decoded in the app
     * (FilmKeyFrame) on every TV: by software, off the video path the screensaver's Dolby Vision
     * decoder holds (Xiaomi MiTV-MFTR0 has one; the media server's retriever may take it).
     */
    suspend fun saverPictures() {
        // Its first frame: made ahead (SaverFrames.prepareAhead) where it is where the screensaver
        // starts, else now. Home back before it is made goes on from the picture from before.
        val first = Wallpapers.leftLiveSpot()
        SaverFrames.latest = null
        if (first != null && SaverFrames.nearest(first)?.takeIf { abs(it.atMs - first.second) <= SAVER_START_SLACK_MS } == null) {
            SaverFrames.start = SaverFrames.make(context, first.first, first.second)
        }
        val began = android.os.SystemClock.elapsedRealtime()
        // On a steady beat, the decoding inside it: waited for after each, the beat was 5.6-6 s, and
        // Home came back up to 5 s behind the screensaver (TCL MT5879). The first half a beat on.
        var next = began + SAVER_PICTURE_EVERY_MS / 2
        var madeOf = first?.first
        while (!keepNow && otherFormatNow) {
            // Looked at every half second for the screensaver going on to its next film: pictures
            // of the one before matched nothing, and Home came back on the picture from before the
            // screensaver (Xiaomi MiTV-MFTR0). The new film's first at once.
            delay(SAVER_FILM_LOOK_MS)
            val spot = Wallpapers.leftLiveSpot() ?: continue
            val now = android.os.SystemClock.elapsedRealtime()
            if (now < next && spot.first == madeOf) continue
            // Less often after a while: a screensaver left on for hours reads and decodes all along.
            val beat = if (now - began < SAVER_PICTURE_FAST_FOR_MS) SAVER_PICTURE_EVERY_MS else SAVER_PICTURE_SLOW_MS
            next = maxOf(next + beat, now + beat / 2)
            madeOf = spot.first
            // Ahead by half a beat and the decoding's time, so the one kept is as often just ahead
            // of where the screensaver is as just behind.
            SaverFrames.make(context, spot.first, spot.second + beat / 2 + SAVER_PICTURE_DECODE_MS)?.let { SaverFrames.latest = it }
        }
    }

    /**
     * Stops [p] on its frame, and makes that frame the picture before the film is let go: copied
     * where PixelCopy reads the film (TCL MT5879, under 150 ms), else the key frame nearest to it
     * from the open file (Xiaomi MiTV-MFTR0, 1-1.5 s while an app opens). No frame in time: let go as before.
     */
    suspend fun leaveOnPicture(p: ExoPlayer) {
        p.pause()
        returning = null
        val film = p.currentMediaItem?.mediaId ?: return
        val at = p.currentPosition
        val started = android.os.SystemClock.elapsedRealtime()
        val smooth = smoothReturn()
        val duration = if (smooth) p.duration else C.TIME_UNSET
        if (smooth && AerialSettings.enhancedReturn) {
            // ON_STOP may cancel this effect in the middle of saving the paused frame.
            // Follow the composition instead, until ON_START or disposal.
            preparation?.cancel()
            preparation = scope.launch {
                prepareNextReturn(context, lifecycle, film to at, duration, wanted = {
                    player == null && !keepNow && !inSaver && !otherFormatNow &&
                        !AerialStart.running && AerialSettings.enhancedReturn
                }) {
                    pictureStale = false
                    returning = it
                }
            }
        }
        var copied = false
        val frame = withTimeoutOrNull(LEAVE_FRAME_MS) {
            // The retriever supplies no sample time. Only the paused surface can use
            // the player position directly.
            val copy = if (pixelCopy == false) null else surface?.let { capture(it) }
            copied = copy != null
            copy ?: reader.frame(film, at, Wallpapers.screenW, Wallpapers.screenH, exact = false, nearest = true)
        }
        if (frame == null) {
            // The picture as it was, of an earlier moment, rather than black; it catches up behind
            // the app (LaunchedEffect(keep)).
            DiagLog.i("wallpaper film: no frame in time to leave on")
            cover.snapTo(0f)
            if (fileFramesShut(context)) {
                pictureStale = true
                // Where the file is not read here and nothing copies the film (Android 6, Amlogic),
                // that catch-up comes 3 s into the app; back sooner, the film went on from the
                // picture's moment, and back sooner each time it replayed the same seconds from the
                // same picture, which looked frozen (Mi TV 4A MiTV4-ANSM0, Android 6.0.1, issue
                // #2045: 217586 ms on every return). The key frame decoded in the app now, the
                // video decoder let go first, as an app may need it (issue #2011).
                p.stop()
                val key = withTimeoutOrNull(LEAVE_FRAME_MS) {
                    keyFrameDecodedInApp(context, film, at, Wallpapers.screenW, Wallpapers.screenH)
                }
                // Let go meanwhile is fine: with the picture already down, LaunchedEffect(keep)
                // releases the player as the app covers Home, mostly within the decoding (871 ms
                // in the reporter's log), and the frame was dropped on every such return. Only a
                // film opened again since (Home back) has moved on from it.
                if (key != null && (player === p || player == null)) {
                    // On screen and where the film goes on from at once, kept whole after: keeping
                    // it (JPEG and frost) took longer than the viewer stayed in the app, Home's
                    // return cancelled it, and the film went on from the same old picture every
                    // time, 35581 ms on each return (Mi TV 4A MiTV4-ANSM0, Android 6.0.1, 2.33,
                    // issue #2045: decoded 230 ms before Home, never "left on its key frame").
                    val still = if (smooth) AerialReturn.fromSample(film, at, key.timeMs, duration) else null
                    val start = still?.positionMs ?: at
                    Wallpapers.showLiveFrame(key.bitmap)
                    if (still != null) {
                        // Keep the aligned position even if release() runs during the JPEG save.
                        if (player === p) live.moved = false
                        returning = still
                    }
                    Wallpapers.leaveLiveFilm(film, start, persist = still == null)
                    pictureStale = false
                    withContext(kotlinx.coroutines.NonCancellable) {
                        Wallpapers.useLiveFrame(key.bitmap, film, start) {
                            still == null || Wallpapers.leftLiveSpot() == (film to start)
                        }
                    }
                    // Home may have reopened during the non-cancellable save. Do
                    // not let the old effect release its replacement player.
                    if (still != null) kotlin.coroutines.coroutineContext.ensureActive()
                    DiagLog.i("wallpaper left on its key frame, decoded in the app, in ${android.os.SystemClock.elapsedRealtime() - started} ms")
                }
            }
            return
        }
        // Shown, then the decoder goes; kept and frosted after (1.4 s on MiTV-MFTR0).
        Wallpapers.showLiveFrame(frame)
        cover.snapTo(0f)
        p.stop()
        DiagLog.i("wallpaper left on its frame in ${android.os.SystemClock.elapsedRealtime() - started} ms")
        if (Wallpapers.useLiveFrame(frame, film, at) && smooth && copied) returning = AerialReturn(film, at)
    }

    // Crossfade two stationary images, so the moving film does not show through an
    // older landscape. Some decoders output nothing until play(): fall back promptly.
    suspend fun revealPaused(p: ExoPlayer, still: AerialReturn): Boolean {
        fun eligible() = player === p && keepNow && !inSaver && !p.playWhenReady &&
            still.matches(p.currentMediaItem?.mediaId, p.currentPosition)
        if (cover.value != 0f || !eligible()) return false
        withTimeoutOrNull(800L) {
            snapshotFlow { ready && decoderHasFrame || player !== p || !keepNow || inSaver }.first { it }
        } ?: return false
        fun valid() = eligible() && still.canReveal(ready, decoderHasFrame, surface?.holder?.surface?.isValid == true)
        if (!valid()) return false
        // Mirror the stopped film giving way to its picture below. A full moving
        // fade here would hold the still for another 1.2 seconds before motion.
        var started = false
        cover.animateTo(1f, tween(320, easing = Motion.EaseInOut)) {
            if (!started && still.prepared?.canStart(value, Wallpapers.pictureVersion) == true &&
                AerialSettings.enhancedReturn && valid()) {
                started = true
                p.playWhenReady = true
            }
        }
        // A deliberately moving player no longer matches the paused position.
        if (started) return player === p && keepNow && !inSaver
        if (valid()) return true
        if (player === p) cover.snapTo(0f)
        return false
    }

    // A small frame taken every few seconds while the film moves: the plate's glass over the
    // moving film (Wallpapers.filmFrost), and the glass for wherever it stops, at hand. Copied off
    // the video plane where PixelCopy reads it (TCL MT5879); else a key frame from the film's file,
    // opened ahead (see FrameReader; Xiaomi MiTV-MFTR0).
    var glassSample by remember { mutableStateOf<GlassSample?>(null) }
    LaunchedEffect(live.film, play, showing) {
        val id = live.film?.id ?: return@LaunchedEffect
        if (!play || !showing) return@LaunchedEffect
        if (pixelCopy == false && glassFrames) reader.open(id)
        // Under the screensaver no plate shows: a frame only so the glass is at hand where it stops.
        sampleGlass({ player }, every = { if (inSaver) SAVER_GLASS_EVERY_MS else if (fileFramesShut(context)) IN_APP_GLASS_EVERY_MS else GLASS_EVERY_MS }) { at ->
            val frame = surface?.let { copyGlass(it) }
                ?: when {
                    pixelCopy == true -> null
                    // Read and decoded in the app where the media server may not read the file
                    // (FilmKeyFrame; TCL MT5879, issue #1238): a key frame near where it is.
                    fileFramesShut(context) -> reader.keyFrameInApp(id, at, 320, 180, quiet = true)
                    else -> reader.frame(id, at, 320, 180, exact = false, quiet = true)
                }
            frame?.also {
                glassSample = GlassSample(id, at, it)
                Wallpapers.keepClipGlass(id, it) { live.film?.id }
            }
        }
    }

    // With a screensaver of aerials in another format (Dolby Vision chosen), the index of the film
    // showing is fetched in that format: the screensaver goes on from this film and moment.
    LaunchedEffect(live.film, showing) {
        val film = live.film ?: return@LaunchedEffect
        if (!showing || Wallpapers.screensaver != ScreensaverMode.Aerial) return@LaunchedEffect
        val saver = AerialFormats.forScreensaver(context, overWallpaper = true)
        if (saver != AerialFormats.forWallpaper(context)) {
            AerialStream.prepareSeek(context, film, saver)
        }
    }

    val stops = rememberStops {
        if (player == null) return@rememberStops false
        DiagLog.i("wallpaper film lets go as Aerial stops")
        // Held for its first frame (settleDecoder), it goes only if Aerial has not come back since.
        if (decoderUnsettled()) {
            scope.launch {
                settleDecoder()
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) release()
            }
        } else {
            release()
        }
        scope.launch { cover.snapTo(0f) }
        true
    }

    LaunchedEffect(play, stops) {
        live.stopped = false
        if (play) {
            // Also cancel a quick round trip that never reached ON_STOP.
            preparation?.cancel()
            preparation = null
            // Let go past its picture (into an app, or a screensaver of its own), it goes on from
            // where it was let go: the same film, not the one the picture came from, which could be
            // any film from the last stop on the grid (owner, 2026-10-29). The picture caught up to
            // that moment behind the app (LaunchedEffect(keep)); if it has not yet, it does under
            // the moving film. Catching up first held Home still for about 3 s (Xiaomi MiTV-MFTR0).
            if (player == null) goOnFromPicture()
            val left = if (player == null) Wallpapers.leftLiveSpot() else null
            if (player == null) FilmAfterInput.await()
            val still = returning?.takeIf { player == null && !hold && smoothReturn() }
            returning = null
            val p = player ?: open(still).also { player = it }
            DiagLog.i("wallpaper film starts (state ${p.playbackState}, ${p.currentMediaItem?.mediaId} at ${p.currentPosition} ms)")
            afterSleep(p, "wallpaper film")
            // It moves on from the frame the picture is: that picture's glass until the first sample.
            Wallpapers.dropFilmFrost()
            // Its decoder was let go for the screensaver (LiveFilm.letDecoderGo).
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            val revealed = still != null && revealPaused(p, still)
            if (still != null && (player !== p || !keepNow)) return@LaunchedEffect
            p.playWhenReady = true
            snapshotFlow { showing }.first { it }
            DiagLog.i("wallpaper film moving")
            if (!revealed) cover.animateTo(1f, tween(1200, easing = Motion.EaseOut))
            if (left != null) {
                delay(CATCH_UP_UNDER_FILM_MS)
                // Not decoded in the app beside the moving film: its CPU is the film's.
                catchUp(left, underFilm = true, inApp = false)
            }
        } else {
            val p = player ?: return@LaunchedEffect
            // Into the screensaver or an app: the decoder is needed elsewhere.
            if (!keepNow) {
                // Into an app, Home shows on until it is drawn (Xiaomi's settings slide in over it;
                // Bilibili covered it 3.1 s after Home paused, MiTV-MFTR0). Let go at once, the film
                // left black there until the picture came back, an older one. Stopped on its frame,
                // that frame becomes the picture first, within LEAVE_FRAME_MS: the decoder is held,
                // paused, that much longer. Not into a screensaver of its own, which needs it at once.
                if (cover.value > 0f && !otherFormatNow && !AerialStart.running) leaveOnPicture(p)
                settleDecoder()
                release()
                return@LaunchedEffect
            }
            p.pause()
            if (cover.value > 0f) {
                // The stopped frame becomes the picture; once Home has it, the film can go. Where
                // the video plane cannot be read, the same moment is decoded from the 1080p file:
                // first the key frame before it, small, which is all the glass needs, so the plate
                // is back with the apps; then the exact frame, which looks just like the paused film.
                val film = p.currentMediaItem?.mediaId
                val at = p.currentPosition
                val w = surface?.width ?: Wallpapers.screenW
                val h = surface?.height ?: Wallpapers.screenH
                p.videoDecoderCounters?.let { DiagLog.i("wallpaper film dropped ${it.droppedBufferCount} of ${it.renderedOutputBufferCount + it.droppedBufferCount} frames") }
                val before = Wallpapers.frosted
                // Any frame of the same shot will do: an aerial moves slowly, and frosted, seconds
                // apart look alike, while the glass of another shot showed in the grid until this
                // one was decoded, 0.5-3 s (Xiaomi MiTV-MFTR0, issue #727).
                glassSample?.takeIf { it.film == film && abs(it.atMs - at) <= SAME_SHOT_MS }?.let {
                    Wallpapers.useLiveFrost(it.frame)
                    glassReady(live)
                }
                glassSample = null
                var frame = if (pixelCopy == false) null else surface?.let { capture(it) }
                if (frame == null && film != null) {
                    // Stopped by a panel opening: decoded once the panel is in. Read from Apple and
                    // decrypted in this process (the media server's reads come through its binder
                    // threads), it took a third of the app's CPU in the menu's first 1.5 s (Xiaomi
                    // MiTV-MFTR0). An open panel keeps the glass it opened with (liquidGlass), so
                    // nothing waits on it there; the grid's glass does, and the grid has no wait.
                    if (panelNow) delay(PANEL_IN_MS)
                    // Where the file is shut to the retriever, the key frame nearest, decoded in the
                    // app, a second or so off at most: the picture went back to an older frame
                    // instead (film_in_app on Xiaomi MiTV-MFTR0 standing in for Amlogic, issue #1759).
                    // Not where a slow copy reads the film (TCL MT5879): the exact frame is copied
                    // once Home is quiet, below.
                    if (fileFramesShut(context) && !copySlow) frame = reader.keyFrameInApp(film, at, w, h)
                    if (frame == null && !live.stopped) reader.frame(film, at, 320, 180, exact = false)?.let {
                        Wallpapers.useLiveFrost(it)
                        glassReady(live)
                    }
                    // The exact frame is decoded from the key frame before it, reading that whole
                    // stretch of file while the paused player still fills its buffer; on MFTR0 that
                    // timed out at times. The nearest key frame alone is a second or so off at most.
                    if (frame == null) frame = reader.frame(film, at, w, h, exact = true)
                        ?: reader.frame(film, at, w, h, exact = false, nearest = true)
                    if (frame == null && live.stopped) Wallpapers.restoreFrost(before)
                }
                if (frame != null) {
                    Wallpapers.useLiveFrame(frame, film.orEmpty(), at)
                    if (!live.stopped) glassReady(live)
                    // The paused film stands in for its picture while Home shows it plainly, and
                    // moves on from there when Home is still again. The picture, decoded apart
                    // and drawn on another plane with other processing, showed a slight jolt
                    // when swapped in. It takes over under a panel, whose blur the film would
                    // not get, or after KEEP_STOPPED_MS. Not where the copy of the plane came back
                    // green: the paused film shows green there too once Home redraws over it
                    // (Hisense T963, Xiaomi MiTV-MTEQ0 and MFTP0: green until the film moved
                    // again, issues #256, #412).
                    if (!copyLostColour) {
                        withTimeoutOrNull(KEEP_STOPPED_MS) { snapshotFlow { standInNow && keepNow }.first { !it } }
                    }
                    if (!keepNow) {
                        live.stopped = false
                        // The picture is this frame: it shows rather than black while Home is still
                        // seen, an app coming in over it (see leaveOnPicture).
                        if (!otherFormatNow && !AerialStart.running) cover.snapTo(0f)
                        release()
                        return@LaunchedEffect
                    }
                    DiagLog.i("wallpaper picture takes over from the stopped film")
                    cover.animateTo(0f, tween(320, easing = Motion.EaseOut))
                } else if (copySlow && film != null) {
                    // PixelCopy reads the film but holds Home 0.6-1.7 s, and the film's file jams
                    // the media server (TCL MT5879, FrameReader). The paused film stays while Home
                    // shows it plainly; once no key has come for KEEP_STOPPED_MS, the copy is made,
                    // unseen, and becomes the picture. Left first: the picture stays as it was.
                    val idle = untilQuietOrLeft({ standInNow && keepNow }, lastInputNow)
                    val copy = if (idle) surface?.let { captureOnce(it) } else null
                    if (copy != null) Wallpapers.useLiveFrame(copy, film, at)
                    if (!keepNow) {
                        live.stopped = false
                        if (!otherFormatNow && !AerialStart.running) cover.snapTo(0f)
                        release()
                        return@LaunchedEffect
                    }
                    DiagLog.i(if (copy != null) "wallpaper picture copied from the film left quiet" else "wallpaper film: no frame; back to the last picture")
                    cover.animateTo(0f, tween(if (copy != null) 320 else 600, easing = Motion.EaseOut))
                } else {
                    DiagLog.i("wallpaper film: no frame copied; back to the last picture")
                    cover.animateTo(0f, tween(600, easing = Motion.EaseOut))
                }
                live.stopped = false
            }
            delay(KEEP_STOPPED_MS)
            release()
        }
    }
    // A stopped player still holds its decoder, and some TVs have only one video path: on Xiaomi
    // MiTV-MFTR0 the screensaver's decoder lost its resources and its films failed while it was held.
    LaunchedEffect(keep) {
        if (!keep && !play && player != null && cover.value == 0f) {
            settleDecoder()
            release()
        }
        if (!keep && otherFormatNow) {
            fresh = true
            blackForFilm = true
        }
        // The film's start may come first (LaunchedEffect(play)); whichever does, the film goes on
        // from the picture. Off the shelf too: the picture is what Home shows.
        if (keep) goOnFromPicture()
        val black = keep && blackForFilm && play && cover.value > 0f
        if (keep) blackForFilm = false
        if (black) {
            // Black until the film's first frame; the picture only if it does not come.
            if (withTimeoutOrNull(FRESH_WAIT_MS) { snapshotFlow { showing }.first { it } } == null) cover.snapTo(0f)
        } else if (keep) {
            // Let go while it showed: the picture comes back before the film does.
            if (player == null) cover.snapTo(0f)
            // Back on Home off the shelf, with the film let go past its picture: the picture
            // catches up now. On the shelf the film comes in over the picture as it is (above).
            if (!play) Wallpapers.leftLiveSpot()?.let { catchUp(it) }
        } else {
            if (otherFormatNow && Wallpapers.moves()) {
                saverPictures()
                return@LaunchedEffect
            }
            if (cover.value > 0f && !otherFormatNow) {
                // Let go into a screensaver of its own: the picture, of an earlier moment and maybe
                // another film, showed through as the screensaver faded in over it (Xiaomi MiTV-MFTR0,
                // Dolby Vision screensaver over the aerial wallpaper). It comes back once covered.
                delay(SAVER_COVERS_MS)
                if (player == null) cover.snapTo(0f)
            }
            // Behind an app: the picture catches up to where the film was let go, out of sight, so
            // Home comes back on the shot it left with the film going on from it. Once the app is
            // in; not under a screensaver of aerials, which moves the spot on every second.
            delay(BEHIND_CATCH_UP_MS)
            val left = Wallpapers.leftLiveSpot()
            if (!keepNow && !otherFormatNow && !AerialStart.running && player == null && left != null) {
                catchUp(left, underFilm = true, clearsStale = true)
                if (player == null) reader.close()
            }
        }
    }
    DisposableEffect(Unit) { onDispose { release(); reader.shutdown() } }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx -> FilmSlot(ctx).also { surface = it.surface; player?.setVideoSurfaceView(it.surface) } },
        onRelease = { player?.clearVideoSurfaceView(it.surface); surface = null },
    )
}

/**
 * The film's current frame, at the screen's size, or null: PixelCopy needs Android 7.0, and some
 * TVs put video on a plane apps cannot read, which comes back black, or green where the copy holds
 * brightness without colour (Hisense VIDAA_TV T963, Xiaomi MiTV-MTEQ0: the wallpaper turned green
 * at the first key press, issue #256).
 */
private suspend fun capture(view: SurfaceView): Bitmap? {
    // The same TV gives the same answer: where it fails, later stops go straight to the film's
    // file; where it works, the file is not needed at all.
    return captureOnce(view).also { pixelCopy = it != null && !copySlow }
}

/** A moving wallpaper's current frame where this TV lets PixelCopy read its video plane; else null. */
internal suspend fun copyFrame(view: SurfaceView): Bitmap? = if (pixelCopy == false) null else capture(view)

/**
 * A small copy of the moving film for the plate's glass, where PixelCopy reads it; else null. Three
 * unreadable copies in a row settle that it does not, not one: a night film can read as black.
 */
internal suspend fun copyGlass(view: SurfaceView): Bitmap? {
    if (pixelCopy == false) return null
    val frame = captureOnce(view, 320, 180)
    if (frame != null) pixelCopy = !copySlow
    else if (++glassMisses >= 3 && pixelCopy == null) pixelCopy = false
    if (frame != null) glassMisses = 0
    return frame
}

private var glassMisses = 0

/** Whether [copyGlass] may still read the film here: not where PixelCopy has been found not to. */
internal val copyGlassPossible: Boolean get() = pixelCopy != false

/** Whether PixelCopy read the film green here: the video plane loses its colour when composited. */
private var copyLostColour = false

/**
 * The plate may come up over the stopped film: two frames on, once Home's plate has taken the
 * new glass while still out of sight, rather than fading it in over the last film's.
 */
/**
 * Waits until no key has come for [KEEP_STOPPED_MS] ([lastInputAt], uptimeMillis), true, or until
 * [showing] turns false first (an app or a frosting panel over Home), false.
 */
internal suspend fun untilQuietOrLeft(showing: () -> Boolean, lastInputAt: () -> Long): Boolean = kotlinx.coroutines.coroutineScope {
    val left = async { snapshotFlow { showing() }.first { !it }; false }
    val quiet = async {
        while (true) {
            val since = android.os.SystemClock.uptimeMillis() - lastInputAt()
            if (since >= KEEP_STOPPED_MS) break
            delay(KEEP_STOPPED_MS - since)
        }
        true
    }
    kotlinx.coroutines.selects.select<Boolean> {
        left.onAwait { it }
        quiet.onAwait { it }
    }.also {
        left.cancel()
        quiet.cancel()
    }
}

private suspend fun glassReady(live: LiveFilm) {
    withFrameNanos { }
    withFrameNanos { }
    live.stopped = true
}

/** Where PixelCopy calls back, off the main thread as the copy itself is. */
private val copyCallbacks: Handler by lazy { Handler(android.os.HandlerThread("film-copy").apply { start() }.looper) }

/** Whether a copy of the film has taken longer than [COPY_SLOW_MS] here: PixelCopy is then not used again. */
private var copySlow = false

private const val COPY_SLOW_MS = 150L

/** The longest a panel takes to come in (Personalize's sheet, 380 ms), and a little more. */
private const val PANEL_IN_MS = 450L

/** Whether PixelCopy read the film in this process; null until it has been tried. */
private var pixelCopy: Boolean? = null

/**
 * Whether reading frames from a film's file can jam the media server here: TCL's own MP4 extractor
 * (see FilmFrames.tclExtractor), whatever PixelCopy did, or Amlogic's decoder (FilmFrames.inAppOnly). Reads a library once per firmware: call it
 * off the main thread.
 */
internal fun fileFramesJam(context: android.content.Context): Boolean {
    FilmFrames.load(context)
    return FilmFrames.inAppOnly || FilmFrames.tclExtractor(context)
}

/**
 * Where the glass over a moving wallpaper gets the film's frames, for the diagnostics. Owners who
 * saw the plate turn milky after 1.77 (issues #1140 #589) sent photos, and nothing said which of
 * these had shut the frames out.
 */
internal fun filmGlassReport(context: android.content.Context): String {
    FilmFrames.load(context)
    return "copy=${pixelCopy ?: "untried"} copy_slow=$copySlow copy_crashed=${FilmFrames.copyCrashed} tcl_extractor=${FilmFrames.tclExtractor(context)} " +
        "file_stuck=${FileFramesStuck.now(context)} in_app_only=${FilmFrames.inAppOnly} glassless=${Wallpapers.filmGlassless}"
}

/**
 * How often a small frame is taken for the glass while the film moves on Home. Each is a key frame
 * decoded from the film's file on Xiaomi MiTV-MFTR0, 0.4-0.6 s of a core: every 2.5 s (until
 * issue #727) was more than the soft glass needs.
 */
internal const val GLASS_EVERY_MS = 4_000L

/** The same under the screensaver, where only the glass for wherever it stops is wanted. */
private const val SAVER_GLASS_EVERY_MS = 10_000L

/**
 * How often the glass gets a frame decoded in the app (FilmKeyFrame) while the film moves: each is
 * a read of some 300 KB and 0.2 s of one core beside the 4K film (TCL MT5879), so less often than
 * a copy. The glass follows the film within that.
 */
private const val IN_APP_GLASS_EVERY_MS = 15_000L

/**
 * How far from where the film stopped a frame of it still makes its glass: past one taken under the
 * screensaver, while the next is being decoded, which can take seconds there (Xiaomi MiTV-MFTR0:
 * the last one 14.5 s back, the next not done; the glass then took 6 s more).
 */
private const val SAME_SHOT_MS = 30_000L

/** How long the film waits for its picture to catch up before it shows anyway (MFTR0: 1.4-3.5 s). */
private const val CATCH_UP_MS = 5_000L

/** How long the film has moved before its picture catches up beneath it: its own start is done. */
private const val CATCH_UP_UNDER_FILM_MS = 5_000L

/** How long Home stays black for the film after a screensaver in another format before showing the picture. */
private const val FRESH_WAIT_MS = 4_000L

/** The screensaver's fade in (Screensaver), and a little: Home is covered by then. */
private const val SAVER_COVERS_MS = 1_400L

/**
 * The longest the film holds its decoder past Home's pause, stopped on its frame, for that frame
 * to become the picture: the key frame took 0.96-1.44 s with Xiaomi's settings opening (MiTV-MFTR0).
 */
internal const val LEAVE_FRAME_MS = 2_500L

/**
 * How long a player whose MStar decoder has no frame yet is held, paused, before it is let go
 * anyway (LiveWallpaper.settleDecoder). The reporter's first frames came 2-4 s after the start,
 * the film read from Apple (issue #2056).
 */
private const val MSTAR_FIRST_FRAME_MS = 5_000L

/**
 * Under a screensaver in another format (saverPictures): how often a picture of its film is made,
 * and how much less often once it has been on for a while. Each is
 * a read of some 300 KB and about 0.5 s of one core (decode and glass; TCL MT5879, Xiaomi MiTV-MFTR0).
 */
private const val SAVER_PICTURE_EVERY_MS = 5_000L
/** About what reading and decoding one takes beside the screensaver (0.6-1.3 s on TCL MT5879, Xiaomi MiTV-MFTR0). */
private const val SAVER_PICTURE_DECODE_MS = 800L

/** How often saverPictures looks for the screensaver having gone on to another film. */
private const val SAVER_FILM_LOOK_MS = 500L
private const val SAVER_PICTURE_FAST_FOR_MS = 10 * 60_000L
private const val SAVER_PICTURE_SLOW_MS = 15_000L

/** How near where the screensaver starts the frame made ahead must be to stand as its first. */
private const val SAVER_START_SLACK_MS = 3_000L

/** How far behind the screensaver's moment its picture may be for Home to go on from it (goOnFromPicture). */
private const val SAVER_PICTURE_SLACK_MS = 30_000L

/** How long behind an app before the picture catches up: its launch has the CPU first. */
private const val BEHIND_CATCH_UP_MS = 3_000L

/**
 * Whether frames are taken for the glass while a film moves. Not on a TV set to Lite effects, and
 * not once taking one has cost the film frames of its own: on TCL MT5879 each copy of a 4K film
 * (PixelCopy), and each key frame decoded from its file beside it, held the film up 0.5-0.6 s
 * every time, 16 frames dropped each (frames of 4K reaching the screen: 24 a second, 30 with none
 * taken; 1080p films were not held up). Remembered for the process, as [pixelCopy] is.
 */
internal val glassFrames: Boolean get() = !glassCostly && !AerialSettings.lite

private var glassCostly = false

/**
 * While the film moves, a frame from [take] every [GLASS_EVERY_MS] becomes the plate's glass
 * (Wallpapers.filmFrost). Where none can be taken, or taking them would hold the film up
 * ([glassFrames]), the plate keeps a still glass of the frame the film started from, blurred down
 * to its broad colours so that what has moved on does not show twice through it.
 */
internal suspend fun sampleGlass(
    player: () -> ExoPlayer?,
    canTake: () -> Boolean = { true },
    every: () -> Long = { GLASS_EVERY_MS },
    take: suspend (atMs: Long) -> Bitmap?,
) {
    // The first soon, for a film stopped moments after it moved.
    var wait = 800L
    var costly = 0
    while (glassFrames && canTake()) {
        // In steps, so a shorter [every] (out of the screensaver) is kept to at once.
        var waited = 0L
        while (waited < minOf(wait, every())) {
            delay(250)
            waited += 250
        }
        wait = Long.MAX_VALUE
        val p = player() ?: return
        val before = droppedFrames(p)
        val frame = take(p.currentPosition)
        // The frames the film dropped while one was taken, and just after: the copy or the decode held it up.
        delay(GLASS_SETTLE_MS)
        // Twice in a row, as the film can drop a few once for something else (Xiaomi MiTV-MFTR0:
        // 26 once, as Home came back from its screensaver; none in minutes either side).
        val cost = droppedFrames(p) - before
        costly = if (cost >= GLASS_COST_FRAMES) costly + 1 else 0
        if (costly >= 2) {
            DiagLog.i("wallpaper glass: the film dropped $cost frames while one was taken, twice running; a still glass from now on")
            glassCostly = true
            break
        }
        frame?.let { Wallpapers.useFilmFrost(it) }
    }
    if (wait == 800L) delay(wait)
    Wallpapers.useStillFilmFrost()
}

/**
 * Past the end of its film: played on through a standby that never paused Home, a film without
 * sound keeps time by elapsedRealtime, which counts the sleep (Hisense VIDAA_TV T963D4, Android 11,
 * issue #1789: 15.9 h into a video of a few minutes, every frame then dropped as late and the
 * picture stuck). Back into the film at the same point of its loop; the screen-off stop
 * (HomeViewModel.screenOff) keeps this from happening where the firmware says the screen went off.
 */
internal fun afterSleep(p: ExoPlayer, what: String) {
    val duration = p.duration
    val at = p.currentPosition
    if (duration <= 0 || at <= duration + 1_000L) return
    DiagLog.i("$what was at $at ms of $duration ms (slept while playing); back to ${at % duration} ms")
    p.seekTo(p.currentMediaItemIndex, at % duration)
}

private fun droppedFrames(p: ExoPlayer): Int = p.videoDecoderCounters?.let { it.ensureUpdated(); it.droppedBufferCount } ?: 0

private const val GLASS_SETTLE_MS = 600L

/** Frames dropped around one frame taken that make it too costly; with none taken, 0 here (TCL MT5879, Xiaomi MiTV-MFTR0). */
private const val GLASS_COST_FRAMES = 5

/** A small key frame of [film] near [atMs], kept for the glass. */
private class GlassSample(val film: String, val atMs: Long, val frame: Bitmap)

private suspend fun captureOnce(view: SurfaceView, w: Int = view.width, h: Int = view.height): Bitmap? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || view.width <= 0 || !view.holder.surface.isValid) return null
    val surface = view.holder.surface
    val bitmap = createBitmap(w, h)
    // PixelCopy copies on the thread that asks, before it calls back. Asked on the main thread, a
    // 4K film held it 0.5-1 s (TCL MT5879), and the keys pressed meanwhile all landed at once:
    // a Down that stopped the film moved focus down several rows.
    val started = android.os.SystemClock.elapsedRealtime()
    val result: Int = withContext(Dispatchers.IO) {
        // A copy that once took the whole process down is not asked again (FilmFrames.copyCrashed).
        FilmFrames.load(view.context)
        if (FilmFrames.copyCrashed || FilmFrames.inAppOnly) return@withContext null
        FilmFrames.copyStarting()
        try {
            suspendCancellableCoroutine<Int> { done ->
                runCatching {
                    PixelCopy.request(surface, bitmap, { done.resume(it) }, copyCallbacks)
                }.onFailure { done.resume(-1) }
            }
        } finally {
            FilmFrames.copyEnded()
        }
    } ?: run {
        pixelCopy = false
        return null
    }
    // The copy is made on the render thread, which the main thread waits on to draw: asked from
    // another thread, a 4K copy still held keys up 0.6 s (TCL MT5879). A copy this slow is the
    // last, kept for the TV's next starts too (FilmFrames): frames come from the film's file
    // instead, except where that would jam the media server (fileFramesShut), and there the glass
    // goes without the film's frames (Wallpapers.filmGlassless).
    val took = android.os.SystemClock.elapsedRealtime() - started
    val unread = if (result == PixelCopy.SUCCESS) unreadable(bitmap) else null
    // Only a copy that read the film counts as slow. One that came back black is not used again
    // anyway (pixelCopy), and the TV takes its frames from the file; counted, a slow black copy
    // shut the file out too, for good, and the plate lost its frosted glass (Xiaomi MiTV-MFTR0,
    // whose copies read black: `copy false` with no copy tried, 2026-11-01).
    if (result == PixelCopy.SUCCESS && unread == null && took > COPY_SLOW_MS) {
        DiagLog.i("wallpaper frame copy took $took ms; not copied again")
        FilmFrames.copyWasSlow()
    }
    if (unread == "green") copyLostColour = true
    if (result != PixelCopy.SUCCESS || unread != null) {
        DiagLog.i("wallpaper frame copy: result $result, $unread, $took ms")
        bitmap.recycle()
        return null
    }
    return bitmap
}

/**
 * Frames of the film on screen, from its 1080p H.264 file, for TVs whose video plane PixelCopy
 * cannot read (Xiaomi MiTV-MFTR0, MStar: the copy comes back black) or reads too slowly (TCL MT5879).
 * One MediaMetadataRetriever is opened on the film while it plays: opening is most of the cost (a
 * connection to Apple, then the index at the end of the file), 1.4 to 6.6 s on MFTR0 when it was
 * done only once the film stopped. Open, a frame is the stretch of file it needs and a decode. One
 * thread, as the retriever is not safe to share; each call fetches only the index and the stretch it needs.
 *
 * A call that does not return in [DECODE_TIMEOUT_MS] is left behind with its thread and retriever,
 * and the next call gets a new pair: on TCL MT5879 a frame never came back, every call after it
 * waited behind it, and the picture and the glass stayed on a frame minutes old while the paused
 * film showed another (2026-10-30). A timeout around the call alone could not end that wait: the
 * call blocks its thread and cannot be cancelled.
 *
 * One left behind and the file is not read again until the TV restarts ([FileFramesStuck]). The
 * retriever runs in the media server, whose retrievers all wait on one lock: on TCL MT5879 a frame
 * stuck inside TCL's own MP4 extractor (TclMPEG4Extractor, waiting on a feed that never came) held
 * it, every later frame queued behind it, and once a new reader was tried after each one (the first
 * version of this, 2026-10-30), 17 of the server's binder threads were stuck. Then MediaCodecList,
 * which asks the media server, held Home's main thread at its start: black Home, ANRs, until the TV
 * restarted. Stock 1.69 had stuck there once as well (one call, Apple's host slow). Opening the
 * file still worked; every frame stuck, playing or paused.
 */
internal class FrameReader(private val context: android.content.Context) {
    /** A thread and the retriever opened on it. Its thread goes after a while idle. */
    private class Worker {
        val executor = java.util.concurrent.ThreadPoolExecutor(
            0, 1, 30L, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue(),
        ) { Thread(it, "film-frames").apply { isDaemon = true } }
        var retriever: MediaMetadataRetriever? = null
        var openFor: String? = null
        @Volatile var abandoned = false

        fun close() {
            retriever?.let { runCatching { it.release() } }
            retriever = null
            openFor = null
        }
    }

    @Volatile private var worker = Worker()

    /** Whether the retriever has refused an address here, so files go [RangedHttpSource]'s way. */
    @Volatile private var urlRefused = false

    /**
     * [block] on the worker's thread, or null after [DECODE_TIMEOUT_MS], when the worker is left
     * behind. The caller cancelled returns at once, and the block finishes unseen.
     */
    private suspend fun <T : Any> onWorker(what: String, block: (Worker) -> T?): T? {
        // Where PixelCopy reads the film, if slowly, and the media server parses MP4 with TCL's
        // extractor, the file is not used: on TCL MT5879 its frames jammed the media server
        // (above). Its frame waits for quiet instead (LiveWallpaper).
        if (fileFramesShut(context)) return null
        val w = worker
        val result = kotlinx.coroutines.CompletableDeferred<T?>()
        val started = android.os.SystemClock.elapsedRealtime()
        try {
            w.executor.execute { result.complete(if (w.abandoned) null else block(w)) }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            return null
        }
        val value = withTimeoutOrNull(DECODE_TIMEOUT_MS) { result.await() }
        if (value == null && !result.isCompleted) abandon(w, what, started)
        return value
    }

    private fun abandon(w: Worker, what: String, started: Long) {
        synchronized(this) {
            if (worker !== w) return
            worker = Worker()
        }
        w.abandoned = true
        FileFramesStuck.mark(context)
        FilmFrames.update()
        DiagLog.i("wallpaper film file stuck ($what, ${android.os.SystemClock.elapsedRealtime() - started} ms); not read again until it returns or the TV restarts")
        // Its retriever goes once the call stuck on it returns, if it ever does; what queued behind
        // it returns null at once. Returned, it was only slow (a slow network, a busy TV), not the
        // media server jammed (TCL MT5879, where it never returns): the file may be read again.
        // Kept for the whole boot, one slow frame took the plate's frosted glass for days
        // (Xiaomi MiTV-MFTR0, 2026-11-01).
        runCatching {
            w.executor.execute {
                w.close()
                FileFramesStuck.clear(context)
                DiagLog.i("wallpaper film file returned after ${android.os.SystemClock.elapsedRealtime() - started} ms; read again")
                android.os.Handler(android.os.Looper.getMainLooper()).post { FilmFrames.update() }
            }
            w.executor.shutdown()
        }
    }

    /** Opens [id] ahead, unless it is open already. */
    suspend fun open(id: String) {
        onWorker("open") { retrieverFor(it, id) }
    }

    /**
     * Frame [atMs] of film [id] at [w]×[h]: [exact]ly that frame, or a key frame, which needs no
     * decoding beyond itself: the [nearest] one, or else the one at or before it. Null after [DECODE_TIMEOUT_MS] or on failure.
     */
    suspend fun frame(id: String, atMs: Long, w: Int, h: Int, exact: Boolean, quiet: Boolean = false, nearest: Boolean = false): Bitmap? {
        // Not read here at all (onWorker): no line for each frame not had.
        if (fileFramesShut(context)) return null
        val started = android.os.SystemClock.elapsedRealtime()
        val frame = onWorker("frame") { wk ->
            val mmr = retrieverFor(wk, id) ?: return@onWorker null
            try {
                val us = atMs * 1000
                val option = when {
                    exact -> MediaMetadataRetriever.OPTION_CLOSEST
                    nearest -> MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    else -> MediaMetadataRetriever.OPTION_PREVIOUS_SYNC
                }
                if (Build.VERSION.SDK_INT >= 27) mmr.getScaledFrameAtTime(us, option, w, h)
                else mmr.getFrameAtTime(us, option)
            } catch (e: Exception) {
                DiagLog.i("wallpaper frame decode failed: ${e.javaClass.simpleName}")
                wk.close()
                null
            }
        }
        if (!quiet || frame == null) DiagLog.i("wallpaper ${if (exact) "frame" else if (nearest) "key frame" else "glass frame"} decoded: ${frame != null} in ${android.os.SystemClock.elapsedRealtime() - started} ms")
        val sized = frame?.let {
            val scaled = if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true).also { s -> if (s !== it) it.recycle() }
            if (scaled.isMutable && scaled.config == Bitmap.Config.ARGB_8888) scaled
            else scaled.copy(Bitmap.Config.ARGB_8888, true).also { c -> if (c !== scaled) scaled.recycle() }
        }
        // The decoder can lose the colour too: on Xiaomi MiTV-MFTP0 (Android 9) the wallpaper and
        // the glass still turned green in 1.36, which reads the film's file wherever the copy of
        // the screen came back green (issue #284). Only green: a dark film's frame may well be.
        if (sized != null && unreadable(sized) == "green") {
            DiagLog.i("wallpaper decoded frame is green; not used")
            sized.recycle()
            return null
        }
        return sized
    }

    /**
     * The key frame of [id] nearest [atMs] at [w]×[h], read and decoded in this process rather than
     * by the media server's retriever (AerialStream.keyFrame), for TVs where the file is shut to
     * the retriever (fileFramesShut). Not for the glass: once, behind an app or back on Home.
     */
    suspend fun keyFrameInApp(id: String, atMs: Long, w: Int, h: Int, quiet: Boolean = false): Bitmap? =
        keyFrameDecodedInApp(context, id, atMs, w, h, quiet)?.bitmap

    /** Lets the file go; the next frame opens it again on the same worker (its thread exits after 30 s idle). */
    fun close() {
        val w = worker
        runCatching { w.executor.execute { w.close() } }
    }

    /** Releases the retriever and shuts the worker down permanently when the composable leaves. */
    fun shutdown() {
        val w = worker
        w.abandoned = true
        runCatching { w.executor.execute { w.close() } }
        runCatching { w.executor.shutdown() }
    }

    internal suspend fun <T : Any> runOnWorkerForTest(block: () -> T?): T? = onWorker("test") { block() }

    private fun retrieverFor(w: Worker, id: String): MediaMetadataRetriever? {
        if (w.openFor == id) w.retriever?.let { return it }
        w.close()
        val film = Aerials.all(context).firstOrNull { it.id == id } ?: return null
        val url = film.url(AerialQuality.Hd)
        val started = android.os.SystemClock.elapsedRealtime()
        val mmr = open(url, ranged = urlRefused) ?: run {
            // TCL x32a0 (Android 9): the retriever fails at once on Apple's https address that
            // ExoPlayer plays from (issue #567); fetch the file in the app and hand it over.
            if (urlRefused || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null.also { openFailed() }
            urlRefused = true
            open(url, ranged = true) ?: return null.also { openFailed() }
        }
        openFailures = 0
        DiagLog.i("wallpaper film file opened${if (urlRefused) " through the app" else ""} in ${android.os.SystemClock.elapsedRealtime() - started} ms")
        // Left behind while it opened: this one goes too, as nothing will use it.
        if (w.abandoned) {
            runCatching { mmr.release() }
            return null
        }
        w.retriever = mmr
        w.openFor = id
        return mmr
    }

    /** The film's file not opened either way, this many times in a row. */
    @Volatile private var openFailures = 0

    /**
     * Neither way opens the file, twice running, while the film itself plays from it: the retriever
     * will not read it here. TCL sugarcane (MStar m7221, Android 8.0) refused both with a
     * RuntimeException at every stop, each try 0.2-7.6 s of the TV's time, and the picture fell
     * back to the last one every time (issue #1456). For the rest of the process the frames are
     * read and decoded in the app instead, as where the file is shut (fileFramesShut).
     */
    private fun openFailed() {
        if (++openFailures < 2 || FilmFrames.retrieverRefused) return
        FilmFrames.refuseRetriever()
        DiagLog.i("wallpaper film file: the retriever opened it neither way, twice running; frames decoded in the app from now on")
    }

    private fun open(url: String, ranged: Boolean): MediaMetadataRetriever? {
        val mmr = MediaMetadataRetriever()
        return try {
            if (ranged && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) mmr.setDataSource(RangedHttpSource(url))
            else mmr.setDataSource(url, emptyMap())
            mmr
        } catch (e: Exception) {
            DiagLog.i("wallpaper film file not opened${if (ranged) " through the app" else ""}: ${e.javaClass.simpleName}")
            runCatching { mmr.release() }
            null
        }
    }
}

/**
 * The key frame of film [id] nearest [atMs] at [w]×[h], read and decoded in this process
 * (AerialStream.keyFrame, FilmKeyFrame), with its own moment; null on failure, said in the log.
 */
internal suspend fun keyFrameDecodedInApp(context: android.content.Context, id: String, atMs: Long, w: Int, h: Int, quiet: Boolean = false): app.orchard.tv.wallpaper.FilmKeyFrame.Frame? {
    val film = Aerials.all(context).firstOrNull { it.id == id } ?: return null
    val started = android.os.SystemClock.elapsedRealtime()
    val frame = try {
        AerialStream.keyFrame(context, film, atMs, w, h)
    } catch (e: kotlinx.coroutines.CancellationException) {
        DiagLog.i("wallpaper key frame in the app cancelled after ${android.os.SystemClock.elapsedRealtime() - started} ms")
        throw e
    } catch (e: Throwable) {
        DiagLog.i("wallpaper key frame in the app failed after ${android.os.SystemClock.elapsedRealtime() - started} ms: ${e.javaClass.simpleName} ${e.message}")
        return null
    }
    if (!quiet) DiagLog.i("wallpaper key frame decoded in the app in ${android.os.SystemClock.elapsedRealtime() - started} ms (read ${frame.readMs} ms, ${frame.sampleBytes / 1024} KB${if (frame.indexKept) ", index kept" else ""}; ${frame.codec} ${frame.decodeMs} ms, to RGB ${frame.convertMs} ms)")
    if (unreadable(frame.bitmap) == "green") {
        DiagLog.i("wallpaper decoded frame is green; not used")
        return null
    }
    return frame
}

/**
 * Pictures of a screensaver in another format than the wallpaper's film (Dolby Vision chosen), so
 * Home comes back on what the screensaver showed (issue #1238): the frame it starts on, made a few
 * seconds ahead where its start is known ([prepareAhead]), else as it starts; then every
 * SAVER_PICTURE_EVERY_MS one a little ahead of where it is. Kept in memory with their glass made,
 * so the nearest becomes the picture at once (Wallpapers.applyLiveFrame), and the film goes on
 * from that frame's own moment. Decoded in the app on every TV: by software, off the video path
 * the screensaver's Dolby Vision decoder holds (Xiaomi MiTV-MFTR0 has one).
 */
internal object SaverFrames {
    class Picture(val film: String, val atMs: Long, val prepared: Wallpapers.PreparedFrame)

    @Volatile var start: Picture? = null
    @Volatile var latest: Picture? = null

    fun clear() {
        start = null
        latest = null
    }

    /** The frame of [film] nearest [atMs], ready to be the picture; null if it cannot be had. */
    suspend fun make(context: android.content.Context, film: String, atMs: Long): Picture? {
        val frame = keyFrameDecodedInApp(context, film, atMs, Wallpapers.screenW, Wallpapers.screenH) ?: return null
        return Picture(film, frame.timeMs, Wallpapers.prepareLiveFrame(frame.bitmap))
    }

    /** A few seconds before Home's screensaver, the frame it is to start on (AerialStart.prepareAhead). */
    suspend fun prepareAhead(context: android.content.Context, film: String, atMs: Long) {
        if (!Wallpapers.moves()) return
        latest = null
        start = make(context, film, atMs)?.also { DiagLog.i("screensaver's first picture made ahead: ${it.film} at ${it.atMs} ms") }
    }

    /** Of those kept, the one of the same film nearest [spot], within SAVER_PICTURE_SLACK_MS. */
    fun nearest(spot: Pair<String, Long>): Picture? = listOfNotNull(start, latest)
        .filter { it.film == spot.first && abs(it.atMs - spot.second) <= SAVER_PICTURE_SLACK_MS }
        .minByOrNull { abs(it.atMs - spot.second) }
}

private const val DECODE_TIMEOUT_MS = 10_000L

/**
 * What this TV allows for the film's frames, kept across starts: a PixelCopy found slow stays slow
 * on the same firmware, so the next start neither tries it (another 0.6-1.7 s held, TCL MT5879) nor
 * shows the frosted glass of an old frame meanwhile. Sets [Wallpapers.filmGlassless].
 */
private object FilmFrames {
    @Volatile private var app: android.content.Context? = null

    fun load(context: android.content.Context) {
        if (app != null) return
        val c = context.applicationContext
        app = c
        val prefs = prefs(c)
        if (prefs.getString(SLOW_KEY, null) == Build.FINGERPRINT) {
            copySlow = true
            pixelCopy = false
        }
        // A copy was under way when the last process ended: it died in the copy itself.
        if (prefs.getString(COPYING_KEY, null) == Build.FINGERPRINT) {
            prefs.edit().remove(COPYING_KEY).putString(CRASHED_KEY, Build.FINGERPRINT).commit()
            DiagLog.i("wallpaper frame copy: the last process ended inside a copy; not copied again on this firmware")
        }
        if (prefs.getString(CRASHED_KEY, null) == Build.FINGERPRINT) {
            copyCrashed = true
            pixelCopy = false
        }
        val forced = DiagLog.filmInApp(c)
        inAppOnly = forced ?: amlogicDecoder(c)
        if (inAppOnly) {
            pixelCopy = false
            DiagLog.i("wallpaper film: frames decoded in the app only, no copies and no retriever (${if (forced != null) "film_in_app set" else "Amlogic's video decoder"})")
        }
        update()
    }

    /**
     * Whether the film's frames are only ever decoded in the app (FilmKeyFrame): never copied off
     * the screen (PixelCopy) nor read by the media server's retriever. Where the video decoder is
     * Amlogic's: on Redmi A85 Pro (MiTV-ASTR0, Android 11, issues #1485 #1517) and Hisense VIDAA_TV
     * T963D4 (Android 11, issue #1759) every copy of the film read black, a retriever frame took
     * 10-22 s while the film played (ACodec omxError 0x90000001), SurfaceFlinger timed out taking
     * Aerial's frames ("DequeueBuffer time out"), and Home froze: the focus stayed put with keys
     * arriving. Only with Full effects, which take a frame for the glass every few seconds; with
     * Smooth, which take none while the film moves, it did not. Set by film_in_app over ADB too.
     */
    @Volatile var inAppOnly = false
        private set

    /**
     * Whether the TV's media codecs list Amlogic's hardware decoders (OMX.amlogic.* before Codec2,
     * c2.amlogic.* after), read from the codec lists once per firmware: not by MediaCodecList,
     * which asks the media server and so could wait on it from wherever this is first asked.
     */
    private fun amlogicDecoder(context: android.content.Context): Boolean {
        val prefs = prefs(context)
        val known = prefs.getString(AMLOGIC_KEY, null)
        if (known?.substringBeforeLast('|') == Build.FINGERPRINT) return known.endsWith("|true")
        val dirs = listOf("/vendor/etc", "/odm/etc", "/system/etc", "/system/vendor/etc")
        val lists = dirs.flatMap { dir ->
            runCatching { java.io.File(dir).listFiles { f -> f.name.startsWith("media_codecs") && f.name.endsWith(".xml") }?.toList() }.getOrNull().orEmpty()
        }
        val found = lists.any { list -> runCatching { containsAscii(list, "OMX.amlogic.") || containsAscii(list, "c2.amlogic.") }.getOrDefault(false) }
        prefs.edit().putString(AMLOGIC_KEY, "${Build.FINGERPRINT}|$found").apply()
        DiagLog.i("wallpaper film: ${lists.size} codec lists read, Amlogic's decoder $found")
        return found
    }

    /**
     * Whether a PixelCopy of the film ended this process on this firmware: Hisense VIDAA_TV MTK9632
     * (m7332, Android 9) crashes in its own YUV detiling (libstagefrighthw_yuv.so, SIGSEGV on the
     * render thread) copying the film, after one copy that came back green; Aerial died every 30 s
     * and Android put its guard's restart off for 4 hours (issue #1447). A native crash cannot be
     * caught, so each copy is marked on disk while under way ([copyStarting]), and a mark found by
     * the next process means it died there.
     */
    @Volatile var copyCrashed = false
        private set

    /** Whether the media server's retriever has opened the film's file neither way (FrameReader.openFailed), in this process. */
    @Volatile var retrieverRefused = false
        private set

    fun refuseRetriever() {
        retrieverRefused = true
        android.os.Handler(android.os.Looper.getMainLooper()).post { update() }
    }

    /** Before a copy: written at once, as the process may not live to write anything after it. */
    fun copyStarting() {
        app?.let { prefs(it).edit().putString(COPYING_KEY, Build.FINGERPRINT).commit() }
    }

    fun copyEnded() {
        app?.let { prefs(it).edit().remove(COPYING_KEY).apply() }
    }

    fun copyWasSlow() {
        copySlow = true
        app?.let { prefs(it).edit().putString(SLOW_KEY, Build.FINGERPRINT).apply() }
        update()
    }

    fun update() {
        val c = app ?: return
        Wallpapers.filmGlassless = fileFramesShut(c)
    }

    /**
     * Whether the media server reads MP4 with TCL's own extractor (TclMPEG4Extractor, built into
     * libmp4extractor.so on TCL MT5879), whose frames never came back and jammed it (FrameReader).
     * Only there does a slow PixelCopy shut the film's file out as well. Elsewhere the file stands
     * in for the slow copy: Xiaomi MiTV-MFFU1 copies a 4K film in 0.7 s, sometimes green, and
     * decodes its key frames from the file in 2-3 s; shut out with the copy, its plate and panels
     * lost their frosted glass the day it first played 4K (2026-11-01). Read once per firmware;
     * an extractor that cannot be read counts as TCL's.
     */
    fun tclExtractor(context: android.content.Context): Boolean {
        tcl?.let { return it }
        val prefs = prefs(context)
        val known = prefs.getString(TCL_KEY, null)
        val found = if (known?.substringBeforeLast('|') == Build.FINGERPRINT) known.endsWith("|true") else {
            val dirs = listOf("/apex/com.android.media/lib64", "/apex/com.android.media/lib", "/system/lib64", "/system/lib")
            // Extractors are plugins of their own from Android 9; before, they are built into
            // libstagefright. Looked for only in the plugins, Android 6-8 found none and counted
            // as TCL's, and a LeTV X4-55 (Android 6) read "no MP4 extractor found" (issue #1444).
            val name = if (Build.VERSION.SDK_INT >= 28) "extractors/libmp4extractor.so" else "libstagefright.so"
            val libs = dirs.map { java.io.File("$it/$name") }.filter { it.exists() }
            val tclFound = libs.isEmpty() || libs.any { lib -> runCatching { containsAscii(lib, "TclMPEG4Extractor") }.getOrDefault(true) }
            prefs.edit().putString(TCL_KEY, "${Build.FINGERPRINT}|$tclFound").apply()
            DiagLog.i("wallpaper film file: ${libs.joinToString { it.path }.ifEmpty { "no MP4 extractor found" }}, TCL's extractor $tclFound")
            tclFound
        }
        tcl = found
        return found
    }

    @Volatile private var tcl: Boolean? = null

    private fun prefs(context: android.content.Context) = context.getSharedPreferences("wallpaper_frames", android.content.Context.MODE_PRIVATE)
    // A new key: "copy_slow" also took slow copies that read black (captureOnce), so each TV tries
    // PixelCopy once more. Where it is truly slow (TCL MT5879) that is one more held copy, then kept.
    private const val SLOW_KEY = "copy_slow_read"
    private const val COPYING_KEY = "copy_under_way"
    private const val CRASHED_KEY = "copy_crashed"
    // A new key: before 1.94 Android 6-8 were read in the wrong place and kept as TCL's.
    private const val TCL_KEY = "tcl_extractor_lib"
    private const val AMLOGIC_KEY = "amlogic_decoder"
}

/**
 * Whether the film's file is not read here: frames are decoded in the app only (FilmFrames.inAppOnly),
 * PixelCopy reads the film but slowly on a TV whose media server would jam on the file
 * (FilmFrames.tclExtractor), or a frame of it has stuck since the TV started (FileFramesStuck). The plate and panels then go without the film's frames
 * (Wallpapers.filmGlassless).
 */
private fun fileFramesShut(context: android.content.Context): Boolean {
    // The platform retriever cannot use the app's Apple TLS connection on Android 5 and 6.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return true
    FilmFrames.load(context)
    return FilmFrames.inAppOnly || (copySlow && FilmFrames.tclExtractor(context)) || FileFramesStuck.now(context) || FilmFrames.retrieverRefused
}

/** Whether [file] holds the ASCII text [text], read in pieces. */
private fun containsAscii(file: java.io.File, text: String): Boolean {
    val needle = text.toByteArray(Charsets.US_ASCII)
    val buffer = ByteArray(64 * 1024 + needle.size)
    file.inputStream().use { input ->
        var kept = 0
        while (true) {
            val read = input.read(buffer, kept, buffer.size - kept)
            if (read <= 0) return false
            val end = kept + read
            outer@ for (i in 0..end - needle.size) {
                for (j in needle.indices) if (buffer[i + j] != needle[j]) continue@outer
                return true
            }
            kept = minOf(needle.size - 1, end)
            System.arraycopy(buffer, end - kept, buffer, 0, kept)
        }
    }
}

/**
 * Whether a frame of the film's file has stuck since the TV started (see FrameReader): the media
 * server stays stuck until then, and every frame asked of it adds a thread to the stuck ones. Kept
 * on disk, so Home started again in the same boot does not ask.
 */
private object FileFramesStuck {
    @Volatile private var stuck: Boolean? = null

    /**
     * A mark from before 1.77 (versionCode 99) is not taken: those versions never cleared one when
     * the call came back, and an update over them kept the plate without frosted glass until the
     * TV restarted (Xiaomi MiTV-MFTR0, 2.8 days up, issue #1140). TCL MT5879, where the call never
     * comes back, has a slow PixelCopy noted as well, which keeps the file out by itself.
     *
     * A mark left by an earlier process counts only where the media server parses MP4 with TCL's
     * extractor (FilmFrames.tclExtractor), the one known to stay jammed until the TV restarts.
     * Elsewhere a slow call comes back in the end, but the process that waited for it may be gone
     * first (updated, killed) and its mark then held for the rest of the boot: Xiaomi MiTV-MFTR0,
     * 2 days up, 1.81 installed that morning, had no frosted plate, top right buttons or panels over
     * the film (2026-11-03, file_stuck=true with no stuck call in that process).
     */
    fun now(context: android.content.Context): Boolean = stuck ?: run {
        val prefs = prefs(context)
        val marked = prefs.getLong(KEY, Long.MIN_VALUE) == bootId(context) &&
            prefs.getInt(KEY_VERSION, 0) >= MARKS_CLEARED_SINCE
        if (marked && !FilmFrames.tclExtractor(context)) {
            prefs.edit().remove(KEY).apply()
            DiagLog.i("wallpaper film file: a stuck mark from an earlier process dropped; read again")
            false
        } else marked
    }.also { stuck = it }

    fun mark(context: android.content.Context) {
        stuck = true
        prefs(context).edit().putLong(KEY, bootId(context)).putInt(KEY_VERSION, app.orchard.tv.BuildConfig.VERSION_CODE).apply()
    }

    /** The stuck call came back: the media server is not jammed. */
    fun clear(context: android.content.Context) {
        stuck = false
        prefs(context).edit().remove(KEY).apply()
    }

    /** The boot count where the TV keeps one (Android 7.0+), else the minute the TV started. */
    private fun bootId(context: android.content.Context): Long {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val count = android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
            if (count >= 0) return count.toLong()
        }
        return -(System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime()) / 60_000L
    }

    private fun prefs(context: android.content.Context) = context.getSharedPreferences("wallpaper_frames", android.content.Context.MODE_PRIVATE)
    private const val KEY = "stuck_boot"
    private const val KEY_VERSION = "stuck_version"
    private const val MARKS_CLEARED_SINCE = 99
}

/**
 * A film file read over HTTP by the app, for a retriever that will not open the address itself:
 * fixed blocks fetched with Range requests, the last few kept, as the retriever goes back and forth
 * between the index and the stretch it decodes.
 */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.M)
private class RangedHttpSource(private val url: String) : android.media.MediaDataSource() {
    private val blocks = object : LinkedHashMap<Long, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?) = size > MAX_BLOCKS
    }
    private val length: Long = fetch(0).let { (first, total) -> blocks[0] = first; total }

    override fun getSize(): Long = length

    @Synchronized
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= length) return -1
        var done = 0
        while (done < size && position + done < length) {
            val at = position + done
            val index = at / BLOCK
            val block = blocks[index] ?: fetch(index).first.also { blocks[index] = it }
            val from = (at - index * BLOCK).toInt()
            if (from >= block.size) break
            val n = minOf(size - done, block.size - from)
            System.arraycopy(block, from, buffer, offset + done, n)
            done += n
        }
        return if (done == 0) -1 else done
    }

    @Synchronized
    override fun close() = blocks.clear()

    /** Block [index], and the file's whole length from the Content-Range header. */
    private fun fetch(index: Long): Pair<ByteArray, Long> {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.setRequestProperty("Range", "bytes=${index * BLOCK}-${(index + 1) * BLOCK - 1}")
            if (c.responseCode != 206) throw java.io.IOException("HTTP ${c.responseCode}")
            val total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                ?: throw java.io.IOException("no length")
            return c.inputStream.use { it.readBytes() } to total
        } finally {
            c.disconnect()
        }
    }

    private companion object {
        const val BLOCK = 512 * 1024L
        const val MAX_BLOCKS = 12
    }
}

/**
 * Why a copied frame is not the film, or null if it looks like one: black; one flat colour; or
 * green, which is what video with its colour planes left at zero reads as: red and blue clip to 0,
 * except that red comes back in the brightest parts (Y above 180), which a test for red under 12
 * missed on bright films. Leaves and grass stay well short of 60 between green and the others.
 */
internal fun unreadable(b: Bitmap): String? {
    var lit = 0
    var green = 0
    var lo = 255
    var hi = 0
    for (y in 1..8) for (x in 1..8) {
        val c = b.getPixel(b.width * x / 9, b.height * y / 9)
        val r = c shr 16 and 0xFF
        val g = c shr 8 and 0xFF
        val bl = c and 0xFF
        if (r + g + bl > 24) lit++
        if (r < 48 && bl < 24 && g > r + 60 && g > bl + 60) green++
        val luma = (r * 3 + g * 6 + bl) / 10
        lo = minOf(lo, luma)
        hi = maxOf(hi, luma)
    }
    return when {
        lit < 3 -> "black"
        green > 32 -> "green"
        hi - lo < 6 -> "flat"
        else -> null
    }
}
