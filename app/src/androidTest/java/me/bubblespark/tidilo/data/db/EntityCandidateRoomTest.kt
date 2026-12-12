package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.EntityCandidateStore
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.service.ProposedKeyword
import me.bubblespark.tidilo.service.TaggingResult
import me.bubblespark.tidilo.ui.screens.library.reviewOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityCandidateRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun row(id: String, vararg entities: String, isPrivate: Boolean = false) = BookmarkEntity(
        id, id, "https://example.com/$id", "Description", entities = entities.toList(),
        createdAt = 1, updatedAt = 1, isPrivate = isPrivate
    )

    private fun withDatabase(vararg rows: BookmarkEntity, block: suspend (AppDatabase, EntityCandidateStore) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.bookmarkDao().insertAll(rows.toList())
            block(db, EntityCandidateStore(db, clock = { 50 }))
        } finally { db.close() }
    }

    private suspend fun AppDatabase.collect(store: EntityCandidateStore, id: String, vararg tags: String) =
        withTransaction { store.collect(id, tags.toList()) }

    private suspend fun AppDatabase.candidates(id: String) = entityCandidateDao().forBookmark(id).map { it.value }
    private suspend fun AppDatabase.entities(id: String) = bookmarkDao().getBookmarkById(id)!!.entities

    @Test fun collectReplacesRowsAndSkipsOwnEntities() = withDatabase(row("a", "Kotlin")) { db, store ->
        db.collect(store, "a", "Rust", "Go")
        db.collect(store, "a", "kotlin", "Zig", "zig")
        assertEquals(listOf("Zig"), db.candidates("a"))
        assertEquals(listOf("Kotlin"), db.entities("a"))
    }

    @Test fun secondBookmarkPromotesBothAndDeletesRows() = withDatabase(row("a"), row("b")) { db, store ->
        db.collect(store, "a", "Kotlin", "Rust")
        assertEquals(emptyList<String>(), db.entities("a"))
        db.collect(store, "b", "KOTLIN")
        assertEquals(listOf("Kotlin"), db.entities("a"))
        assertEquals(listOf("Kotlin"), db.entities("b"))
        assertEquals(listOf("Rust"), db.candidates("a"))
        assertEquals(emptyList<String>(), db.candidates("b"))
        assertEquals(50L, db.bookmarkDao().getBookmarkById("a")!!.updatedAt)
    }

    @Test fun pageTagTheCollectingBookmarkOwnsStillPromotesOtherHolders() = withDatabase(row("a"), row("b", "Kotlin")) { db, store ->
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("a", 0, "kotlin")))
        db.collect(store, "b", "Kotlin")
        assertEquals(listOf("Kotlin"), db.entities("a"))
        assertEquals(emptyList<String>(), db.candidates("a"))
        assertEquals(emptyList<String>(), db.candidates("b"))
    }

    @Test fun matchingExistingEntityPromotesOnCollect() = withDatabase(row("a", "Android"), row("b")) { db, store ->
        db.collect(store, "b", "android")
        assertEquals(listOf("Android"), db.entities("b"))
        assertEquals(emptyList<String>(), db.candidates("b"))
    }

    @Test fun aiApplyStoresPageTagsWithoutPromotingThemOntoItsBookmark() =
        withDatabase(row("a", "Kotlin"), row("b", "Rust"), row("c")) { db, _ ->
            db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("c", 0, "Rust")))
            assertTrue(BookmarkRepository(db, autoInitialize = false).applyAiProposal("a", description = "New", pageTags = listOf("Rust")))
            assertEquals(listOf("Kotlin"), db.entities("a"))
            assertEquals(listOf("Rust"), db.candidates("a"))
            assertEquals(listOf("Rust"), db.entities("c"))
        }

    @Test fun aKeywordTurnedOffDuringReviewIsNotPromotedAgain() =
        withDatabase(row("a", "Kotlin"), row("b", "Kotlin")) { db, store ->
            assertTrue(BookmarkRepository(db, autoInitialize = false).applyAiProposal("a", entities = emptyList(),
                pageTags = listOf("Kotlin", "Rust"), declined = listOf("Kotlin")))
            assertEquals(listOf("Rust"), db.candidates("a"))
            store.promoteMatchingEntities()
            assertEquals(emptyList<String>(), db.entities("a"))
        }

    @Test fun aProposalTurnedOnAndOffAgainIsNotPromoted() =
        withDatabase(row("a", *Array(10) { "E$it" }), row("b", "Rust")) { db, store ->
            val current = Tag("Tool", "Tech", List(10) { "E$it" })
            val review = reviewOf(TaggingResult(null, null, null, listOf(ProposedKeyword("Rust", inText = true))), current)
                .toggleKeyword("E9").toggleKeyword("Rust").toggleKeyword("Rust")
            assertTrue(BookmarkRepository(db, autoInitialize = false).applyAiProposal("a", entities = review.entities, added = review.added,
                pageTags = listOf("Rust", "Go"), declined = review.declined))
            assertEquals(listOf("Go"), db.candidates("a"))
            store.promoteMatchingEntities()
            assertEquals(List(9) { "E$it" }, db.entities("a"))
        }

    @Test fun privateOnlyEvidenceNeverPromotesNonPrivate() =
        withDatabase(row("public"), row("hidden", isPrivate = true), row("hiddenEntity", "Swift", isPrivate = true)) { db, store ->
            db.collect(store, "public", "Kotlin", "Swift")
            db.collect(store, "hidden", "Kotlin")
            assertEquals(listOf("Kotlin"), db.entities("hidden"))
            assertEquals(emptyList<String>(), db.entities("public"))
            assertEquals(listOf("Kotlin", "Swift"), db.candidates("public"))
        }

    @Test fun limitSkippedRowStays() =
        withDatabase(row("full", *Array(10) { "E$it" }), row("b", "Kotlin")) { db, store ->
            db.collect(store, "full", "Kotlin")
            assertEquals(10, db.entities("full").size)
            assertEquals(listOf("Kotlin"), db.candidates("full"))
        }

    @Test fun oneOffCandidateIsInvisibleToEntitySurfaces() = withDatabase(row("a")) { db, store ->
        db.collect(store, "a", "Kotlin")
        val dao = db.bookmarkDao()
        assertTrue(dao.tagCounts(BookmarkQueries.tags(emptySet(), true, TagKind.ENTITY)).first().isEmpty())
        assertEquals(0, dao.observeCount(BookmarkQueries.count("#Kotlin", true)).first())
        assertTrue(db.discoverDao().entityRefs().isEmpty())
    }

    @Test fun trashPurgeAndExpiryRemoveCandidatesAndRestoreDoesNotRecreate() =
        withDatabase(row("trashed"), row("expired")) { db, store ->
            db.collect(store, "trashed", "Kotlin")
            db.collect(store, "expired", "Rust")
            val repository = BookmarkRepository(db, autoInitialize = false)
            assertTrue(repository.moveToTrash("trashed"))
            assertEquals(emptyList<String>(), db.candidates("trashed"))
            repository.restoreFromTrash("trashed")
            assertEquals(emptyList<String>(), db.candidates("trashed"))
            db.bookmarkDao().deleteById("expired")
            assertEquals(emptyList<String>(), db.candidates("expired"))
        }

    @Test fun adoptingInTheTagEditorDeletesOnlyTheAdoptedRow() = withDatabase(row("a")) { db, store ->
        db.collect(store, "a", "Kotlin", "Rust")
        BookmarkRepository(db, autoInitialize = false).updateBookmarkTags("a", Tag(null, null, listOf("kotlin")), false)
        assertEquals(listOf("Rust"), db.candidates("a"))
    }

    @Test fun dailyPassPromotesCandidatesMatchingLaterEntities() =
        withDatabase(row("a"), row("hidden", isPrivate = true), row("b"), row("hiddenEntity", isPrivate = true)) { db, store ->
            db.collect(store, "a", "Kotlin", "Swift")
            val repository = BookmarkRepository(db, autoInitialize = false)
            repository.updateBookmarkTags("b", Tag(null, null, listOf("Kotlin")), false)
            repository.updateBookmarkTags("hiddenEntity", Tag(null, null, listOf("Swift")), true)
            assertEquals(listOf("Kotlin", "Swift"), db.candidates("a"))
            db.withTransaction { store.promoteMatchingEntities() }
            assertEquals(listOf("Kotlin"), db.entities("a"))
            assertEquals(listOf("Swift"), db.candidates("a"))
        }

    @Test fun preExistingGenericCandidatesAreNotPromotedOrOfferedAndStoredEntitiesStay() =
        withDatabase(row("a"), row("b", "engineering", "Kotlin")) { db, store ->
            db.entityCandidateDao().insertAll(
                listOf(
                    EntityCandidateEntity("a", 0, "engineering"),
                    EntityCandidateEntity("a", 1, "Kotlin")
                )
            )
            db.withTransaction { store.promoteMatchingEntities() }
            assertEquals(listOf("Kotlin"), db.entities("a"))
            assertEquals(listOf("engineering", "Kotlin"), db.entities("b"))
            val repository = BookmarkRepository(db, autoInitialize = false)
            assertEquals(emptyList<String>(), repository.entityCandidates("a").first())
        }
}
