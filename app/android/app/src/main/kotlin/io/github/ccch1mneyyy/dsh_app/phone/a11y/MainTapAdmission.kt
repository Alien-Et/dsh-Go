package io.github.ccch1mneyyy.dsh_app.phone.a11y

import io.github.ccch1mneyyy.dsh_app.phone.RuntimePermissionRequest
import io.github.ccch1mneyyy.dsh_app.phone.runtime.LocalDismissCandidates
import io.github.ccch1mneyyy.dsh_app.phone.runtime.RuntimeFrame

/** Admission shared by the node, ancestor and coordinate exits of a numbered tap. */
internal class MainTapAdmission<N : Any>(
    private val localDismiss: Boolean,
    private val target: ScreenElement,
    private val nativeTarget: N,
    private val originalSources: Set<String>,
    private val withCapture: ((RuntimeFrame, N?) -> Boolean) -> Boolean,
    private val allowed: (Set<String>) -> Boolean,
    private val permission: RuntimePermissionRequest? = null,
    private val readPermission: (N?) -> RuntimePermissionRequest? = { null },
) {
    var permissionChanged = false
        private set

    fun permits(dispatchNode: N?): Boolean {
        val admitted = if (!localDismiss) allowed(originalSources) else withCapture { frame, native ->
            val current = LocalDismissCandidates.find(frame)
            current != null && current.fingerprint == target.fingerprint && current.packageName == target.packageName &&
                native != null && native == nativeTarget && (dispatchNode == null || dispatchNode == native) &&
                allowed(frame.snapshot.readPackages + listOfNotNull(frame.snapshot.packageName))
        }
        if (!admitted) return false
        if (permission != null) {
            if (readPermission(dispatchNode) != permission) {
                permissionChanged = true
                return false
            }
            return allowed(originalSources)
        }
        return true
    }
}
