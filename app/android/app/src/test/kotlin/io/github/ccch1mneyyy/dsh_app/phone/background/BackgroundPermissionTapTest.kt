package io.github.ccch1mneyyy.dsh_app.phone.background

import org.junit.Assert.*
import org.junit.Test

class BackgroundPermissionTapTest {
    @Test fun secondResolutionMustStillHaveItsForegroundTaskBeforeSending() {
        for (staysShown in listOf(true, false)) {
            val events = mutableListOf<String>()
            var shown = true
            val result = runCatching {
                if (sameShownPermissionTarget({
                    events += "resolve"
                    shown = staysShown
                    true
                }, {
                    events += "foreground"
                    check(shown) { "foregroundChanged" }
                })) events += "down"
            }
            assertEquals(if (staysShown) null else "foregroundChanged", result.exceptionOrNull()?.message)
            assertEquals(if (staysShown) listOf("resolve", "foreground", "down") else listOf("resolve", "foreground"), events)
        }
    }

    @Test fun changedBoundsStayAChangedTarget() {
        assertFalse(sameShownPermissionTarget({ false }, { error("foreground is irrelevant after a mismatch") }))
    }
}
