package io.github.ccch1mneyyy.dsh_app.phone.background

import java.util.UUID

internal enum class HandoffMoveState(val wire: String) {
    NOT_MOVED("notMoved"), MOVED("moved"), UNCONFIRMED("unconfirmed")
}

/** The display stays owned in every outcome. Only a currently verified foreground app is named. */
internal data class BackgroundTaskHandoff(val state: HandoffMoveState, val packageName: String? = null,
                                         val reason: String? = null)

/** One core per ordinary owner; the core lock serializes selection, attempts and read-only retries. */
internal class OwnedTaskHandoff {
    data class Root(val id: Int, val user: Int, val packageName: String, val token: Any)
    data class Choice(val token: String, val taskId: Int, val packageName: String)
    private data class Offer(val token: String, val display: Int, val root: Root)
    private class Attempt(val root: Root, var receipt: Offer? = null, var refused: Boolean = false) {
        fun unverified() = BackgroundTaskHandoff(if (refused) HandoffMoveState.NOT_MOVED else HandoffMoveState.UNCONFIRMED)
    }
    companion object {
        const val MAX_ROOTS = 64
        private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        fun validToken(token: String) = uuid.matches(token)
        fun isSingleLeaf(task: Int, user: Int, childIds: IntArray?, childUsers: IntArray?): Boolean =
            childIds?.singleOrNull() == task && childUsers?.singleOrNull() == user
    }

    private var legacy: Attempt? = null
    private val attempts = mutableMapOf<Any, Attempt>() // Original WindowContainerToken, compared by Binder identity.
    private val receipts = mutableMapOf<String, Offer>()
    private var offers: Map<String, Offer> = emptyMap()

    fun discardMenu() { offers = emptyMap() }

    fun unavailable() = legacy?.unverified() ?: BackgroundTaskHandoff(HandoffMoveState.NOT_MOVED)

    private fun currentRoots(read: () -> List<Root>?): List<Root>? {
        val rows = runCatching(read).getOrNull() ?: return null
        if (rows.size > MAX_ROOTS || rows.map { it.user }.distinct().size > 1 ||
            rows.distinctBy { it.id }.size != rows.size || rows.distinctBy { it.token }.size != rows.size) return null
        return rows
    }

    fun list(displayId: Int, read: () -> List<Root>?): List<Choice>? {
        // A refresh revokes all unspent offers from the previous menu, even if this read fails.
        offers = emptyMap()
        val rows = currentRoots(read) ?: return null
        val menu = rows.mapNotNull { root ->
            val attempt = attempts[root.token]
            if (attempt != null && attempt.root != root) return@mapNotNull null
            attempt?.receipt ?: Offer(UUID.randomUUID().toString(), displayId, root)
        }
        if (rows.isNotEmpty() && menu.isEmpty()) return null
        offers = menu.associateBy { it.token }
        return menu.map { Choice(it.token, it.root.id, it.root.packageName) }
    }

    /** A selection never falls back to whichever task is on top. A spent token only rechecks its original. */
    fun select(token: String, displayId: Int, read: () -> List<Root>?,
               move: (Root) -> Boolean, onMain: (Root) -> BackgroundTaskHandoff?): BackgroundTaskHandoff? {
        val offer = offers[token] ?: receipts[token] ?: return null
        if (offer.display != displayId) return null
        var attempt = attempts[offer.root.token]
        if (attempt == null) {
            val rows = currentRoots(read) ?: return BackgroundTaskHandoff(HandoffMoveState.NOT_MOVED)
            if (rows.none { it == offer.root }) return BackgroundTaskHandoff(HandoffMoveState.NOT_MOVED)
            attempt = Attempt(offer.root, offer)
            receipts[token] = offer
            recordMove(attempt, move)
        } else {
            // A preceding legacy click may have spent the root after its option was published.
            if (attempt.root != offer.root) return null
            if (attempt.receipt == null) {
                attempt.receipt = offer
                receipts[token] = offer
            }
        }
        return verified(attempt, onMain)
    }

    fun transfer(current: () -> Root?, move: (Root) -> Boolean, onMain: (Root) -> BackgroundTaskHandoff?): BackgroundTaskHandoff {
        val previous = legacy
        if (previous != null) return verified(previous, onMain)
        val task = runCatching(current).getOrNull() ?: return unavailable()
        if (runCatching(current).getOrNull() != task) return unavailable()
        val attempt = Attempt(task)
        recordMove(attempt, move)
        return verified(attempt, onMain)
    }

    private fun recordMove(attempt: Attempt, move: (Root) -> Boolean) {
        // A legacy click or retry can only verify the very first selected root. Never reinterpret it as
        // permission for a different task when an explicit selection has changed the source foreground.
        if (legacy == null) legacy = attempt
        attempts[attempt.root.token] = attempt
        attempt.refused = runCatching { !move(attempt.root) }.getOrDefault(false)
    }

    private fun verified(attempt: Attempt, onMain: (Root) -> BackgroundTaskHandoff?) =
        runCatching { onMain(attempt.root) }.getOrNull() ?: attempt.unverified()
}
