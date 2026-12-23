package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.flow.MutableStateFlow
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.howto.HowToScreen
import me.bubblespark.tidilo.ui.screens.howto.HowToTarget
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HowToScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<HowToTarget>()
    private val aiStatus = MutableStateFlow<Int?>(null)
    private val targets = listOf(
        R.string.how_to_find_title to HowToTarget.SEARCH,
        R.string.how_to_group_title to HowToTarget.LIBRARY,
        R.string.how_to_rss_title to HowToTarget.RSS,
        R.string.how_to_hide_title to HowToTarget.PRIVATE,
        R.string.how_to_backup_title to HowToTarget.BACKUP,
        R.string.how_to_browser_title to HowToTarget.BACKUP,
        R.string.how_to_ai_title to HowToTarget.AI
    )

    private fun string(id: Int) = composeRule.activity.getString(id)
    private val list get() = composeRule.onNode(hasTestTag("how_to_list"))

    private fun show(size: DpSize = DpSize(412.dp, 892.dp), fontScale: Float = 1f) = composeRule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                Box(Modifier.requiredSize(size).testTag("host")) { HowToScreen({}, { opened += it }, aiStatus) }
            }
        }
    }

    @Test fun eachFeatureCardOpensItsScreen() {
        show()
        for ((title, target) in targets) {
            val card = hasText(string(title)) and hasClickAction()
            list.performScrollToNode(card)
            composeRule.onNode(card).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).performClick()
            assertEquals(target, composeRule.runOnIdle { opened.removeAt(0) })
            assertTrue(opened.isEmpty())
        }
    }

    @Test fun mainStoryCardsOnlyExplain() {
        show()
        for (title in listOf(R.string.how_to_save_title, R.string.how_to_meet_title)) {
            list.performScrollToNode(hasText(string(title)))
            composeRule.onNode(hasText(string(title))).assertHasNoClickAction()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        }
    }

    @Test fun aiCardFollowsDeviceSupport() {
        show()
        val card = hasText(string(R.string.how_to_ai_title)) and hasClickAction()
        list.performScrollToNode(card)
        aiStatus.value = FeatureStatus.UNAVAILABLE
        composeRule.waitForIdle()
        composeRule.onNode(card).assertDoesNotExist()
        list.performScrollToNode(hasText(string(R.string.how_to_browser_title)))
    }

    @Test fun narrowScreenWithLargeTextKeepsEveryCardInside() {
        show(DpSize(320.dp, 640.dp), fontScale = 2f)
        val host = composeRule.onNode(hasTestTag("host")).getUnclippedBoundsInRoot()
        for ((title, _) in targets) {
            val card = hasText(string(title)) and hasClickAction()
            list.performScrollToNode(card)
            val bounds = composeRule.onNode(card).getUnclippedBoundsInRoot()
            assertTrue("$bounds in $host", bounds.left >= host.left && bounds.right <= host.right)
            assertTrue("One column: $bounds", bounds.right - bounds.left > 250.dp)
        }
    }
}
