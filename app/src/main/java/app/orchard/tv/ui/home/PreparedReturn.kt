package app.orchard.tv.ui.home

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.orchard.tv.wallpaper.AerialFormats
import app.orchard.tv.wallpaper.AerialQuality
import app.orchard.tv.wallpaper.AerialStream
import app.orchard.tv.wallpaper.Aerials
import app.orchard.tv.wallpaper.Wallpapers
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** One independent HD picture, never a running background player. */
internal class PreparedReturn(private val version: Int, private val timeUs: Long) {
    private val presented = AtomicLong(Long.MIN_VALUE)

    fun noteFirst(pts: Long) {
        presented.compareAndSet(Long.MIN_VALUE, pts)
    }

    fun canStart(progress: Float, currentVersion: Int) =
        progress >= 0.75f && version == currentVersion && presented.get() == timeUs

    companion object {
        // Never replay the earlier sync point, cross the end, or jump over a long GOP.
        fun waitMs(leftMs: Long, targetUs: Long, elapsedMs: Long, durationMs: Long): Long? {
            val target = targetUs / 1000L
            if (leftMs < 0 || target <= leftMs || elapsedMs < 0 || durationMs <= target) return null
            val distance = targetUs - leftMs * 1000L
            if (distance !in 1L..5_000_000L) return null
            return ((distance + 999L) / 1000L - elapsedMs).coerceAtLeast(0L)
        }
    }
}

/**
 * Once Home actually stops behind an app, pick the next local sync sample.
 * Never use a network source, a hardware codec, or a visible pause to reach it.
 * The glass, picture and its exact timestamp are published in one main-thread turn.
 */
internal suspend fun prepareNextReturn(
    context: Context, lifecycle: Lifecycle, origin: Pair<String, Long>, durationMs: Long,
    wanted: () -> Boolean, publish: (AerialReturn) -> Unit,
) {
    if (durationMs <= origin.second || Wallpapers.selectedId != Wallpapers.LIVE) return
    val film = Aerials.all(context).firstOrNull { it.id == origin.first } ?: return
    whileHomeStopped(lifecycle) {
        val start = SystemClock.uptimeMillis()
        try {
            delay(450)
            // A saved picture can have changed while Home was stopping. Never advance
            // again if Smooth already picked a different sample.
            val generation = Wallpapers.pictureVersion
            val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            fun hidden() = lifecycle.currentState == Lifecycle.State.CREATED && wanted() &&
                power.isInteractive && Wallpapers.selectedId == Wallpapers.LIVE &&
                Wallpapers.pictureVersion == generation && Wallpapers.liveSpot() == origin &&
                AerialFormats.forWallpaper(context) == AerialQuality.Hd
            if (!hidden()) return@whileHomeStopped
            val frame = withTimeoutOrNull(2400) {
                AerialStream.keyFrame(context, film, origin.second, Wallpapers.screenW, Wallpapers.screenH,
                    cachedNext = true)
            } ?: return@whileHomeStopped
            if (!hidden()) return@whileHomeStopped
            val wait = PreparedReturn.waitMs(origin.second, frame.timeUs, SystemClock.uptimeMillis() - start, durationMs)
                ?: return@whileHomeStopped
            delay(wait)
            if (!hidden()) return@whileHomeStopped
            val prepared = Wallpapers.prepareLiveFrame(frame.bitmap)
            if (!hidden()) return@whileHomeStopped
            if (Wallpapers.applyLiveFrame(prepared, film.id, frame.timeMs)) {
                publish(AerialReturn(film.id, frame.timeMs, PreparedReturn(Wallpapers.pictureVersion, frame.timeUs)))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Evictions and incomplete caches leave the original picture in place.
            Log.i("AerialReturn", "keeping original pose: ${e.javaClass.simpleName}")
        }
    }
}

/** Wait for a real stop, and cancel even if the user returns during a cache read. */
internal suspend fun whileHomeStopped(lifecycle: Lifecycle, block: suspend () -> Unit) = coroutineScope {
    withTimeoutOrNull(1500) { lifecycle.currentStateFlow.first { it == Lifecycle.State.CREATED } }
        ?: return@coroutineScope
    val job = coroutineContext[kotlinx.coroutines.Job]!!
    val cancel = LifecycleEventObserver { _, e ->
        if (e == Lifecycle.Event.ON_START || e == Lifecycle.Event.ON_DESTROY) job.cancel()
    }
    lifecycle.addObserver(cancel)
    try {
        if (lifecycle.currentState == Lifecycle.State.CREATED) block()
    } finally {
        lifecycle.removeObserver(cancel)
    }
}
