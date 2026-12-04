package io.github.ccch1mneyyy.dsh_app.phone

import io.github.ccch1mneyyy.dsh_app.phone.a11y.FormattedScreen
import io.github.ccch1mneyyy.dsh_app.phone.runtime.RuntimeFrame
import io.github.ccch1mneyyy.dsh_app.phone.runtime.RuntimeDriverWait
import io.github.ccch1mneyyy.dsh_app.phone.runtime.RuntimeWait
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
        var nativeForgetCalls = 0
        var beforeCommit: () -> Unit = {}
        var capturedAllowed: (() -> Boolean)? = null
        var capturedReadAllowed: ((String?) -> Boolean)? = null
        var capturedSourcesAllowed: ((Set<String>) -> Boolean)? = null
        var collects = 0
        private val nativeIds = mutableListOf<String>()
        private val waits = RuntimeDriverWait()
        private class Native(override val screenId: String, val issuer: Driver, val allowed: () -> Boolean) : NativeReference
        override fun forgetObservations() { nativeForgetCalls++ }
        override fun nativeReference(screenId: String, allowed: () -> Boolean): NativeReference? =
            if (screenId in nativeIds && allowed()) Native(screenId, this, allowed) else null
        override fun <T> withRuntimeWait(wait: RuntimeWait, block: () -> T) = waits.within(wait, block)
        val imageCommits = mutableListOf<String>()
        override fun availability() = Availability(true)
        override fun observe(detail: Boolean, image: Boolean): ScreenSnapshot {
            nativeIds.remove(observationId)
            nativeIds.add(0, observationId)
            while (nativeIds.size > 2) nativeIds.removeAt(nativeIds.lastIndex)
            return ScreenSnapshot(observationId, "screen", "App", "app", hidden = observationHidden)
        }
        override fun runtimeFrame(screenId: String) = runtime?.takeIf { it.snapshot.id == screenId }
        override fun target(screenId: String, elementId: Int) = TargetInfo(
            screenId, elementId, "button", "continue", "app", "App", false, false, false)
        override fun perform(action: PhoneAction): ActionResult { actions++; return ActionResult(true, "done") }
        override fun perform(action: PhoneAction, allowed: () -> Boolean,
                             coordinateAdmission: ((() -> Boolean) -> Boolean)?,
                             actionSourcesAllowed: (Set<String>) -> Boolean): ActionResult {
            capturedAllowed = allowed
            capturedSourcesAllowed = actionSourcesAllowed
            beforeCommit()
            val supplied = waits.current()?.request?.nativeReference
            val native = supplied as? Native
            if (supplied != null && (native == null || native.issuer !== this ||
                    native.screenId != action.screenId || !native.allowed())) return ActionResult(false, "stale reference")
            return if (allowed()) perform(action) else ActionResult(false, "stopped")
        }
        override fun collect(screenId: String, listElementId: Int, maxPages: Int, until: String?) =
            CollectResult(emptyList(), 0, "done", null)
        override fun collect(screenId: String, listElementId: Int, maxPages: Int, until: String?,
                             allowed: () -> Boolean, canRead: (String?) -> Boolean,
                             scrollSourcesAllowed: (Set<String>) -> Boolean): CollectResult {
            capturedAllowed = allowed
            capturedReadAllowed = canRead
            capturedSourcesAllowed = scrollSourcesAllowed
            beforeCommit()
            if (!allowed()) return CollectResult(emptyList(), 0, "stopped", null, rejection = CollectRejection.READ_REFUSED)
            collects++
            return collect(screenId, listElementId, maxPages, until)
        }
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

    @Test fun forgettingIdsClearsThisBindingWithoutCallingThePhysicalDriver() {
        val tasks = PhoneTasks(); val original = owner(tasks); val physical = Driver()
        val bound = PhoneTaskObservations(tasks).bind(physical, original)
        val visual = VisualScope.Main(Any(), Any(), 1, "app")
        physical.scope = visual
        bound.observe(false, false)
        physical.observationId = "s2"; bound.observe(false, false)
        assertTrue(tasks.confirmVisualIfCurrent(original, visual))
        bound.forgetObservations()
        assertNull(bound.target("s1", 1)); assertNull(bound.target("s2", 1))
        assertFalse(tasks.hasVisualGrant(original, visual))
        assertFalse(bound.perform(PhoneAction.Tap("s2", 1)).ok)
        assertEquals(0, physical.nativeForgetCalls)
        physical.observationId = "s3"; bound.observe(false, false)
        assertNotNull(bound.target("s3", 1))
        assertNull(bound.target("s2", 1))
        assertFalse(tasks.hasVisualGrant(original, visual))
    }

    @Test fun aLateForgetCannotClearAReplacementDriversOrOwnersIdsAndVisualScope() {
        for (replaceOwner in listOf(false, true)) {
            val tasks = PhoneTasks(); val ledger = PhoneTaskObservations(tasks); val original = owner(tasks)
            val first = Driver(); val old = ledger.bind(first, original)
            old.observe(false, false)
            if (replaceOwner) { tasks.stop("replacement"); tasks.clearStop(); tasks.begin() }
            val currentOwner = checkNotNull(tasks.activeOwner())
            val replacement = Driver()
            val current = ledger.bind(replacement, currentOwner)
            val visual = VisualScope.Main(Any(), Any(), 2, "app")
            replacement.scope = visual; replacement.observationId = "s2"
            current.observe(false, false)
            assertTrue(tasks.confirmVisualIfCurrent(currentOwner, visual))
            old.forgetObservations()
            assertNotNull(current.target("s2", 1))
            assertTrue(tasks.hasVisualGrant(currentOwner, visual))
            if (!replaceOwner) {
                assertNull(old.target("s1", 1))
                assertTrue(tasks.hasVisualGrant(currentOwner, visual))
            }
            assertEquals(0, first.nativeForgetCalls + replacement.nativeForgetCalls)
        }
    }

    @Test fun aPlanMayUseItsOwnedNativeReferenceAfterTwoNewObservationsOnlyDuringThatCall() {
        val tasks = PhoneTasks(); val physical = Driver(); val ledger = PhoneTaskObservations(tasks)
        val original = owner(tasks)
        val bound = ledger.bind(physical, original)
        bound.observe(false, false)
        var active = true
        val reference = checkNotNull(bound.nativeReference("s1") { active })
        physical.observationId = "s2"; bound.observe(false, false)
        physical.observationId = "s3"; bound.observe(false, false)
        assertNull(bound.target("s1", 1))
        assertNull(bound.nativeReference("s1") { true })
        val dispatch = ledger.bind(physical, original) // Core obtains a fresh wrapper around the same raw driver.
        dispatch.withRuntimeWait(RuntimeWait({ 100 }, nativeReference = reference)) {
            assertNotNull(dispatch.target("s1", 1))
            assertTrue(dispatch.perform(PhoneAction.Tap("s1", 1)).ok)
            assertFalse(dispatch.perform(PhoneAction.Tap("s3", 1)).ok)
            assertFalse(dispatch.perform(PhoneAction.TapXY("s1", 1, 1)).ok)
            assertTrue(dispatch.prepareFocusInput("s1") is Either.Left)
            assertEquals(0, physical.focusPreparations)
        }
        assertNull(bound.target("s1", 1))
        active = false
        assertThrows(InterruptedException::class.java) {
            bound.withRuntimeWait(RuntimeWait({ 100 }, nativeReference = reference)) { fail("closed call admitted") }
        }
        assertEquals(1, physical.actions)
    }

    @Test fun aReadRevocationNeverRevivesAnOldReferenceAfterANewObservation() {
        val tasks = PhoneTasks(); val physical = Driver()
        val bound = PhoneTaskObservations(tasks).bind(physical, owner(tasks))
        bound.observe(false, false)
        val reference = checkNotNull(bound.nativeReference("s1") { true })
        bound.forgetObservations()
        bound.observe(false, false) // Even the same public id belongs to a new revocation context.
        assertNotNull(bound.target("s1", 1))
        assertThrows(InterruptedException::class.java) {
            bound.withRuntimeWait(RuntimeWait({ 100 }, nativeReference = reference)) { fail("revoked reference revived") }
        }
        assertEquals(0, physical.actions)
    }

    @Test fun revocationBetweenResolutionAndCommitRejectsBothActionAndCollection() {
        for (collect in listOf(false, true)) {
            val tasks = PhoneTasks(); val physical = Driver()
            val bound = PhoneTaskObservations(tasks).bind(physical, owner(tasks))
            bound.observe(false, false)
            val reference = checkNotNull(bound.nativeReference("s1") { true })
            physical.beforeCommit = { bound.forgetObservations() }
            bound.withRuntimeWait(RuntimeWait({ 100 }, nativeReference = reference)) {
                if (collect) assertEquals(CollectRejection.READ_REFUSED, bound.collect("s1", 1, 1, null).rejection)
                else assertFalse(bound.perform(PhoneAction.Tap("s1", 1)).ok)
            }
            assertEquals(0, physical.actions)
            assertEquals(0, physical.collects)
            physical.observationId = "s2"; bound.observe(false, false)
            val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
            try {
                assertFalse(worker.submit<Boolean> { checkNotNull(physical.capturedAllowed)() }
                    .get(5, java.util.concurrent.TimeUnit.SECONDS))
            } finally { worker.shutdownNow() }
        }
    }

    @Test fun aClosedCallOrReplacedOwnerCannotFallbackToAnOtherwiseCurrentId() {
        for (replace in listOf("closed", "driver", "owner")) {
            val tasks = PhoneTasks(); val ledger = PhoneTaskObservations(tasks); val physical = Driver()
            val original = owner(tasks); val bound = ledger.bind(physical, original)
            bound.observe(false, false)
            var active = true
            val reference = checkNotNull(bound.nativeReference("s1") { active })
            var dispatch = bound
            when (replace) {
                "closed" -> active = false
                "driver" -> dispatch = ledger.bind(Driver(), original).also { it.observe(false, false) }
                "owner" -> {
                    tasks.stop("replacement"); tasks.clearStop()
                    dispatch = ledger.bind(physical, owner(tasks)).also { it.observe(false, false) }
                }
            }
            assertNotNull(dispatch.target("s1", 1))
            assertThrows(InterruptedException::class.java) {
                dispatch.withRuntimeWait(RuntimeWait({ 100 }, nativeReference = reference)) { fail("invalid reference fell back") }
            }
            assertEquals(0, physical.actions)
        }
    }

    @Test fun legacyNumberedAdmissionsSurviveRefreshButNotReadRevocation() {
        for (screen in PhoneScreen.entries) for (operation in listOf("tap", "type", "scroll", "collect"))
            for (change in listOf("refresh", "forget", "forgetAndRefresh", "hiddenAndRefresh")) {
                val tasks = PhoneTasks(); val physical = Driver(screen)
                val bound = PhoneTaskObservations(tasks).bind(physical, owner(tasks))
                val first = "${screen.prefix}1"
                physical.observationId = first
                bound.observe(false, false)
                physical.beforeCommit = {
                    when (change) {
                        "forget", "forgetAndRefresh" -> bound.forgetObservations()
                        "hiddenAndRefresh" -> {
                            physical.observationHidden = true
                            bound.observe(false, false)
                            physical.observationHidden = false
                        }
                    }
                    if (change != "forget") {
                        physical.observationId = if (change == "refresh") "${screen.prefix}2" else first
                        bound.observe(false, false)
                    }
                }
                val allowed = change == "refresh"
                val label = "$screen/$operation/$change"
                if (operation == "collect") {
                    val result = bound.collect(first, 1, 1, null)
                    assertEquals(label, if (allowed) null else CollectRejection.READ_REFUSED, result.rejection)
                } else {
                    val action = when (operation) {
                        "tap" -> PhoneAction.Tap(first, 1)
                        "type" -> PhoneAction.Type(first, 1, "value")
                        else -> PhoneAction.Scroll(first, 1, PhoneAction.Direction.DOWN)
                    }
                    assertEquals(label, allowed, bound.perform(action).ok)
                }
                assertEquals(label, if (allowed && operation != "collect") 1 else 0, physical.actions)
                assertEquals(label, if (allowed && operation == "collect") 1 else 0, physical.collects)
                val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
                try {
                    val checks = worker.submit<List<Boolean>> {
                        buildList {
                            add(checkNotNull(physical.capturedAllowed)())
                            add(checkNotNull(physical.capturedSourcesAllowed)(setOf("app")))
                            if (operation == "collect") add(checkNotNull(physical.capturedReadAllowed)("app"))
                        }
                    }.get(5, java.util.concurrent.TimeUnit.SECONDS)
                    assertEquals(label, List(if (operation == "collect") 3 else 2) { allowed }, checks)
                } finally { worker.shutdownNow() }
            }
    }
}
