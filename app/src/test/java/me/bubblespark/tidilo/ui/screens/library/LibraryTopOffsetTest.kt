package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryTopOffsetTest {
    private val contentPadding = PaddingValues(start = 68.dp, top = 120.dp, end = 20.dp, bottom = 130.dp)

    /** Going back brings the tabs in while the drill-down, which has none, is still fading out. */
    @Test fun drillDownLosesTheTabHeightWhileItFadesOut() = assertTop(60.dp, contentPadding.offsetTop((-60).dp))

    @Test fun rootKeepsTheTabHeightWhileItFadesOut() = assertTop(180.dp, contentPadding.offsetTop(60.dp))

    @Test fun shownStateKeepsThePadding() = assertTop(120.dp, contentPadding.offsetTop(0.dp))

    private fun assertTop(expected: Dp, padding: PaddingValues) {
        assertEquals(expected, padding.calculateTopPadding())
        assertEquals(130.dp, padding.calculateBottomPadding())
        for (direction in LayoutDirection.entries) {
            assertEquals(68.dp, padding.calculateStartPadding(direction))
            assertEquals(20.dp, padding.calculateEndPadding(direction))
        }
    }
}
