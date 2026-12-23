package app.orchard.tv.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import app.orchard.tv.wallpaper.Wallpapers
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A dark backdrop followed by a bright one makes intermediate alpha visible. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "w320dp-h180dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveBackdropTest {
    @get:Rule val compose = createEmptyComposeRule()
    private var host: ActivityController<ComponentActivity>? = null

    @After fun close() {
        compose.runOnUiThread { host?.close() }
    }

    private fun frame(color: Int) = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(color) }.asImageBitmap()

    private fun transition(from: String, to: String = from, stopped: Boolean = false): List<Int> {
        compose.mainClock.autoAdvance = false
        lateinit var root: View
        val black = frame(Color.BLACK)
        var still by mutableStateOf(if (stopped) frame(Color.rgb(116, 116, 116)) else black)
        var wallpaper by mutableStateOf(from)
        compose.runOnUiThread {
            val controller = Robolectric.buildActivity(ComponentActivity::class.java)
            host = controller
            controller.setup()
            controller.get().setContent {
                root = LocalView.current
                HomeBackground(still, black, plate = null, scroll = { 0f }, collapse = 100f,
                    wallpaper = wallpaper)
            }
            controller.windowFocusChanged(true)
        }
        fun tick() {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        // Draw the Compose root directly. The test clock does not drive Window PixelCopy.
        val pixels = compose.runOnIdle {
            Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        }
        fun level() = compose.runOnUiThread {
            pixels.eraseColor(Color.BLACK)
            root.draw(Canvas(pixels))
            Color.red(pixels.getPixel(root.width / 2, root.height / 2))
        }
        try {
            repeat(8) { tick() }
            val initial = level()
            assertTrue("initial=$initial", initial == if (stopped) 116 else 0)
            compose.runOnIdle {
                if (stopped) host!!.windowFocusChanged(false).pause().stop()
                wallpaper = to
                still = frame(if (stopped) Color.rgb(136, 136, 136) else Color.WHITE)
                if (stopped) host!!.restart().start().resume().visible().windowFocusChanged(true)
            }
            return List(8) { tick(); level() }
        } finally {
            pixels.recycle()
        }
    }

    @Test fun aNewStillFromTheSameAerialAppearsWithoutDimming() {
        val levels = transition(Wallpapers.LIVE)
        // The old image may remain for a frame until recomposition. Never fade through grey.
        assertTrue("levels=$levels", levels.last() == 255 && levels.all { it == 0 || it == 255 })
    }

    @Test fun stopThenReplaceTheStillBeforeReturningHome() {
        val levels = transition(Wallpapers.LIVE, stopped = true)
        assertTrue("levels=$levels", levels.last() == 136 && levels.all { it == 116 || it == 136 })
    }

    @Test fun aNewPhotoStillDissolves() {
        val levels = transition("daily:latest")
        assertTrue("levels=$levels", levels.any { it in 1..254 })
    }

    @Test fun changingAwayFromTheAerialStillDissolves() {
        val levels = transition(Wallpapers.LIVE, "daily:latest")
        assertTrue("levels=$levels", levels.any { it in 1..254 })
    }
}
