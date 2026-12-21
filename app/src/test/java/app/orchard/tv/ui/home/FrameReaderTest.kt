package app.orchard.tv.ui.home

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * FrameReader.close() releases the retriever when leaving Home or after behind-app catch-up,
 * while the same reader stays alive for the next visit. Shutting the executor down in close()
 * broke every subsequent glass/stop-frame decode for the rest of the process.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class FrameReaderTest {
    @Test fun textureSkipsRetrieverEvenBeforeAnyPixelCopy() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var texture = true
        val reader = FrameReader(context) { texture }
        try {
            assertNull(reader.runOnWorkerForTest { "unexpected" })
            texture = false
            assertEquals("surface", reader.runOnWorkerForTest { "surface" })
            texture = true
            assertNull(reader.runOnWorkerForTest { "unexpected" })
        } finally {
            reader.shutdown()
        }
    }

    @Test fun reusableAfterCloseUntilShutdown() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val reader = FrameReader(context)
        try {
            assertEquals("before", reader.runOnWorkerForTest { "before" })
            reader.close()
            assertEquals("after-close-1", reader.runOnWorkerForTest { "after-close-1" })
            reader.close()
            assertEquals("after-close-2", reader.runOnWorkerForTest { "after-close-2" })
        } finally {
            reader.shutdown()
        }
        assertNull(reader.runOnWorkerForTest { "after-shutdown" })
    }
}
