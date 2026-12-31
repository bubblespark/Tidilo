package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.flow.MutableStateFlow
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.howto.HowToPage
import me.bubblespark.tidilo.ui.screens.howto.HowToScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HowToScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<HowToPage>()
    private val aiStatus = MutableStateFlow<Int?>(null)
    private val pages = listOf(
        R.string.how_to_meet_title to HowToPage.MEET,
        R.string.how_to_library_title to HowToPage.LIBRARY,
        R.string.how_to_find_title to HowToPage.FIND,
        R.string.how_to_rss_title to HowToPage.RSS,
        R.string.how_to_hide_title to HowToPage.HIDE,
        R.string.how_to_backup_title to HowToPage.BACKUP,
        R.string.how_to_browser_title to HowToPage.BROWSER,
        R.string.keyword_model_intro_title to HowToPage.KEYWORDS,
        R.string.how_to_ai_title to HowToPage.AI
    )

    private fun string(id: Int) = composeRule.activity.getString(id)
    private val list get() = composeRule.onNode(hasTestTag("how_to_list"))

    private fun show(size: DpSize = DpSize(412.dp, 892.dp), fontScale: Float = 1f, canRunModel: Boolean = true) = composeRule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                Box(Modifier.requiredSize(size).testTag("host")) { HowToScreen({}, { opened += it }, aiStatus, canRunModel) }
            }
        }
    }

    @Test fun eachFeatureCardOpensItsPage() {
        show()
        for ((title, page) in pages) {
            val card = hasText(string(title)) and hasClickAction()
            list.performScrollToNode(card)
            // Not a touch: the list may have scrolled the card below the pinned header.
            composeRule.onNode(card).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .performSemanticsAction(SemanticsActions.OnClick)
            assertEquals(page, composeRule.runOnIdle { opened.removeAt(0) })
            assertTrue(opened.isEmpty())
        }
    }

    @Test fun saveCardOnlyExplains() {
        show()
        composeRule.onNode(hasText(string(R.string.how_to_save_title))).assertHasNoClickAction()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test fun optionalCardsFollowDeviceSupport() {
        show(canRunModel = false)
        val card = hasText(string(R.string.how_to_ai_title)) and hasClickAction()
        list.performScrollToNode(card)
        aiStatus.value = FeatureStatus.UNAVAILABLE
        composeRule.waitForIdle()
        composeRule.onNode(card).assertDoesNotExist()
        // The last card now, so a keyword card would be in sight.
        list.performScrollToNode(hasText(string(R.string.how_to_browser_title)))
        composeRule.onNode(hasText(string(R.string.keyword_model_intro_title))).assertDoesNotExist()
    }

    @Test fun narrowScreenWithLargeTextKeepsEveryCardInside() {
        show(DpSize(320.dp, 640.dp), fontScale = 2f)
        val host = composeRule.onNode(hasTestTag("host")).getUnclippedBoundsInRoot()
        for ((title, _) in pages) {
            val card = hasText(string(title)) and hasClickAction()
            list.performScrollToNode(card)
            val bounds = composeRule.onNode(card).getUnclippedBoundsInRoot()
            assertTrue("$bounds in $host", bounds.left >= host.left && bounds.right <= host.right)
            assertTrue("One column: $bounds", bounds.right - bounds.left > 250.dp)
        }
    }
}
