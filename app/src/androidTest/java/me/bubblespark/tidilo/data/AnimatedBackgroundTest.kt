package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.components.BackgroundMotionClock
import me.bubblespark.tidilo.ui.components.BackgroundMotionEffect
import me.bubblespark.tidilo.ui.components.BackgroundPage
import me.bubblespark.tidilo.ui.components.BackgroundPlace
import me.bubblespark.tidilo.ui.components.TidiloBackground
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The moving background on a real canvas: it moves in use, rests when idle, and leaves with its screen. */
class AnimatedBackgroundTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(
        // Device animation scale must not decide the outcome; the test steps time itself.
        config = ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )
    private val clock = BackgroundMotionClock()
    private var place by mutableStateOf<BackgroundPlace?>(BackgroundPlace.DISCOVER)
    private var motion by mutableStateOf(BackgroundMotion.AURORA)
    private var palette by mutableStateOf(BackgroundPalette.POLAR)
    private var canvas = Color.Unspecified

    private fun show(enabled: Boolean) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TidiloTheme(darkTheme = true, dynamicColor = false, blurEnabled = false) {
                canvas = currentThemeSurfaces().canvasColor
                BackgroundMotionEffect(clock, enabled, place)
                TidiloBackground(
                    Modifier.size(120.dp).testTag("background"),
                    motion = motion,
                    palette = palette,
                    place = place,
                    clock = clock
                )
                AnimatedVisibility(place != null) { BackgroundPage(BackgroundPlace.DISCOVER) }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
    }

    private fun pixels(): IntArray = composeRule.onNodeWithTag("background").captureToImage().toPixelMap().buffer.copyOf()

    private fun isPlain(pixels: IntArray) = pixels.all { it == canvas.toArgb() }

    @Test fun movesInUse_restsWhenIdle_andMovesAgain() {
        show(enabled = true)
        val first = pixels()
        assertFalse("the background is blank", isPlain(first))
        composeRule.mainClock.advanceTimeBy(1_000)
        assertFalse("the background does not move", first.contentEquals(pixels()))

        // A running background would keep this from ever becoming idle.
        composeRule.mainClock.advanceTimeBy(30_000)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        val rested = pixels()
        composeRule.mainClock.autoAdvance = false
        composeRule.mainClock.advanceTimeBy(1_000)
        assertArrayEquals("an idle background moves", rested, pixels())

        clock.wake()
        composeRule.mainClock.advanceTimeBy(1_000)
        assertFalse("the background does not wake", rested.contentEquals(pixels()))
    }

    @Test fun randomColorsReplaceAPalette() {
        show(enabled = false)
        val polar = pixels()
        palette = BackgroundPalette.RANDOM
        composeRule.mainClock.advanceTimeBy(1_000)
        val random = pixels()
        assertFalse("the colors stay the same", polar.contentEquals(random))
        composeRule.mainClock.advanceTimeBy(1_000)
        assertArrayEquals("the colors change while motion is off", random, pixels())
    }

    @Test fun staysAStillPictureWhenMotionIsOff() {
        show(enabled = false)
        val first = pixels()
        assertFalse("the background is blank", isPlain(first))
        composeRule.mainClock.advanceTimeBy(1_000)
        assertArrayEquals(first, pixels())
    }

    @Test fun everyMotionDrawsAPicture() {
        show(enabled = true)
        val pictures = (BackgroundMotion.entries - BackgroundMotion.NONE).associateWith {
            motion = it
            composeRule.mainClock.advanceTimeBy(500)
            pixels()
        }
        for ((drawn, picture) in pictures) {
            assertTrue("$drawn is one flat color", picture.toSet().size > 20)
        }
        assertEquals("two motions look the same", pictures.size, pictures.values.map { it.contentHashCode() }.toSet().size)
    }

    @Test fun fadesToThePlainCanvasOnOtherScreens() {
        show(enabled = true)
        assertFalse(isPlain(pixels()))
        place = null
        composeRule.mainClock.advanceTimeBy(1_000)
        assertTrue(isPlain(pixels()))
    }
}
