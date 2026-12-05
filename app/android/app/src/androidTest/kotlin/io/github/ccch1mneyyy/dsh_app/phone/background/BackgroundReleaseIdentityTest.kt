package io.github.ccch1mneyyy.dsh_app.phone.background

import android.os.Bundle
import android.test.AndroidTestCase
import io.github.ccch1mneyyy.dsh_app.phone.a11y.ImageGeometry
import io.github.ccch1mneyyy.dsh_app.phone.a11y.ImageObservation
import io.github.ccch1mneyyy.dsh_app.phone.a11y.VisualFrame

class BackgroundReleaseIdentityTest : AndroidTestCase() {
    private fun release(core: PrivilegedDisplayCore, owner: String, strict: Boolean): Bundle =
        core.handle(Bundle().apply {
            putString(Proto.OP, Proto.OP_RELEASE)
            putString(Proto.OWNER, owner)
            if (strict) putInt(Proto.RELEASE_RECEIPT, 1)
        })

    private fun assertRefused(reply: Bundle) {
        assertFalse(reply.getBoolean(Proto.OK))
        assertFalse(reply.containsKey("released"))
        assertFalse(reply.containsKey("neverCreated"))
        assertFalse(reply.containsKey(Proto.TASK_SCOPE_EMPTY))
    }

    fun testStaleReleasePreservesCurrentObservationAndDoesNotReportSuccess() {
        val core = PrivilegedDisplayCore(context, PrivilegedTreeAccess(context), HostedScope("current"))
        val window = BackgroundVisualObservation.Window(1, 0, 0, 2, 2)
        val image = ImageObservation(ImageGeometry(0, 0, 1f, 1f, 2, 2), 10,
            VisualFrame.capture(2, 2) { _, row -> row.fill(0) })
        val observation = checkNotNull(BackgroundVisualObservation.create(
            BackgroundVisualObservation.Scope(Any(), "current", "example.app", window), image, true, false, 10))
        val saved = PrivilegedDisplayCore::class.java.getDeclaredField("visualObservation").apply { isAccessible = true }
        saved.set(core, observation)
        for (strict in listOf(true, false)) {
            assertRefused(release(core, "previous", strict))
            assertSame(observation, saved.get(core))
        }
        assertTrue(release(core, "current", true).getBoolean("neverCreated"))
        assertNull(saved.get(core))
    }

    fun testUnknownOwnerCannotReceiveAnOldOrInventedReleaseReceipt() {
        val core = PrivilegedDisplayCore(context, PrivilegedTreeAccess(context), HostedScope("current"))
        val completed = release(core, "current", true)
        assertTrue(completed.getBoolean(Proto.OK))
        assertTrue(completed.getBoolean("neverCreated"))
        for (strict in listOf(true, false)) assertRefused(release(core, "unknown", strict))
        assertTrue(release(core, "current", true).getBoolean("neverCreated"))
    }

    fun testConflictingCreationFactsCannotBeReportedAsNeverCreated() {
        val core = PrivilegedDisplayCore(context, PrivilegedTreeAccess(context), HostedScope("current"))
        val preview = PrivilegedDisplayCore::class.java.getDeclaredField("preview").run {
            isAccessible = true
            get(core) as BackgroundPreviewState
        }
        preview.configure(true)
        PrivilegedDisplayCore::class.java.getDeclaredField("displayApiReleased").apply {
            isAccessible = true
            setBoolean(core, true)
        }
        assertRefused(release(core, "current", true))
        assertTrue(core.hasResources())
        assertFalse(preview.acceptsCandidate())
    }

    fun testAnUncertainPlatformReleaseCannotBeSentAgainOrFreeTheOwner() {
        val core = PrivilegedDisplayCore(context, PrivilegedTreeAccess(context), HostedScope("current"))
        val send = PrivilegedDisplayCore::class.java.getDeclaredMethod("releaseDisplayOnce", Function0::class.java)
        send.isAccessible = true
        var calls = 0
        val lost: () -> Unit = { calls++; throw IllegalStateException("no reply") }
        val second: () -> Unit = { calls++ }
        fun fails(action: () -> Unit) {
            try {
                send.invoke(core, action)
                fail("expected an uncertain release")
            } catch (_: java.lang.reflect.InvocationTargetException) {
                // The public receipt and the number of platform calls are checked below.
            }
        }
        fails(lost)
        fails(second)
        assertRefused(release(core, "previous", true))
        repeat(2) {
            val reply = release(core, "current", true)
            assertRefused(reply)
            assertEquals("releaseUnconfirmed", reply.getString(Proto.ERROR))
        }
        assertEquals(1, calls)
        assertTrue(core.hasResources())
    }
}
