package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Editing the tags of a bookmark in Detail, on a Library in memory. Buttons are touched as a user would. */
class TagEditorTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val library = InMemoryLibrary(context)
    private val caches = TestMediaCache(context)
    private val model by lazy { library.viewModel() }
    /** Kept current by Room, so a wait can check it on every frame without a query. */
    private val edited by lazy { library.db.bookmarkDao().observeById(EDITED).stateIn(scope, SharingStarted.Eagerly, null) }

    @Before fun openDetail() {
        runBlocking {
            library.awaitReady()
            library.db.bookmarkDao().insertAll(listOf(
                BookmarkEntity(EDITED, "Edited", "https://edited.invalid", "Summary", category = "Article", subcategory = "Tech",
                    entities = listOf("Kept", "Removed"), createdAt = 1, updatedAt = 1),
                BookmarkEntity(OTHER, "Other", "https://other.invalid", "Summary", entities = listOf("Library"),
                    isPrivate = true, createdAt = 2, updatedAt = 2)))
            library.db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity(EDITED, 0, "FromPage")))
        }
        show()
    }

    @After fun close() {
        scope.cancel()
        library.close()
        caches.close()
    }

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

    @Test fun draftsSurviveRecreation() {
        await(hasSetTextAction()).performTextReplacement("My note")
        recreate()
        waitFor("the note to be saved") { edited.value?.note == "My note" }

        openEditor()
        chooseToolAndBusiness()
        turnOnPrivate()
        type("LIBRARY")
        press(R.string.entity_conflict_replace, CONFLICT)
        press(R.string.detail_tag_select_entities, EDITOR)
        awaitTop(PICKER)
        recreate()
        press(R.string.common_ok, PICKER)
        press(R.string.common_ok, EDITOR)

        awaitStored(Tag("Tool", "Business", listOf("Kept", "Removed", "LIBRARY")), isPrivate = true)
        assertEquals(listOf("LIBRARY"), stored(OTHER).entities)
        assertEquals("My note", stored(EDITED).note)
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

    private fun show() = composeRule.activityRule.scenario.onActivity { activity ->
        activity.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalCacheVisualSource provides caches.source) { BookmarkDetailScreen(EDITED, model, {}) }
            }
        }
    }

    /** The ViewModel lives on, as it does when the device is rotated. */
    private fun recreate() {
        composeRule.activityRule.scenario.recreate()
        show()
    }

    private fun openEditor() = press(R.string.detail_edit_tags, null)

    private fun chooseToolAndBusiness() {
        press(R.string.category_article, EDITOR)
        chooseFromMenu(R.string.category_tool)
        press(R.string.subcategory_tech, EDITOR)
        chooseFromMenu(R.string.subcategory_business)
    }

    private fun chooseFromMenu(label: Int) = touch(button(context.getString(label)) and hasAnyAncestor(isPopup()))

    private fun turnOnPrivate() {
        awaitTop(EDITOR)
        touch(isToggleable() and inWindow(EDITOR))
    }

    private fun type(keyword: String) {
        press(R.string.detail_tag_add_entity, EDITOR)
        awaitTop(ADD)
        await(hasSetTextAction() and inWindow(ADD)).performTextReplacement(keyword)
        press(R.string.common_ok, ADD)
    }

    private fun press(label: Int, window: Int?) = press(context.getString(label), window)

    /** Touches the button in [window], or on the page if null. */
    private fun press(label: String, window: Int?) {
        awaitTop(window)
        touch(if (window == null) button(label) else button(label) and inWindow(window))
    }

    private fun touch(matcher: SemanticsMatcher) {
        val target = await(matcher)
        val scrolls = generateSequence(target.fetchSemanticsNode()) { it.parent }.any { SemanticsActions.ScrollBy in it.config }
        if (scrolls) target.performScrollTo()
        target.performClick()
    }

    /** A test touch reaches a window even under another one; a finger does not. */
    private fun awaitTop(window: Int?) = waitFor("${window?.let(context::getString) ?: "the page"} on top") {
        fun isOpen(title: Int) = composeRule.onAllNodes(hasText(context.getString(title))).fetchSemanticsNodes().isNotEmpty()
        listOf(EDITOR, ADD, CONFLICT, PICKER).filter(::isOpen) == when (window) {
            null -> emptyList()
            EDITOR -> listOf(EDITOR)
            else -> listOf(EDITOR, window)
        }
    }

    private fun inWindow(title: Int) = inWindowShowing(context.getString(title))
    private fun button(label: String) = hasClickAction() and isEnabled() and (hasText(label) or hasContentDescription(label))

    private fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        waitFor(matcher.description) { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return composeRule.onAllNodes(matcher).onFirst()
    }

    private fun awaitStored(tag: Tag, isPrivate: Boolean = false) = waitFor("$tag, private $isPrivate to be stored") {
        edited.value?.let { Tag(it.category, it.subcategory, it.entities) == tag && it.isPrivate == isPrivate } == true
    }

    private fun stored(id: String): BookmarkEntity = runBlocking { requireNotNull(library.db.bookmarkDao().getBookmarkById(id)) }
    private fun waitFor(what: String, condition: () -> Boolean) = composeRule.waitUntil(what, 8_000, condition)

    private companion object {
        const val EDITED = "edited"
        const val OTHER = "other"
        /** Titles of the windows that lie over the page. */
        val EDITOR = R.string.detail_tag_dialog_title
        val ADD = R.string.detail_add_entity_title
        val CONFLICT = R.string.entity_conflict_title
        val PICKER = R.string.detail_entity_picker_title
    }
}
