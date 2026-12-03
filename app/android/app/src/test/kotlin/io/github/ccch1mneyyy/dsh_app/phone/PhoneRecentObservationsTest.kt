package io.github.ccch1mneyyy.dsh_app.phone

import io.github.ccch1mneyyy.dsh_app.phone.a11y.FormattedScreen
import io.github.ccch1mneyyy.dsh_app.phone.runtime.RuntimeFrame
import org.junit.Assert.*
import org.junit.Test

/** Real task ownership, with memory-only device results and no Android class dependency. */
class PhoneRecentObservationsTest {
    private class Driver(override val screen: PhoneScreen = PhoneScreen.MAIN) : PhoneDriver {
        var observationId = "s1"
        var observationHidden = false
        var runtime: RuntimeFrame? = null
        var actions = 0
        var focusPreparations = 0
        var focusPlan: FocusInput? = null
        var scope: VisualScope? = null
        val imageCommits = mutableListOf<String>()
        override fun availability() = Availability(true)
        override fun observe(detail: Boolean, image: Boolean) = ScreenSnapshot(
            observationId, "screen", "App", "app", hidden = observationHidden)
        override fun runtimeFrame(screenId: String) = runtime?.takeIf { it.snapshot.id == screenId }
        override fun target(screenId: String, elementId: Int) = TargetInfo(
            screenId, elementId, "button", "continue", "app", "App", false, false, false)
        override fun perform(action: PhoneAction): ActionResult { actions++; return ActionResult(true, "done") }
        override fun collect(screenId: String, listElementId: Int, maxPages: Int, until: String?) =
            CollectResult(emptyList(), 0, "done", null)
        override fun prepareFocusInput(screenId: String): Either<String, FocusInput> {
            focusPreparations++
            return focusPlan?.let { Either.Right(it) } ?: Either.Left("unavailable")
        }
        override fun visualScope(screenId: String) = scope.takeIf { screenId == observationId }
        override fun acceptVisualObservation(screenId: String) { imageCommits += screenId }
        override fun open(target: PhoneAppIdentity) = ActionResult(false, "unused")
        override fun foregroundPackage() = "app"
    }
    private fun owner(tasks: PhoneTasks) = (tasks.begin() as PhoneTasks.Begin.Go).owner
    private fun runtimeFrame(id: String) = RuntimeFrame(ScreenSnapshot(id, "screen", "App", "app"),
        FormattedScreen("screen", emptyList(), 0, false, emptySet(), 0), emptyList(), complete = true)

    @Test fun ordinaryTargetsKeepTwoObservationsWithoutRetainingOldCoordinateOrFocusAdmission() {
        for (screen in PhoneScreen.entries) {
            val tasks = PhoneTasks(); val physical = Driver(screen)
            val bound = PhoneTaskObservations(tasks).bind(physical, owner(tasks))
            val first = "${screen.prefix}1"; val second = "${screen.prefix}2"; val third = "${screen.prefix}3"
            physical.observationId = first
            physical.runtime = runtimeFrame(first)
            bound.observe(false, false)
            physical.observationId = second
            bound.observe(false, false)
            bound.observe(false, false) // Re-publishing one id does not evict the previous observation.
            assertNotNull(bound.target(first, 1))
            assertTrue(bound.resolveTarget(first, 1) is Either.Right)
            assertSame(physical.runtime, bound.runtimeFrame(first))
            assertTrue(bound.perform(PhoneAction.Tap(first, 1)).ok)
            assertTrue(bound.perform(PhoneAction.Scroll(first, 1, PhoneAction.Direction.DOWN)).ok)
            assertNull(bound.collect(first, 1, 1, null).rejection)
            assertEquals(2, physical.actions)
            assertFalse(bound.perform(PhoneAction.TapXY(first, 1, 1)).ok)
            assertTrue(bound.prepareFocusInput(first) is Either.Left)
            assertEquals(0, physical.focusPreparations)
            bound.acceptVisualObservation(first)
            assertTrue(physical.imageCommits.isEmpty())
            assertEquals(2, physical.actions)
            physical.observationId = third
            bound.observe(false, false)
            assertNull(bound.target(first, 1))
            assertTrue(bound.resolveTarget(first, 1) is Either.Left)
            assertNull(bound.runtimeFrame(first))
            assertFalse(bound.perform(PhoneAction.Tap(first, 1)).ok)
            assertEquals(CollectRejection.INVALID_TARGET, bound.collect(first, 1, 1, null).rejection)
            assertNotNull(bound.target(second, 1))
            assertNotNull(bound.target(third, 1))
            assertEquals(2, physical.actions)
        }
    }

    @Test fun replacingDriverOrOwnerDropsBothRecentObservations() {
        for (replaceDriver in listOf(false, true)) {
            val tasks = PhoneTasks(); val ledger = PhoneTaskObservations(tasks); val physical = Driver()
            val original = owner(tasks)
            val bound = ledger.bind(physical, original)
            bound.observe(false, false)
            physical.observationId = "s2"
            bound.observe(false, false)
            val replacement = if (replaceDriver) Driver() else physical
            if (!replaceDriver) { tasks.stop("retired"); tasks.clearStop(); tasks.begin() }
            val next = ledger.bind(replacement, checkNotNull(tasks.activeOwner()))
            for (id in listOf("s1", "s2")) {
                assertNull(next.target(id, 1))
                assertFalse(next.perform(PhoneAction.Tap(id, 1)).ok)
            }
            replacement.observationId = "s3"
            next.observe(false, false)
            assertNull(next.target("s2", 1))
            assertNotNull(next.target("s3", 1))
            assertEquals(0, replacement.actions)
        }
    }

    @Test fun aHiddenObservationDropsRecentIdsBeforeAnotherVisiblePage() {
        val tasks = PhoneTasks(); val physical = Driver()
        val bound = PhoneTaskObservations(tasks).bind(physical, owner(tasks))
        bound.observe(false, false)
        physical.observationId = "s2"
        bound.observe(false, false)
        physical.observationId = "s3"; physical.observationHidden = true
        bound.observe(false, false)
        for (id in listOf("s1", "s2", "s3")) assertNull(bound.target(id, 1))
        physical.observationId = "s4"; physical.observationHidden = false
        bound.observe(false, false)
        assertNull(bound.target("s3", 1))
        assertNotNull(bound.target("s4", 1))
        assertEquals(0, physical.actions)
    }

    @Test fun returnedFocusResultKeepsOnlyTheOrdinaryPreviousId() {
        val tasks = PhoneTasks(); val physical = Driver()
        val bound = PhoneTaskObservations(tasks).bind(physical, owner(tasks))
        bound.observe(false, false)
        physical.focusPlan = object : FocusInput {
            override val target = TargetInfo("s1", 1, "输入框", "query", "app", "App", false, false, true)
            override fun perform(text: String, allowed: () -> Boolean): ActionResult {
                if (!allowed()) return ActionResult(false, "stopped")
                physical.actions++
                return ActionResult(true, "done", ScreenSnapshot("s2", "new input", "App", "app"))
            }
            override fun close() {}
        }
        val prepared = (bound.prepareFocusInput("s1") as Either.Right).value
        try {
            assertTrue(prepared.perform("x") { true }.ok)
            assertNotNull(bound.target("s1", 1))
            assertNotNull(bound.target("s2", 1))
            assertTrue(bound.prepareFocusInput("s1") is Either.Left)
            assertFalse(prepared.perform("x") { true }.ok)
            assertEquals(1, physical.focusPreparations)
            assertEquals(1, physical.actions)
        } finally { prepared.close() }
    }
}
