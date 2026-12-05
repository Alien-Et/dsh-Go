package io.github.ccch1mneyyy.dsh_app.phone.a11y

import io.github.ccch1mneyyy.dsh_app.phone.SafetyRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScrollTargetTest {
    private val installed = "example.side"
    private val other = "example.ordinary"

    @Test fun selectedWindowOrNativeNodeCanIdentifyEitherOwnInstallation() {
        for (self in listOf(installed, SafetyRules.OWN_PACKAGE)) {
            assertTrue(isOwnScrollTarget(installed, self, other))
            assertTrue(isOwnScrollTarget(installed, other, self))
            assertTrue(isOwnScrollTarget(installed, null, self))
        }
    }

    @Test fun ordinaryAndSystemUiTargetsKeepTheirOwnScrollChecks() {
        assertFalse(isOwnScrollTarget(installed, other, other))
        assertFalse(isOwnScrollTarget(installed, other, null))
        assertFalse(isOwnScrollTarget(installed, other, SafetyRules.OWN_PACKAGE + ".other"))
        assertFalse(isOwnScrollTarget(installed, ProtectedPages.SYSTEM_UI, ProtectedPages.SYSTEM_UI))
    }
}
