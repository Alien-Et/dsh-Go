package io.github.ccch1mneyyy.dsh_app.phone.a11y

import io.github.ccch1mneyyy.dsh_app.phone.PhoneNotificationMarker
import io.github.ccch1mneyyy.dsh_app.phone.SafetyRules
import org.junit.Assert.*
import org.junit.Test

class OwnNotificationBoundsTest {
    private val own = SafetyRules.OWN_PACKAGE
    private val screen = Box(0, 0, 400, 800)
    private val rowBounds = Box(0, 100, 400, 300)
    private val buttonBounds = Box(220, 230, 380, 280)

    private fun marker(label: String, bounds: Box, desc: Boolean = false): UiNode {
        val text = PhoneNotificationMarker.label(label)
        return UiNode(bounds = bounds, text = text.takeUnless { desc }, desc = text.takeIf { desc },
            notificationMarker = PhoneNotificationMarker.present(text))
    }

    private fun row(vararg children: UiNode, bounds: Box = rowBounds) =
        UiNode(viewId = "com.android.systemui:id/expandableNotificationRow", bounds = bounds,
            children = children.toList())

    private fun bounds(vararg children: UiNode): List<Box> = ProtectedPages.ownNotificationBounds(
        listOf(UiWindow(1, WindowKind.SYSTEM, "com.android.systemui", null, screen,
            UiNode(bounds = screen, children = children.toList()))), own)

    @Test fun actionMarkerProtectsTheWholeNotification() {
        assertEquals(listOf(rowBounds), bounds(row(marker("Allow once", buttonBounds))))
    }

    @Test fun systemAllCapsActionKeepsTheOwnershipMarker() {
        val text = PhoneNotificationMarker.label("Allow once").uppercase(java.util.Locale.ROOT)
        val action = UiNode(bounds = buttonBounds, text = text,
            notificationMarker = PhoneNotificationMarker.present(text))
        assertEquals(listOf(rowBounds), bounds(row(action)))
    }

    @Test fun titleMarkerProtectsAnUnmarkedSiblingAction() {
        val protected = bounds(row(marker("Confirmation", Box(20, 110, 380, 150)),
            UiNode(text = "Allow once", bounds = buttonBounds, clickable = true)))
        assertTrue(protected.any { it.contains(buttonBounds.centerX, buttonBounds.centerY) })
    }

    @Test fun collapsedTitleNeedsNoActionsOrPublisherHeader() {
        val collapsed = Box(0, 100, 400, 180)
        assertEquals(listOf(collapsed), bounds(row(marker("Confirmation", Box(20, 110, 380, 160)), bounds = collapsed)))
    }

    @Test fun detachedMarkedActionAndDescriptionStillProtectTheirOwnBounds() {
        assertEquals(listOf(buttonBounds), bounds(marker("Continue", buttonBounds, desc = true)))
    }

    @Test fun nativeOwnPackageProtectsTheRowWithoutAnyMarker() {
        assertEquals(listOf(rowBounds), bounds(row(UiNode(bounds = buttonBounds, packageName = own))))
    }

    @Test fun ordinaryAndUnknownPublisherNotificationsRemainOperable() {
        assertTrue(bounds(row(UiNode(text = "Continue", bounds = buttonBounds, packageName = "other.app"))).isEmpty())
        assertTrue(bounds(row(UiNode(text = "Continue", bounds = buttonBounds))).isEmpty())
    }

    @Test fun markedRowDoesNotProtectOtherRowsOrQuickSettings() {
        val other = Box(0, 330, 400, 470)
        val quick = Box(20, 20, 100, 80)
        val protected = bounds(row(marker("Confirmation", buttonBounds)),
            row(UiNode(text = "Message", bounds = other), bounds = other),
            UiNode(text = "Bluetooth", bounds = quick, clickable = true))
        assertEquals(listOf(rowBounds), protected)
        assertFalse(protected.any { it.contains(other.centerX, other.centerY) })
        assertFalse(protected.any { it.contains(quick.centerX, quick.centerY) })
    }

    @Test fun eventTextOrApplicationLabelDoesNotInventTheNativeMarkerFact() {
        assertTrue(bounds(row(UiNode(text = PhoneNotificationMarker.label("old event"), bounds = buttonBounds))).isEmpty())
        assertTrue(bounds(row(UiNode(text = "DSH", viewId = "android:id/app_name_text", bounds = buttonBounds))).isEmpty())
    }

    @Test fun gestureCrossingTheNotificationIsProtectedEvenWhenBothEndpointsAreOutside() {
        val protected = bounds(row(marker("Confirmation", buttonBounds)))
        assertTrue(protected.any { it.intersectsSegment(200, 50, 200, 350) })
        assertFalse(protected.any { it.intersectsSegment(400, 50, 400, 350) })
    }

    @Test fun ordinaryAppContentDoesNotBecomeANotification() {
        val window = UiWindow(1, WindowKind.APP, "other.app", null, screen,
            row(marker("copied text", buttonBounds)))
        assertTrue(ProtectedPages.ownNotificationBounds(listOf(window), own).isEmpty())
    }

    @Test fun focusedReplyFollowsTheCurrentNotificationRow() {
        val editor = UiNode(ref = 4, className = "android.widget.EditText", editable = true, focused = true,
            viewId = "com.android.systemui:id/remote_input_text", bounds = buttonBounds)
        fun windows(vararg rows: UiNode) = listOf(UiWindow(1, WindowKind.SYSTEM, "com.android.systemui", null,
            screen, UiNode(bounds = screen, children = rows.toList())))
        val ordinary = windows(row(editor))
        val saved = ScreenFormat.format(ScreenInput("s1", "System UI", "com.android.systemui", 400, 800,
            false, ordinary)).elements.single { it.kind == ElementKind.INPUT }
        val label = marker("Resident notification", Box(20, 110, 200, 145))
        assertNull(focusInputElement(windows(row(label, editor)), saved, own))
        assertEquals(editor.ref, focusInputElement(ordinary, saved, own)?.ref)
        val adjacent = Box(0, 330, 400, 470)
        assertEquals(editor.ref, focusInputElement(windows(row(editor),
            row(marker("Confirmation", adjacent), bounds = adjacent)), saved, own)?.ref)
    }
}
