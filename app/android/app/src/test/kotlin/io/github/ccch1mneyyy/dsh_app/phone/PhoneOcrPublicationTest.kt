package io.github.ccch1mneyyy.dsh_app.phone

import io.github.ccch1mneyyy.dsh_app.phone.a11y.*
import io.github.ccch1mneyyy.dsh_app.phone.background.BackgroundCoordinateImage
import io.github.ccch1mneyyy.dsh_app.phone.runtime.ConditionCheck
import io.github.ccch1mneyyy.dsh_app.phone.runtime.PlanCondition
import io.github.ccch1mneyyy.dsh_app.phone.runtime.PlanSelector
import io.github.ccch1mneyyy.dsh_app.phone.runtime.RuntimeConditions
import io.github.ccch1mneyyy.dsh_app.phone.runtime.RuntimeFrame
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** Real formatter, Core, Gate, owner ledger and candidate states; pixel/driver IO is a port. */
class PhoneOcrPublicationTest {
    private class Fixture(val which: PhoneScreen, value: String = CARD,
                          val publicImage: Boolean = true, nativeValue: String = "Native",
                          redactionSucceeded: Boolean = true, val candidate: Boolean = true) : AutoCloseable {
        val id = "${which.prefix}1"
        val tasks = PhoneTasks()
        val ledger = PhoneTaskObservations(tasks)
        val main = MainVisualState(Any())
        val background = BackgroundCoordinateImage()
        val bytes = byteArrayOf(1, 2)
        val native = ScreenFormat.format(ScreenInput(screenId = id, appLabel = "Example", packageName = PKG,
            screenWidth = 300, screenHeight = 200, keyboardShown = false, windows = listOf(
                UiWindow(1, WindowKind.APP, PKG, null, Box(0, 0, 300, 200), UiNode(ref = 1,
                    className = "android.widget.Button", text = nativeValue,
                    clickable = true, actionClick = true, bounds = Box(10, 40, 120, 70))))))
        val raw = LocalOcrVisual.format(LocalOcrResult.Recognized(listOf(
            LocalOcrResult.Line(value, 10, 10, 290, 35),
            LocalOcrResult.Line("Continue", 10, 100, 120, 130))), 300, 200,
            VisualBounds(0, 0, 300, 200), ImageGeometry(0, 0, 1f, 1f, 300, 200))
            .copy(redactedImage = bytes.takeIf { redactionSucceeded })
        val ocr = if (candidate) raw.numbered(2, 1, PKG) else raw.readOnly()
        val point = ocr.elements.singleOrNull()?.coordinate
        var next = ocr.publish(ScreenSnapshot(id, native.text + "\n" + ocr.text, "Example", PKG,
            poorTree = true, image = bytes.takeIf { publicImage }, imageMime = "image/jpeg".takeIf { publicImage },
            readPackages = setOf(PKG), imageReadPackages = setOf(PKG)), native.text)
        var policy = PhonePolicies(confirmMode = ConfirmMode.ALWAYS, denyPackages = emptyList())
        var onFrame: () -> Unit = {}
        var reads = 0
        var sends = 0
        var accepts = 0
        var rejects = 0
        var acquisitions = 0
        val physical = object : PhoneDriver {
            override val screen = which
            override fun availability() = Availability(true)
            override fun observe(detail: Boolean, image: Boolean): ScreenSnapshot {
                reads++
                if (which == PhoneScreen.MAIN) {
                    main.observed(1, PKG); main.publish(id)
                    if (candidate) check(main.candidate(id, main.transitions()))
                } else {
                    background.publishScope(id, true, "owner", PhoneAppIdentity(PKG, 10123))
                    background.candidate(id, if (candidate) BackgroundCoordinateImage.Receipt("same-nonce", 300, 200) else null,
                        eligible = mapOf(1 to VisualBounds(0, 0, 300, 200)))
                }
                return next
            }
            override fun runtimeFrame(screenId: String): RuntimeFrame? {
                if (screenId != id) return null
                onFrame()
                return RuntimeFrame(next, ocr.appendTo(native, next.text), emptyList(), false)
            }
            override fun acceptVisualObservation(screenId: String) {
                accepts++
                if (which == PhoneScreen.MAIN) main.accept(screenId) else background.accept(screenId)
            }
            override fun rejectVisualObservation(screenId: String) {
                rejects++
                if (which == PhoneScreen.MAIN) main.reject(screenId) else background.reject(screenId)
            }
            override fun target(screenId: String, elementId: Int): TargetInfo? {
                if (screenId != id) return null
                if (elementId == 1) return TargetInfo(id, 1, "按钮", native.elements.single().label,
                    PKG, "Example", false, false, false)
                val element = ocr.elements.singleOrNull { it.id == elementId } ?: return null
                if (!candidateAccepted()) return null
                return TargetInfo(id, elementId, element.role, element.ocrText ?: element.label,
                    PKG, "Example", false, false, false, coordinate = element.coordinate)
            }
            override fun perform(action: PhoneAction): ActionResult {
                val allowed = if (action is PhoneAction.TapXY) {
                    if (which == PhoneScreen.MAIN) main.consume(action.screenId) else background.take(action.screenId) != null
                } else action is PhoneAction.Tap && action.elementId == 1
                if (allowed) sends++
                return ActionResult(allowed, "fixture dispatch")
            }
            override fun foregroundPackage() = PKG
            override fun collect(screenId: String, listElementId: Int, maxPages: Int, until: String?) = error("unused")
            override fun open(target: PhoneAppIdentity) = error("unused")
        }
        val core = PhoneCore(object : PhoneEnv {
            override fun enabled() = true
            override fun policies() = policy
            override fun isLocked() = false
            override fun gate(): UserGate? = null
            override fun driver(screen: PhoneScreen): PhoneDriver? {
                acquisitions++
                return physical.takeIf { screen == which }
            }
            override fun driver(screen: PhoneScreen, owner: PhoneTasks.Owner): PhoneDriver? =
                driver(screen)?.let { ledger.bind(it, owner) }
            override fun a11yState() = A11yState.CONNECTED
            override fun backgroundUnavailable() = "unavailable"
            override fun system(): SystemApi = error("unused")
            override fun zone() = ZoneId.of("UTC")
            override fun notifyFix(kind: String) {}
            override fun sleep(ms: Long) {}
        }, tasks, ActionLog())
        fun candidateAccepted(): Boolean = if (which == PhoneScreen.MAIN) main.imageAccepted(id)
            else background.targetAt(id, 50, 110) != null
        fun read() = core.call(PhoneToolCatalog.SCREEN, mapOf("background" to (which == PhoneScreen.BACKGROUND), "image" to publicImage))
        fun tapOcr() = core.call(PhoneToolCatalog.TAP, mapOf("screen" to id, "id" to 2))
        fun runRead() = core.call(PhoneToolCatalog.RUN, mapOf("screen" to which.name.lowercase(),
            "steps" to listOf(mapOf("do" to "read"))))
        override fun close() { core.worker.shutdown() }
    }

    private fun assertReadOnly(text: String) {
        assertFalse(text, text.contains("[2] 文字区域"))
        assertFalse(text, text.contains("方括号编号可用于 tap"))
        assertFalse(text, text.contains("point=("))
    }

    private fun retained(value: String, marker: String) {
        for (which in PhoneScreen.entries) Fixture(which, value).use { f ->
            val shown = f.read()
            assertFalse(shown.isError)
            assertSame(f.bytes, shown.image)
            assertTrue(shown.text.contains(marker))
            assertFalse(shown.text.contains(value))
            assertTrue(shown.text.contains("[2] 文字区域"))
            assertEquals(1, f.accepts); assertEquals(0, f.rejects)
            assertFalse(f.tapOcr().isError); assertEquals(1, f.sends)
            assertEquals(1, f.reads)
        }
    }

    @Test fun sameFrameMaskedCardKeepsImageNumberAndAcceptance() = retained(CARD, "«银行卡")
    @Test fun sameFrameMaskedIdKeepsImageNumberAndAcceptance() = retained(ID, "«身份证")

    @Test fun deliberateTextOnlyCandidateRetainsItsOriginalAuthority() {
        for (which in PhoneScreen.entries) Fixture(which, publicImage = false).use { f ->
            val shown = f.read()
            assertNull(shown.image); assertTrue(shown.text.contains("[2] 文字区域"))
            assertEquals(1, f.accepts); assertEquals(0, f.rejects)
            assertTrue(f.candidateAccepted())
            assertFalse(f.tapOcr().isError); assertEquals(1, f.sends)
        }
    }

    @Test fun nativeCardOrIdStillWithholdsMixedOcrImageAndCoordinates() {
        for (which in PhoneScreen.entries) for (value in listOf(CARD, ID))
            Fixture(which, nativeValue = value).use { f ->
                val shown = f.read()
                assertNull(shown.image); assertReadOnly(shown.text)
                assertTrue(shown.text.contains("Continue")); assertFalse(shown.text.contains(value))
                assertFalse(f.candidateAccepted()); assertEquals(0, f.accepts); assertEquals(1, f.rejects)
            }
    }

    @Test fun unknownMaskCannotUseTheOcrException() {
        for (which in PhoneScreen.entries) Fixture(which, redactionSucceeded = false).use { f ->
            val shown = f.read()
            assertNull(shown.image); assertReadOnly(shown.text)
            assertFalse(f.candidateAccepted()); assertEquals(0, f.accepts)
        }
    }

    @Test fun changedOrRemovedImageCannotBorrowTheOldMask() {
        for (which in PhoneScreen.entries) for (remove in listOf(false, true)) Fixture(which).use { f ->
            f.next = f.next.copy(image = if (remove) null else f.bytes.copyOf())
            val shown = f.read()
            assertNull(shown.image); assertReadOnly(shown.text)
            assertTrue(shown.text.contains("Continue")); assertFalse(f.candidateAccepted())
        }
    }

    @Test fun changedTextOrScreenCannotBorrowTheOldMask() {
        for (which in PhoneScreen.entries) for (field in listOf("text", "screen")) Fixture(which).use { f ->
            f.next = if (field == "text") f.next.copy(text = f.next.text + "\nnew native content")
                else f.next.copy(id = "${which.prefix}2")
            val shown = f.read()
            assertNull(shown.image); assertReadOnly(shown.text)
            assertFalse(shown.text.contains("Continue")); assertEquals(0, f.accepts)
        }
    }

    @Test fun secureAndDeniedSourcesStillWithdrawVisualPublication() {
        for (which in PhoneScreen.entries) for (case in listOf("secure", "image-source", "read-source", "own", "hidden"))
            Fixture(which).use { f ->
                f.next = when (case) {
                    "secure" -> f.next.copy(secure = true)
                    "image-source" -> f.next.copy(imageReadPackages = setOf("blocked"))
                    "read-source" -> f.next.copy(readPackages = setOf("blocked"))
                    "own" -> f.next.copy(packageName = SafetyRules.OWN_PACKAGE)
                    else -> f.next.copy(hidden = true)
                }
                f.policy = f.policy.copy(denyPackages = listOf("blocked"))
                val shown = f.read()
                assertNull(shown.image); assertReadOnly(shown.text)
                assertFalse("$which/$case", f.candidateAccepted()); assertEquals(0, f.accepts)
            }
    }

    @Test fun failedMaskOrAbsentCandidatePublishesOnlyReadOnlyText() {
        for (which in PhoneScreen.entries) Fixture(which, publicImage = false, candidate = false,
            redactionSucceeded = false).use { f ->
            val shown = f.read()
            assertNull(shown.image); assertReadOnly(shown.text)
            assertTrue(shown.text.contains("Continue")); assertFalse(f.candidateAccepted())
            assertEquals(0, f.sends)
        }
    }

    @Test fun finalReadRefusalRevokesAnAlreadyAcceptedTextOnlyCandidate() {
        for (which in PhoneScreen.entries) Fixture(which, publicImage = false).use { f ->
            var acquiredBeforeFinalFilter = 0
            f.onFrame = {
                acquiredBeforeFinalFilter = f.acquisitions
                f.policy = f.policy.copy(denyPackages = listOf(PKG))
            }
            val output = f.runRead()
            assertReadOnly(checkNotNull(output.nativePlanResult).screen.orEmpty())
            assertEquals(1, f.accepts); assertTrue(f.rejects > 0)
            assertFalse(f.candidateAccepted()); assertEquals(1, f.reads)
            assertEquals(acquiredBeforeFinalFilter, f.acquisitions)
            // Clearing a read restriction cannot reconstruct evidence withheld from the reply.
            f.policy = f.policy.copy(denyPackages = emptyList())
            f.physical.acceptVisualObservation(f.id)
            assertFalse(f.candidateAccepted()); assertEquals(0, f.sends)
        }
    }

    @Test fun privateOcrOutsideTheTextBudgetStillRequiresTheActualMaskedImage() {
        val lines = (0 until 100).map { LocalOcrResult.Line("ordinary " + "a".repeat(132),
            0, it * 20, 600, it * 20 + 15) } + LocalOcrResult.Line(CARD, 0, 2020, 600, 2035)
        val ocr = LocalOcrVisual.format(LocalOcrResult.Recognized(lines), 600, 2400,
            VisualBounds(0, 0, 600, 2400), ImageGeometry(0, 0, 1f, 1f, 600, 2400)).numbered(1, 1, PKG)
        assertTrue(ocr.sensitiveText)
        assertFalse(ocr.text.contains("«银行卡"))
        val snapshot = ocr.publish(ScreenSnapshot("s1", ocr.text, "Example", PKG,
            image = byteArrayOf(1), imageMime = "image/jpeg"), "native")
        val gate = SafetyGate({ PhonePolicies(denyPackages = emptyList()) }, PhoneTasks(), { null })
        val shown = gate.filterScreen(snapshot)
        assertNull(shown.image)
        assertFalse(shown.text.contains("[1] 文字区域"))
        assertReadOnly(shown.text)
    }

    @Test fun aFilteredRuntimeFrameHasNoOcrSelectorsAndKeepsNativeTargets() {
        for (which in PhoneScreen.entries) Fixture(which, nativeValue = CARD).use { f ->
            f.read()
            val result = f.core.call(PhoneToolCatalog.RUN, mapOf("screen" to which.name.lowercase(),
                "steps" to listOf(mapOf("do" to "tap", "on" to mapOf("screen" to f.id, "id" to 2)))))
            assertTrue(result.isError); assertEquals(0, f.sends)
            val native = f.core.call(PhoneToolCatalog.TAP, mapOf("screen" to f.id, "id" to 1))
            assertFalse(native.isError); assertEquals(1, f.sends)
        }
    }

    @Test fun rejectionOfAnotherIdCannotRetireTheCurrentCandidate() {
        for (which in PhoneScreen.entries) Fixture(which).use { f ->
            f.read(); f.physical.rejectVisualObservation("${which.prefix}other")
            assertTrue(f.candidateAccepted())
            f.physical.rejectVisualObservation(f.id)
            assertFalse(f.candidateAccepted())
            f.physical.acceptVisualObservation(f.id)
            assertFalse(f.candidateAccepted())
        }
    }

    @Test fun visualWithdrawalKeepsNativeTargetCompletenessAndReadOnlyConditionSemantics() {
        Fixture(PhoneScreen.MAIN).use { f ->
            val original = checkNotNull(f.physical.runtimeFrame(f.id)).copy(
                complete = true, targetComplete = false, treeNodeVisits = 17,
                observationMetadataKeys = setOf("windows"))
            f.policy = f.policy.copy(denyPackages = listOf("blocked"))
            val gate = SafetyGate({ f.policy }, f.tasks, { null })
            val shown = gate.filterScreen(original.snapshot.copy(imageReadPackages = setOf("blocked")))
            val withdrawn = original.withoutOcrTargets(shown)

            assertNull(shown.image)
            assertTrue(shown.text.contains("Continue"))
            assertReadOnly(shown.text)
            assertTrue(withdrawn.complete)
            assertFalse(withdrawn.targetComplete)
            assertEquals(original.treeNodeVisits, withdrawn.treeNodeVisits)
            assertEquals(original.observationMetadataKeys, withdrawn.observationMetadataKeys)
            assertEquals(original.observationKeys, withdrawn.observationKeys)
            assertEquals(f.native.elements, withdrawn.formatted.elements)
            assertTrue(withdrawn.formatted.readOnlyOcrTexts.contains("Continue"))
            val selector = PlanSelector.Literal(text = "Continue")
            for (condition in listOf(PlanCondition.Exists(selector),
                PlanCondition.TextEquals(selector, "Continue"), PlanCondition.Gone(selector))) {
                assertEquals(ConditionCheck.Pending, RuntimeConditions.check(condition, withdrawn, null))
            }
        }
    }

    companion object {
        private const val PKG = "example.app"
        private const val CARD = "4111 1111 1111 1111"
        private const val ID = "11010519491231002X"
    }
}
