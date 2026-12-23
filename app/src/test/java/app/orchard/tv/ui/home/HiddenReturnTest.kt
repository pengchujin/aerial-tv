package app.orchard.tv.ui.home

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class HiddenReturnTest : LifecycleOwner {
    override val lifecycle = LifecycleRegistry.createUnsafe(this)

    @Test fun pauseIsNotHiddenAndStartCancelsWorkBeforeResume() = runBlocking {
        lifecycle.currentState = Lifecycle.State.RESUMED
        var entered = false
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            whileHomeStopped(lifecycle) {
                entered = true
                awaitCancellation()
            }
        }
        lifecycle.currentState = Lifecycle.State.STARTED
        yield()
        assertFalse(entered)
        lifecycle.currentState = Lifecycle.State.CREATED
        yield()
        assertTrue(entered)
        lifecycle.currentState = Lifecycle.State.STARTED
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(0, lifecycle.observerCount)
    }

    @Test fun disposalDuringPreparationRemovesObserver() = runBlocking {
        lifecycle.currentState = Lifecycle.State.CREATED
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            whileHomeStopped(lifecycle) { awaitCancellation() }
        }
        assertEquals(1, lifecycle.observerCount)
        lifecycle.currentState = Lifecycle.State.DESTROYED
        task.join()
        assertTrue(task.isCancelled)
        assertEquals(0, lifecycle.observerCount)
    }
}
