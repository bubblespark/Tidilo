package me.bubblespark.tidilo.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class CenteredCardColorTest {

    @Test
    fun aKnownCardLightsTheBackground() {
        assertEquals(Color.Red, centeredCardLight(Color.Red, empty = false))
    }

    @Test
    fun aCardThatIsNotKnownYetKeepsTheLightShown() {
        assertEquals(Color.Unspecified, centeredCardLight(null, empty = false))
    }

    @Test
    fun anEmptyListClearsTheLight() {
        assertEquals(Color.Transparent, centeredCardLight(Color.Red, empty = true))
    }
}
