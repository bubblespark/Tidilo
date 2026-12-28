package me.bubblespark.tidilo.data

import android.view.KeyEvent
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.SemanticsMatcher
import androidx.lifecycle.ViewModelProvider
import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.library.CollectionEditorBottomSheet
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Filing a bookmark from the Detail screen, on the app database. */
class CollectionDetailFlowTest : CollectionComposeTestBase(
    // Back is pressed during an animation, so its length must not depend on the device.
    ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
) {
    private fun row(title: String, checked: Boolean) = checkboxRow(title) and SemanticsMatcher("checked = $checked") {
        it.config.getOrNull(SemanticsProperties.ToggleableState) == if (checked) ToggleableState.On else ToggleableState.Off
    }

    private suspend fun insertBookmark(id: String) = db.bookmarkDao().insertOrUpdate(
        BookmarkEntity(id, "Bookmark $id", "https://example.com/$id", "", createdAt = 1, updatedAt = 1))

    private suspend fun members(bookmarkId: String) = db.collectionDao().observeMembershipIds(bookmarkId).first().toSet()

    private fun showPicker(bookmarkId: String) {
        val model = ViewModelProvider(composeRule.activity)[LibraryViewModel::class.java]
        composeRule.setContent { Themed { BookmarkDetailScreen(bookmarkId = bookmarkId, viewModel = model, onNavigateBack = {}) } }
        click(description("Choose collections"))
        await(text("Choose collections"))
    }

    @Test fun bookmarkIsFiledFromDetail(): Unit = runBlocking {
        val bookmarkId = UUID.randomUUID().toString()
        val existingId = UUID.randomUUID().toString()
        val existing = "Existing ${existingId.take(6)}"
        val created = "Created ${existingId.take(6)}"
        try {
            insertBookmark(bookmarkId)
            db.collectionDao().insert(CollectionEntity(existingId, existing, "", "folder", null, 0, 1, 1))
            showPicker(bookmarkId)

            click(row(existing, checked = false))
            awaitDb { members(bookmarkId) == setOf(existingId) }

            click(enabledButton("New collection"))
            setText(await(editable("") and inWindowShowing("New Collection")), created)
            click(enabledButton("Create"))
            await(row(created, checked = true))
            await(row(existing, checked = true))
            val createdId = db.collectionDao().observeCollections(true).first().single { it.collection.title == created }.collection.id
            assertEquals(setOf(existingId, createdId), members(bookmarkId))

            click(row(existing, checked = true))
            awaitDb { members(bookmarkId) == setOf(createdId) }
        } finally {
            cleanUp(collectionTitles = listOf(created), collectionIds = listOf(existingId), bookmarkIds = listOf(bookmarkId))
        }
    }

    @Test fun backWhileOpeningTheCreatorLeavesThePickerUsable(): Unit = runBlocking {
        val bookmarkId = UUID.randomUUID().toString()
        try {
            insertBookmark(bookmarkId)
            showPicker(bookmarkId)
            val newCollection = clickable(await(enabledButton("New collection")))
            composeRule.mainClock.autoAdvance = false
            try {
                composeRule.runOnUiThread { check(newCollection.config[SemanticsActions.OnClick].action?.invoke() == true) }
                // The button turns off once the picker has begun to close for the creator.
                composeRule.waitUntil(5_000) {
                    composeRule.mainClock.advanceTimeByFrame()
                    none(enabledButton("New collection"))
                }
                assertTrue("Back must arrive before the creator opens", none(text("New Collection")))
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            } finally { composeRule.mainClock.autoAdvance = true }

            await(enabledButton("New collection"))
            composeRule.waitForIdle()
            assertTrue("Back cancels opening the creator", none(text("New Collection")))
            click(enabledButton("New collection"))
            await(text("New Collection"))
        } finally { cleanUp(bookmarkIds = listOf(bookmarkId)) }
    }

    @Test fun failedCreateShowsTheErrorAndCanBeRetried(): Unit = runBlocking {
        val bookmarkId = UUID.randomUUID().toString()
        val title = "Retried ${bookmarkId.take(6)}"
        val trigger = "fail_create_${bookmarkId.replace("-", "")}"
        val createdIds = Collections.synchronizedList(mutableListOf<String>())
        fun visible(label: String) = text(label) and SemanticsMatcher("visible") { it.boundsInWindow.height > 0f }
        try {
            insertBookmark(bookmarkId)
            composeRule.setContent { Themed {
                CollectionEditorBottomSheet(collectionId = null, assignToBookmarkId = bookmarkId, onDismiss = {}, onCreated = { createdIds += it })
            } }
            setText(await(editable("") and inWindowShowing("New Collection")), title)
            db.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER $trigger BEFORE INSERT ON bookmark_collection_cross_ref WHEN NEW.bookmarkId = '$bookmarkId' BEGIN SELECT RAISE(ABORT, 'injected'); END")
            click(enabledButton("Create"))
            await(visible("Could not save your changes. Please try again."))
            await(editable(title))

            db.openHelper.writableDatabase.execSQL("DROP TRIGGER $trigger")
            click(visible("Retry"))
            composeRule.waitUntil(5_000) { createdIds.isNotEmpty() }
            assertEquals(createdIds.toSet(), members(bookmarkId))
            assertEquals(1, db.collectionDao().observeCollections(true).first().count { it.collection.title == title })
        } finally {
            cleanUp(collectionTitles = listOf(title), bookmarkIds = listOf(bookmarkId), triggers = listOf(trigger))
        }
    }
}
