package me.bubblespark.tidilo.data

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.ui.components.AmbientLightingEffect
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.BackgroundPage
import me.bubblespark.tidilo.ui.components.BackgroundPlace
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.TidiloBackground
import me.bubblespark.tidilo.ui.navigation.PlateNavTransitions
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The root ambient light and a page's own light (Detail) crossfade with the page transition: while one
 * fades out the other fades in, so no middle frame is lit twice (brighter) or left unlit (darker).
 */
class AmbientLightingFadeTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(
        // Device animation scale must not decide the outcome; the test steps time itself.
        config = ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )
    private lateinit var nav: NavHostController

    private fun show(motion: BackgroundMotion = BackgroundMotion.NONE) {
        val lighting = AmbientLightingState()
        composeRule.setContent {
            TidiloTheme(darkTheme = true, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalAmbientLighting provides lighting) {
                    nav = rememberNavController()
                    val entry by nav.currentBackStackEntryAsState()
                    // Like MainActivity: only the lit screen allows the root light, and only its own request.
                    val allowed = (entry?.destination?.route ?: LIT) == LIT
                    Box(Modifier.fillMaxSize().testTag("screen")) {
                        TidiloBackground(Modifier.fillMaxSize(), lightOwners = mapOf(BackgroundPlace.DISCOVER to AmbientLightingState.DISCOVER_OWNER),
                            motion = motion, place = if (allowed) BackgroundPlace.DISCOVER else null)
                        // The page transitions TidiloNavGraph uses between plate screens and Detail.
                        val plate = PlateNavTransitions(MaterialTheme.motionScheme.defaultEffectsSpec(), reducedMotion = false)
                        NavHost(nav, LIT, Modifier.fillMaxSize(),
                            enterTransition = { plate.enter },
                            exitTransition = { plate.exit },
                            popEnterTransition = { plate.enter },
                            popExitTransition = { plate.popExit }
                        ) {
                            composable(LIT) {
                                BackgroundPage(BackgroundPlace.DISCOVER)
                                // Like Discover: the screen publishes its light while it is composed.
                                AmbientLightingEffect(remember { mutableStateOf(LIGHT) }, AmbientLightingState.DISCOVER_OWNER, keepOnDispose = true)
                                Box(Modifier.fillMaxSize())
                            }
                            // Detail paints its own light inside its page, so the light fades with the page.
                            composable(DARK) { Box(Modifier.fillMaxSize()) }
                            composable(OWN_LIGHT) { Box(Modifier.fillMaxSize().background(LIGHT.copy(alpha = 0.4f))) }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Blue near the top-right, where the root glow is strong, and inside the page even while a popped page
     * scales down to 0.9 (`PlateNavTransitions.popExit`).
     */
    private fun lightBlue(): Float {
        val pixels = composeRule.onNodeWithTag("screen").captureToImage().toPixelMap()
        return pixels[(pixels.width * 0.9f).toInt(), (pixels.height * 0.08f).toInt()].blue
    }

    /** Runs [action] frame by frame and fails if any frame is brighter or darker than both ends. */
    private fun assertSteadyLight(direction: String, action: () -> Unit) {
        val start = lightBlue()
        composeRule.mainClock.autoAdvance = false
        // 16 frames (~270 ms) cover the page fade (defaultEffectsSpec); with both ends that is 18 captures,
        // inside the per-test pixel capture budget.
        val frames = try {
            composeRule.runOnUiThread(action)
            (1..FRAMES).map { composeRule.mainClock.advanceTimeByFrame(); lightBlue() }
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()
        val end = lightBlue()
        val peak = frames.max()
        val dip = frames.min()
        assertTrue(
            "$direction: a middle frame ($peak) is brighter than both ends ($start, $end)",
            peak <= maxOf(start, end) + TOLERANCE
        )
        assertTrue(
            "$direction: a middle frame ($dip) is darker than both ends ($start, $end)",
            dip >= minOf(start, end) - TOLERANCE
        )
    }

    @Test fun openingAPageWithItsOwnLightCrossfadesTheLight() {
        show()
        assertSteadyLight("open") { nav.navigate(OWN_LIGHT) }
    }

    @Test fun returningToTheLitScreenCrossfadesTheLight() {
        show()
        composeRule.runOnUiThread { nav.navigate(OWN_LIGHT) }
        composeRule.waitForIdle()
        assertSteadyLight("return") { nav.popBackStack() }
    }

    @Test fun aMovingBackgroundCrossfadesWithAPagesOwnLight() {
        show(BackgroundMotion.AURORA)
        assertSteadyLight("open") { nav.navigate(OWN_LIGHT) }
    }

    @Test fun aHeldBackSwipeAlreadyShowsTheAmbientLight() = assertLitDuringBackSwipe(BackgroundMotion.NONE)

    @Test fun aHeldBackSwipeAlreadyShowsTheMovingBackground() = assertLitDuringBackSwipe(BackgroundMotion.AURORA)

    private fun assertLitDuringBackSwipe(motion: BackgroundMotion) {
        show(motion)
        val lit = lightBlue()
        composeRule.runOnUiThread { nav.navigate(DARK) }
        composeRule.waitForIdle()
        val dark = lightBlue()
        assertTrue("the light does not show ($lit, $dark)", lit > dark + TOLERANCE)

        val dispatcher = composeRule.activity.onBackPressedDispatcher
        fun swipe(progress: Float) = BackEventCompat(0f, 0f, progress, BackEventCompat.EDGE_LEFT)
        composeRule.runOnUiThread {
            dispatcher.dispatchOnBackStarted(swipe(0f))
            dispatcher.dispatchOnBackProgressed(swipe(0.9f))
        }
        composeRule.waitForIdle()
        assertEquals("the swipe is still held", DARK, nav.currentDestination?.route)
        val held = lightBlue()
        assertTrue("$motion is unlit while the swipe is held ($held, $dark)", held > dark + TOLERANCE)

        composeRule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        composeRule.waitForIdle()
        assertEquals(dark, lightBlue(), 0.01f)
    }

    @Test fun anUnknownColorKeepsAKeptRequest() {
        // A screen whose color is still loading (a collection drill-down after Detail) passes Unspecified.
        val lighting = AmbientLightingState()
        val color = androidx.compose.runtime.mutableStateOf<Color?>(LIGHT)
        composeRule.setContent {
            CompositionLocalProvider(LocalAmbientLighting provides lighting) {
                AmbientLightingEffect(color.value, AmbientLightingState.LIBRARY_DRILLDOWN_OWNER, keepOnDispose = true)
            }
        }
        composeRule.waitForIdle()
        color.value = Color.Unspecified
        composeRule.waitForIdle()
        assertEquals(LIGHT, lighting.colorOf(AmbientLightingState.LIBRARY_DRILLDOWN_OWNER))
        color.value = null
        composeRule.waitForIdle()
        assertEquals(null, lighting.colorOf(AmbientLightingState.LIBRARY_DRILLDOWN_OWNER))
    }

    private companion object {
        const val LIT = "lit"
        const val OWN_LIGHT = "own_light"
        const val DARK = "dark"
        val LIGHT = Color(0xFF2266FF)
        /** Alpha blending is not additive, so an even crossfade still dips about 9/255 below the ends. */
        const val TOLERANCE = 0.04f
        const val FRAMES = 16
    }
}
