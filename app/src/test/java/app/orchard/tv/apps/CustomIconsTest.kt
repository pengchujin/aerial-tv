package app.orchard.tv.apps

import android.content.Context
import android.graphics.Bitmap
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowLegacyBitmap
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CustomIconsTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val pkg = "test.app"
    private val icon = File(context.filesDir, "icons/$pkg.png")

    // Other tests initialize the singleton against a different application directory.
    @Before @After fun reset() {
        ReflectionHelpers.setStaticField(CustomIcons::class.java, "dir", null)
        FailedPng.fail = false
    }

    private fun picture() = ByteArrayOutputStream().apply {
        val bitmap = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888)
        assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, this))
    }.toByteArray().inputStream()

    @Implements(Bitmap::class)
    class FailedPng : ShadowLegacyBitmap() {
        companion object { var fail = false }

        @Implementation
        override fun compress(format: Bitmap.CompressFormat, quality: Int, stream: OutputStream): Boolean {
            if (!fail || format != Bitmap.CompressFormat.PNG) return super.compress(format, quality, stream)
            stream.write(1)
            return false
        }
    }

    @Test
    @Config(shadows = [FailedPng::class])
    fun aFailedEncodeLeavesThePreviousIconIntact() {
        CustomIcons.init(context)
        assertTrue(CustomIcons.save(pkg, picture(), context.cacheDir))
        assertTrue(icon.setLastModified(1000L))
        val previous = icon.readBytes()

        FailedPng.fail = true
        val saved = CustomIcons.save(pkg, picture(), context.cacheDir)
        assertArrayEquals(previous, icon.readBytes())
        assertFalse(saved)
        assertEquals(1000L, CustomIcons.stamp(pkg))

        FailedPng.fail = false
        assertTrue(CustomIcons.save(pkg, picture(), context.cacheDir))
        assertTrue(CustomIcons.stamp(pkg) > 1000L)
        assertEquals(1280, CustomIcons.load(pkg)?.width)
    }
}
