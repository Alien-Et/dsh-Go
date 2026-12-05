package io.github.ccch1mneyyy.dsh_app.phone.background

import android.os.Bundle
import android.test.AndroidTestCase
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@Suppress("DEPRECATION")
class BackgroundTaskHandoffDriverTest : AndroidTestCase() {
    fun testSealedDriverUsesOnlyOriginalPeerAndHandoffNeverCompletesRelease() {
        val requests = mutableListOf<Bundle>()
        var wrongOwner = false
        var state: String? = "moved"
        val peer = object : PrivilegedChannel {
            override val backgroundLimit = 1
            override fun alive() = true
            override fun close() {}
            override fun execute(request: Bundle, beforeSend: () -> Unit): Bundle {
                beforeSend()
                requests.add(Bundle(request))
                return Bundle().apply {
                    putInt(Proto.OWNER_SCOPE_VERSION, 1)
                    putString(Proto.OWNER, if (wrongOwner) "other" else request.getString(Proto.OWNER))
                    putBoolean(Proto.OK, true)
                    state?.let { putString(Proto.HANDOFF_STATE, it) }
                    putString(Proto.FG_PKG, "owned.app")
                }
            }
        }
        val driver = BackgroundDisplay({ error("cannot repin an existing display") }, { false }, { false })
        @Suppress("UNCHECKED_CAST")
        val io = BackgroundDisplay::class.java.getDeclaredField("resourceIo").run {
            isAccessible = true
            get(driver) as BackgroundDisplayIo<PrivilegedChannel>
        }
        io.call { io.startResource(peer, { send -> send() }) { true } }
        driver.seal()
        try {
            assertEquals(BackgroundTaskHandoff(HandoffMoveState.MOVED, "owned.app"), driver.handoffToMain { true })
            state = "notMoved"
            assertEquals(BackgroundTaskHandoff(HandoffMoveState.NOT_MOVED), driver.handoffToMain { true })
            state = null
            assertEquals(HandoffMoveState.UNCONFIRMED, driver.handoffToMain { true }.state)
            wrongOwner = true
            state = "moved"
            val other = driver.handoffToMain { true }
            assertEquals(HandoffMoveState.UNCONFIRMED, other.state)
            assertNull(other.packageName)
            assertTrue(io.previewClosed())
            assertEquals(4, requests.size)
            for (request in requests) {
                assertEquals(setOf(Proto.OP, Proto.OWNER, Proto.OWNER_SCOPE_VERSION), request.keySet())
                assertEquals(Proto.OP_HANDOFF_TO_MAIN, request.get(Proto.OP))
                assertEquals(driver.ownerToken, request.get(Proto.OWNER))
            }
        } finally {
            var releasedOriginal = false
            assertTrue(io.release { releasedOriginal = it === peer; true })
            assertTrue(releasedOriginal)
        }
    }

    fun testRevocationWhileQueuedBehindPreviewOrWhileWaitingForTransportSendsNothing() {
        for (delayAtTransport in listOf(false, true)) {
            val permit = AtomicBoolean(true)
            val writes = AtomicInteger()
            val blocked = CountDownLatch(1)
            val resume = CountDownLatch(1)
            val peer = object : PrivilegedChannel {
                override val backgroundLimit = 1
                override fun alive() = true
                override fun close() {}
                override fun execute(request: Bundle, beforeSend: () -> Unit): Bundle {
                    if (delayAtTransport) { blocked.countDown(); check(resume.await(5, TimeUnit.SECONDS)) }
                    beforeSend()
                    writes.incrementAndGet()
                    return Bundle()
                }
            }
            val driver = BackgroundDisplay({ error("unbound") }, { false }, { false })
            @Suppress("UNCHECKED_CAST")
            val io = BackgroundDisplay::class.java.getDeclaredField("resourceIo").run {
                isAccessible = true
                get(driver) as BackgroundDisplayIo<PrivilegedChannel>
            }
            io.call { io.startResource(peer, { send -> send() }) { true } }
            val preview = if (delayAtTransport) null else Thread {
                io.tryPreview { blocked.countDown(); check(resume.await(5, TimeUnit.SECONDS)) }
            }.apply { start() }
            val answer = AtomicReference<BackgroundTaskHandoff>()
            val caller = Thread { answer.set(driver.handoffToMain(permit::get)) }
            try {
                if (preview != null) assertTrue(blocked.await(5, TimeUnit.SECONDS))
                caller.start()
                if (delayAtTransport) assertTrue(blocked.await(5, TimeUnit.SECONDS))
                else {
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (!io.previewClosed() && System.nanoTime() < deadline) Thread.yield()
                    assertTrue(io.previewClosed())
                }
                permit.set(false)
                resume.countDown()
                caller.join(5_000)
                assertFalse(caller.isAlive)
                assertEquals(HandoffMoveState.NOT_MOVED, answer.get().state)
                assertEquals(0, writes.get())
            } finally {
                resume.countDown()
                caller.join(5_000)
                preview?.join(5_000)
                io.release { true }
            }
        }
    }

    fun testOnlyTheOriginalSealedDriverCanListAndSubmitAnExplicitChoiceAfterFailedRelease() {
        val a = "00000000-0000-4000-8000-000000000001"
        val b = "00000000-0000-4000-8000-000000000002"
        val ops = mutableListOf<String>()
        val submitted = mutableListOf<String>()
        var dropReply = true
        var gone = false
        var tweak: (Bundle) -> Unit = {}
        var permit = true
        var beforeDispatch = {}
        val peer = object : PrivilegedChannel {
            override val backgroundLimit = 1
            override fun alive() = true
            override fun close() {}
            override fun execute(request: Bundle, beforeSend: () -> Unit): Bundle {
                beforeDispatch()
                beforeSend()
                val op = checkNotNull(request.getString(Proto.OP))
                ops += op
                return Bundle().apply {
                    putInt(Proto.OWNER_SCOPE_VERSION, 1)
                    putString(Proto.OWNER, request.getString(Proto.OWNER))
                    putBoolean(Proto.OK, true)
                    when (op) {
                        Proto.OP_LIST_HANDOFF_TASKS -> {
                            assertEquals(setOf(Proto.OP, Proto.OWNER, Proto.OWNER_SCOPE_VERSION), request.keySet())
                            putStringArray(Proto.HANDOFF_TOKENS, arrayOf(a, b))
                            putStringArray(Proto.HANDOFF_PACKAGES, arrayOf("example.same", "example.same"))
                            putIntArray(Proto.HANDOFF_TASK_IDS, intArrayOf(11, 22))
                        }
                        Proto.OP_HANDOFF_TASK -> {
                            assertEquals(setOf(Proto.OP, Proto.OWNER, Proto.OWNER_SCOPE_VERSION, Proto.HANDOFF_TOKEN), request.keySet())
                            val choice = checkNotNull(request.getString(Proto.HANDOFF_TOKEN))
                            submitted += choice
                            if (dropReply) { dropReply = false; error("response was lost") }
                            putString(Proto.HANDOFF_STATE, "moved")
                            putString(Proto.HANDOFF_TOKEN, choice)
                            putString(Proto.FG_PKG, "example.same")
                        }
                        Proto.OP_RELEASE -> {
                            putBoolean(Proto.OK, gone)
                            if (gone) {
                                putInt(Proto.RELEASE_RECEIPT, 1)
                                putBoolean(Proto.TASK_SCOPE_EMPTY, true)
                                putBoolean("released", true)
                            } else putString(Proto.ERROR, "taskScreenRetained")
                        }
                        else -> error("unexpected operation $op")
                    }
                    tweak(this)
                }
            }
        }
        val driver = BackgroundDisplay({ error("must not reacquire a peer") }, { false }, { false })
        @Suppress("UNCHECKED_CAST")
        val io = BackgroundDisplay::class.java.getDeclaredField("resourceIo").run {
            isAccessible = true; get(driver) as BackgroundDisplayIo<PrivilegedChannel>
        }
        io.call { io.startResource(peer, { send -> send() }) { true } }
        assertNull(driver.handoffChoices { true })
        assertEquals(HandoffMoveState.UNCONFIRMED, driver.handoffChoice(a) { true }.state)
        assertFalse(io.previewClosed()); assertTrue(ops.isEmpty())
        driver.seal()
        try {
            assertFalse(driver.release())
            assertEquals(listOf(BackgroundHandoffChoice(a, 11, "example.same"), BackgroundHandoffChoice(b, 22, "example.same")),
                driver.handoffChoices { true })
            assertEquals(listOf(Proto.OP_RELEASE, Proto.OP_LIST_HANDOFF_TASKS), ops)
            assertEquals(HandoffMoveState.NOT_MOVED, driver.handoffChoice("not-a-choice") { true }.state)
            assertEquals(HandoffMoveState.UNCONFIRMED, driver.handoffChoice(b) { true }.state)
            assertEquals(listOf(b), submitted)
            beforeDispatch = { permit = false }
            assertNull(driver.handoffChoices { permit })
            permit = true
            assertEquals(HandoffMoveState.UNCONFIRMED, driver.handoffChoice(b) { permit }.state)
            assertEquals(listOf(b), submitted)
            beforeDispatch = {}
            assertEquals(BackgroundTaskHandoff(HandoffMoveState.MOVED, "example.same"), driver.handoffChoice(b) { true })
            assertEquals(listOf(b, b), submitted) // The server only receives the same option for its readback.
            for (malformed in listOf<(Bundle) -> Unit>(
                { it.putString(Proto.OWNER, "wrong") }, { it.putString(Proto.ERROR, "oldPeer") },
                { it.putString(Proto.HANDOFF_TOKENS, "wrong type") },
                { it.putStringArray(Proto.HANDOFF_TOKENS, arrayOf(b, b)) },
                { it.putStringArray(Proto.HANDOFF_PACKAGES, arrayOf("example.same")) },
                { it.putIntArray(Proto.HANDOFF_TASK_IDS, intArrayOf(11, 11)) },
                { it.putIntArray(Proto.HANDOFF_TASK_IDS, intArrayOf(-1, 22)) },
            )) { tweak = malformed; assertNull(driver.handoffChoices { true }) }
            tweak = { it.putString(Proto.HANDOFF_TOKEN, a) }
            assertEquals(HandoffMoveState.UNCONFIRMED, driver.handoffChoice(b) { true }.state)
            tweak = { it.putString(Proto.OWNER, "other") }
            assertEquals(HandoffMoveState.UNCONFIRMED, driver.handoffChoice(b) { true }.state)
            tweak = { it.putString(Proto.HANDOFF_STATE, "notMoved") } // Contradictory foreground package.
            assertEquals(HandoffMoveState.UNCONFIRMED, driver.handoffChoice(b) { true }.state)
            tweak = { it.remove(Proto.FG_PKG) }
            assertEquals(BackgroundTaskHandoff(HandoffMoveState.MOVED), driver.handoffChoice(b) { true })
            tweak = {
                it.putStringArray(Proto.HANDOFF_TOKENS, emptyArray())
                it.putStringArray(Proto.HANDOFF_PACKAGES, emptyArray())
                it.putIntArray(Proto.HANDOFF_TASK_IDS, intArrayOf())
            }
            assertEquals(emptyList<BackgroundHandoffChoice>(), driver.handoffChoices { true })
            assertEquals(1, ops.count { it == Proto.OP_RELEASE })
            assertFalse(ops.contains(Proto.OP_HANDOFF_TO_MAIN))
        } finally { tweak = {}; gone = true; assertTrue(driver.release()) }
    }

    fun testNoPinnedOwnerDoesNotAcquireAnAvailablePeer() {
        val driver = BackgroundDisplay({ error("handoff must not create a resource") }, { false }, { false })
        assertEquals(HandoffMoveState.NOT_MOVED, driver.handoffToMain { true }.state)
    }
}
