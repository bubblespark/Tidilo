package me.bubblespark.tidilo.data

import android.accessibilityservice.AccessibilityService
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Rule
import org.junit.Test

/** Choosing entities in the picker keeps the tag drafts, however the picker is closed. */
class EntityPickerDraftTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test fun okAndDismissKeepDrafts() = withEntityPickerLibrary(composeRule) { library, detailId ->
        val picker = EntityPickerDriver(composeRule)
        val model = library.viewModel()
        composeRule.setContent { EntityPickerDetailContent(detailId, model) }
        picker.addDrafts()

        picker.open()
        composeRule.clickNode(composeRule.awaitNode(
            hasContentDescription(composeRule.activity.getString(R.string.detail_tag_remove_entity, "DraftOne")) and picker.inPicker))
        picker.awaitSelected(1)
        composeRule.clickNode(composeRule.awaitNode(hasText("DraftOne") and picker.inPicker))
        picker.awaitSelected(2)
        composeRule.clickNode(composeRule.awaitNode(hasText(composeRule.activity.getString(R.string.common_ok)) and picker.inPicker))
        picker.assertClosedWithDrafts()

        picker.open()
        val dismiss = composeRule.awaitNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss) and picker.inPicker)
        composeRule.runOnUiThread { check(dismiss.config[SemanticsActions.Dismiss].action?.invoke() == true) }
        picker.assertClosedWithDrafts()
    }
}

internal typealias EntityPickerRule = AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>

internal fun ComposeTestRule.awaitNode(matcher: SemanticsMatcher): SemanticsNode {
    waitUntil(8_000) { onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
    return onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().first()
}

/** Matches nodes whose window (a dialog, sheet, or the activity) shows [text] anywhere. */
internal fun inWindowShowing(text: String) = SemanticsMatcher("in window showing $text") { node ->
    var root = node
    while (root.parent != null) root = requireNotNull(root.parent)
    val pending = mutableListOf(root)
    var found = false
    while (pending.isNotEmpty() && !found) {
        val next = pending.removeAt(pending.lastIndex)
        found = next.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true
        pending.addAll(next.children)
    }
    found
}

/** Invokes the click action of [node] or its nearest clickable ancestor, then waits for idle. */
internal fun ComposeTestRule.clickNode(node: SemanticsNode) {
    val click = generateSequence(node) { it.parent }.firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick)?.action }
    runOnUiThread { check(click()) }
    waitForIdle()
}

/** Runs [block] against an in-memory Library with a Detail bookmark and another that offers `DraftOne` and `DraftTwo` to the picker. */
internal fun withEntityPickerLibrary(rule: EntityPickerRule, block: suspend (InMemoryLibrary, String) -> Unit): Unit = runBlocking {
    val detailId = "picker-detail"
    val library = withContext(Dispatchers.IO) { InMemoryLibrary(rule.activity.applicationContext).also { it.awaitReady() } }
    try {
        withContext(Dispatchers.IO) {
            library.db.bookmarkDao().insertAll(listOf(
                BookmarkEntity("picker-source", "Picker source", "https://picker.invalid/source", "Fixture",
                    entities = listOf("DraftOne", "DraftTwo"), createdAt = 2, updatedAt = 1),
                BookmarkEntity(detailId, "Picker detail", "https://picker.invalid/detail", "Fixture", createdAt = 1, updatedAt = 1)))
        }
        block(library, detailId)
    } finally {
        library.close()
    }
}

@Composable
internal fun EntityPickerDetailContent(detailId: String, viewModel: LibraryViewModel) {
    TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) { BookmarkDetailScreen(detailId, viewModel, {}) }
}

/** Drives the tag dialog and entity picker of [EntityPickerDetailContent] through Compose semantics. */
internal class EntityPickerDriver(private val rule: EntityPickerRule) {
    private fun string(id: Int) = rule.activity.getString(id)

    /** Matches nodes in the window whose root shows [title] (a dialog or sheet). */
    fun inWindowTitled(title: Int) = inWindowShowing(string(title))

    val inPicker get() = inWindowTitled(R.string.detail_entity_picker_title)

    private fun awaitClosed(title: Int) = rule.waitUntil(8_000) {
        rule.onAllNodes(hasText(string(title)), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
    }

    fun awaitSelected(count: Int) =
        rule.awaitNode(hasText("${string(R.string.detail_entity_picker_selected)} ($count/10)"))

    /** Opens the tag editor and adds `DraftOne` and `DraftTwo` through the Add Entity dialog. */
    fun addDrafts() {
        rule.clickNode(rule.awaitNode(hasContentDescription(string(R.string.detail_edit_tags))))
        for (name in listOf("DraftOne", "DraftTwo")) {
            rule.clickNode(rule.awaitNode(hasContentDescription(string(R.string.detail_tag_add_entity))))
            val inAddDialog = inWindowTitled(R.string.detail_add_entity_title)
            val field = rule.awaitNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetText) and inAddDialog)
            rule.runOnUiThread { check(field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(name)) == true) }
            rule.awaitNode(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(name)) and inAddDialog)
            rule.clickNode(rule.awaitNode(hasText(string(R.string.common_ok)) and inAddDialog))
            awaitClosed(R.string.detail_add_entity_title)
        }
    }

    fun open() {
        rule.clickNode(rule.awaitNode(hasContentDescription(string(R.string.detail_tag_select_entities))))
        awaitOpen()
    }

    fun awaitOpen() = rule.awaitNode(hasText(string(R.string.detail_entity_picker_title)))

    fun assertClosedWithDrafts() {
        awaitClosed(R.string.detail_entity_picker_title)
        val inTagDialog = inWindowTitled(R.string.detail_tag_dialog_title)
        rule.awaitNode(hasText("DraftOne") and inTagDialog)
        rule.awaitNode(hasText("DraftTwo") and inTagDialog)
    }

    /** System Back reaches the focused window, so it closes the picker sheet first. */
    fun pressSystemBack() {
        check(InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        rule.waitForIdle()
    }
}
