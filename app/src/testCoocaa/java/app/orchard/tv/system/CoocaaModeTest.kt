package app.orchard.tv.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests identity and selection policy only; no claim about firmware behaviour. */
class CoocaaModeTest {
    private val pkg = "app.orchard.tv.coocaatest"
    private val normal = CoocaaMode.Mode(
        "NormalMode", "com.tianci.movieplatform", "com.coocaa.homepage.vast.HomePageActivity", false,
    )
    private val own = CoocaaMode.own(pkg)
    private val foreign = CoocaaMode.Mode("ChildMode", "com.example.child", "com.example.child.Entry", true)
    private fun state(current: CoocaaMode.Mode?) = CoocaaMode.State(listOf(normal, own, foreign), current, normal)

    @Test fun registeredModeResumesWithoutSelectionMarker() {
        assertEquals(CoocaaMode.EntryAction.OPEN, CoocaaMode.entryAction(state(own), pkg, false))
        assertEquals(CoocaaMode.EntryAction.OPEN, CoocaaMode.entryAction(state(own), pkg, true))
    }

    @Test fun normalModeRequiresMarkerAndConfirmation() {
        assertEquals(CoocaaMode.EntryAction.IGNORE, CoocaaMode.entryAction(state(normal), pkg, false))
        assertEquals(CoocaaMode.EntryAction.CONFIRM, CoocaaMode.entryAction(state(normal), pkg, true))
    }

    @Test fun foreignAndMissingModesAreNotOverwritten() {
        for (current in listOf(foreign, null, own.copy(pkg = "another.package"), own.copy(cls = "Other"))) {
            assertEquals(CoocaaMode.EntryAction.IGNORE, CoocaaMode.entryAction(state(current), pkg, true))
        }
    }

    @Test fun lockedOrConflictingRegistrationIsRejected() {
        val baseline = state(own)
        for (list in listOf(listOf(normal), listOf(normal, own.copy(locked = true)),
                listOf(normal, own, own.copy(pkg = "another.package")), listOf(normal, normal, own))) {
            val conflict = baseline.copy(list = list)
            assertFalse(conflict.valid(pkg))
            assertEquals(CoocaaMode.EntryAction.IGNORE, CoocaaMode.entryAction(conflict, pkg, true))
        }
    }

    @Test fun onlyKnownDefaultIsRestorable() {
        assertTrue(state(normal).isNormal(pkg))
        assertTrue(state(own).isOwn(pkg))
        assertFalse(state(foreign).isOwn(pkg))
        assertFalse(state(own).copy(default = foreign).isOwn(pkg))
        assertFalse(state(own).copy(default = null).isOwn(pkg))
    }

    @Test fun waitOnlyForAnIncompleteSnapshot() {
        assertTrue(state(null).initializing(pkg))
        assertTrue(state(own).copy(list = emptyList()).initializing(pkg))
        assertTrue(state(normal).copy(default = null).initializing(pkg))
        assertFalse(state(foreign).copy(list = emptyList()).initializing(pkg))
        assertFalse(state(own).copy(default = foreign).initializing(pkg))
        assertFalse(state(normal).initializing(pkg))
        assertFalse(state(own).initializing(pkg))
    }

    @Test fun partialAndUnreadablePropertiesNeverConfirmRestore() {
        val cleared = CoocaaMode.Saved("", "", "")
        assertTrue(cleared.cleared())
        assertFalse(cleared.copy(pkg = null).cleared())
        assertFalse(cleared.copy(cls = own.cls).cleared())
        assertFalse(cleared.copy(name = own.name).cleared())
        assertFalse(cleared.copy(pkg = pkg).cleared())
    }

    @Test fun persistenceRequiresAllThreeFields() {
        val saved = CoocaaMode.Saved(pkg, own.cls, own.name)
        assertTrue(saved.matches(pkg))
        assertFalse(saved.matches("another.package"))
        assertFalse(saved.copy(cls = "").matches(pkg))
        assertFalse(saved.copy(name = normal.name).matches(pkg))
        assertFalse(saved.copy(pkg = null).matches(pkg))
    }
}
