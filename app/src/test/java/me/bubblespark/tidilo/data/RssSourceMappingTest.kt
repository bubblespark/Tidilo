package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.ImportTaskEntity
import me.bubblespark.tidilo.data.db.TrashedBookmarkEntity
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.screens.library.TrashedBookmarkItem
import org.junit.Assert.*
import org.junit.Test

class RssSourceMappingTest {
    private val published = PublishedDate(42, dateOnly = true, PublishedSource.TEXT)

    @Test fun bookmarkAndTrashRoundTripsPreserveFeedOwnershipAndPublication() {
        val item = BookmarkItem("id", "Title", "https://example.com/post", "Body", Tag.createEmpty(),
            rssFeedId = "feed", published = published)
        val row = BookmarkEntity.fromBookmarkItem(item)
        assertEquals("feed", row.rssFeedId)
        assertEquals(published, row.published)
        assertEquals(item, row.toBookmarkItem())
        val trash = TrashedBookmarkItem(item, 90)
        val trashRow = TrashedBookmarkEntity.fromTrashedBookmarkItem(trash)
        assertEquals("feed", trashRow.rssFeedId)
        assertEquals(published, trashRow.published)
        assertEquals(trash, trashRow.toTrashedBookmarkItem())
    }
    @Test fun importTaskRoundTripPreservesFeedOwnershipAndPublication() {
        val task = ImportTask(url = "https://example.com/post", title = "Post", status = TaskStatus.QUEUED,
            statusText = "Ready", rssFeedId = "feed", published = published)
        val row = ImportTaskEntity.fromImportTask(task)
        assertEquals("feed", row.rssFeedId)
        assertEquals(published, row.published)
        assertEquals(task, row.toImportTask())
    }
}
