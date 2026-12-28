package me.bubblespark.tidilo.data

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.Assert.assertEquals
import org.junit.Test

/** Editing the tags of a bookmark in Detail. */
class TagEditorTest : TagEditorTestBase() {
    @Test fun everyPartOfTheTagsIsEditedAndSaved() {
        openEditor()
        chooseToolAndBusiness()
        turnOnPrivate()
        type("Typed")
        press(R.string.detail_tag_select_entities, EDITOR)
        press("Library", PICKER)
        press(context.getString(R.string.detail_tag_remove_entity, "Removed"), PICKER)
        press(R.string.common_ok, PICKER)
        press("FromPage", EDITOR)
        press(R.string.common_ok, EDITOR)

        awaitStored(Tag("Tool", "Business", listOf("Kept", "Typed", "Library", "FromPage")), isPrivate = true)
        awaitTop(null)
    }

    @Test fun respellingChangesTheLibraryOnlyWhenChosenAndSaved() {
        openEditor()
        type("LIBRARY")
        press(R.string.entity_conflict_use_existing, CONFLICT)
        press(R.string.common_ok, EDITOR)
        awaitStored(Tag("Article", "Tech", listOf("Kept", "Removed", "Library")))
        assertEquals(listOf("Library"), stored(OTHER).entities)

        openEditor()
        type("LIBRARY")
        press(R.string.entity_conflict_replace, CONFLICT)
        press(R.string.common_cancel, EDITOR)

        // The question comes again only while the library still has the old spelling.
        openEditor()
        type("LIBRARY")
        press(R.string.entity_conflict_replace, CONFLICT)
        awaitTop(EDITOR)
        assertEquals("Nothing is stored before OK", listOf("Library"), stored(OTHER).entities)
        assertEquals(listOf("Kept", "Removed", "Library"), stored(EDITED).entities)
        press(R.string.common_ok, EDITOR)
        awaitStored(Tag("Article", "Tech", listOf("Kept", "Removed", "LIBRARY")))
        assertEquals(listOf("LIBRARY"), stored(OTHER).entities)
    }

    @Test fun failedSaveSaysSoAndKeepsTheDraft() {
        val sql = library.db.openHelper.writableDatabase
        openEditor()
        type("Typed")
        sql.execSQL("CREATE TRIGGER refuse BEFORE UPDATE ON bookmarks BEGIN SELECT RAISE(ABORT, 'refused'); END")
        press(R.string.common_ok, EDITOR)
        await(hasText(context.getString(R.string.common_save_failed)) and inWindow(EDITOR)).performScrollTo().assertIsDisplayed()
        assertEquals(listOf("Kept", "Removed"), stored(EDITED).entities)

        sql.execSQL("DROP TRIGGER refuse")
        press(R.string.common_ok, EDITOR)
        awaitStored(Tag("Article", "Tech", listOf("Kept", "Removed", "Typed")))
    }
}
