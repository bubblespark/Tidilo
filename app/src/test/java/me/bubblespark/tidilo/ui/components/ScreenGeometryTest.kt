package me.bubblespark.tidilo.ui.components

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenGeometryTest {
    @Test fun detailToolbarMatchesFloatingNavigationVerticalGeometry() {
        assertEquals(HeaderDefaults.FloatingNavigationClearance, HeaderDefaults.DetailActionClearance)
        assertEquals(HeaderDefaults.FloatingNavigationOffset + 8.dp, HeaderDefaults.FloatingNavigationPillOffset)
        assertEquals(
            HeaderDefaults.FloatingNavigationHeight,
            HeaderDefaults.DetailActionSize + HeaderDefaults.DetailToolbarPadding * 2
        )
        assertTrue(HeaderDefaults.DetailPrimaryActionSize <= HeaderDefaults.FloatingNavigationHeight)
    }

    @Test fun detailToolbarFitsNarrowSafeWidthCentered() {
        // Matches BookmarkDetailScreen's 4-action pill (4 buttons, 3 inner gaps) + 12.dp symmetric outer horizontal padding (24.dp).
        val pillWidth = HeaderDefaults.DetailToolbarPadding * 2 +
            HeaderDefaults.DetailActionSize * 4 +
            HeaderDefaults.DetailToolbarItemGap * 3
        val totalWidth = pillWidth + HeaderDefaults.DetailToolbarFabGap + HeaderDefaults.DetailPrimaryActionSize
        assertTrue(totalWidth + 24.dp <= 320.dp)
    }
}
