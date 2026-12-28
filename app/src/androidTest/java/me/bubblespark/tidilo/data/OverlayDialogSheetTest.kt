package me.bubblespark.tidilo.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import me.bubblespark.tidilo.config.AppTheme
import me.bubblespark.tidilo.ui.screens.importscreen.ImportUrlDialog
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Rule
import org.junit.Test

class OverlayDialogSheetTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun importDraftSurvivesBlurAndThemeChanges() {
        var enabled by mutableStateOf(true)
        var theme by mutableStateOf(AppTheme.DEFAULT)
        composeRule.setContent {
            TidiloTheme(theme = theme, blurEnabled = enabled) {
                ImportUrlDialog({}, {})
            }
        }
        val field = composeRule.awaitNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText))
        composeRule.runOnUiThread {
            check(field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString("https://example.com/retained")) == true)
        }
        for (next in listOf(false, true, false)) {
            composeRule.runOnUiThread {
                enabled = next
                theme = if (next) AppTheme.MODERN else AppTheme.DEFAULT
            }
            composeRule.awaitNode(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("https://example.com/retained"))
            )
        }
    }
}
