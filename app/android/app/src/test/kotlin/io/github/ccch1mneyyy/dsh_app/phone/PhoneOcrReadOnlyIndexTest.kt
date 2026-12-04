package io.github.ccch1mneyyy.dsh_app.phone

import io.github.ccch1mneyyy.dsh_app.phone.a11y.*
import io.github.ccch1mneyyy.dsh_app.phone.runtime.RuntimeFrame
import org.junit.Assert.*
import org.junit.Test

/** Pure formatter/publication contract; no screen acquisition or action dispatch. */
class PhoneOcrReadOnlyIndexTest {
    private fun nativeMatchedFrame(): RuntimeFrame {
        val native = ScreenFormat.format(ScreenInput(screenId = "s1", appLabel = "Example", packageName = PKG,
            screenWidth = 300, screenHeight = 200, keyboardShown = false, windows = listOf(
                UiWindow(1, WindowKind.APP, PKG, null, Box(0, 0, 300, 200), UiNode(ref = 1,
                    className = "android.widget.Button", text = "Continue", clickable = true,
                    actionClick = true, bounds = Box(10, 40, 120, 70))))))
        val button = native.elements.single()
        val raw = LocalOcrVisual.format(LocalOcrResult.Recognized(listOf(
            LocalOcrResult.Line("Continue", 20, 45, 100, 65),
            LocalOcrResult.Line("Details", 10, 100, 120, 130))), 300, 200,
            VisualBounds(0, 0, 300, 200), ImageGeometry(0, 0, 1f, 1f, 300, 200))
        val numbered = raw.numbered(2, 1, PKG, listOf(LocalOcrVisual.NativeTarget(
            button.windowId, button.packageName, button.label, button.fullText, button.bounds)))
        // Matching an ordinary native control avoids a duplicate numbered OCR target.
        assertEquals(listOf("Details"), numbered.elements.map { it.ocrText })
        val snapshot = numbered.publish(ScreenSnapshot("s1", native.text + "\n" + numbered.text,
            "Example", PKG, image = byteArrayOf(1), imageMime = "image/jpeg"), native.text)
        return RuntimeFrame(snapshot, numbered.appendTo(native, snapshot.text), emptyList(), complete = true)
    }

    @Test fun readOnlyDowngradeIndexesOcrTextThatMatchedANativeControl() {
        val original = nativeMatchedFrame()
        val publication = checkNotNull(original.snapshot.ocrPublication)
        val shown = original.snapshot.copy(text = publication.readOnlyText, image = null,
            imageMime = null, ocrPublication = null)
        val readOnly = original.withoutOcrTargets(shown)

        assertTrue(shown.text, shown.text.contains("V1 \"Continue\""))
        assertTrue(shown.text, shown.text.contains("V2 \"Details\""))
        assertEquals(original.formatted.elements.filter { it.coordinate == null }, readOnly.formatted.elements)
        assertTrue(readOnly.formatted.elements.none { it.coordinate != null })
        assertEquals(listOf("Continue", "Details"), readOnly.formatted.readOnlyOcrTexts)
        assertTrue(readOnly.unpublishedOcrTexts.isEmpty())
        // A repeated copy no longer has a publication object, but the complete visible block remains.
        assertEquals(readOnly.formatted.readOnlyOcrTexts,
            readOnly.withoutOcrTargets(shown.copy()).formatted.readOnlyOcrTexts)
    }

    @Test fun absentReadOnlyBlockDoesNotPublishTheNativeMatchedOcrText() {
        val original = nativeMatchedFrame()
        val publication = checkNotNull(original.snapshot.ocrPublication)
        val shown = original.snapshot.copy(text = publication.nativeText, image = null,
            imageMime = null, ocrPublication = null)
        val withdrawn = original.withoutOcrTargets(shown)

        assertFalse(shown.text, shown.text.contains("V1 \"Continue\""))
        assertTrue(withdrawn.formatted.readOnlyOcrTexts.isEmpty())
        assertEquals(original.formatted.elements.filter { it.coordinate == null }, withdrawn.formatted.elements)
        assertEquals(setOf("Details"), withdrawn.unpublishedOcrTexts)
        assertTrue(withdrawn.withoutOcrTargets(shown.copy()).formatted.readOnlyOcrTexts.isEmpty())
    }

    companion object {
        private const val PKG = "example.app"
    }
}
