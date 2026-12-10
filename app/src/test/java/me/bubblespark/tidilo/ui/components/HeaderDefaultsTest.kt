package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeaderDefaultsTest {
    @Test fun opticalEdgePaddingAlignsIconsWithBodyMargin() {
        assertEquals(8f, HeaderDefaults.ActionEdgePadding.value, 0f)
        assertEquals(8f, headerRowStartPadding(hasNavigationIcon = true).value, 0f)
        assertEquals(20f, headerRowStartPadding(hasNavigationIcon = false).value, 0f)
        assertEquals(8f, headerRowEndPadding(hasActions = true).value, 0f)
        assertEquals(20f, headerRowEndPadding(hasActions = false).value, 0f)
    }

    @Test fun scrollAwayOffsetTracksLeadingItemWithoutTeleporting() {
        val max = 300f
        assertEquals(0f, calculateHeaderScrollOffsetPx(firstLayoutItemIndex = null, firstLayoutItemOffsetPx = 0, maxOffsetPx = max), 0f)
        assertEquals(0f, calculateHeaderScrollOffsetPx(firstLayoutItemIndex = 0, firstLayoutItemOffsetPx = 120, maxOffsetPx = max), 0f)
        assertEquals(85f, calculateHeaderScrollOffsetPx(firstLayoutItemIndex = 0, firstLayoutItemOffsetPx = -85, maxOffsetPx = max), 0f)
        assertEquals(300f, calculateHeaderScrollOffsetPx(firstLayoutItemIndex = 0, firstLayoutItemOffsetPx = -450, maxOffsetPx = max), 0f)
        assertEquals(300f, calculateHeaderScrollOffsetPx(firstLayoutItemIndex = 1, firstLayoutItemOffsetPx = -10, maxOffsetPx = max), 0f)
        assertEquals(0f, calculateHeaderScrollOffsetPx(firstLayoutItemIndex = 0, firstLayoutItemOffsetPx = -85, maxOffsetPx = 0f), 0f)
    }

    @Test fun scrimAppearsOnlyPastThreshold() {
        val threshold = 21f
        assertFalse(calculateIsScrolledPast(firstLayoutItemIndex = null, firstLayoutItemOffsetPx = 0, thresholdPx = threshold))
        assertFalse(calculateIsScrolledPast(firstLayoutItemIndex = 0, firstLayoutItemOffsetPx = -21, thresholdPx = threshold))
        assertTrue(calculateIsScrolledPast(firstLayoutItemIndex = 0, firstLayoutItemOffsetPx = -22, thresholdPx = threshold))
        assertTrue(calculateIsScrolledPast(firstLayoutItemIndex = 1, firstLayoutItemOffsetPx = 0, thresholdPx = threshold))
    }

    @Test fun unlaidOutListFallsBackToRestoredScrollPosition() {
        val threshold = 21f
        assertFalse(LazyListState().isScrolledPast(threshold))
        assertEquals(0f, LazyListState().headerScrollOffsetPx(300f), 0f)
        assertFalse(LazyListState(0, 21).isScrolledPast(threshold))
        assertTrue(LazyListState(0, 22).isScrolledPast(threshold))
        assertEquals(85f, LazyListState(0, 85).headerScrollOffsetPx(300f), 0f)
        assertTrue(LazyListState(3, 0).isScrolledPast(threshold))
        assertEquals(300f, LazyListState(3, 0).headerScrollOffsetPx(300f), 0f)
    }

    @Test fun unlaidOutGridFallsBackToRestoredScrollPosition() {
        assertFalse(LazyGridState().isScrolledPast(21f))
        assertTrue(LazyGridState(0, 22).isScrolledPast(21f))
        assertEquals(300f, LazyGridState(2, 0).headerScrollOffsetPx(300f), 0f)
    }
}
