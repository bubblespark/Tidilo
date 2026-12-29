package me.bubblespark.tidilo.data

import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.BookmarkEntitySpelling
import me.bubblespark.tidilo.data.db.BookmarkTagPrivateUpdate
import me.bubblespark.tidilo.data.db.CandidateHolder
import me.bubblespark.tidilo.data.db.CandidateSource
import me.bubblespark.tidilo.data.db.EntityAliasEntity
import me.bubblespark.tidilo.data.db.EntityCandidateDao
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.data.db.KeywordRunAddition
import me.bubblespark.tidilo.data.db.KeywordTaggingEntity
import me.bubblespark.tidilo.data.db.TaggingState
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** From names of the keyword model to keywords and candidates. The tables only hold and join rows here; `KeywordTaggingRoomTest` covers the SQL. */
class KeywordDecisionsTest {
    internal class Library(private val modelOn: Boolean = true) {
        val rows = sortedMapOf<String, BookmarkEntity>()
        val aliases = mutableListOf<EntityAliasEntity>()
        val tagging = InMemoryKeywordTaggingDao()
        private val stored = InMemoryEntityCandidateDao()

        private val bookmarks = object : StubBookmarkDao() {
            override suspend fun getBookmarkById(id: String) = rows[id]
            override suspend fun canonicalEntityValue(skeletonKey: String) =
                rows.values.flatMap { it.entities }.firstOrNull { entitySkeletonKey(it) == skeletonKey }
            override suspend fun findSpellingsForKeys(keys: List<String>) = rows.values.flatMap { it.entities }
                .map { BookmarkEntitySpelling(entitySkeletonKey(it), it) }.filter { it.skeletonKey in keys }
            override suspend fun aliasFor(key: String) = aliases.firstOrNull { it.fromKey == key }
            override suspend fun aliasesFor(keys: List<String>) = aliases.filter { it.fromKey in keys }
            override suspend fun updateTagPrivateRow(row: BookmarkTagPrivateUpdate) {
                rows[row.id] = rows.getValue(row.id).copy(entities = row.entities, updatedAt = row.updatedAt)
            }
        }
        val candidates = object : EntityCandidateDao by stored {
            override suspend fun holders(key: String) = stored.rows.value.filter { it.skeletonKey == key }.sortedBy { it.bookmarkId }.map {
                val bookmark = rows.getValue(it.bookmarkId)
                CandidateHolder(it.bookmarkId, it.value, bookmark.isPrivate, bookmark.entities.size, it.source, it.percentage)
            }
            override suspend fun entityPrivacy(key: String) =
                rows.values.filter { row -> row.entities.any { entitySkeletonKey(it) == key } }.map { it.isPrivate }
        }
        val database = fakeAppDatabase(bookmarkDao = bookmarks, entityCandidateDao = candidates, keywordTaggingDao = tagging)
        val store = EntityCandidateStore(candidates, bookmarks, tagging, modelOn)

        suspend fun add(id: String, keywords: List<String> = emptyList(), pageTags: List<String> = emptyList(), isPrivate: Boolean = false,
            state: TaggingState = TaggingState.WAITING, inRun: Boolean = false) {
            rows[id] = BookmarkEntity(id, "Title", "https://example.com/$id", "", entities = keywords, createdAt = 1, updatedAt = 1, isPrivate = isPrivate)
            candidates.insertAll(pageTags.mapIndexed { position, tag -> EntityCandidateEntity(id, position, tag) })
            tagging.insertNew(listOf(KeywordTaggingEntity(id, state, inRun)))
        }

        fun keywords(id: String) = rows.getValue(id).entities
        suspend fun candidates(id: String, source: CandidateSource) = candidates.forBookmark(id).filter { it.source == source }
        suspend fun names(id: String) = candidates(id, CandidateSource.MODEL).map { it.value }
    }

    private fun JSONArray.strings() = (0 until length()).map(::getString)

    @Test fun decisionsMatchTheReferenceData() = runBlocking {
        val cases = JSONArray(javaClass.getResource("/keyword-model/decisions.json")!!.readText())
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val library = Library(case.getBoolean("on"))
            val bookmarks = case.getJSONArray("bookmarks").let { all -> (0 until all.length()).map(all::getJSONObject) }
            for (it in bookmarks) library.add(it.getString("id"), it.getJSONArray("keywords").strings(), it.getJSONArray("pageTags").strings(), it.getBoolean("private"))
            for (it in bookmarks) {
                val names = it.getJSONArray("names").let { all -> (0 until all.length()).map(all::getJSONArray) }
                assertNotNull(library.store.saveModelNames(it.getString("id"), names.map { name -> ModelName(name.getString(0), name.getDouble(1)) }))
            }
            library.store.promote(bookmarks.flatMap { it.getJSONArray("pageTags").strings() }.map(::entitySkeletonKey))

            val result = case.getJSONObject("result")
            for (id in result.keys()) {
                val expected = result.getJSONObject(id)
                val (waiting, suggested) = library.candidates(id, CandidateSource.MODEL).partition { it.percentage!! >= 0.7 }
                val name = "${case.getString("case")}, bookmark $id"
                assertEquals(name, expected.getJSONArray("keywords").strings(), library.keywords(id))
                assertEquals(name, expected.getJSONArray("waiting").strings(), waiting.map { it.value })
                assertEquals(name, expected.getJSONArray("suggested").strings(), suggested.map { it.value })
            }
        }
    }

    @Test fun onlyAWaitingBookmarkIsWrittenAndOnlyOnce() = runBlocking {
        val library = Library()
        val sure = listOf(ModelName("Acme", 0.97))
        for (state in listOf(TaggingState.LEFT_OVER, TaggingState.CHECKED)) {
            library.add(state.name, state = state)
            assertNull(library.store.saveModelNames(state.name, sure))
            assertEquals(state, library.tagging.find(state.name)?.state)
            assertEquals(emptyList<String>(), library.keywords(state.name))
        }
        assertNull(library.store.saveModelNames("no state", sure))
        // Deleted or in Trash: the state stays as it is, so a restored bookmark is still read.
        library.tagging.insertNew(listOf(KeywordTaggingEntity("gone", TaggingState.WAITING)))
        assertNull(library.store.saveModelNames("gone", sure))
        assertEquals(TaggingState.WAITING, library.tagging.find("gone")?.state)

        library.add("a")
        assertNotNull(library.store.saveModelNames("a", emptyList()))
        assertEquals(TaggingState.CHECKED, library.tagging.find("a")?.state)
        assertNull(library.store.saveModelNames("a", sure))
        assertEquals(emptyList<String>(), library.keywords("a"))
    }

    @Test fun eachSourceKeepsItsRowsUntilANameBecomesAKeyword() = runBlocking {
        val library = Library()
        library.add("a", pageTags = listOf("Acme", "Rust"))
        library.store.saveModelNames("a", listOf(ModelName("Acme", 0.8), ModelName("Go", 0.6)))
        assertEquals(listOf("Acme", "Rust"), library.candidates("a", CandidateSource.PAGE).map { it.value })
        library.store.collect("a", listOf("Acme", "Zig"))
        assertEquals(listOf("Acme", "Zig"), library.candidates("a", CandidateSource.PAGE).map { it.value })
        assertEquals(listOf("Acme", "Go"), library.names("a"))

        library.add("b")
        library.store.saveModelNames("b", listOf(ModelName("Acme", 0.99)))
        assertEquals(listOf("Acme"), library.keywords("a"))
        assertEquals(listOf("Zig"), library.candidates("a", CandidateSource.PAGE).map { it.value })
        assertEquals(listOf("Go"), library.names("a"))
        assertEquals("automatic keywords keep the updated time", listOf(1L, 1L), library.rows.values.map { it.updatedAt })
    }

    /** With the switch off a page tag is still promoted, and the model's row of that name must not outlive it. */
    @Test fun aPageTagTakesTheRowOfTheModelAlong() = runBlocking {
        val library = Library(modelOn = false)
        library.add("a", pageTags = listOf("Acme"))
        library.store.saveModelNames("a", listOf(ModelName("Acme", 0.8)))
        library.add("b", keywords = listOf("Acme"))
        library.store.promote(listOf("acme"))
        assertEquals(listOf("Acme"), library.keywords("a"))
        assertEquals(emptyList<EntityCandidateEntity>(), library.candidates.forBookmark("a"))
    }

    /** An alias can turn two names of the page into one; it has the higher percentage. */
    @Test fun aliasesAndTheSpellingOfTheLibraryApplyBeforeAnythingIsCompared() = runBlocking {
        val library = Library()
        library.aliases += EntityAliasEntity("jscript", "JScript", false, "javascript", "JavaScript", 1)
        library.add("a")
        library.store.saveModelNames("a", listOf(ModelName("javascript", 0.6), ModelName("JScript", 0.96)))
        assertEquals(listOf("JavaScript"), library.keywords("a"))
        assertEquals(emptyList<String>(), library.names("a"))
    }

    /** Spaces, dots, hyphens, and underscores alone have no key. */
    @Test fun aNameWithoutAKeyIsNeitherStoredNorPromotedNorRecorded() = runBlocking {
        val library = Library()
        for ((id, percentage) in listOf("a" to 0.8, "b" to 0.8, "c" to 0.99)) {
            library.add(id, inRun = true)
            assertNotNull(library.store.saveModelNames(id, listOf(ModelName("…", percentage))))
            assertEquals(emptyList<String>(), library.keywords(id) + library.names(id))
        }
        assertEquals(emptyList<KeywordRunAddition>(), library.tagging.additions)
    }

    /** Keywords from before the limit are never cut. */
    @Test fun aBookmarkAboveTheLimitOnlyGetsCandidates() = runBlocking {
        val library = Library()
        val keywords = List(12) { "Name $it" }
        library.add("a", keywords = keywords)
        library.store.saveModelNames("a", listOf(ModelName("Acme", 0.99)))
        assertEquals(keywords, library.keywords("a"))
        assertEquals(listOf("Acme"), library.names("a"))
    }

    @Test fun aRunRecordsWhatItAddedAnywhere() = runBlocking {
        val library = Library()
        library.add("outside", keywords = emptyList())
        library.store.saveModelNames("outside", listOf(ModelName("Acme", 0.8)))
        library.add("other")
        library.store.saveModelNames("other", listOf(ModelName("Rust", 0.99)))
        assertEquals(emptyList<KeywordRunAddition>(), library.tagging.additions)

        library.add("run", keywords = listOf("Kept"), inRun = true)
        library.store.saveModelNames("run", listOf(ModelName("Go", 0.99), ModelName("Acme", 0.75), ModelName("Kept", 0.99), ModelName("Zig", 0.8)))
        assertEquals(setOf(KeywordRunAddition("run", "go"), KeywordRunAddition("run", "acme"), KeywordRunAddition("outside", "acme")),
            library.tagging.additions.toSet())
    }
}
