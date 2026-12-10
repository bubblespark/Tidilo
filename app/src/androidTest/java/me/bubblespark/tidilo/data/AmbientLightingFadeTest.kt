package me.bubblespark.tidilo.data

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.captureToImage
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.TidiloBackground
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The root ambient light comes back quickly when a lit destination returns (Detail → Discover), so it is
 * already strong while the leaving page fades its own light out.
 */
class AmbientLightingFadeTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(
        // Device animation scale must not decide the outcome; the test steps time itself.
        config = ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )

    /** Blue of the top-right corner, where the glow is strongest. */
    private fun cornerBlue(): Float {
        val pixels = composeRule.onNodeWithTag("background").captureToImage().toPixelMap()
        return pixels[pixels.width - 2, 1].blue
    }

    @Test fun lightIsMostlyBackOneHundredMillisAfterTheDestinationAllowsIt() {
        val allowed = mutableStateOf(true)
        val lighting = AmbientLightingState().apply { setAmbientColor("discover", Color(0xFF2266FF)) }
        composeRule.setContent {
            TidiloTheme(darkTheme = true, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalAmbientLighting provides lighting) {
                    TidiloBackground(Modifier.fillMaxSize().testTag("background"), isDestinationAllowed = allowed.value)
                }
            }
        }
        composeRule.waitForIdle()
        val lit = cornerBlue()

        // Leave (Detail): the light fades out completely.
        allowed.value = false
        composeRule.mainClock.advanceTimeBy(600)
        val dark = cornerBlue()
        assertTrue("the light must be visible on a lit destination ($lit vs $dark)", lit - dark > 0.02f)

        // Return: 100 ms in, the light is already most of the way back.
        composeRule.mainClock.autoAdvance = false
        allowed.value = true
        composeRule.mainClock.advanceTimeBy(100)
        val early = cornerBlue()
        composeRule.mainClock.autoAdvance = true
        val progress = (early - dark) / (lit - dark)
        assertTrue("100 ms after returning the light is only ${"%.2f".format(progress)} of its strength", progress > 0.5f)
    }
}
