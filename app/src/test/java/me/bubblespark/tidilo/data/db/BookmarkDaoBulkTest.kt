package me.bubblespark.tidilo.data.db

import androidx.paging.PagingSource
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.CollectionCounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkDaoBulkTest {

    private class RecordingBookmarkDao : BookmarkDao() {
        override suspend fun collectionsForReplacement(id: String, url: String): List<String> = emptyList()
        override suspend fun insertCollectionMembership(row: BookmarkCollectionCrossRef) = Unit
        val existingSpellings = mutableMapOf<String, String>()
        override suspend fun toggleLike(id: String, now: Long) = Unit
        override suspend fun touch(id: String, now: Long) = 0
        override suspend fun isLiked(id: String): Boolean? = null
        val insertedRowsCalls = mutableListOf<List<BookmarkEntity>>()
        val deletedOccurrencesCalls = mutableListOf<List<String>>()
        val insertedOccurrencesCalls = mutableListOf<List<BookmarkEntityOccurrence>>()
        val spellingsForKeysCalls = mutableListOf<List<String>>()
        var spellingsToReturn: (List<String>) -> List<BookmarkEntitySpelling> = { emptyList() }

        override suspend fun findSpellingsForKeys(keys: List<String>): List<BookmarkEntitySpelling> {
            spellingsForKeysCalls.add(keys)
            return spellingsToReturn(keys)
        }

        override suspend fun insertRows(bookmarks: List<BookmarkEntity>) {
            insertedRowsCalls.add(bookmarks)
        }

        override suspend fun deleteOccurrencesForBookmarks(bookmarkIds: List<String>) {
            deletedOccurrencesCalls.add(bookmarkIds)
        }

        override suspend fun insertOccurrences(rows: List<BookmarkEntityOccurrence>) {
            insertedOccurrencesCalls.add(rows)
        }

        override suspend fun entityRowsForReplacement(skeletonKey: String, afterId: String?): List<me.bubblespark.tidilo.data.db.BookmarkEntityTags> = emptyList()
        override suspend fun updateEntityRows(rows: List<me.bubblespark.tidilo.data.db.BookmarkEntityTagUpdate>) {}
        override suspend fun updateTagPrivateRow(row: me.bubblespark.tidilo.data.db.BookmarkTagPrivateUpdate) {}
        override suspend fun updateDescriptionTagRow(row: me.bubblespark.tidilo.data.db.BookmarkDescriptionTagUpdate) {}
        override suspend fun aliasTargetsMatching(key: String, showPrivate: Boolean): List<String> = emptyList()
        override suspend fun aliasFor(key: String): me.bubblespark.tidilo.data.db.EntityAliasEntity? = null
        override suspend fun aliasesFor(keys: List<String>): List<me.bubblespark.tidilo.data.db.EntityAliasEntity> = emptyList()
        override suspend fun updateAliasTargetValue(key: String, value: String) = Unit
        override suspend fun canonicalEntityValue(skeletonKey: String): String? = existingSpellings[skeletonKey]

        override suspend fun insertRow(bookmark: BookmarkEntity) {}
        override suspend fun deleteOccurrences(id: String) {}
        override fun observeCollectionCounts(): Flow<CollectionCounts> = emptyFlow()
        override fun observeCount(query: SupportSQLiteQuery): Flow<Int> = emptyFlow()
        override suspend fun getBookmarkById(id: String): BookmarkEntity? = null
        override suspend fun getBookmarkByUrl(url: String): BookmarkEntity? = null
        override suspend fun updateNote(id: String, note: String, updatedAt: Long) {}
        override suspend fun deleteById(id: String) {}
        override suspend fun deleteByIdOrUrl(id: String, url: String) {}
        override suspend fun getCount(): Int = 0
        override suspend fun deleteAll() {}
        override fun timeline(showPrivate: Boolean): PagingSource<Int, BookmarkEntity> = error("unused")
        override fun byDomain(domain: String, showPrivate: Boolean): PagingSource<Int, BookmarkEntity> = error("unused")
        override fun search(query: SupportSQLiteQuery): PagingSource<Int, BookmarkEntity> = error("unused")
        override fun tagCounts(query: SupportSQLiteQuery): Flow<List<TagCount>> = emptyFlow()
        override fun observeById(id: String): Flow<BookmarkEntity?> = emptyFlow()
        override fun domainCounts(showPrivate: Boolean, source: Int): Flow<List<DomainCount>> = emptyFlow()
        override suspend fun savedPages(showPrivate: Boolean): List<SavedPageRow> = emptyList()
        override suspend fun distinctDomains(): List<String> = emptyList()
        override fun observeDistinctDomains(): Flow<List<String>> = emptyFlow()
        override suspend fun updateDomainPrivate(domain: String, isPrivate: Boolean) {}
        override suspend fun clearRssFeedId(id: String) {}
    }

    @Test
    fun canonicalizationReusesActiveSpellingAndRetainsEncounterOrderBeforeLimit() = runBlocking {
        val dao = RecordingBookmarkDao()
        dao.existingSpellings["github"] = "GitHub"
        assertEquals(listOf("Before", "GitHub", "#C", "C", "After"),
            dao.canonicalizeEntities(listOf("Before", "git-hub", "GIT_HUB", "#C", "C", "After")))
    }

    @Test
    fun canonicalBatchKeepsFirstSpellingAcrossChunkAndDeduplicatesBeforeLimit() = runBlocking {
        val dao = RecordingBookmarkDao()
        val first = BookmarkEntity("first", "First", "https://example.com/first", "", entities = listOf("GitHub"), createdAt = 1, updatedAt = 1)
        val variants = first.copy(id = "last", entities = List(12) { "git-hub" } + (1..10).map { "Entity $it" })
        dao.insertAll(listOf(first) + (1..499).map { first.copy(id = "row-$it") } + variants)
        val saved = dao.insertedRowsCalls.last().last()
        assertEquals(listOf("GitHub") + (1..9).map { "Entity $it" }, saved.entities)
        assertEquals(saved.entities, dao.insertedOccurrencesCalls.last().map { it.value })
    }

    @Test
    fun mappingAndResavingPreserveCanonicalLeadingHash() = runBlocking {
        val dao = RecordingBookmarkDao()
        val canonical = BookmarkEntity("hash", "Hash", "https://example.com/hash", "", entities = listOf("#C", "C"), createdAt = 1, updatedAt = 1)
        val mapped = canonical.toBookmarkItem()
        assertEquals(listOf("#C", "C"), mapped.tag.entities)
        dao.insertAll(listOf(BookmarkEntity.fromBookmarkItem(mapped.copy(note = "changed"))))
        assertEquals(listOf("#C", "C"), dao.insertedRowsCalls.single().single().entities)
        assertEquals(listOf("#C", "C"), dao.insertedOccurrencesCalls.single().map { it.value })
    }

    @Test
    fun insertAllChunksOperationsInBatchesOf500() = runBlocking {
        val dao = RecordingBookmarkDao()
        val totalCount = 1250
        val bookmarks = (1..totalCount).map { i ->
            BookmarkEntity(
                id = "bm-$i",
                title = "Title $i",
                url = "https://example.com/$i",
                description = "Desc $i",
                entities = listOf("TagA", "TagB"),
                createdAt = 1000L,
                updatedAt = 1000L
            )
        }

        dao.insertAll(bookmarks)

        // 1250 chunked by 500 results in 3 chunks: 500, 500, 250
        assertEquals(3, dao.insertedRowsCalls.size)
        assertEquals(500, dao.insertedRowsCalls[0].size)
        assertEquals(500, dao.insertedRowsCalls[1].size)
        assertEquals(250, dao.insertedRowsCalls[2].size)

        assertEquals(3, dao.deletedOccurrencesCalls.size)
        assertEquals(500, dao.deletedOccurrencesCalls[0].size)
        assertEquals(500, dao.deletedOccurrencesCalls[1].size)
        assertEquals(250, dao.deletedOccurrencesCalls[2].size)

        // Each bookmark has 2 entities, so 1000, 1000, 500 occurrences
        assertEquals(3, dao.insertedOccurrencesCalls.size)
        assertEquals(1000, dao.insertedOccurrencesCalls[0].size)
        assertEquals(1000, dao.insertedOccurrencesCalls[1].size)
        assertEquals(500, dao.insertedOccurrencesCalls[2].size)

        // All chunks are <= 500 bookmarks
        assertTrue(dao.insertedRowsCalls.all { it.size <= 500 })
        assertTrue(dao.deletedOccurrencesCalls.all { it.size <= 500 })
    }

    @Test
    fun insertAllEmptyListDoesNothing() = runBlocking {
        val dao = RecordingBookmarkDao()
        dao.insertAll(emptyList())

        assertTrue(dao.insertedRowsCalls.isEmpty())
        assertTrue(dao.deletedOccurrencesCalls.isEmpty())
        assertTrue(dao.insertedOccurrencesCalls.isEmpty())
    }

    @Test
    fun insertAllDeduplicatesByIdKeepingFinalBookmarkInChunk() = runBlocking {
        val dao = RecordingBookmarkDao()
        val first = BookmarkEntity(
            id = "bm-1",
            title = "Initial Title",
            url = "https://example.com/1",
            description = "Initial Desc",
            entities = listOf("TagA", "TagB"),
            createdAt = 1000L,
            updatedAt = 1000L
        )
        val second = BookmarkEntity(
            id = "bm-1",
            title = "Final Title",
            url = "https://example.com/1",
            description = "Final Desc",
            entities = listOf("TagC"),
            createdAt = 1000L,
            updatedAt = 2000L
        )

        dao.insertAll(listOf(first, second))

        // Only the final bookmark row is inserted
        assertEquals(1, dao.insertedRowsCalls.size)
        assertEquals(1, dao.insertedRowsCalls[0].size)
        assertEquals("Final Title", dao.insertedRowsCalls[0][0].title)

        // Only the final bookmark's occurrences are inserted (TagC at position 0)
        assertEquals(1, dao.insertedOccurrencesCalls.size)
        val persistedOccurrences = dao.insertedOccurrencesCalls[0]
        assertEquals(1, persistedOccurrences.size)
        assertEquals(0, persistedOccurrences[0].position)
        assertEquals("TagC", persistedOccurrences[0].value)
    }

    @Test
    fun findCanonicalEntitySpellingsEmpty() = runBlocking {
        val dao = RecordingBookmarkDao()
        val result = dao.findCanonicalEntitySpellings(emptyList())
        assertTrue(result.isEmpty())
        assertTrue(dao.spellingsForKeysCalls.isEmpty())
    }

    @Test
    fun findCanonicalEntitySpellingsMatches() = runBlocking {
        val dao = RecordingBookmarkDao()
        dao.spellingsToReturn = { keys ->
            keys.mapNotNull { key ->
                when (key) {
                    "github" -> BookmarkEntitySpelling("github", "GitHub")
                    "android" -> BookmarkEntitySpelling("android", "Android")
                    else -> null
                }
            }
        }
        val result = dao.findCanonicalEntitySpellings(listOf("github", "missing", "android"))
        assertEquals(mapOf("github" to "GitHub", "android" to "Android"), result)
        assertEquals(listOf(listOf("github", "missing", "android")), dao.spellingsForKeysCalls)
    }

    @Test
    fun findCanonicalEntitySpellingsChunked() = runBlocking {
        val dao = RecordingBookmarkDao()
        val keys = (1..1200).map { "key$it" }
        dao.spellingsToReturn = { chunk ->
            chunk.map { BookmarkEntitySpelling(it, "Value-$it") }
        }
        val result = dao.findCanonicalEntitySpellings(keys)
        assertEquals(3, dao.spellingsForKeysCalls.size)
        assertEquals(500, dao.spellingsForKeysCalls[0].size)
        assertEquals(500, dao.spellingsForKeysCalls[1].size)
        assertEquals(200, dao.spellingsForKeysCalls[2].size)
        assertEquals(1200, result.size)
        assertEquals("Value-key1", result["key1"])
        assertEquals("Value-key1200", result["key1200"])
    }

    @Test
    fun findCanonicalEntitySpellingsFirstRowWins() = runBlocking {
        val dao = RecordingBookmarkDao()
        dao.spellingsToReturn = {
            listOf(
                BookmarkEntitySpelling("github", "GitHub"),
                BookmarkEntitySpelling("github", "git-hub")
            )
        }
        val result = dao.findCanonicalEntitySpellings(listOf("github"))
        assertEquals(mapOf("github" to "GitHub"), result)
    }
}
