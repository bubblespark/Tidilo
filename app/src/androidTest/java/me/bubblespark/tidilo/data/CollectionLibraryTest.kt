package me.bubblespark.tidilo.data

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.lifecycle.ViewModelProvider
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.db.BookmarkCollectionCrossRef
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Managing collections in the Library, on the app database because the editor sheet writes there. */
class CollectionLibraryTest : CollectionComposeTestBase() {
    private fun card(title: String) = SemanticsMatcher("collection card \"$title\"") {
        it.config.getOrNull(SemanticsActions.OnLongClick) != null && containsText(it, title)
    }

    @Test fun collectionIsCreatedOpenedRenamedAndDeletedWhileItsBookmarkStays(): Unit = runBlocking {
        val filed = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        val title = "Created ${filed.take(6)}"
        val renamed = "Renamed ${filed.take(6)}"
        val now = System.currentTimeMillis()
        val model = ViewModelProvider(composeRule.activity)[LibraryViewModel::class.java]
        val oldMode = model.filterMode.value
        fun openEditor(name: String) {
            composeRule.waitUntil(5_000) { none(dismissable) }
            longClick(await(card(name)))
            await(editable(name) and inWindowShowing("Edit Collection"))
        }
        try {
            db.bookmarkDao().insertAll(listOf(filed, other).map {
                BookmarkEntity(it, "Bookmark $it", "https://example.com/$it", "", createdAt = now, updatedAt = now)
            })
            composeRule.runOnUiThread { model.setFilterMode(LibraryFilterMode.COLLECTION) }
            composeRule.setContent { Themed { LibraryScreen(viewModel = model) } }

            // The add card exists once a collection does; otherwise the empty state offers the same editor.
            click(description("New Collection") or hasTestTag("library_empty_action"))
            setText(await(editable("") and inWindowShowing("New Collection")), title)
            click(enabledButton("Create"))
            await(card(title))
            composeRule.waitUntil(5_000) { none(dismissable) }

            val id = db.collectionDao().observeCollections(true).first().single { it.collection.title == title }.collection.id
            db.collectionDao().insertMembership(BookmarkCollectionCrossRef(filed, id))
            click(card(title))
            await(text("Bookmark $filed"))
            assertTrue("An open collection shows only its own bookmarks", none(text("Bookmark $other")))
            click(description("Back to collections"))

            openEditor(title)
            setText(await(editable(title)), renamed)
            // Closing at once must not lose the edit that is still waiting to be saved.
            dismissSheet()
            await(card(renamed))

            openEditor(renamed)
            click(enabledButton("Delete") and inWindowShowing("Edit Collection"))
            click(enabledButton("Delete") and inWindowShowing("Delete collection?"))
            composeRule.waitUntil(5_000) { none(card(renamed)) }
            awaitDb { db.collectionDao().getById(id) == null }
            assertNotNull("Deleting a collection keeps its bookmarks", db.bookmarkDao().getBookmarkById(filed))
        } finally {
            composeRule.runOnUiThread { model.setFilterMode(oldMode) }
            cleanUp(collectionTitles = listOf(title, renamed), bookmarkIds = listOf(filed, other))
        }
    }
}
