package io.github.ccch1mneyyy.dsh_app.phone

import io.github.ccch1mneyyy.dsh_app.phone.a11y.*
import io.github.ccch1mneyyy.dsh_app.phone.runtime.*
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** Actual Core/Gate/owner admission; device captures and input are explicit ports. */
class PhoneSystemPageDispatchTest {
    private class Driver(override val screen: PhoneScreen) : PhoneDriver {
        var pkg = "example.app"
        var permission: RuntimePermissionRequest? = null
        var fresh: (TargetInfo) -> TargetInfo = { it }
        var writes = 0
        var lastAction: PhoneAction? = null
        private var count = 0
        private var frame: RuntimeFrame? = null
        private val waiting = RuntimeDriverWait()
        override fun availability() = Availability(true)
        override fun foregroundPackage() = pkg
        override fun observe(detail: Boolean, image: Boolean): ScreenSnapshot {
            val id = "${screen.prefix}${++count}"
            val bounds = Box(0, 0, 400, 800)
            val node = UiNode(ref = 1, text = "Allow", className = "android.widget.Button", clickable = true,
                viewId = "$pkg:id/permission_allow_button", bounds = Box(10, 10, 110, 60))
            val formatted = ScreenFormat.format(ScreenInput(id, "Example", pkg, 400, 800, false,
                listOf(UiWindow(7, WindowKind.APP, pkg, null, bounds, UiNode(bounds = bounds, children = listOf(node))))))
            val snapshot = ScreenSnapshot(id, formatted.text, "Example", pkg, readPackages = setOf(pkg),
                protectedPage = permission != null)
            frame = RuntimeFrame(snapshot, formatted, formatted.elements.map { it.observationKey }, true)
            return snapshot
        }
        override fun runtimeFrame(screenId: String) = frame?.takeIf { it.snapshot.id == screenId }
        override fun runtimeBaseline() = frame
        override fun target(screenId: String, elementId: Int) = frame?.takeIf { it.snapshot.id == screenId }?.let {
            TargetInfo(screenId, elementId, "按钮", "Allow", pkg, "Example", false, false, false,
                "$pkg:id/permission_allow_button", runtimePermission = permission)
        }
        override fun <T> withRuntimeWait(wait: RuntimeWait, block: () -> T) = waiting.within(wait, block)
        override fun perform(action: PhoneAction) = perform(action, { true }, null)
        override fun perform(action: PhoneAction, allowed: () -> Boolean,
                             coordinateAdmission: ((() -> Boolean) -> Boolean)?): ActionResult {
            if (!allowed()) return ActionResult(false, "not admitted")
            val target = fresh(checkNotNull(target(action.screenId, 1)))
            val admission = checkNotNull(waiting.current()?.request?.onDispatchTarget).invoke(target)
            if (admission != DispatchTargetAdmission.ALLOW) return ActionResult(false, "target refused before input")
            if (!allowed()) return ActionResult(false, "not admitted")
            writes++
            lastAction = action
            return ActionResult(true, "done")
        }
        override fun open(target: PhoneAppIdentity): ActionResult = error("unused")
        override fun collect(screenId: String, listElementId: Int, maxPages: Int, until: String?): CollectResult = error("unused")
    }

    private class Fixture(screen: PhoneScreen) : AutoCloseable {
        val tasks = PhoneTasks()
        private val observations = PhoneTaskObservations(tasks)
        val driver = Driver(screen)
        val cards = mutableListOf<ConfirmRequest>()
        val core = PhoneCore(object : PhoneEnv {
            override fun enabled() = true
            override fun policies() = PhonePolicies(confirmMode = ConfirmMode.ALWAYS)
            override fun isLocked() = false
            override fun driver(screen: PhoneScreen) = driver
            override fun driver(screen: PhoneScreen, owner: PhoneTasks.Owner) = observations.bind(driver, owner)
            override fun gate() = object : UserGate {
                override fun confirm(request: ConfirmRequest): Decision { cards += request; return Decision.ALLOW_ONCE }
                override fun handoff(reason: String, timeoutMs: Long): HandoffResult = error("unused")
                override fun status(text: String?) {}
            }
            override fun system(): SystemApi = error("unused")
            override fun a11yState() = A11yState.CONNECTED
            override fun backgroundUnavailable() = "unavailable"
            override fun zone() = ZoneId.of("UTC")
            override fun notifyFix(kind: String) {}
            override fun sleep(ms: Long) {}
        }, tasks, ActionLog())
        fun preparePermission() {
            assertFalse(core.call(PhoneToolCatalog.SCREEN,
                mapOf("background" to (driver.screen == PhoneScreen.BACKGROUND), "image" to false)).isError)
            driver.pkg = "com.android.permissioncontroller"
            driver.permission = RuntimePermissionRequest("example.app", "Example", "Allow Example to use the camera?")
        }
        fun tap() = core.call(PhoneToolCatalog.RUN, mapOf("screen" to driver.screen.name.lowercase(),
            "steps" to listOf(mapOf("do" to "tap", "on" to mapOf("text" to "Allow")))))
        override fun close() = core.worker.shutdown()
    }

    @Test fun confirmedPermissionSurvivesFreshTargetAdmissionWithoutAnotherCard() {
        for (screen in PhoneScreen.entries) Fixture(screen).use { f ->
            f.preparePermission()
            f.driver.fresh = { it.copy(elementId = 2) }
            assertFalse(f.tap().isError)
            assertEquals(1, f.cards.size)
            assertEquals(1, f.driver.writes)
            assertFalse(f.cards.single().allowRound)
            assertEquals(f.driver.permission, (f.driver.lastAction as PhoneAction.Tap).runtimePermission)
        }
    }

    @Test fun changedPermissionIsRefusedBeforeAnotherCardOrInput() {
        for (screen in PhoneScreen.entries) for (changeRecipient in listOf(false, true)) Fixture(screen).use { f ->
            f.preparePermission()
            f.driver.fresh = { actual -> actual.copy(runtimePermission = actual.runtimePermission!!.let {
                if (changeRecipient) it.copy(packageName = "other.app") else it.copy(description = "Allow Example to use the microphone?")
            }) }
            assertTrue(f.tap().isError)
            assertEquals(1, f.cards.size)
            assertEquals(0, f.driver.writes)
        }
    }

    @Test fun ownControlDiscoveredAtDispatchCannotBorrowTheOrdinaryTarget() {
        for (screen in PhoneScreen.entries) Fixture(screen).use { f ->
            f.driver.pkg = "com.android.systemui"
            f.driver.fresh = { it.copy(ownControl = true) }
            assertTrue(f.tap().isError)
            assertTrue(f.cards.isEmpty())
            assertEquals(0, f.driver.writes)
        }
    }
}
