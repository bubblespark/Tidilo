package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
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
import me.bubblespark.tidilo.data.db.CandidateSource
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule

/** Detail with a bookmark whose tags can be edited, on a Library in memory. Buttons are touched as a user would. */
abstract class TagEditorTestBase {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    protected val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val library = InMemoryLibrary(context)
    private val caches = TestMediaCache(context)
    private val model by lazy { library.viewModel() }
    /** Kept current by Room, so a wait can check it on every frame without a query. */
    internal val edited by lazy { library.db.bookmarkDao().observeById(EDITED).stateIn(scope, SharingStarted.Eagerly, null) }

    @Before fun openDetail() {
        runBlocking {
            library.awaitReady()
            library.db.bookmarkDao().insertAll(listOf(
                BookmarkEntity(EDITED, "Edited", "https://edited.invalid", "Summary", category = "Article", subcategory = "Tech",
                    entities = listOf("Kept", "Removed"), createdAt = 1, updatedAt = 1),
                BookmarkEntity(OTHER, "Other", "https://other.invalid", "Summary", entities = listOf("Library"),
                    isPrivate = true, createdAt = 2, updatedAt = 2)))
            library.db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity(EDITED, 0, "FromPage"),
                EntityCandidateEntity(EDITED, 0, "FromModel", source = CandidateSource.MODEL, percentage = 0.6)))
        }
        show()
    }

    @After fun close() {
        scope.cancel()
        library.close()
        caches.close()
    }

    protected fun show() = composeRule.activityRule.scenario.onActivity { activity ->
        activity.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalCacheVisualSource provides caches.source) { BookmarkDetailScreen(EDITED, model, {}) }
            }
        }
    }

    protected fun openEditor() = press(R.string.detail_edit_tags, null)

    protected fun chooseToolAndBusiness() {
        press(R.string.category_article, EDITOR)
        chooseFromMenu(R.string.category_tool)
        press(R.string.subcategory_tech, EDITOR)
        chooseFromMenu(R.string.subcategory_business)
    }

    private fun chooseFromMenu(label: Int) = touch(button(context.getString(label)) and hasAnyAncestor(isPopup()))

    protected fun turnOnPrivate() {
        awaitTop(EDITOR)
        touch(isToggleable() and inWindow(EDITOR))
    }

    protected fun type(keyword: String) {
        press(R.string.detail_tag_add_entity, EDITOR)
        awaitTop(ADD)
        await(hasSetTextAction() and inWindow(ADD)).performTextReplacement(keyword)
        press(R.string.common_ok, ADD)
    }

    protected fun press(label: Int, window: Int?) = press(context.getString(label), window)

    /** Touches the button in [window], or on the page if null. */
    protected fun press(label: String, window: Int?) {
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
    protected fun awaitTop(window: Int?) = waitFor("${window?.let(context::getString) ?: "the page"} on top") {
        fun isOpen(title: Int) = composeRule.onAllNodes(hasText(context.getString(title))).fetchSemanticsNodes().isNotEmpty()
        listOf(EDITOR, ADD, CONFLICT, PICKER).filter(::isOpen) == when (window) {
            null -> emptyList()
            EDITOR -> listOf(EDITOR)
            else -> listOf(EDITOR, window)
        }
    }

    protected fun inWindow(title: Int) = inWindowShowing(context.getString(title))
    private fun button(label: String) = hasClickAction() and isEnabled() and (hasText(label) or hasContentDescription(label))

    protected fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        waitFor(matcher.description) { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return composeRule.onAllNodes(matcher).onFirst()
    }

    internal fun awaitStored(tag: Tag, isPrivate: Boolean = false) = waitFor("$tag, private $isPrivate to be stored") {
        edited.value?.let { Tag(it.category, it.subcategory, it.entities) == tag && it.isPrivate == isPrivate } == true
    }

    internal fun stored(id: String): BookmarkEntity = runBlocking { requireNotNull(library.db.bookmarkDao().getBookmarkById(id)) }
    protected fun waitFor(what: String, condition: () -> Boolean) = composeRule.waitUntil(what, 8_000, condition)

    protected companion object {
        const val EDITED = "edited"
        const val OTHER = "other"
        /** Titles of the windows that lie over the page. */
        val EDITOR = R.string.detail_tag_dialog_title
        val ADD = R.string.detail_add_entity_title
        val CONFLICT = R.string.entity_conflict_title
        val PICKER = R.string.detail_entity_picker_title
    }
}
