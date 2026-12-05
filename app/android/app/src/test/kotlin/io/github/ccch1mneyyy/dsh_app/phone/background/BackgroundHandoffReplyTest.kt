package io.github.ccch1mneyyy.dsh_app.phone.background

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackgroundHandoffReplyTest {
    private val a = "00000000-0000-4000-8000-00000000000a"
    private val b = "00000000-0000-4000-8000-00000000000b"
    private val pkg = "example.same"

    @Test fun listRetainsOrderAndTaskIdsOfSamePackageChoicesAndRecognizesAnEmptyReply() {
        assertEquals(listOf(BackgroundHandoffChoice(b, 20, pkg), BackgroundHandoffChoice(a, 10, pkg)),
            BackgroundHandoffReply.choices(arrayOf(b, a), arrayOf(pkg, pkg), intArrayOf(20, 10)))
        assertEquals(emptyList<BackgroundHandoffChoice>(),
            BackgroundHandoffReply.choices(emptyArray<String>(), emptyArray<String>(), intArrayOf()))
    }

    @Test fun malformedOrAmbiguousReplyDoesNotPublishAPartialOrEmptyMenu() {
        fun rejects(tokens: Any? = arrayOf(a, b), packages: Any? = arrayOf(pkg, pkg), ids: Any? = intArrayOf(10, 20)) {
            assertNull(BackgroundHandoffReply.choices(tokens, packages, ids))
        }
        rejects(tokens = null)
        rejects(tokens = emptyArray<Any>(), packages = emptyArray<String>(), ids = intArrayOf())
        rejects(packages = arrayOf<Any>(pkg, pkg))
        rejects(ids = arrayOf(10, 20))
        rejects(tokens = arrayOf(a, a))
        rejects(tokens = arrayOf(a, b.uppercase()))
        rejects(tokens = arrayOf(a, null))
        rejects(packages = arrayOf(pkg))
        rejects(packages = arrayOf(pkg, "bad package"))
        rejects(packages = arrayOf(pkg, null))
        rejects(ids = intArrayOf(10))
        rejects(ids = intArrayOf(10, 10))
        rejects(ids = intArrayOf(10, -1))
    }

    @Test fun rootLimitAcceptsTheMaximumAndRejectsAnOtherwiseValidOversizeMenu() {
        fun menu(size: Int) = BackgroundHandoffReply.choices(
            Array(size) { java.util.UUID(0L, it.toLong()).toString() }, Array(size) { pkg }, IntArray(size) { it })
        assertEquals(OwnedTaskHandoff.MAX_ROOTS, menu(OwnedTaskHandoff.MAX_ROOTS)?.size)
        assertNull(menu(OwnedTaskHandoff.MAX_ROOTS + 1))
    }

    @Test fun namedReceiptRequiresTheSelectedTokenAndForegroundRequiresVerifiedMovement() {
        val unknown = BackgroundTaskHandoff(HandoffMoveState.UNCONFIRMED)
        for (echo in listOf(null, b, 17)) {
            assertEquals(unknown, BackgroundHandoffReply.selected(a, echo, "moved", true, pkg))
        }
        for (state in listOf(null, "unknown", 1)) {
            assertEquals(unknown, BackgroundHandoffReply.selected(a, a, state, false, null))
        }
        for (invalidPkg in listOf(null, 1, "bad package")) {
            assertEquals(unknown, BackgroundHandoffReply.selected(a, a, "moved", true, invalidPkg))
        }
        for (state in HandoffMoveState.entries) {
            assertEquals(BackgroundTaskHandoff(state), BackgroundHandoffReply.selected(a, a, state.wire, false, null))
            val expected = if (state == HandoffMoveState.MOVED) BackgroundTaskHandoff(state, pkg) else unknown
            assertEquals(expected, BackgroundHandoffReply.selected(a, a, state.wire, true, pkg))
        }
    }
}
