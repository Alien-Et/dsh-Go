package io.github.ccch1mneyyy.dsh_app.phone.a11y

import org.junit.Assert.*
import org.junit.Test

class CollectedItemsPageTest {
    private fun indexed(vararg labels: String): IndexedElement {
        val frame = Box(0, 0, 400, 800)
        val list = UiNode(bounds = frame, scrollable = true, children = labels.mapIndexed { i, label ->
            UiNode(text = label, bounds = Box(0, i * 50, 400, i * 50 + 45))
        })
        return ScreenFormat.index(listOf(UiWindow(1, WindowKind.APP, "example.app", null, frame, list)))
            .single { it.kind == ElementKind.LIST }
    }

    @Test fun partialPageCanEstablishTheStopTextAndKeepsFollowingRows() {
        val list = indexed("First", "Row BETA", "Trailing row")
        val items = CollectedItems()
        val page = items.readPage(list.itemTexts, "beta", true, list.clippedItemRows)
        assertTrue(page.found)
        assertNull(page.stopReason)
        assertEquals(listOf("First", "Row BETA", "Trailing row"), items.list())
    }

    @Test fun identicalRenderedRowsCanSupplyDifferentEvidenceForAnEllipsis() {
        val prefix = "x".repeat(ScreenFormat.FULL_CAP - 1)
        val clipped = indexed(prefix + "ab")
        val literal = indexed(prefix + "…")
        assertEquals(literal.itemTexts, clipped.itemTexts)
        for (incomplete in listOf(false, true)) {
            val items = CollectedItems()
            val first = items.readPage(clipped.itemTexts, "x…", incomplete, clipped.clippedItemRows)
            assertFalse(first.found)
            assertEquals(incomplete, first.stopReason != null)
            val second = items.readPage(literal.itemTexts, "x…", incomplete, literal.clippedItemRows)
            assertTrue(second.found)
            assertNull(second.stopReason)
            assertEquals(0, second.added)
            assertEquals(literal.itemTexts, items.list())
        }
    }

    @Test fun incompletePagePreservesReadableListRowsAndStops() {
        val frame = Box(0, 0, 400, 800)
        val list = UiNode(bounds = frame, scrollable = true, children = listOf(
            UiNode(text = "Row alpha", bounds = Box(0, 100, 400, 150)),
            UiNode(text = "Row beta", bounds = Box(0, 200, 400, 250)),
        ))
        val windows = listOf(UiWindow(1, WindowKind.APP, "example.app", null, frame, list))
        val rows = ScreenFormat.index(windows).single { it.kind == ElementKind.LIST }.itemTexts
        val collected = CollectedItems().apply { add("Earlier page row") }
        val page = collected.readPage(rows, null, incomplete = true)
        assertEquals(listOf("Earlier page row", "Row alpha", "Row beta"), collected.list())
        assertEquals(2, page.added)
        assertFalse(page.found)
        assertEquals("页面只读了一部分，无法确认列表是否到底", page.stopReason)
        assertFalse(page.stopReason!!.contains("到底了"))
    }

    @Test fun completePageKeepsDeduplicationAndCaseInsensitiveUntil() {
        val collected = CollectedItems().apply { add("Row alpha") }
        val page = collected.readPage(listOf("Row alpha", "Row beta"), "BETA", incomplete = false)
        assertEquals(listOf("Row alpha", "Row beta"), collected.list())
        assertEquals(1, page.added)
        assertTrue(page.found)
        assertNull(page.stopReason)
    }

    @Test fun emptyIncompletePageStopsWithoutLosingEarlierRows() {
        val collected = CollectedItems().apply { add("Earlier page row") }
        val page = collected.readPage(emptyList(), null, incomplete = true)
        assertEquals(listOf("Earlier page row"), collected.list())
        assertEquals(0, page.added)
        assertFalse(page.found)
        assertEquals("页面只读了一部分，无法确认列表是否到底", page.stopReason)
    }
}
