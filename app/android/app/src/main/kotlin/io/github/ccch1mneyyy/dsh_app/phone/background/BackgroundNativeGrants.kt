package io.github.ccch1mneyyy.dsh_app.phone.background

import io.github.ccch1mneyyy.dsh_app.phone.PhoneAppIdentity
import java.util.WeakHashMap

/** Only a live run holds a grant strongly. No screen content is held in this registry. */
internal class BackgroundNativeGrants {
    class Grant(val app: PhoneAppIdentity)
    class Launch(val app: PhoneAppIdentity?, val display: Int?, val grants: List<Grant>)

    private val issued = WeakHashMap<Grant, Unit>()
    private var display: Int? = null
    private var pending: Launch? = null

    @Synchronized fun issue(app: PhoneAppIdentity) = Grant(app).also { issued[it] = Unit }
    @Synchronized fun allows(grant: Grant) = issued.containsKey(grant)

    @Synchronized fun revoke() {
        issued.clear()
        pending = null
    }

    @Synchronized fun beginLaunch(sameApp: PhoneAppIdentity?, clearSnapshot: () -> Unit): Launch {
        val old = issued.keys.filter { it.app == sameApp }
        clearSnapshot()
        return Launch(sameApp, display, old).also { pending = it }
    }

    @Synchronized fun finishLaunch(launch: Launch, confirmedDisplay: Int?, shown: PhoneAppIdentity?) {
        if (pending !== launch) return
        pending = null
        display = confirmedDisplay
        if (confirmedDisplay != null && confirmedDisplay == launch.display && shown != null && shown == launch.app)
            launch.grants.forEach { issued[it] = Unit }
    }
}
