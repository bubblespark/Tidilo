package me.bubblespark.tidilo.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class CenteredCardColorTest {

    @Test
    fun aKnownCardLightsTheBackground() {
        assertEquals(Color.Red, centeredCardLight(Color.Red, count = 3, loaded = true))
        assertEquals(Color.Red, centeredCardLight(Color.Red, count = 3, loaded = false))
    }

    @Test
    fun aCardThatIsNotKnownYetKeepsTheLightShown() {
        assertEquals(Color.Unspecified, centeredCardLight(null, count = 0, loaded = false))
        assertEquals(Color.Unspecified, centeredCardLight(null, count = 3, loaded = true))
    }

    @Test
    fun anEmptyListClearsTheLight() {
        assertEquals(Color.Transparent, centeredCardLight(null, count = 0, loaded = true))
    }
}
