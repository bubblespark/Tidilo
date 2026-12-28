package me.bubblespark.tidilo.ui.navigation

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationLabelFitsTest {
    @Test
    fun theLabelGetsOnlyTheWidthThatTheButtonsLeave() {
        // Three 48dp items with 4dp between them, 8dp padding, the label's 8dp gap, and the 56dp button 8dp away.
        assertEquals(listOf(true, false), listOf(120, 121).map { navigationLabelFits(360.dp, it.dp) })
        assertEquals(listOf(true, false), listOf(80, 81).map { navigationLabelFits(320.dp, it.dp) })
    }
}
