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
}
