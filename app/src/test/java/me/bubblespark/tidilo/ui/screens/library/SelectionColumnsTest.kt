package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionColumnsTest {
    @Test fun columnsFitTheWidestLabel() {
        assertEquals(listOf(5, 3, 2, 1), listOf(66, 110, 160, 340).map { selectionColumns(331.dp, it.dp, 5) })
    }
}
