package io.github.ccch1mneyyy.dsh_app.phone

import org.junit.Assert.*
import org.junit.Test

class PhoneUiHandoffsTest {
    private class Ui {
        val work = ArrayDeque<() -> Unit>()
        val ui = ArrayDeque<() -> Unit>()
        val gate = PhoneUiHandoffs({ work.add(it) }, { ui.add(it) })
        var visible = true
        var selected = 0
        var writes = 0
        var beforeSend: () -> Unit = {}
        var original: PhoneUserHandoff? = PhoneUserHandoff { live, response ->
            beforeSend()
            if (live()) writes++
            response(mapOf("state" to if (live()) "moved" else "notMoved"))
        }
        fun click(id: Long? = 7): MutableList<Result<Map<String, Any?>>> {
            val answer = mutableListOf<Result<Map<String, Any?>>>()
            gate.request(id, { visible }, { selected++; original }, { answer.add(it) })
            return answer
        }
        fun run() { work.removeFirst()(); ui.removeFirst()() }
    }

    @Test fun inactiveOrMalformedCannotBindASelectionAndReturningToTheAppCannotReviveIt() {
        val f = Ui()
        f.visible = false
        val hidden = f.click()
        f.visible = true
        assertEquals("notMoved", hidden.single().getOrThrow()["state"])
        assertEquals("invalidTaskId", f.click(null).single().getOrThrow()["reason"])
        assertEquals(0, f.selected)
        assertTrue(f.work.isEmpty())
        f.original = null
        assertEquals("taskUnavailable", f.click().single().getOrThrow()["reason"])
        assertEquals(0, f.writes)
    }

    @Test fun onlyTheOriginalSelectedRecordReceivesAnExplicitLocalRequest() {
        val f = Ui()
        val answer = f.click()
        f.original = PhoneUserHandoff { _, _ -> error("record was replaced") }
        f.run()
        assertEquals("moved", answer.single().getOrThrow()["state"])
        assertEquals(1, f.selected)
        assertEquals(1, f.writes)
    }

    @Test fun hiddenAtWireAndPauseResumeAtWireBothCancelActiveOrParkedSelection() {
        for (gate in listOf("pause", "hidden")) {
            val f = Ui()
            f.beforeSend = { if (gate == "pause") f.gate.invalidate() else f.visible = false }
            val answer = f.click()
            f.run()
            assertEquals("notMoved", answer.single().getOrThrow()["state"])
            assertEquals(0, f.writes)
        }
    }

    @Test fun aNewRequestAfterPauseSurvivesAnOldCompletionAndDuplicateClicks() {
        val f = Ui()
        val first = f.click()
        f.gate.invalidate()
        val next = f.click()
        f.run()
        assertEquals("notMoved", first.single().getOrThrow()["state"])
        assertEquals("pending", f.click().single().getOrThrow()["state"])
        f.run()
        assertEquals("moved", next.single().getOrThrow()["state"])
        assertEquals(1, f.writes)
    }

    @Test fun delayedNativeReplyCoalescesClicksUntilDeliveryAndOnlyAnswersOnce() {
        val f = Ui()
        lateinit var ack: (Map<String, Any?>) -> Unit
        f.original = PhoneUserHandoff { _, reply -> ack = reply }
        val first = f.click()
        f.work.removeFirst()()
        assertEquals("pending", f.click().single().getOrThrow()["state"])
        ack(mapOf("state" to "unconfirmed"))
        ack(mapOf("state" to "moved"))
        assertEquals("pending", f.click().single().getOrThrow()["state"])
        f.ui.removeFirst()()
        assertEquals("unconfirmed", first.single().getOrThrow()["state"])
        assertTrue(f.ui.isEmpty())
    }
}
