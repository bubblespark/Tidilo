package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.howto.HowToPage
import me.bubblespark.tidilo.ui.screens.howto.HowToPageScreen
import me.bubblespark.tidilo.ui.screens.howto.HowToTarget
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HowToPageScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<HowToTarget>()
    private var page by mutableStateOf(HowToPage.LIBRARY)
    private val buttons = listOf(
        Triple(HowToPage.MEET, R.string.how_to_meet_open, HowToTarget.DISCOVER),
        Triple(HowToPage.LIBRARY, R.string.how_to_library_open, HowToTarget.LIBRARY),
        Triple(HowToPage.FIND, R.string.how_to_find_open, HowToTarget.SEARCH),
        Triple(HowToPage.RSS, R.string.how_to_rss_open, HowToTarget.RSS),
        Triple(HowToPage.HIDE, R.string.how_to_hide_open, HowToTarget.PRIVATE),
        Triple(HowToPage.BACKUP, R.string.backup_open_backup_restore, HowToTarget.BACKUP),
        Triple(HowToPage.BROWSER, R.string.backup_open_backup_restore, HowToTarget.BACKUP),
        Triple(HowToPage.KEYWORDS, R.string.keyword_model_open, HowToTarget.KEYWORD_MODEL),
        Triple(HowToPage.AI, R.string.ai_analysis_open_settings, HowToTarget.AI)
    )

    private fun string(id: Int) = composeRule.activity.getString(id)
    private fun bounds(text: Int) = composeRule.onNode(hasText(string(text))).getUnclippedBoundsInRoot()

    private fun show(size: DpSize, fontScale: Float = 1f) = composeRule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                Box(Modifier.requiredSize(size).testTag("host")) { key(page) { HowToPageScreen(page, {}, { opened += it }) } }
            }
        }
    }

    @Test fun buttonOfEachPageOpensItsFeature() {
        show(DpSize(412.dp, 892.dp))
        for ((shown, label, target) in buttons) {
            composeRule.runOnUiThread { page = shown }
            composeRule.onNode(hasText(string(label)) and hasClickAction()).performScrollTo().performClick()
            assertEquals(target, composeRule.runOnIdle { opened.removeAt(0) })
            assertTrue(opened.isEmpty())
        }
    }

    @Test fun libraryPageExplainsTheTabsAndCollections() {
        show(DpSize(412.dp, 892.dp))
        for (row in listOf(R.string.how_to_library_newest, R.string.how_to_library_domain, R.string.how_to_library_rss,
            R.string.how_to_library_collection, R.string.how_to_library_step_press, R.string.how_to_library_step_add,
            R.string.how_to_library_step_check)) {
            composeRule.onNode(hasText(string(row))).performScrollTo().assertIsDisplayed().assertHasNoClickAction()
        }
    }

    @Test fun narrowScreenWithLargeTextKeepsStepsAndButtonInside() {
        page = HowToPage.BROWSER
        show(DpSize(320.dp, 640.dp), fontScale = 2f)
        val host = composeRule.onNode(hasTestTag("host")).getUnclippedBoundsInRoot()
        for (text in listOf(R.string.how_to_browser_step_export, R.string.how_to_browser_step_add, R.string.how_to_browser_hint,
            R.string.backup_open_backup_restore)) {
            composeRule.onNode(hasText(string(text))).performScrollTo().assertIsDisplayed()
            val bounds = bounds(text)
            assertTrue("$bounds in $host", bounds.left >= host.left && bounds.right <= host.right)
        }
    }

    @Test fun wideWindowPutsTheStepsBesideThePicture() {
        page = HowToPage.FIND
        show(DpSize(800.dp, 400.dp))
        val picture = composeRule.onNode(hasTestTag("how_to_picture")).getUnclippedBoundsInRoot()
        for (text in listOf(R.string.how_to_find_step_open, R.string.how_to_find_open)) {
            assertTrue("${bounds(text)} right of $picture", bounds(text).left >= picture.right)
        }
    }

    @Test fun landscapePhoneShowsTheWholePicture() {
        page = HowToPage.FIND
        show(DpSize(892.dp, 412.dp))
        val host = composeRule.onNode(hasTestTag("host")).getUnclippedBoundsInRoot()
        val picture = composeRule.onNode(hasTestTag("how_to_picture")).getUnclippedBoundsInRoot()
        assertTrue("$picture in $host", picture.bottom <= host.bottom && picture.bottom - picture.top > 150.dp)
    }
}
