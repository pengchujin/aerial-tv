package app.orchard.tv.ui.home

import app.orchard.tv.system.Receivers
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.text.format.DateFormat
import android.graphics.PorterDuff
import android.graphics.Matrix
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.fadeIn
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import app.orchard.tv.system.DiagLog
import kotlin.math.abs
import kotlin.math.ceil
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import app.orchard.tv.ui.components.frozenDisplay
import app.orchard.tv.ui.components.smoothBorder
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.TextUnit
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.orchard.tv.R
import app.orchard.tv.settings.AerialSettings
import app.orchard.tv.settings.ClockHours
import app.orchard.tv.wallpaper.Images
import app.orchard.tv.system.NetKind
import app.orchard.tv.system.NetworkStatus
import app.orchard.tv.ui.components.Dissolve
import app.orchard.tv.ui.components.Pressable
import app.orchard.tv.ui.components.frozen
import app.orchard.tv.ui.components.glassEdge
import app.orchard.tv.ui.components.rememberFrostSwap
import androidx.compose.ui.graphics.asAndroidPath
import app.orchard.tv.ui.components.smoothRectPath
import app.orchard.tv.ui.theme.Glyph
import app.orchard.tv.ui.theme.GlyphIcon
import app.orchard.tv.ui.theme.LocalReducedMotion
import app.orchard.tv.ui.theme.Motion
import app.orchard.tv.wallpaper.Wallpapers
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type
import app.orchard.tv.ui.components.diagLayer
import app.orchard.tv.weather.Weather
import app.orchard.tv.weather.WeatherKind
import app.orchard.tv.weather.WeatherNow
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Tick on the minute and refresh immediately after waking or a system clock correction. */
@Composable
fun rememberNow(): State<LocalDateTime> {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now = remember { mutableStateOf(LocalDateTime.now()) }
    DisposableEffect(context, lifecycle) {
        fun refresh() { now.value = LocalDateTime.now() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        var registered = false
        fun stop() {
            if (registered) {
                context.unregisterReceiver(receiver)
                registered = false
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    Receivers.register(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                    registered = true
                    refresh()
                }
                Lifecycle.Event.ON_RESUME -> refresh()
                Lifecycle.Event.ON_STOP -> stop()
                else -> Unit
            }
        }
        // A minute-long coroutine delay survives standby with its old value on Hisense VIDAA.
        // Adding the observer also dispatches ON_START/ON_RESUME if already in the foreground.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            stop()
        }
    }
    return now
}

/**
 * The time, 24- or 12-hour as chosen in Personalize ([ClockHours]). 12-hour time has no AM/PM, as on
 * tvOS and the iPhone's lock screen: the screensaver's clock takes over from Home's, and the two
 * must read the same.
 */
private val TIME_FMT_12 = DateTimeFormatter.ofPattern("h:mm")
private val TIME_FMT_24 = DateTimeFormatter.ofPattern("H:mm")

@Composable
fun timeText(now: LocalDateTime): String {
    val context = LocalContext.current
    val hours = AerialSettings.clockHours
    val minuteKey = now.hour * 60 + now.minute
    val twelve = remember(hours, minuteKey) { twelveHour(context, hours) }
    return remember(minuteKey, twelve) { now.format(if (twelve) TIME_FMT_12 else TIME_FMT_24) }
}

/** Whether to show 12-hour time: as chosen, or as the TV is set (24-hour where it says nothing). */
fun twelveHour(context: Context, hours: ClockHours): Boolean = when (hours) {
    ClockHours.H24 -> false
    ClockHours.H12 -> true
    ClockHours.System -> runCatching { android.provider.Settings.System.getString(context.contentResolver, android.provider.Settings.System.TIME_12_24) }.getOrNull() == "12"
}

@Composable
fun dateText(now: LocalDateTime): String {
    val locale = Locale.getDefault()
    val day = now.toLocalDate()
    // zh's best pattern runs the weekday into the date ("M月d日EEEE"); a space keeps them apart.
    val pattern = remember(locale) {
        DateFormat.getBestDateTimePattern(locale, "MMMMdEEEE")
            .replace(Regex("(?<=[^\\s,，'])EEEE"), " EEEE")
            .replace(Regex("EEEE(?=[^\\s,，'])"), "EEEE ")
    }
    // Android's SimpleDateFormat (ICU), not java.time: through desugaring, java.time gave the month
    // its stand-alone form, "23 октябрь" in Russian where a date needs "23 октября".
    return remember(day, locale, pattern) {
        val millis = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        SimpleDateFormat(pattern, locale).format(Date(millis))
    }
}

/**
 * The home background, in two states as on tvOS 26. Focus in the top row: the picture itself, with
 * a plate of Liquid Glass under the row ([plate], in px at scroll 0). Focus down in the grid: the
 * whole screen turns to the plate's glass, the picture frosted and milky, not darkened (issue
 * #727: a darkened picture read as another background), so the plate spreads into it.
 *
 * Everything follows [scroll] (the grid's scroll, [collapse] being where the grid has fully come
 * in), so the change is exactly as fast as the movement that causes it. Nothing is blurred live:
 * the plate shows the part of a frosted copy baked small ahead of time (Images.frost) that lies
 * under it, stretched over the screen through a shader; the grid draws that same small glass
 * stretched. At rest a frame is one full-screen draw (plus the plate in the top row); both
 * pictures are drawn only through the middle of the scroll, since each frame that draws both costs
 * a second full-screen fill (Xiaomi MiTV-MFTR0: 90th percentile 20 -> 30 ms when the crossfade
 * ran end to end). Not the sharp picture dimmed by a colour filter instead: stretching the
 * full-size picture each frame made scrolling slower (MFTR0: median 40 -> 65 ms).
 */
@Composable
fun HomeBackground(
    backdrop: ImageBitmap?,
    frosted: ImageBitmap?,
    plate: Rect?,
    scroll: () -> Float,
    collapse: Float,
    /** How far the aerial wallpaper's film shows through (LiveWallpaper): picture and plate give way to it. */
    cover: () -> Float = { 0f },
    /**
     * Shade what shows through as a picture is shaded: an input's picture, which cannot be shaded
     * ahead. A film is not shaded, moving or stopped, nor is its picture (Wallpapers): shaded, the
     * aerials looked grey, and the screensaver carrying the film on was shaded twice (the owner,
     * Xiaomi MiTV-MFTR0).
     */
    shadeMoving: Boolean = false,
    /**
     * How far the film is stopped (0 to 1) with its glass ready ([frosted]) but its frame not yet
     * the picture, which takes a moment more where the frame is decoded again (Xiaomi
     * MiTV-MFTR0). Meanwhile the plate stands over the paused film, so the top row is back on
     * its glass with the rest of Home, the same plate it keeps once the picture is in.
     */
    filmStopped: () -> Float = { 0f },
    /** How far Home has given way to the screensaver carrying its wallpaper on: the plate goes. */
    toSaver: () -> Float = { 0f },
    /**
     * The glass for a moving film (Wallpapers.filmFrost, or [frosted] until it has one): the plate
     * stays over the film on it. Null where the film has none (an input's picture): the plate is
     * the smoke and the lit edge alone.
     */
    filmGlass: ImageBitmap? = null,
    /** The wallpaper's picture unshaded, shown [saverReveal] of the way and [saverPush] into its draw-in. */
    saverImage: ImageBitmap? = null,
    saverReveal: () -> Float = { 0f },
    saverPush: () -> Float = { 0f },
    /** How far Home is lifted on its shelf, apart from [scroll]: the plate goes up with the row, nothing fades. */
    lift: () -> Float = { 0f },
    /** The chosen wallpaper: a new [frosted] of the same one waits for the top row (see Pictures). */
    wallpaper: String? = null,
    /**
     * The film is the aerial wallpaper's, whose glass for where it stopped is ready once
     * [filmStopped]: until then the grid shows [filmGlass], the glass it had while it moved.
     */
    glassAwaitsStop: Boolean = false,
    /** The grid's own glass, where it is not the picture's ([frosted]): the aerial film's (Wallpapers.clipGlass). */
    gridGlass: ImageBitmap? = null,
    /** The plate's own fade, apart from the scroll (the channel row hides the app row). */
    plateAlpha: () -> Float = { 1f },
) {
    val shade = remember { Images.homeShade.asImageBitmap() }
    Box(Modifier.fillMaxSize()) {
        // Over an input's picture, under the pictures: the shading a picture has.
        if (shadeMoving) Canvas(Modifier.fillMaxSize().diagLayer("shade")) {
            val stopped = maxOf(filmStopped(), cover())
            // Deep in the grid its glass covers everything.
            if (stopped < 0.01f || cover() < 0.01f || scroll() > collapse * 0.7f) return@Canvas
            drawImage(shade, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low, alpha = stopped)
        }
        Box(Modifier.fillMaxSize().diagLayer("picture")) {
            Pictures(backdrop, gridGlass ?: frosted, filmGlass.takeIf { glassAwaitsStop }, wallpaper, scroll, collapse, cover, filmStopped, toSaver, saverReveal)
        }
        if (saverImage != null) Canvas(Modifier.fillMaxSize()) {
            val a = saverReveal()
            if (a > 0.01f) drawDrawingIn(saverImage, saverPush(), a)
        }
        Box(Modifier.fillMaxSize().diagLayer("plate")) {
            // Where the film's frames cannot be had (Wallpapers.filmGlassless), the plate is the one
            // over a still picture, of the picture's glass, over the film moving or stopped: the
            // picture is the frame decoded where the film was let go, and the film goes on from it
            // (LiveWallpaper.goOnFromPicture; owner, TCL MT5879, issue #1238).
            // Its glass follows the film where frames of it are decoded in the app while it moves
            // ([filmGlass], every 15 s), so it is not the colours of a shot long gone.
            val still = Wallpapers.filmGlassless && Wallpapers.moves() && (frosted ?: backdrop) != null
            val film = filmGlass.takeUnless { Wallpapers.filmGlassless }
            Plate(if (still) filmGlass ?: frosted ?: backdrop else frosted ?: backdrop, film, film != null, Wallpapers.filmGlassless, plate, scroll, collapse, cover, filmStopped, toSaver, lift, still, plateAlpha)
        }
    }
}

/**
 * The sharp picture and the grid's glass. A new wallpaper fades in over the old, which stays whole
 * beneath it: crossfaded, the screen dimmed half-way through.
 *
 * The glass the grid shows stays while it shows (issue #727): a new [frosted] of the same
 * [wallpaper] (the aerial film stopped somewhere new: the exact frame's glass a few seconds after
 * it stopped) waits until the glass is out of sight, on the top row, where the plate takes it over
 * with its own fade. A film that has just stopped shows [filmGlass], the glass it had moving, until
 * the glass of where it stopped is in, which is mostly that same frame's (LiveWallpaper): holding
 * the grid's glass back meanwhile showed the film sharp as the grid came in, then frosted.
 */
@Composable
private fun Pictures(
    backdrop: ImageBitmap?,
    frosted: ImageBitmap?,
    filmGlass: ImageBitmap?,
    wallpaper: String?,
    scroll: () -> Float,
    collapse: Float,
    cover: () -> Float,
    filmStopped: () -> Float,
    toSaver: () -> Float,
    saverReveal: () -> Float,
) {
    // The grid's glass goes as the film carries on into the screensaver, as the apps do: the
    // screensaver over it is see-through, and the film showed frosted under it.
    fun gridGlass(): Float = (((scroll() / collapse).coerceIn(0f, 1f) - 0.3f) / 0.4f).coerceIn(0f, 1f) * (1f - toSaver())
    fun moving(): Boolean = filmGlass != null && cover() > 0.01f && filmStopped() < 0.99f
    var held by remember { mutableStateOf(frosted to wallpaper) }
    LaunchedEffect(frosted, wallpaper) {
        if (wallpaper == held.second) snapshotFlow { gridGlass() < 0.01f || moving() }.first { it }
        held = frosted to wallpaper
    }
    // An updated still of the live aerial is already the cover for the returning film.
    // Keep one state per live session so Dissolve never fades from a stale frame.
    // On switching away, the outgoing layer still reads its own last picture.
    val livePicture = if (wallpaper == Wallpapers.LIVE) rememberUpdatedState(backdrop) else null
    Dissolve(
        targetState = (if (livePicture == null) backdrop else null) to livePicture,
        durationMs = 450,
        easing = Motion.EaseOut,
        modifier = Modifier.fillMaxSize(),
        label = "ambient",
    ) { (picture, live) ->
        val bmp = live?.value ?: picture
        // In "Follow App" mode there is no frosted copy: the app's light is small and soft
        // already, so it makes the glass itself, changing with it.
        val own = remember(bmp, frosted == null) { bmp?.takeIf { frosted == null }?.let(::plateTinted) }
        Canvas(Modifier.fillMaxSize()) {
            val film = cover()
            // On the top row, the film alone through the window: nothing of Compose's full-screen.
            if (film > 0.99f && scroll() < collapse * 0.3f) return@Canvas
            // Once the carried photo screensaver fully covers the screen, skip drawing the occluded backdrop.
            if (saverReveal() >= 0.99f) return@Canvas
            if (bmp == null) {
                drawRect(Color.Black)
                return@Canvas
            }
            val full = IntSize(size.width.roundToInt(), size.height.roundToInt())
            // The sharp picture and the grid's glass cross only through the middle of the
            // scroll; each end is one full-screen draw.
            val g = gridGlass()
            if (g < 0.99f && film < 0.99f) drawImage(bmp, dstSize = full, filterQuality = FilterQuality.Low, alpha = 1f - film)
            if (own != null && g > 0.01f) drawImage(own, dstSize = full, filterQuality = FilterQuality.Low, alpha = g)
        }
    }
    // The glass of the chosen wallpaper: a new wallpaper fades in, a new glass of the same one is
    // put in only where it does not show.
    AnimatedContent(
        targetState = held,
        contentKey = { it.second },
        transitionSpec = {
            (fadeIn(tween(450, easing = Motion.EaseOut)) togetherWith ExitTransition.KeepUntilTransitionsFinished).using(null)
        },
        modifier = Modifier.fillMaxSize(),
        label = "glass",
    ) { (frost, _) ->
        val glass = remember(frost) { frost?.let(::plateTinted) }
        val moved = remember(filmGlass) { filmGlass?.let(::plateTinted) }
        Canvas(Modifier.fillMaxSize()) {
            val g = gridGlass()
            if (g < 0.01f) return@Canvas
            val src = (if (moving()) moved else null) ?: glass ?: return@Canvas
            drawImage(src, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low, alpha = g)
        }
    }
}

/**
 * The plate under the top row, one layer over whatever is behind it: the picture, or the film
 * once stopped. It gives way only to a moving film, so the swap from the paused film to its
 * picture leaves it as it is. A new glass fades in over the old one, which stays whole beneath
 * it: two plates fading against each other let what is behind show through halfway.
 *
 * Under it, while a film moves, the film's plate ([film]): a film under the window cannot be
 * blurred, so a small key frame of it, frosted, a few seconds old (LiveWallpaper), lies
 * [FILM_FROST] of the way over the film, and a smoke tint and the lit edge over both. The film
 * shows through moving, so the frame's lag reads as the glass's softness. With no [film] (an
 * input's picture) only the smoke and the edge. Drawn only as the plate
 * moves or a new frame fades in, every [GLASS_EVERY_MS]: the film plays with Compose all but still.
 */
@Composable
private fun Plate(glass: ImageBitmap?, film: ImageBitmap?, filmPlate: Boolean, deepSmoke: Boolean, plate: Rect?, scroll: () -> Float, collapse: Float, cover: () -> Float, filmStopped: () -> Float, toSaver: () -> Float, lift: () -> Float, stillOverFilm: Boolean = false, plateAlpha: () -> Float = { 1f }) {
    var shown by remember { mutableStateOf(glass) }
    var under by remember { mutableStateOf<ImageBitmap?>(null) }
    val swap = remember { Animatable(1f) }
    fun visibility(): Float {
        val rest = 1f - smooth(((scroll() / collapse).coerceIn(0f, 1f) / 0.55f).coerceIn(0f, 1f))
        // [stillOverFilm]: the still plate over the film too, moving or not.
        return rest * (if (stillOverFilm) 1f else 1f - cover() * (1f - filmStopped())) * (1f - toSaver()) * plateAlpha()
    }
    LaunchedEffect(glass) {
        if (glass === shown) return@LaunchedEffect
        // Not on screen (a moving film, or the grid): the new glass simply takes over. Faded in
        // over the old one, a plate appearing for a stopped film would flash the last film's colours.
        if (visibility() < 0.05f) {
            shown = glass
            under = null
            swap.snapTo(1f)
            return@LaunchedEffect
        }
        under = shown.takeIf { swap.value > 0.5f } ?: under
        shown = glass
        swap.snapTo(0f)
        swap.animateTo(1f, tween(450, easing = Motion.EaseOut))
        under = null
    }
    // Each glass and each new frame is baked off the main thread. Baked while drawing, the film's
    // frames held up a frame every few seconds (Xiaomi MiTV-MFTR0: frames of 50-70 ms), and the
    // glass of a film that had just stopped took the main thread for about 37 ms of a menu's
    // opening. A glass not baked yet is not drawn; until then the one before it stays.
    val density = LocalDensity.current
    var screen by remember { mutableStateOf(Size.Zero) }
    suspend fun baked(glass: ImageBitmap?): ImageBitmap? {
        // A film's plate is never the still glass (below): nothing to bake.
        if (glass == null || plate == null || screen == Size.Zero || filmPlate) return null
        val size = screen
        return withContext(Dispatchers.Default) {
            bakePlate(plateTinted(glass), size, plate, with(density) { PlateCorner.toPx() }, with(density) { 1.2.dp.toPx() })
        }
    }
    val top by produceState<ImageBitmap?>(null, shown, plate, screen) { value = baked(shown) }
    val bottom by produceState<ImageBitmap?>(null, under, plate, screen) { value = baked(under) }
    var filmTop by remember { mutableStateOf<ImageBitmap?>(null) }
    var filmBottom by remember { mutableStateOf<ImageBitmap?>(null) }
    var smoke by remember { mutableStateOf<ImageBitmap?>(null) }
    val filmSwap = remember { Animatable(1f) }
    LaunchedEffect(plate, screen, deepSmoke, filmPlate) {
        if (plate == null || screen == Size.Zero || (!filmPlate && !deepSmoke && !Wallpapers.moves() && !Wallpapers.isSource())) {
            smoke = null
            return@LaunchedEffect
        }
        smoke = withContext(Dispatchers.Default) { bakePlate(smokeGlass(if (deepSmoke) FILM_SMOKE_ALONE else FILM_SMOKE), screen, plate, with(density) { PlateCorner.toPx() }, with(density) { 1.2.dp.toPx() }) }
    }
    LaunchedEffect(film, plate, screen) {
        if (film == null || plate == null || screen == Size.Zero) {
            filmTop = null
            filmBottom = null
            return@LaunchedEffect
        }
        val baked = withContext(Dispatchers.Default) { bakePlate(plateTinted(film), screen, plate, with(density) { PlateCorner.toPx() }, 0f, edge = false) }
        // Not on screen: the new frame simply takes over.
        if (filmTop == null || cover() < 0.01f) {
            filmTop = baked
            filmBottom = null
            filmSwap.snapTo(1f)
            return@LaunchedEffect
        }
        filmBottom = filmTop.takeIf { filmSwap.value > 0.5f } ?: filmBottom
        filmTop = baked
        filmSwap.snapTo(0f)
        filmSwap.animateTo(1f, tween(FILM_SWAP_MS, easing = Motion.EaseOut))
        filmBottom = null
    }
    val frostPaint = remember { androidx.compose.ui.graphics.Paint() }

    Canvas(Modifier.fillMaxSize().onSizeChanged { screen = Size(it.width.toFloat(), it.height.toFloat()) }) {
        if (plate == null) return@Canvas
        // A film's plate stays the film's, moving or stopped: switched to the still glass as the
        // film stopped (a menu, Control Center, the grid), it turned from see-through to frosted
        // all over, another colour (the owner, Xiaomi MiTV-MFTR0).
        val alpha = if (filmPlate) 0f else visibility()
        // The film's plate, while the film shows and the plate over a picture does not hide it.
        // With no frame to frost (an input's picture, which cannot be copied) it is the smoke and
        // the lit edge alone, so the top row keeps a plate over anything.
        val base = (1f - smooth(((scroll() / collapse).coerceIn(0f, 1f) / 0.55f).coerceIn(0f, 1f))) * (1f - toSaver()) * plateAlpha()
        val frame = filmTop
        val edge = smoke
        if (!stillOverFilm && edge != null && (filmPlate || cover() > 0.01f) && alpha < 0.99f && base > 0.01f) {
            val p = (scroll() / collapse).coerceIn(0f, 1f)
            val r = plate.translate(0f, -scroll() - lift()).inflate(PlateSwell.toPx() * smooth((p / 0.55f).coerceIn(0f, 1f)))
            val t = filmSwap.value
            val under = filmBottom
            // The old frame whole under the new, both in one layer laid over the film at FILM_FROST.
            if (frame != null && t < 1f && under != null) {
                frostPaint.alpha = FILM_FROST * base
                drawContext.canvas.saveLayer(r, frostPaint)
                drawBaked(under, r, 1f)
                drawBaked(frame, r, t)
                drawContext.canvas.restore()
            } else if (frame != null) {
                drawBaked(frame, r, FILM_FROST * base)
            }
            drawBaked(edge, r, base)
        }

        // The plate rides with its row and dissolves into the frosted background: it fades
        // over the first half of the scroll, swelling a little as if lifting off, and settles
        // back the same way when focus returns to the top row. Kept small on purpose: the
        // whole screen shrinking back into the plate read as too much.
        val p = (scroll() / collapse).coerceIn(0f, 1f)
        val rest = 1f - smooth((p / 0.55f).coerceIn(0f, 1f))
        if (alpha < 0.01f) return@Canvas
        val grow = PlateSwell.toPx() * (1f - rest)
        val r = plate.translate(0f, -scroll() - lift()).inflate(grow)
        val t = swap.value
        val below = bottom.takeIf { under != null }
        if (t < 1f) below?.let { drawBaked(it, r, alpha) }
        top?.let { drawBaked(it, r, if (below != null) alpha * t else alpha) }
    }
}

/** A plate baked at its resting place, drawn stretched to [at]. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBaked(image: ImageBitmap, at: Rect, alpha: Float) = drawImage(
    image,
    dstOffset = IntOffset(at.left.roundToInt(), at.top.roundToInt()),
    dstSize = IntSize(at.width.roundToInt(), at.height.roundToInt()),
    alpha = alpha,
    filterQuality = FilterQuality.Low,
)

private fun smooth(x: Float) = x * x * (3f - 2f * x)

/** The film plate's tint over the film and its frosted frame, as one pixel the plate stretches. */
private fun smokeGlass(color: Int): ImageBitmap =
    android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        .apply { eraseColor(color) }.asImageBitmap()

/** How much of the film plate is its frosted key frame; the rest is the film itself, moving. */
private const val FILM_FROST = 0.55f

/**
 * The film plate's smoke: a little black, so the tiles keep their contrast over a bright film.
 * Deeper since the film is not shaded (18% before): the shade had darkened the film under it too.
 */
private val FILM_SMOKE = android.graphics.Color.argb(72, 0, 0, 0)

/**
 * With no frosted frame under it (Wallpapers.filmGlassless): a milky white veil, not smoke. Black
 * (40%) made the plate a dark slab over the film, nothing like glass (the owner, TCL MT5879,
 * 2026-11-01). White lifts it as glass lit from within, as Tigris and CleanTV do with no blur; the
 * lit edge does the rest. The plate with a frosted frame (FILM_SMOKE) the owner keeps as it is.
 */
private val FILM_SMOKE_ALONE = android.graphics.Color.argb(38, 255, 255, 255)

/** A new key frame fades in over the last: slow, as the glass is soft, and seldom (GLASS_EVERY_MS). */
private const val FILM_SWAP_MS = 700

/** The Liquid Glass plate under the top row: how far it reaches past the tiles, and its corners. */
val PlatePadH = 26.dp
val PlatePadV = 20.dp
private val PlateCorner = 32.dp

/** Panels' background (PanelBackdrop): the frosted picture under this much black. */
private const val GRID_SHADE = 0.55f

/** How much the plate swells as it dissolves into the grid's background. */
private val PlateSwell = 14.dp

/** The plate's tint: the frosted picture a little darker, lifted with white, so it reads as milky glass. */
private val PlateTint = floatArrayOf(
    0.8f, 0f, 0f, 0f, 30f,
    0f, 0.8f, 0f, 0f, 30f,
    0f, 0f, 0.8f, 0f, 30f,
    0f, 0f, 0f, 1f, 0f,
)

/** The glass picture with the plate's tint applied ahead of time, so the plate is one plain draw. */
internal fun plateTinted(src: ImageBitmap): ImageBitmap {
    val bmp = src.asAndroidBitmap()
    val soft = if (android.os.Build.VERSION.SDK_INT >= 26 && bmp.config == android.graphics.Bitmap.Config.HARDWARE) {
        bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
    } else bmp
    val out = android.graphics.Bitmap.createBitmap(soft.width, soft.height, android.graphics.Bitmap.Config.ARGB_8888)
    val paint = android.graphics.Paint().apply { colorFilter = android.graphics.ColorMatrixColorFilter(PlateTint) }
    android.graphics.Canvas(out).drawBitmap(soft, 0f, 0f, paint)
    if (soft !== bmp) soft.recycle()
    return out.frozen().asImageBitmap()
}

/**
 * The part of [glass] (stretched over [screen]) under [plate], cut to the plate's outline, with its
 * lit edge: glass, continuous outline and lit edge baked into one picture at the plate's resting
 * place and size, stretched as it swells and riding up with its row as it fades. The GPU draws one
 * image. Composing them in shaders while drawing (1.27) came out solid white on older GPUs (Xiaomi
 * MiTV-ASTP0, Android 9, Mali-G31, issue #183; a HuiQu projector, #181) and drawn apart they cost
 * 3 ms more a frame than the plain rounded plate.
 */
private fun bakePlate(glass: ImageBitmap, screen: Size, plate: Rect, radius: Float, rim: Float, edge: Boolean = true): ImageBitmap {
    val w = plate.width.roundToInt().coerceAtLeast(1)
    val h = plate.height.roundToInt().coerceAtLeast(1)
    val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(out)
    val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
        shader = android.graphics.BitmapShader(
            glass.asAndroidBitmap(),
            android.graphics.Shader.TileMode.CLAMP,
            android.graphics.Shader.TileMode.CLAMP,
        ).apply {
            setLocalMatrix(Matrix().apply { setScale(screen.width / glass.width, screen.height / glass.height); postTranslate(-plate.left, -plate.top) })
        }
    }
    canvas.drawPath(smoothRectPath(Rect(0f, 0f, w.toFloat(), h.toFloat()), radius).asAndroidPath(), fill)
    if (edge) canvas.drawBitmap(glassEdge(w, h, radius, rim).asAndroidBitmap(), 0f, 0f, null)
    return out.frozenDisplay().asImageBitmap()
}

/**
 * What Home shows behind panels. Folders and Hidden Apps open on Home frosted, as on tvOS: the
 * grid's frosted background fading over it [frost] of the way, one full-screen draw of a small
 * picture (in "Follow App" mode, which has none, a dark veil). Control Center keeps Home sharp
 * under a dark [veil], its own panel the glass (1.41 frosted all of Home behind it too, which
 * owners took for everything gone blurry).
 */
@Composable
fun PanelBackdrop(frosted: ImageBitmap?, frost: () -> Float, veil: () -> Float) {
    val (shown, under, swap) = rememberFrostSwap(frosted)
    val dark = remember(shown) { shown?.let { darkened(it, GRID_SHADE) } }
    val darkUnder = remember(under) { under?.let { darkened(it, GRID_SHADE) } }
    Canvas(Modifier.fillMaxSize()) {
        val f = frost()
        if (f >= 0.01f) {
            val full = IntSize(size.width.roundToInt(), size.height.roundToInt())
            val t = swap()
            if (dark == null) drawRect(Color.Black, alpha = 0.55f * f)
            else if (darkUnder != null && t < 1f) {
                drawImage(darkUnder, dstSize = full, filterQuality = FilterQuality.Low, alpha = f)
                drawImage(dark, dstSize = full, filterQuality = FilterQuality.Low, alpha = f * t)
            } else drawImage(dark, dstSize = full, filterQuality = FilterQuality.Low, alpha = f)
        }
        val v = veil()
        if (v >= 0.01f) drawRect(Color.Black, alpha = 0.45f * v)
    }
}

/** A small picture darkened ahead of time, so the grid's background costs no tint per frame. */
private fun darkened(src: ImageBitmap, alpha: Float): ImageBitmap {
    val out = src.asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    android.graphics.Canvas(out).drawColor(android.graphics.Color.argb((alpha * 255).roundToInt(), 0, 0, 0))
    return out.asImageBitmap()
}

/**
 * The large clock, as on the lock screen: the date (in Chinese, with the lunar one) over the time
 * in heavy digits, and under it the weather, the city it is for (issue #59) and today's high and
 * low. Left or right, the three lines share one edge, the tiles' edge. Each line's box is its
 * capitals' height ([capBox]), so the gaps between them are the gaps a reader sees. A soft shadow
 * keeps them readable on bright photos. The clock screensaver shows the same.
 */
@Composable
fun ShelfClock(
    now: LocalDateTime,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
    /** How far the time has moved to the screensaver's place ([toSaverClock]); the date and weather go. */
    toSaver: () -> Float = { 0f },
    /** The screensaver is up over Home, carrying this clock: it wanders as the screensaver's does. */
    saving: Boolean = false,
    /** The screensaver is carrying Home's wallpaper on: the date and weather go before the time moves. */
    away: Boolean = false,
) {
    val drift = heldDrift(saving, now)
    val shadow = Shadow(Color.Black.copy(alpha = 0.28f), Offset(0f, 2f), blurRadius = 18f)
    // The Chinese calendar's date and the weather's details in white too, only lighter in weight:
    // dimmed, they faded into an unshaded film (the owner, Xiaomi MiTV-MFTR0).
    val second = SpanStyle(fontWeight = FontWeight.W500)
    // Gone in the first 400 ms, while the time has barely set off (its 2 s ease-in-out). Fading
    // along its progress (1.52), they were still there as the time rose through the date, and over
    // a moving film, at 8-10 frames a second on Xiaomi MiTV-MFTR0, they read as cut away in steps.
    // Back on Home they return once the time is nearly in place (CLOCK_BACK_MS), as they went.
    val reduced = LocalReducedMotion.current
    val asideGone by animateFloatAsState(
        if (away) 1f else 0f,
        if (reduced) snap() else if (away) tween(400, easing = Motion.EaseOut) else tween(400, delayMillis = CLOCK_BACK_MS * 7 / 10, easing = Motion.EaseOut),
        label = "clock-aside",
    )
    val aside = Modifier.graphicsLayer {
        alpha = 1f - asideGone
        // No offscreen buffer: it would be the line's capBox, and while the line faded the Chinese,
        // the icon and the shadow above and below it were cut off, the whole line springing open
        // as the fade ended (the owner, Xiaomi MiTV-MFTR0).
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
    Column(modifier, horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
        // On a TV set to Chinese, the Chinese calendar's date follows, as on the iPhone's lock screen.
        val lunar = if (Locale.getDefault().language == "zh") Lunar.text(now.toLocalDate()) else null
        BasicText(
            buildAnnotatedString {
                append(dateText(now))
                if (lunar != null) withStyle(second) { append("  $lunar") }
            },
            style = Type.ClockDate.copy(shadow = shadow),
            modifier = aside.capBox(Type.ClockDate.fontSize),
        )
        val context = LocalContext.current
        val softDigits = remember { DiagLog.softClock(context) }
        var timeLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
        BasicText(
            timeText(now),
            style = Type.Clock.copy(shadow = shadow),
            modifier = Modifier.padding(top = 16.dp)
                .toSaverClock(toSaver, Type.Clock.fontSize, 0.dp, drift)
                .capBox(Type.Clock.fontSize)
                .then(if (softDigits) Modifier.softwareText({ timeLayout }, toSaver) else Modifier),
            onTextLayout = { timeLayout = it },
        )
        val atMs = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        Weather.shown(atMs)?.takeIf { AerialSettings.showWeather }?.let { w ->
            val place = Weather.place?.takeIf { it.length <= 12 }
            val range = if (w.high != null && w.low != null) stringResource(R.string.weather_high_low, w.high, w.low) else null
            val age = Weather.hoursOld(w, atMs)?.let { stringResource(R.string.weather_hours_ago, it) }
            val detail = listOfNotNull(place, stringResource(conditionName(w.kind)), range, age).joinToString(" · ")
            Row(aside.padding(top = 18.dp).capBox(Type.ClockDetail.fontSize), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(glyphFor(w), Color.White, 18.dp, Modifier.padding(end = 7.dp))
                BasicText(
                    buildAnnotatedString {
                        append(stringResource(R.string.weather_temperature, w.celsius))
                        withStyle(second) { append("  $detail") }
                    },
                    style = Type.ClockDetail.copy(shadow = shadow),
                )
            }
        }
    }
}

/**
 * How far the clock has wandered with the screensaver ([saverDrift]), held once it ends: the time
 * goes back from where it was, the wander shrinking with the rest of the way ([toSaverClock]).
 * Dropped at once on waking, the time jumped up to 24 dp in the first frame of its way back.
 */
@Composable
private fun heldDrift(saving: Boolean, now: LocalDateTime): () -> DpOffset {
    val held = remember { mutableStateOf(DpOffset.Zero) }
    val live = if (saving) saverDrift(now) else null
    return remember(saving, live) {
        {
            if (live != null) live().also { held.value = it } else held.value
        }
    }
}

/** Inter's cap top below the top of a line of natural height, as a share of the font size. */
private const val CAP_TOP = 0.242f

/** Inter's cap height (and its digits' height), as a share of the font size. */
private const val CAP_HEIGHT = 0.727f

/**
 * Carries Home's time to where the screensaver shows it, top right and at its size, as [progress]
 * goes from 0 to 1: when the screensaver carries on the aerial wallpaper's film, Home's clock
 * becomes the screensaver's rather than one fading out and another in. [fontSize] is the time's
 * size on Home and [capTop] where its digits' cap top lies in this element's box.
 */
private fun Modifier.toSaverClock(progress: () -> Float, fontSize: TextUnit, capTop: Dp, drift: () -> DpOffset = { DpOffset.Zero }): Modifier = composed {
    // Where Home lays the time out, read before this element's own transform.
    var placed by remember { mutableStateOf<Pair<Rect, Float>?>(null) }
    onGloballyPositioned { placed = it.boundsInRoot() to it.findRootCoordinates().size.width.toFloat() }
        .graphicsLayer {
            val p = progress()
            val (box, rootW) = placed ?: return@graphicsLayer
            if (p <= 0f) return@graphicsLayer
            val d = drift()
            val s = SaverClockStyle.fontSize.toPx() / fontSize.toPx()
            val k = 1f + (s - 1f) * p
            transformOrigin = TransformOrigin(0f, 0f)
            scaleX = k
            scaleY = k
            val targetCapTop = SaverClockTop.toPx() + SaverClockStyle.fontSize.toPx() * CAP_TOP
            val targetLeft = if (AerialSettings.clockRight) rootW - SaverClockSide.toPx() - box.width * s else SaverClockSide.toPx()
            translationX = p * (targetLeft - box.left + d.x.toPx())
            translationY = p * (targetCapTop - s * capTop.toPx() - box.top + d.y.toPx())
            // The screensaver shows no time: Home's goes as the screensaver comes.
            if (!AerialSettings.screensaverClock) alpha = 1f - p
            // Its shadow lies outside the capBox: an offscreen buffer would cut it as it fades.
            compositingStrategy = CompositingStrategy.ModulateAlpha
        }
}

/**
 * Draws a line of text from a picture made on the CPU, while [moving] is 0: the GPU's own way with
 * glyphs this large left the big clock's slopes and curves jagged on ZTE W152D (Amlogic S905L4,
 * Mali-450, OpenGL ES 2), where drawing Home in software (soft_layer) made them smooth (issue
 * #1658). Only where [DiagLog.softClock] says so. While the time moves to the screensaver's place,
 * scaled down, the text is drawn as usual: a picture shrunk to a third would shimmer.
 */
private fun Modifier.softwareText(layout: () -> TextLayoutResult?, moving: () -> Float) = drawWithCache {
    val text = layout()
    val shadow = text?.layoutInput?.style?.shadow
    // Room for the shadow, which lies outside the text's box.
    val pad = shadow?.let { ceil(it.blurRadius + maxOf(abs(it.offset.x), abs(it.offset.y))).toInt() + 2 } ?: 0
    val w = text?.let { ceil(it.size.width.toFloat()).toInt() + 2 * pad } ?: 0
    val h = text?.let { ceil(it.size.height.toFloat()).toInt() + 2 * pad } ?: 0
    val picture = if (text != null && w > 0 && h > 0) {
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(bitmap), Size(w.toFloat(), h.toFloat())) {
            translate(pad.toFloat(), pad.toFloat()) { drawText(text) }
        }
        bitmap
    } else null
    onDrawWithContent {
        if (picture == null || moving() > 0f) drawContent()
        else drawImage(picture, Offset(-pad.toFloat(), -pad.toFloat()))
    }
}

/**
 * Lays a line of text out as just its capitals' height, from their top to the baseline, drawn where
 * it was: so a line's box is the ink a reader sees, and lines line up by their tops and baselines.
 * Descenders and accents hang outside the box.
 */
private fun Modifier.capBox(fontSize: TextUnit) = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val baseline = p[FirstBaseline].takeIf { it != AlignmentLine.Unspecified } ?: p.height
    val top = (baseline - fontSize.toPx() * CAP_HEIGHT).roundToInt().coerceAtLeast(0)
    layout(p.width, baseline - top) { p.place(0, -top) }
}

private fun conditionName(kind: WeatherKind): Int = when (kind) {
    WeatherKind.Clear -> R.string.weather_clear
    WeatherKind.PartlyCloudy -> R.string.weather_partly_cloudy
    WeatherKind.Cloudy -> R.string.weather_cloudy
    WeatherKind.Fog -> R.string.weather_fog
    WeatherKind.Rain -> R.string.weather_rain
    WeatherKind.Snow -> R.string.weather_snow
    WeatherKind.Thunder -> R.string.weather_thunder
}

/**
 * The small clock: the time and the weather in one quiet line in the top left, level with the status
 * pill, so the wallpaper keeps the rest of the screen. A soft shadow keeps it readable on photos.
 * No date: tried for issue #104, the owner found the line too busy (2026-11-08).
 */
@Composable
fun CornerClock(now: LocalDateTime, modifier: Modifier = Modifier, toSaver: () -> Float = { 0f }, saving: Boolean = false) {
    val drift = heldDrift(saving, now)
    val dim = Color.White.copy(alpha = 0.92f)
    val shadow = Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 8f)
    // The weather goes as the time moves to the screensaver's place.
    val aside = Modifier.graphicsLayer {
        alpha = 1f - (toSaver() * 2.5f).coerceIn(0f, 1f)
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
    Row(modifier.height(34.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(
            timeText(now), style = Type.SmallClock.copy(fontSize = Type.Title.fontSize, color = dim, shadow = shadow),
            modifier = Modifier.toSaverClock(toSaver, Type.Title.fontSize, Type.Title.fontSize.value.dp * CAP_TOP, drift),
        )
        val atMs = now.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        Weather.shown(atMs)?.takeIf { AerialSettings.showWeather }?.let { w ->
            GlyphIcon(glyphFor(w), dim, 18.dp, aside.padding(start = 16.dp, end = 6.dp))
            val place = Weather.place?.takeIf { it.length <= 12 }
            val age = Weather.hoursOld(w, atMs)?.let { " · " + stringResource(R.string.weather_hours_ago, it) }.orEmpty()
            BasicText(listOfNotNull(place, stringResource(R.string.weather_temperature, w.celsius)).joinToString(" ") + age, style = Type.Headline.copy(color = dim, shadow = shadow), modifier = aside)
        }
    }
}

private fun glyphFor(w: WeatherNow): Glyph = when (w.kind) {
    WeatherKind.Clear -> if (w.day) Glyph.Sun else Glyph.Moon
    WeatherKind.PartlyCloudy -> if (w.day) Glyph.CloudSun else Glyph.Cloud
    WeatherKind.Cloudy -> Glyph.Cloud
    WeatherKind.Fog -> Glyph.CloudFog
    WeatherKind.Rain -> Glyph.CloudRain
    WeatherKind.Snow -> Glyph.CloudSnow
    WeatherKind.Thunder -> Glyph.CloudBolt
}

/** "VPN" in a thin frame beside the network glyph while a VPN is up, as iOS's status bar has it (issue #809). */
@Composable
fun VpnBadge(color: Color, modifier: Modifier = Modifier, fontSize: TextUnit = 10.sp) {
    BasicText(
        stringResource(R.string.net_vpn),
        style = Type.Caption.copy(color = color, fontSize = fontSize, fontWeight = FontWeight.W700, letterSpacing = 0.04.em),
        modifier = modifier
            .smoothBorder(1.2.dp, color, 4.dp)
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/**
 * Top right: network and, once the shelf clock has scrolled away, the time. Focusable: it is
 * where Up from the top row leads, and it opens Control Center.
 */
@Composable
fun StatusPill(
    now: LocalDateTime,
    network: NetworkStatus,
    showTime: Boolean,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onFocused: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Pressable(
        onClick = onClick,
        enabled = enabled,
        focusRequester = focusRequester,
        focusedScale = 1.08f,
        modifier = modifier,
        label = stringResource(R.string.cc_title),
    ) { state ->
        LaunchedEffect(state.focused) { onFocused(state.focused) }
        val bg by animateColorAsState(
            if (state.focused) Palette.Focus else Color.Transparent,
            tween(160, easing = Motion.EaseOut), label = "pill-bg",
        )
        val fg = if (state.focused) Palette.OnFocus else Color.White.copy(alpha = 0.9f)
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .drawBehind { drawRect(bg) }
                .height(34.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val glyph = when (network.kind) {
                NetKind.Wifi -> Glyph.Wifi
                NetKind.Ethernet -> Glyph.Ethernet
                NetKind.Offline -> Glyph.Offline
            }
            GlyphIcon(glyph, fg, 17.dp, level = network.level)
            if (network.vpn) VpnBadge(fg)
            rememberBattery()?.let { BatteryBadge(it, fg) }
            if (showTime) {
                BasicText(timeText(now), style = Type.Headline.copy(color = fg))
            }
            GlyphIcon(Glyph.Switches, fg, 17.dp)
        }
    }
}

/** The battery, where the device runs on one (issue #1426: GOOVIS D4 headset). */
data class Battery(val percent: Int)

/**
 * The battery's level while Home shows, from the system's battery broadcast (sent on each change
 * of a percent or of the plug), or null: no battery, or plugged in. Only a device running on its
 * battery shows it. Boxes and TVs on mains power claim one all the same: a MECOOL KM9PRO box
 * (S905L3AB, Android 9, issue #1671) answers "present, USB, charging, 42%" for good, an e900v22c
 * box (#1681) and a no-name TV (#1673) showed a level too, and a tablet made into a box (#1673)
 * sits plugged in at 85%. A TV with none answers "level 100, plugged in" (Xiaomi MiTV-MFTR0) with present=false.
 * Android 4.4 boxes and TVs with no battery and no plug answer "present, level 0, status unknown"
 * (SHARP LCD-xxBEL7A-C #1708, CM201-2 box #1701, both on Lite): a real battery always reports
 * charging, discharging or full, and one at 0% has already turned the device off.
 */
@Composable
private fun rememberBattery(): Battery? {
    val context = LocalContext.current
    var battery by remember { mutableStateOf<Battery?>(null) }
    DisposableEffect(Unit) {
        fun read(i: android.content.Intent?) {
            if (i == null || !i.getBooleanExtra(android.os.BatteryManager.EXTRA_PRESENT, false)) { battery = null; return }
            val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val percent = (i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) * 100 / scale)
            val plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0
            val unknown = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, 0) ==
                android.os.BatteryManager.BATTERY_STATUS_UNKNOWN
            battery = if (percent <= 0 || plugged || unknown) null else Battery(percent)
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) = read(i)
        }
        read(runCatching { context.registerReceiver(receiver, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) }.getOrNull())
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    return battery
}

/** A battery outline filled to its level, and the percent; red at 20% and under. */
@Composable
private fun BatteryBadge(battery: Battery, fg: Color) {
    val fill = if (battery.percent <= 20) Palette.Red else fg
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        BasicText("${battery.percent}%", style = Type.Callout.copy(color = fg))
        Canvas(Modifier.size(22.dp, 11.dp)) {
            val stroke = 1.2.dp.toPx()
            val body = Size(size.width - 2.5.dp.toPx(), size.height)
            drawRoundRect(fg.copy(alpha = 0.55f), size = body, cornerRadius = CornerRadius(3.dp.toPx()), style = Stroke(stroke))
            drawRoundRect(
                fg.copy(alpha = 0.55f), topLeft = Offset(body.width + 0.8.dp.toPx(), size.height * 0.32f),
                size = Size(1.7.dp.toPx(), size.height * 0.36f), cornerRadius = CornerRadius(1.dp.toPx()),
            )
            val inset = stroke + 1.dp.toPx()
            drawRoundRect(
                fill, topLeft = Offset(inset, inset),
                size = Size((body.width - 2 * inset) * battery.percent.coerceIn(0, 100) / 100f, body.height - 2 * inset),
                cornerRadius = CornerRadius(1.5.dp.toPx()),
            )
        }
    }
}
