package io.github.ccch1mneyyy.dsh_app.phone.background

import android.os.Bundle
import java.util.UUID

internal enum class SessionDisplayResume { RESUMED, NOT_RESUMED, UNCONFIRMED }

/** Private to a single physical display. Never included in task status, traces or model arguments. */
internal class SessionDisplayBinding private constructor(private val peer: String, private val proof: String) {
    companion object {
        fun fromProbe(probe: Bundle): SessionDisplayBinding? {
            if (probe.get(Proto.OK) != true || probe.get(Proto.SESSION_SCOPE_VERSION) != 1) return null
            val peer = probe.get(Proto.SESSION_PEER_INSTANCE) as? String ?: return null
            if (peer.isEmpty()) return null
            return SessionDisplayBinding(peer, UUID.randomUUID().toString())
        }
    }

    fun bind(request: Bundle) {
        request.putInt(Proto.SESSION_SCOPE_VERSION, 1)
        request.putString(Proto.SESSION_PROOF, proof)
        // Mux strips its transport identity. This field belongs to the host operation.
        request.putString(Proto.SESSION_PEER_INSTANCE, peer)
    }

    private fun request(op: String, owner: String) = Bundle().apply {
        putString(Proto.OP, op)
        putString(Proto.OWNER, owner)
        putInt(Proto.OWNER_SCOPE_VERSION, 1)
        bind(this)
    }

    fun park(owner: String) = request(Proto.OP_PARK_SESSION, owner)

    fun resume(previous: String, owner: String) = request(Proto.OP_RESUME_SESSION, owner).apply {
        putString(Proto.SESSION_PREVIOUS_OWNER, previous)
    }

    fun handoff(owner: String) = request(Proto.OP_HANDOFF_TO_MAIN, owner)

    /** Only a positive identity for the original display settles a pending transfer. */
    fun confirms(reply: Bundle, owner: String, display: Int, previous: String? = null): Boolean =
        display > 0 && reply.get(Proto.OK) == true && !reply.containsKey(Proto.ERROR) &&
            reply.get(Proto.OWNER_SCOPE_VERSION) == 1 && reply.get(Proto.OWNER) == owner &&
            reply.get(Proto.SESSION_SCOPE_VERSION) == 1 && reply.get(Proto.SESSION_PEER_INSTANCE) == peer &&
            reply.get(Proto.DISPLAY_ID) == display && reply.get(Proto.SESSION_PREVIOUS_OWNER) == previous
}
