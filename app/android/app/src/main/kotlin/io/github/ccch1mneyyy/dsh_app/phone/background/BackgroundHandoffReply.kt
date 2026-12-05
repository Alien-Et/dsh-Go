package io.github.ccch1mneyyy.dsh_app.phone.background

internal typealias BackgroundHandoffChoice = OwnedTaskHandoff.Choice

/** Decode the payload only after the driver has verified the scoped reply from its original peer. */
internal object BackgroundHandoffReply {
    private val packageName = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+")

    fun choices(rawTokens: Any?, rawPackages: Any?, rawIds: Any?): List<BackgroundHandoffChoice>? {
        val tokens = rawTokens as? Array<*> ?: return null
        val packages = rawPackages as? Array<*> ?: return null
        val ids = rawIds as? IntArray ?: return null
        if (!tokens.isArrayOf<String>() || !packages.isArrayOf<String>() ||
            tokens.size > OwnedTaskHandoff.MAX_ROOTS || tokens.size != packages.size || tokens.size != ids.size ||
            tokens.toSet().size != tokens.size || ids.toSet().size != ids.size) return null
        return tokens.indices.map { index ->
            // Even a JVM String[] from a typed wire field can contain null entries.
            val token = tokens[index] as? String ?: return null
            val pkg = packages[index] as? String ?: return null
            if (!OwnedTaskHandoff.validToken(token) || !packageName.matches(pkg) || ids[index] < 0) return null
            BackgroundHandoffChoice(token, ids[index], pkg)
        }
    }

    fun selected(choice: String, echoedToken: Any?, rawState: Any?, hasForeground: Boolean,
                 rawForeground: Any?): BackgroundTaskHandoff {
        val unknown = BackgroundTaskHandoff(HandoffMoveState.UNCONFIRMED)
        if (echoedToken != choice) return unknown
        val state = HandoffMoveState.entries.find { it.wire == rawState } ?: return unknown
        if (!hasForeground) return BackgroundTaskHandoff(state)
        val pkg = rawForeground as? String ?: return unknown
        if (state != HandoffMoveState.MOVED || !packageName.matches(pkg)) return unknown
        return BackgroundTaskHandoff(state, pkg)
    }
}
