package me.bubblespark.tidilo.data

import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.BookmarkTagPrivateUpdate
import me.bubblespark.tidilo.data.db.CandidateHolder
import me.bubblespark.tidilo.data.db.EntityCandidateDao
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** Two forms of one name on a bookmark. The SQL behind promotion is covered by `EntityCandidateRoomTest`. */
class EntityCandidateStoreTest {
    private class OneBookmarkDao(vararg entities: String, val librarySpelling: String? = null) : StubBookmarkDao() {
        var entities = entities.toList()
        override suspend fun getBookmarkById(id: String) =
            BookmarkEntity(id, "Title", "https://example.com", "", entities = entities, createdAt = 1, updatedAt = 1)
        override suspend fun canonicalEntityValue(skeletonKey: String) = librarySpelling?.takeIf { entitySkeletonKey(it) == skeletonKey }
        override suspend fun updateTagPrivateRow(row: BookmarkTagPrivateUpdate) { entities = row.entities }
    }

    private fun waitingAfterCollect(vararg keywords: String, pageTags: List<String>): List<String> = runBlocking {
        val candidates = InMemoryEntityCandidateDao()
        EntityCandidateStore(candidates, OneBookmarkDao(*keywords), InMemoryKeywordTaggingDao(), modelOn = false).collect("b", pageTags)
        candidates.forBookmark("b").map { it.value }
    }

    /** Keywords and waiting tags of a bookmark after [candidate], which another bookmark has as a keyword, was promoted. */
    private fun afterPromotion(
        keyword: String, candidate: String, librarySpelling: String = candidate
    ): Pair<List<String>, List<String>> = runBlocking {
        val rows = InMemoryEntityCandidateDao().apply { insertAll(listOf(EntityCandidateEntity("b", 0, candidate))) }
        val candidates = object : EntityCandidateDao by rows {
            override suspend fun holders(key: String) = listOf(CandidateHolder("b", candidate, isPrivate = false, entityCount = 1))
            override suspend fun entityPrivacy(key: String) = listOf(false)
        }
        val bookmarks = OneBookmarkDao(keyword, librarySpelling = librarySpelling)
        EntityCandidateStore(candidates, bookmarks, InMemoryKeywordTaggingDao(), modelOn = false).promote(listOf(entitySkeletonKey(candidate)))
        bookmarks.entities to rows.forBookmark("b").map { it.value }
    }

    @Test fun aWeakerFormOfAKeywordIsNotStored() {
        assertEquals(listOf("Rust"), waitingAfterCollect("Nintendo Switch 2", pageTags = listOf("Switch 2", "Rust")))
        assertEquals(listOf("Nintendo Switch 2"), waitingAfterCollect("Switch 2", pageTags = listOf("Nintendo Switch 2")))
        assertEquals(emptyList<String>(), waitingAfterCollect("Acme 1", pageTags = listOf("Acme 1（AB-1）")))
        assertEquals(listOf("Acme 1"), waitingAfterCollect("Acme 1（AB-1）", pageTags = listOf("Acme 1")))
    }

    @Test fun ofTwoFormsFromDifferentSourcesOneIsStored() =
        assertEquals(listOf("Nintendo Switch 2"), waitingAfterCollect(pageTags = listOf("Switch 2", "Nintendo Switch 2")))

    @Test fun aWeakerFormOfAKeywordGoesOnWaiting() =
        assertEquals(listOf("Nintendo Switch 2") to listOf("Switch 2"), afterPromotion("Nintendo Switch 2", "Switch 2"))

    /** The library's spelling is what promotion would write. */
    @Test fun aCandidateIsComparedInTheSpellingOfTheLibrary() =
        assertEquals(listOf("Nintendo Switch 2") to listOf("Switch2"), afterPromotion("Nintendo Switch 2", "Switch2", librarySpelling = "Switch 2"))

    @Test fun aLongerFormIsPromotedBesideAShorterKeyword() =
        assertEquals(listOf("Switch 2", "Nintendo Switch 2") to emptyList<String>(), afterPromotion("Switch 2", "Nintendo Switch 2"))
}
