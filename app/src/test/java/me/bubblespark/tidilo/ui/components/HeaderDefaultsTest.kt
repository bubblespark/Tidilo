package me.bubblespark.tidilo.ui.components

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
        assertEquals(0f, calculateHeaderScrollOffsetPx(firstVisibleIndex = null, firstVisibleOffsetPx = 0, maxOffsetPx = max), 0f)
        assertEquals(0f, calculateHeaderScrollOffsetPx(firstVisibleIndex = 0, firstVisibleOffsetPx = 120, maxOffsetPx = max), 0f)
        assertEquals(85f, calculateHeaderScrollOffsetPx(firstVisibleIndex = 0, firstVisibleOffsetPx = -85, maxOffsetPx = max), 0f)
        assertEquals(300f, calculateHeaderScrollOffsetPx(firstVisibleIndex = 0, firstVisibleOffsetPx = -450, maxOffsetPx = max), 0f)
        assertEquals(300f, calculateHeaderScrollOffsetPx(firstVisibleIndex = 1, firstVisibleOffsetPx = -10, maxOffsetPx = max), 0f)
        assertEquals(0f, calculateHeaderScrollOffsetPx(firstVisibleIndex = 0, firstVisibleOffsetPx = -85, maxOffsetPx = 0f), 0f)
    }

    @Test fun scrimAppearsOnlyPastThreshold() {
        val threshold = 21f
        assertFalse(calculateIsScrolledPast(firstVisibleIndex = null, firstVisibleOffsetPx = 0, thresholdPx = threshold))
        assertFalse(calculateIsScrolledPast(firstVisibleIndex = 0, firstVisibleOffsetPx = -21, thresholdPx = threshold))
        assertTrue(calculateIsScrolledPast(firstVisibleIndex = 0, firstVisibleOffsetPx = -22, thresholdPx = threshold))
        assertTrue(calculateIsScrolledPast(firstVisibleIndex = 1, firstVisibleOffsetPx = 0, thresholdPx = threshold))
    }
}
