package me.bubblespark.tidilo.data

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.compose.ui.unit.height
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.share.SavedCard
import me.bubblespark.tidilo.ui.screens.share.ShareResult
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class SavedCardTest {
    private var motionScale = 1f
    @get:Rule val composeRule = createComposeRule(ComposeUiTestConfig(effectContext = object : MotionDurationScale {
        override val scaleFactor get() = motionScale
    }))
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var result by mutableStateOf<ShareResult?>(null)
    private var done = 0

    @Before fun pauseClock() { composeRule.mainClock.autoAdvance = false }

    private fun show(first: ShareResult?, fontScale: Float = 1f) {
        result = first
        composeRule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalAccessibilityManager provides null, LocalDensity provides Density(density, fontScale)) {
                TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                    Box(Modifier.width(320.dp).testTag("host")) {
                        Box(Modifier.fillMaxWidth(), Alignment.Center) {
                            SavedCard(result, animate = true, onDone = { done++ }, Modifier.testTag("card"))
                        }
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun change(to: ShareResult) {
        result = to
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun after(millis: Long) = composeRule.mainClock.advanceTimeBy(millis)

    private fun assertSays(text: Int) {
        composeRule.onNodeWithTag("card").assert(hasContentDescription(context.getString(text)) and
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    private fun cardWidth() = composeRule.onNodeWithTag("card").getUnclippedBoundsInRoot().width

    @Test fun indicatorTurnsIntoTheCardAndLeavesOnce() {
        show(null)
        after(5_000)
        assertSays(R.string.discover_saving)
        assertEquals(68f, cardWidth().value, 1f)
        change(ShareResult.SAVED)
        after(900)
        assertSays(R.string.share_saved)
        assertTrue(cardWidth() > 150.dp)
        after(2_300)
        assertEquals(0, done)
        after(500)
        assertEquals(1, done)
        after(5_000)
        assertEquals(1, done)
    }

    @Test fun anEarlyResultWaitsUntilTheIndicatorIsIn() {
        show(null)
        after(50)
        change(ShareResult.ALREADY_SAVED)
        after(180)
        assertSays(R.string.discover_saving)
        after(400)
        assertSays(R.string.share_already_saved)
    }

    @Test fun stillSavingBecomesTheResultAndItsTimeStartsAgain() {
        show(null)
        after(400)
        change(ShareResult.STILL_SAVING)
        after(2_000)
        assertSays(R.string.share_still_saving)
        change(ShareResult.FAILED)
        after(900)
        assertSays(R.string.share_failed)
        after(2_300)
        assertEquals(0, done)
        after(500)
        assertEquals(1, done)
    }

    @Test fun aResultThatComesWhileLeavingIsStillShown() {
        show(ShareResult.STILL_SAVING)
        after(300 + 2_500 + 100)
        change(ShareResult.SAVED)
        after(400)
        assertSays(R.string.share_saved)
        assertEquals(0, done)
        after(4_000)
        assertEquals(1, done)
    }

    @Test fun withoutAnimationsTheCardStaysAsLong() {
        motionScale = 0f
        show(ShareResult.NO_LINK)
        assertSays(R.string.share_no_link)
        after(2_400)
        assertEquals(0, done)
        after(300)
        assertEquals(1, done)
    }

    @Test fun largeTextWrapsInsideANarrowWindow() {
        show(ShareResult.STILL_SAVING, fontScale = 2f)
        after(400)
        val host = composeRule.onNodeWithTag("host").getUnclippedBoundsInRoot()
        val card = composeRule.onNodeWithTag("card").getUnclippedBoundsInRoot()
        assertTrue("$card in $host", card.left >= host.left && card.right <= host.right)
        assertTrue("The text takes more than one line: $card", card.height > 90.dp)
    }
}
