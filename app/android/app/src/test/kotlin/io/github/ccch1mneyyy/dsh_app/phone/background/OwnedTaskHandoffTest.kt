package io.github.ccch1mneyyy.dsh_app.phone.background

import org.junit.Assert.*
import org.junit.Test

class OwnedTaskHandoffTest {
    private val source = OwnedTaskHandoff.Root(7, 1, "owned.app", Any())
    private val complete = BackgroundTaskHandoff(HandoffMoveState.MOVED, source.packageName)

    @Test fun onlyAHomogeneousSingleLeafRootCanBeTransferredAsAWhole() {
        assertTrue(OwnedTaskHandoff.isSingleLeaf(7, 1, intArrayOf(7), intArrayOf(1)))
        assertFalse(OwnedTaskHandoff.isSingleLeaf(7, 1, intArrayOf(7, 9), intArrayOf(1, 1)))
        assertFalse(OwnedTaskHandoff.isSingleLeaf(7, 1, intArrayOf(7, 9), intArrayOf(1, 10)))
        assertFalse(OwnedTaskHandoff.isSingleLeaf(7, 1, intArrayOf(9), intArrayOf(1)))
        assertFalse(OwnedTaskHandoff.isSingleLeaf(7, 1, intArrayOf(7), intArrayOf(10)))
        assertFalse(OwnedTaskHandoff.isSingleLeaf(7, 1, null, intArrayOf(1)))
        assertFalse(OwnedTaskHandoff.isSingleLeaf(7, 1, intArrayOf(7), intArrayOf()))
    }

    @Test fun onlyTheSameCurrentOwnerTaskCanMove() {
        for (changed in listOf(null, source.copy(id = 8), source.copy(user = 2),
            source.copy(packageName = "changed.app"), source.copy(token = Any()))) {
            val handoff = OwnedTaskHandoff()
            var reads = 0
            val result = handoff.transfer({ if (++reads == 1) source else changed },
                { fail("source identity changed"); false }, { fail("no move was sent"); null })
            assertEquals(HandoffMoveState.NOT_MOVED, result.state)
            assertNull(result.packageName)
        }
    }

    @Test fun retryAfterMovingTheFocusedRootCannotMoveTheRemainingRootOrCompleteItsScope() {
        val lower = OwnedTaskHandoff.Root(111, 1, "example.lower", Any())
        val selected = OwnedTaskHandoff.Root(222, 1, "example.selected", Any())
        val mainApp = OwnedTaskHandoff.Root(333, 1, "example.main", Any())
        for (hasLowerRoot in listOf(true, false)) for (loseReply in listOf(false, true)) {
            val display = if (hasLowerRoot) mutableListOf(lower, selected) else mutableListOf(selected)
            val main = mutableListOf(mainApp)
            val moved = mutableListOf<OwnedTaskHandoff.Root>()
            var selectionReads = 0
            var readable = !loseReply
            val scopes = OwnerScopes<OwnedTaskHandoff, String>()
            val owner = "original"
            fun enter(open: Boolean = false, release: Boolean = false, handoff: Boolean = false) =
                scopes.enter(owner, open, false, release, handoff, ::OwnedTaskHandoff)
            fun acquired(entry: OwnerScopes.Entry<OwnedTaskHandoff, String>) =
                (entry as OwnerScopes.Entry.Acquired).record
            scopes.leave(acquired(enter(open = true)))
            fun handoff(): BackgroundTaskHandoff {
                val record = acquired(enter(handoff = true))
                return try {
                    record.core.transfer({
                        selectionReads++
                        display.lastOrNull()
                    }, { root ->
                        check(display.remove(root))
                        main += root
                        moved += root
                        if (loseReply) error("platform reply lost after move")
                        true
                    }, { original ->
                        main.last().takeIf { readable && it == original }?.let {
                            BackgroundTaskHandoff(HandoffMoveState.MOVED, it.packageName)
                        }
                    })
                } finally {
                    scopes.leave(record)
                }
            }
            val first = handoff()
            assertEquals(if (loseReply) HandoffMoveState.UNCONFIRMED else HandoffMoveState.MOVED, first.state)
            assertEquals(if (loseReply) null else selected.packageName, first.packageName)
            val readsBeforeRetry = selectionReads
            readable = true
            assertEquals(BackgroundTaskHandoff(HandoffMoveState.MOVED, selected.packageName), handoff())
            assertEquals(readsBeforeRetry, selectionReads)
            assertEquals(listOf(selected), moved)
            assertEquals(listOf(mainApp, selected), main)
            assertEquals(if (hasLowerRoot) listOf(lower) else emptyList(), display)
            assertEquals("scopeBusy", scopes.enterGlobal()) // Moving the selected task left its scope owned.
            val release = acquired(enter(release = true))
            // Stand in for the platform's empty-display receipt, independent of the handoff receipt.
            scopes.leave(release, if (display.isEmpty()) "released" else null)
            if (hasLowerRoot) {
                assertEquals("scopeBusy", scopes.enterGlobal())
                val retry = acquired(enter(release = true))
                assertSame(release, retry)
                scopes.leave(retry)
            } else {
                assertTrue(enter(release = true) is OwnerScopes.Entry.Completed)
                assertNull(scopes.enterGlobal())
                scopes.leaveGlobal()
            }
        }
    }

    @Test fun eachExplicitChoiceBindsOneRootAndLegacyRetryCanOnlyVerifyTheFirstAttempt() {
        val first = OwnedTaskHandoff.Root(111, 1, "same.app", Any())
        val second = first.copy(id = 222, token = Any())
        for (legacyFirst in listOf(false, true)) {
            val h = OwnedTaskHandoff()
            val source = mutableListOf(first, second)
            val main = mutableListOf<OwnedTaskHandoff.Root>()
            val moves = mutableListOf<Int>()
            fun move(task: OwnedTaskHandoff.Root): Boolean {
                check(source.remove(task))
                moves += task.id
                main += task
                error("reply lost after platform move")
            }
            var canVerify = false
            fun verify(task: OwnedTaskHandoff.Root) = if (canVerify && task in main)
                BackgroundTaskHandoff(HandoffMoveState.MOVED, task.packageName.takeIf { main.last() == task }) else null
            val menu = h.list(42) { source.toList() }!!
            assertEquals(listOf(111, 222), menu.map { it.taskId })
            assertTrue(menu.all { it.packageName == "same.app" && OwnedTaskHandoff.validToken(it.token) })
            assertNotEquals(menu[0].token, menu[1].token)
            val firstIndex = if (legacyFirst) 1 else 0
            val initial = if (legacyFirst) h.transfer(source::lastOrNull, ::move, ::verify)
                else h.select(menu[0].token, 42, { source.toList() }, ::move, ::verify)!!
            assertEquals(HandoffMoveState.UNCONFIRMED, initial.state)
            canVerify = true
            assertEquals(HandoffMoveState.MOVED,
                h.select(menu[firstIndex].token, 42, { error("retry must only read destination") }, ::move, ::verify)!!.state)
            assertEquals(HandoffMoveState.MOVED,
                h.transfer({ error("never select a different root on legacy retry") }, ::move, ::verify).state)
            val remaining = 1 - firstIndex
            assertEquals(HandoffMoveState.MOVED,
                h.select(menu[remaining].token, 42, { source.toList() }, ::move, ::verify)!!.state)
            assertEquals(listOf(menu[firstIndex].taskId, menu[remaining].taskId), moves)
            assertTrue(source.isEmpty())
            assertNull(h.transfer(source::lastOrNull, ::move, ::verify).packageName)
        }
    }

    @Test fun staleForeignOrChangedOffersNeverMoveAReplacementOrReadTheMainDisplay() {
        val original = OwnedTaskHandoff.Root(7, 1, "source.app", Any())
        val h = OwnedTaskHandoff()
        fun menu() = h.list(42) { listOf(original) }!!.single().token
        val old = menu()
        var ticket = menu()
        val neverMove: (OwnedTaskHandoff.Root) -> Boolean = { error("unexpected move") }
        var writes = 0
        var mainReads = 0
        fun choose(token: String, rows: List<OwnedTaskHandoff.Root>?, display: Int = 42) =
            h.select(token, display, { rows }, { writes++; true }, { mainReads++; null })
        assertNull(choose(old, listOf(original)))
        assertNull(choose(ticket, listOf(original), display = 43))
        assertNull(OwnedTaskHandoff().select(ticket, 42, { listOf(original) }, neverMove) { null })
        for (changed in listOf(original.copy(token = Any()), original.copy(id = 8), original.copy(user = 0),
            original.copy(packageName = "other.app"))) {
            ticket = menu()
            assertEquals(HandoffMoveState.NOT_MOVED, choose(ticket, listOf(changed))!!.state)
        }
        ticket = menu()
        assertEquals(HandoffMoveState.NOT_MOVED, choose(ticket, null)!!.state)
        assertEquals(HandoffMoveState.NOT_MOVED, choose(ticket, emptyList())!!.state)
        assertNull(h.list(42) { listOf(original, original.copy(id = 8, user = 2, token = Any())) })
        assertNull(choose(ticket, listOf(original)))
        assertNull(h.list(42) { listOf(original, original.copy(token = Any())) })
        assertNull(h.list(42) { listOf(original, original.copy(id = 9)) })
        assertEquals(0, writes)
        assertEquals(0, mainReads)
    }

    @Test fun aRefusedOrUnconfirmedAttemptSurvivesRelistingAndPackageChangeOnTheSameContainer() {
        val first = OwnedTaskHandoff.Root(7, 1, "source.app", Any())
        for (refused in listOf(true, false)) {
            val h = OwnedTaskHandoff()
            var root = first
            var writes = 0
            fun menu() = h.list(42) { listOf(root) }!!.single().token
            fun select(token: String) = h.select(token, 42, { listOf(root) },
                { writes++; if (refused) false else error("no reply") }, { null })
            val original = menu()
            val outcome = if (refused) HandoffMoveState.NOT_MOVED else HandoffMoveState.UNCONFIRMED
            assertEquals(outcome, select(original)!!.state)
            assertEquals(original, menu())
            assertEquals(outcome, select(original)!!.state)
            root = root.copy(packageName = "changed.app")
            assertNull(h.list(42) { listOf(root) })
            assertEquals(outcome, select(original)!!.state)
            assertEquals(1, writes)
        }
    }

    @Test fun shortMenusCanMoveMoreThanOneMenusWorthOfDifferentRootsDuringOneOwnerLifetime() {
        val h = OwnedTaskHandoff()
        val writes = mutableListOf<Int>()
        val receipts = mutableListOf<String>()
        for (task in 1..OwnedTaskHandoff.MAX_ROOTS + 1) {
            val root = OwnedTaskHandoff.Root(task, 1, "source.app", Any())
            val token = h.list(42) { listOf(root) }!!.single().token
            receipts += token
            assertEquals(HandoffMoveState.UNCONFIRMED,
                h.select(token, 42, { listOf(root) }, { writes += it.id; true }, { null })!!.state)
        }
        assertEquals((1..OwnedTaskHandoff.MAX_ROOTS + 1).toList(), writes)
        for (token in receipts) {
            val verified = h.select(token, 42, { error("do not reselect") }, { error("do not retry move") },
                { BackgroundTaskHandoff(HandoffMoveState.MOVED) })
            assertEquals(HandoffMoveState.MOVED, verified!!.state)
        }
    }

    @Test fun lostReplyCannotMoveTheNextTaskAndRecoveryOnlyReadsTheBoundIdentity() {
        val handoff = OwnedTaskHandoff()
        var moves = 0
        var onMain = false
        fun request() = handoff.transfer({ source }, {
            assertEquals(source, it)
            moves++
            throw IllegalStateException("reply lost")
        }, {
            assertEquals(source, it)
            complete.takeIf { onMain }
        })
        assertEquals(HandoffMoveState.UNCONFIRMED, request().state)
        onMain = true
        assertEquals(complete, request())
        assertEquals(HandoffMoveState.UNCONFIRMED, handoff.unavailable().state)
        assertEquals(1, moves)
    }

    @Test fun aReleasedOrUnadmittedOwnerCannotCreateAScopeAndHandoffFencesBusiness() {
        val table = OwnerScopes<Any, String>()
        fun enter(owner: String, opening: Boolean = false, release: Boolean = false, handoff: Boolean = false) =
            table.enter(owner, opening, false, release, handoff) { Any() }
        fun take(entry: OwnerScopes.Entry<Any, String>) = (entry as OwnerScopes.Entry.Acquired).record
        assertTrue(enter("missing", handoff = true) is OwnerScopes.Entry.Refused)
        val first = take(enter("A", opening = true))
        table.leave(first)
        val other = take(enter("B", opening = true))
        table.leave(other)
        table.leave(take(enter("A", release = true))) // occupied display was retained
        assertTrue(enter("A") is OwnerScopes.Entry.Refused)
        table.leave(take(enter("A", handoff = true)))
        table.leave(take(enter("B")))
        table.leave(take(enter("A", release = true)), "receipt")
        assertTrue(enter("A", handoff = true) is OwnerScopes.Entry.Refused)
    }
}
