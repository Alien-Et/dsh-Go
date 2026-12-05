package io.github.ccch1mneyyy.dsh_app.phone

import java.util.concurrent.atomic.AtomicBoolean

/** One original native record selected by the local UI. */
internal fun interface PhoneUserHandoff {
    fun run(current: () -> Boolean, reply: (Map<String, Any?>) -> Unit)
}

/** Requests arrive on the UI thread. The physical sender can recheck the same UI lifetime. */
internal class PhoneUiHandoffs(
    private val enqueue: (() -> Unit) -> Unit,
    private val postToUi: (() -> Unit) -> Unit,
) {
    @Volatile private var lifetime = Any()
    private val pending = mutableMapOf<Long, Any>()

    fun invalidate() { lifetime = Any() }

    fun request(taskId: Long?, activeHost: () -> Boolean, select: (Long) -> PhoneUserHandoff?,
                result: (Result<Map<String, Any?>>) -> Unit) {
        fun reply(state: String, reason: String) = mapOf("taskId" to taskId, "state" to state,
            "foregroundConfirmed" to false, "packageName" to null, "reason" to reason)
        val start = lifetime
        fun current() = lifetime === start && activeHost()
        if (taskId == null || taskId <= 0L) {
            result(Result.success(reply("notMoved", "invalidTaskId")))
            return
        }
        if (!current()) {
            result(Result.success(reply("notMoved", "userRequestUnavailable")))
            return
        }
        if (pending[taskId] === start) {
            result(Result.success(reply("pending", "takeoverPending")))
            return
        }
        val original = select(taskId)
        if (original == null) {
            result(Result.success(reply("notMoved", "taskUnavailable")))
            return
        }
        pending[taskId] = start
        val answered = AtomicBoolean()
        fun finish(value: Result<Map<String, Any?>>) {
            if (answered.compareAndSet(false, true)) postToUi {
                if (pending[taskId] === start) pending.remove(taskId)
                result(value)
            }
        }
        try {
            enqueue {
                try {
                    if (current()) original.run(::current) { finish(Result.success(it)) }
                    else finish(Result.success(reply("notMoved", "userRequestUnavailable")))
                } catch (error: Exception) { finish(Result.failure(error)) }
            }
        } catch (error: Exception) { finish(Result.failure(error)) }
    }
}
