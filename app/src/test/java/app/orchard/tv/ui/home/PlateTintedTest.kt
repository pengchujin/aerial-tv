package app.orchard.tv.ui.home

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** plateTinted must work on software and hardware bitmaps without drawing a hardware bitmap on a software Canvas. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class PlateTintedTest {
    @Test fun tintsSoftwareBitmapAndFreezes() {
        val src = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(100, 150, 200))
        }
        val out = plateTinted(src.asImageBitmap()).asAndroidBitmap()
        assertEquals(4, out.width)
        assertEquals(4, out.height)
        assertEquals(Bitmap.Config.ARGB_8888, out.config)
        assertFalse(out.isMutable)
        assertFalse(src.isRecycled)
    }

    @Test fun handlesHardwareBitmapInput() {
        val soft = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(80, 120, 160))
        }
        val hw = soft.copy(Bitmap.Config.HARDWARE, false)
        val out = plateTinted(hw.asImageBitmap()).asAndroidBitmap()
        assertEquals(4, out.width)
        assertEquals(4, out.height)
        assertEquals(Bitmap.Config.ARGB_8888, out.config)
        assertFalse(out.isMutable)
        assertFalse(hw.isRecycled)
    }
}
