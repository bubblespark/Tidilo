package me.bubblespark.tidilo.ui.screens.licenses

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.licenses.KEYWORD_MODEL_LICENSE
import me.bubblespark.tidilo.data.licenses.LIBRARY_LICENSES
import me.bubblespark.tidilo.data.licenses.TIDILO_LICENSE
import me.bubblespark.tidilo.data.licenses.readLicense
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LicensesScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Reads the texts from the APK, which only gets `LICENSE` from the build. */
    @Test fun everyTextIsInTheAppAndOpens() {
        for (entry in listOf(TIDILO_LICENSE, KEYWORD_MODEL_LICENSE) + LIBRARY_LICENSES) {
            assertTrue(entry.name, readLicense(composeRule.activity, entry).all { it.isNotEmpty() })
        }
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) { LicensesScreen(onNavigateBack = {}) }
        }

        val row = hasText("ONNX Runtime") and hasClickAction()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(row)
        composeRule.onNode(row).performClick()

        val texts = readLicense(composeRule.activity, LIBRARY_LICENSES.single { it.name == "ONNX Runtime" })
        val firstParagraph = hasText(texts.first().first())
        composeRule.waitUntil(5_000) { composeRule.onAllNodes(firstParagraph).fetchSemanticsNodes().isNotEmpty() }
        composeRule.onNode(hasScrollToIndexAction() and hasAnyDescendant(firstParagraph)).performScrollToIndex(texts.sumOf { it.size } - 1)
        composeRule.onNode(hasText(texts.last().last())).assertIsDisplayed()

        val close = hasText(composeRule.activity.getString(R.string.common_close)) and hasClickAction()
        composeRule.onNode(close).assertIsDisplayed().performClick()
        composeRule.waitUntil(5_000) { composeRule.onAllNodes(close).fetchSemanticsNodes().isEmpty() }
        composeRule.onNode(row).assertIsDisplayed()
    }
}
