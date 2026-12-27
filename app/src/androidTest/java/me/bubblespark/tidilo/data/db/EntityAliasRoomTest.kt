package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.EntityCandidateStore
import me.bubblespark.tidilo.data.TrashMutationResult
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every entity write path resolves an aliased spelling to its target. */
class EntityAliasRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun row(id: String, vararg entities: String, isPrivate: Boolean = false) = BookmarkEntity(
        id, id, "https://example.com/$id", "Description", entities = entities.toList(),
        createdAt = 1, updatedAt = 1, isPrivate = isPrivate
    )

    private fun withAlias(vararg rows: BookmarkEntity, block: suspend (AppDatabase) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.bookmarkDao().insertAll(rows.toList())
            db.entityMergeDao().upsertAlias(EntityAliasEntity("コトリン", "コトリン", false, "kotlin", "Kotlin", 1))
            block(db)
        } finally { db.close() }
    }

    private suspend fun AppDatabase.entities(id: String) = bookmarkDao().getBookmarkById(id)!!.entities

    @Test fun everyWritePathResolvesTheAlias() = withAlias(row("holder", "Kotlin"), row("ai"), row("dialog")) { db ->
        val dao = db.bookmarkDao()
        dao.insertOrUpdate(row("single", "コトリン", "Android"))
        assertEquals(listOf("Kotlin", "Android"), db.entities("single"))
        dao.insertAll(listOf(row("rss", "コトリン")))
        assertEquals(listOf("Kotlin"), db.entities("rss"))
        dao.updateDescriptionAndTag("ai", null, Tag(null, null, listOf("コトリン", "kotlin")), 2)
        assertEquals(listOf("Kotlin"), db.entities("ai"))
        dao.updateTagAndPrivate("dialog", null, null, listOf("コトリン"), false, 2)
        assertEquals(listOf("Kotlin"), db.entities("dialog"))
        assertEquals(mapOf("コトリン" to "Kotlin"), dao.findCanonicalEntitySpellings(listOf("コトリン")))
    }

    @Test fun storedTargetSpellingAppliesWhenNoBookmarkHoldsIt() = withAlias(row("a")) { db ->
        db.bookmarkDao().updateTagAndPrivate("a", null, null, listOf("コトリン"), false, 2)
        assertEquals(listOf("Kotlin"), db.entities("a"))
    }

    @Test fun targetHeldOnlyByPrivateBookmarkStillResolves() = withAlias(row("hidden", "KOTLIN", isPrivate = true), row("a")) { db ->
        db.bookmarkDao().updateTagAndPrivate("a", null, null, listOf("コトリン"), false, 2)
        assertEquals(listOf("KOTLIN"), db.entities("a"))
    }

    @Test fun pageTagsAreStoredAsTheTarget() = withAlias(row("holder", "Kotlin"), row("a")) { db ->
        db.withTransaction { EntityCandidateStore(db, modelOn = false).collect("a", listOf("コトリン")) }
        // The target is already an entity elsewhere, so the resolved candidate is promoted at once.
        assertEquals(listOf("Kotlin"), db.entities("a"))
        assertEquals(emptyList<EntityCandidateEntity>(), db.entityCandidateDao().forBookmark("a"))
    }

    @Test fun replaceEntitySpellingsKeepsToValueInStep() = withAlias(row("holder", "Kotlin")) { db ->
        db.bookmarkDao().replaceEntitySpellings(mapOf("kotlin" to "KOTLIN"), 3)
        assertEquals("KOTLIN", db.entityMergeDao().allAliases().single().toValue)
    }

    @Test fun trashRestoreResolvesAlias() = withAlias(row("holder", "Kotlin")) { db ->
        db.trashDao().insert(TrashedBookmarkEntity("t", "T", "https://example.com/t", "", entities = listOf("コトリン"),
            createdAt = 1, updatedAt = 1, note = "", isPrivate = false, trashedAt = 2))
        assertEquals(TrashMutationResult.Restored, BookmarkRepository(db, autoInitialize = false).restoreFromTrash("t"))
        assertEquals(listOf("Kotlin"), db.entities("t"))
    }

    @Test fun aiApplyAndTaggingAcceptDeleteTargetCandidate() = withAlias(row("holder", "Kotlin"), row("ai"), row("session")) { db ->
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("ai", 0, "kotlin"), EntityCandidateEntity("session", 0, "kotlin")))
        val repository = BookmarkRepository(db, autoInitialize = false)
        repository.applyAiProposal("ai", entities = listOf("コトリン"))
        assertEquals(listOf("Kotlin"), repository.acceptTaggingProposal("session", listOf("コトリン"), null, null))
        assertEquals(listOf("Kotlin"), db.entities("ai"))
        assertEquals(listOf("Kotlin"), db.entities("session"))
        assertEquals(emptyList<EntityCandidateEntity>(), db.entityCandidateDao().forBookmark("ai"))
        assertEquals(emptyList<EntityCandidateEntity>(), db.entityCandidateDao().forBookmark("session"))
    }

    @Test fun tagEditAliasedSpellingDeletesTargetCandidate() = withAlias(row("holder", "Kotlin"), row("a")) { db ->
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("a", 0, "kotlin")))
        BookmarkRepository(db, autoInitialize = false).updateBookmarkTags("a", Tag(null, null, listOf("コトリン")), false)
        assertEquals(listOf("Kotlin"), db.entities("a"))
        assertEquals(emptyList<EntityCandidateEntity>(), db.entityCandidateDao().forBookmark("a"))
    }
}
