package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.Assert.assertEquals
import org.junit.Test

class BookmarkMergeTest {
    @Test fun savingAgainKeepsThePublicationDateUnlessThePageStatesOne() {
        val stored = PublishedDate(1, dateOnly = false, PublishedSource.FEED)
        val existing = BookmarkEntity("id", "Title", "https://example.com/post", "", createdAt = 1, updatedAt = 1, published = stored)
        fun merged(published: PublishedDate?) = mergeWithExistingBookmark(
            BookmarkItem("new", "Title", "https://example.com/post", "", Tag.createEmpty(), published = published), existing).published
        assertEquals(stored, merged(null))
        assertEquals(stored, merged(PublishedDate(2, dateOnly = true, PublishedSource.TEXT)))
        val page = PublishedDate(3, dateOnly = true, PublishedSource.PAGE)
        assertEquals(page, merged(page))
    }
}
