package io.github.ccch1mneyyy.dsh_app.phone

import io.github.ccch1mneyyy.dsh_app.phone.background.HandoffMoveState

/** One visible native menu. Main owns its dialog; the worker checks its lifetime at the physical send. */
internal class RetainedHandoffPicker(private val work: (() -> Unit) -> Unit, private val post: (() -> Unit) -> Unit) {
    class Item(val title: String, val token: String)
    @Volatile private var current: Any? = null
    private var dismiss: (() -> Unit)? = null

    fun close() {
        current = null
        val old = dismiss
        dismiss = null
        old?.invoke()
    }

    fun open(present: () -> Boolean, list: (() -> Boolean) -> List<Item>?,
             show: (List<String>, (Int) -> Unit, () -> Unit) -> (() -> Unit),
             move: (String, () -> Boolean) -> HandoffMoveState, notice: (HandoffMoveState) -> Unit): Boolean {
        close()
        if (!present()) return false
        val request = Any()
        current = request
        val live = { current === request && present() }
        fun finish(state: HandoffMoveState) {
            if (current !== request) return
            val report = state != HandoffMoveState.MOVED && present()
            close()
            if (report) notice(state)
        }
        work {
            val items = try { if (live()) list(live) else null } catch (_: Exception) { null }
            post response@{
                if (!live() || items.isNullOrEmpty()) { finish(HandoffMoveState.NOT_MOVED); return@response }
                var selected = false
                try {
                    dismiss = show(items.map { it.title }, pick@{ index ->
                        if (selected || !live()) return@pick
                        val item = items.getOrNull(index) ?: return@pick
                        selected = true
                        work {
                            val state = try { if (live()) move(item.token, live) else HandoffMoveState.NOT_MOVED }
                            catch (_: Exception) { HandoffMoveState.UNCONFIRMED }
                            post { finish(state) }
                        }
                    }, {
                        if (current === request) {
                            dismiss = null
                            if (!selected) close()
                        }
                    })
                } catch (_: RuntimeException) { finish(HandoffMoveState.NOT_MOVED) }
            }
        }
        return true
    }
}
