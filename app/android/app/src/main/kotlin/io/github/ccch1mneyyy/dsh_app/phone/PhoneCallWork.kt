package io.github.ccch1mneyyy.dsh_app.phone

import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** One bridge call's native reply commit; a timed-out body still owns its original drain. */
class PhoneCallWork(
    private val invoke: () -> String,
    private val remainingMs: (() -> Long)? = null,
    private val expiredReply: (() -> String)? = null,
    private val nativeReplyCommit: PhoneReplyCommit? = null,
) {
    private val lock = Any()
    private var committed = false
    private var timer: ScheduledFuture<*>? = null

    /** Numbered observations join the actual reply. The focus ticket remains free of payloads and callbacks. */
    private class NumberedReply(val ticket: PhoneReplyCommit) {
        var output: ToolOutput? = null
        var register: (() -> Unit)? = null
        var encoded: String? = null
        var encodedRegistration: (() -> Unit)? = null
        private var finished = false
        private var release: (() -> Unit)? = null

        fun afterReply(drained: () -> Unit) {
            synchronized(this) {
                if (!finished) {
                    release = drained
                    return
                }
            }
            drained()
        }

        fun finish(normal: String?) {
            try {
                if (normal != null && normal === encoded) encodedRegistration?.invoke()
            } catch (_: Throwable) {
                // A local lookup failure cannot replace the reply that already won.
            } finally {
                output = null
                register = null
                encoded = null
                encodedRegistration = null
                val drained = synchronized(this) {
                    finished = true
                    release.also { release = null }
                }
                // Resource cleanup has its own bookkeeping. It cannot discard an already chosen transport reply.
                runCatching { drained?.invoke() }
            }
        }
    }

    internal companion object {
        private val invoking = ThreadLocal<NumberedReply?>()

        fun registerReturned(out: ToolOutput, register: () -> Unit) {
            val reply = invoking.get()
            if (reply == null) register() else {
                reply.output = out
                reply.register = register
            }
        }

        fun encoded(ticket: PhoneReplyCommit?, out: ToolOutput, line: String) {
            val reply = invoking.get() ?: return
            if (reply.ticket === ticket && reply.output === out) {
                reply.encoded = line
                reply.encodedRegistration = reply.register
            }
        }

        fun holdUntilReply(drained: () -> Unit): () -> Unit {
            val reply = invoking.get()?.takeIf { it.register != null } ?: return drained
            return { reply.afterReply(drained) }
        }
    }

    fun run(): String? {
        val previous = invoking.get()
        val numbered = nativeReplyCommit?.let(::NumberedReply)
        var normal: String? = null
        invoking.set(numbered)
        try {
            val reply = invoke()
            return synchronized(lock) {
                if (committed) null else {
                    committed = true
                    timer?.cancel(false)
                    if (remainingMs != null && remainingMs.invoke() <= 0) checkNotNull(expiredReply).invoke() else {
                        nativeReplyCommit?.commitIfEncoded()
                        normal = reply
                        reply
                    }
                }
            }
        } finally {
            if (previous == null) invoking.remove() else invoking.set(previous)
            // No driver, task or publication callback runs under the timer's arbitration lock.
            numbered?.finish(normal)
        }
    }

    /** May be called before the body starts. Never executes device cleanup or socket IO. */
    internal fun expire(): String? = synchronized(lock) {
        if (committed || remainingMs == null || remainingMs.invoke() > 0) null else {
            committed = true
            timer?.cancel(false)
            checkNotNull(expiredReply).invoke()
        }
    }

    internal fun schedule(executor: ScheduledExecutorService, deliver: (String) -> Unit) {
        synchronized(lock) {
            if (committed || remainingMs == null) return
            timer = executor.schedule({
                val reply = expire()
                if (reply != null) deliver(reply)
                else schedule(executor, deliver) // A wakeup never grants an earlier deadline.
            }, remainingMs.invoke().coerceAtLeast(0), TimeUnit.MILLISECONDS)
        }
    }
}
