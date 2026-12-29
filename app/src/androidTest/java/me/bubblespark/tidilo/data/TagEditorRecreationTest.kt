package me.bubblespark.tidilo.data

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the user typed or chose in Detail outlives one recreation of the Activity. */
class TagEditorRecreationTest : TagEditorTestBase() {
    @Test fun typedNoteSurvivesRecreation() {
        await(hasSetTextAction()).performTextReplacement("My note")
        // At once, before the note is saved.
        recreate()
        waitFor("the note to be saved") { edited.value?.note == "My note" }
        await(hasSetTextAction() and hasText("My note"))
    }

    @Test fun tagDraftSurvivesRecreation() {
        openEditor()
        chooseToolAndBusiness()
        turnOnPrivate()
        type("LIBRARY")
        press(R.string.entity_conflict_replace, CONFLICT)
        press(R.string.detail_tag_select_entities, EDITOR)
        awaitTop(PICKER)
        // The keyword model adds one behind the open editor.
        runBlocking { library.db.bookmarkDao().updateTagAndPrivate(EDITED, "Article", "Tech", listOf("Kept", "Removed", "Later"), false, 1) }
        recreate()
        press(R.string.common_ok, PICKER)
        press(R.string.common_ok, EDITOR)

        awaitStored(Tag("Tool", "Business", listOf("Kept", "Removed", "LIBRARY", "Later")), isPrivate = true)
        assertEquals(listOf("LIBRARY"), stored(OTHER).entities)
    }

    /** The ViewModel lives on, as it does when the device is rotated. */
    private fun recreate() {
        composeRule.activityRule.scenario.recreate()
        show()
    }
}
