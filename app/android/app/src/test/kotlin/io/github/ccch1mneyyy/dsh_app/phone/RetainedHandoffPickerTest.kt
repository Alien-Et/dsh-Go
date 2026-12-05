package io.github.ccch1mneyyy.dsh_app.phone

import io.github.ccch1mneyyy.dsh_app.phone.background.HandoffMoveState
import org.junit.Assert.*
import org.junit.Test

class RetainedHandoffPickerTest {
    private class Fixture {
        val worker = ArrayDeque<() -> Unit>()
        val main = ArrayDeque<() -> Unit>()
        val picker = RetainedHandoffPicker(worker::addLast, main::addLast)
        val items = listOf(RetainedHandoffPicker.Item("#7  same.app", "first"),
            RetainedHandoffPicker.Item("#9  same.app", "second"))
        var present = true
        var lists = 0
        val menus = mutableListOf<List<String>>()
        var dismissals = 0
        val picks = mutableListOf<(Int) -> Unit>()
        val closes = mutableListOf<() -> Unit>()
        val sent = mutableListOf<String>()
        val notices = mutableListOf<HandoffMoveState>()
        var beforeSend: () -> Unit = {}
        var receipt = HandoffMoveState.MOVED

        fun open(options: List<RetainedHandoffPicker.Item>? = items) = picker.open({ present },
            { live -> check(live()); lists++; options },
            { titles, pick, dismissed ->
                menus += titles; picks += pick; closes += dismissed
                val close: () -> Unit = { dismissals++; dismissed() }
                close
            },
            { token, live ->
                beforeSend()
                if (live()) { sent += token; receipt } else HandoffMoveState.NOT_MOVED
            }, notices::add)
        fun pump() {
            while (worker.isNotEmpty() || main.isNotEmpty()) {
                while (worker.isNotEmpty()) worker.removeFirst()()
                while (main.isNotEmpty()) main.removeFirst()()
            }
        }
    }

    @Test fun onlyTheNativeSelectedItemCanMoveAndEachMenuIsConsumedOnce() {
        val f = Fixture()
        assertTrue(f.open()); f.pump()
        assertEquals(listOf(listOf("#7  same.app", "#9  same.app")), f.menus)
        assertTrue(f.sent.isEmpty())
        f.picks.single()(-1); f.picks.single()(1); f.picks.single()(0)
        f.closes.single()(); f.pump()
        assertEquals(listOf("second"), f.sent)
        f.picks.single()(0); f.pump()
        assertEquals(listOf("second"), f.sent)
        assertTrue(f.open(listOf(f.items.first()))); f.pump()
        assertEquals(listOf("second"), f.sent)
        f.picks.last()(0); f.closes.last()(); f.pump()
        assertEquals(listOf("second", "first"), f.sent)
    }

    @Test fun oldListSelectionAndQueuedMoveCannotSurvivePauseDetachOrReplacement() {
        for (stage in 0..3) {
            val f = Fixture()
            assertTrue(f.open())
            if (stage >= 1) f.worker.removeFirst()()
            if (stage >= 2) f.main.removeFirst()()
            if (stage >= 3) { f.picks.single()(0); f.closes.single()() }
            val old = f.picks.firstOrNull()
            f.picker.close()
            assertTrue(f.open()); f.pump()
            old?.invoke(1); f.pump()
            assertTrue(f.sent.isEmpty())
            f.picks.last()(1); f.pump()
            assertEquals(listOf("second"), f.sent)
        }
    }

    @Test fun theSamePhysicalSourceIsCheckedAtReadClickAndFinalSend() {
        val f = Fixture()
        f.present = false
        assertFalse(f.open()); f.pump(); assertEquals(0, f.lists)
        f.present = true; assertTrue(f.open()); f.present = false; f.pump()
        assertEquals(0, f.lists); assertTrue(f.menus.isEmpty())
        f.present = true; assertTrue(f.open()); f.pump()
        f.present = false; f.picks.last()(0); f.closes.last()(); f.pump()
        assertTrue(f.sent.isEmpty())
        f.present = true; assertTrue(f.open()); f.pump()
        f.beforeSend = { f.present = false }
        f.picks.last()(1); f.pump()
        assertTrue(f.sent.isEmpty())
    }

    @Test fun anAbsentListCancelOrUncertainReplyNeverSendsAnotherMove() {
        val f = Fixture()
        assertTrue(f.open(null)); f.pump()
        assertEquals(listOf(HandoffMoveState.NOT_MOVED), f.notices)
        assertTrue(f.open()); f.pump(); f.closes.last()(); f.picks.last()(1); f.pump()
        assertTrue(f.sent.isEmpty())
        assertTrue(f.open()); f.pump()
        f.receipt = HandoffMoveState.UNCONFIRMED
        f.picks.last()(0); f.closes.last()(); f.pump(); f.picks.last()(1); f.pump()
        assertEquals(listOf("first"), f.sent)
        assertEquals(listOf(HandoffMoveState.NOT_MOVED, HandoffMoveState.UNCONFIRMED), f.notices)
    }
}
