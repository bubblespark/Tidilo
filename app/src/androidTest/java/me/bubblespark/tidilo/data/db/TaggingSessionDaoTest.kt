package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class TaggingSessionDaoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val day = 86_400_000L
    private val now = 1_000 * day

    private fun memory() = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private fun bookmark(
        id: String, entities: List<String> = emptyList(), isPrivate: Boolean = false,
        createdAt: Long = day, opened: Long? = null, rssFeedId: String? = null
    ) = BookmarkEntity(id, id, "https://fixture.invalid/$id", "", entities = entities, createdAt = createdAt,
        updatedAt = createdAt, isPrivate = isPrivate, lastInteractedAt = opened, rssFeedId = rssFeedId)

    private fun withDb(block: suspend (AppDatabase) -> Unit) = runBlocking {
        val db = memory()
        try { block(db) } finally { db.close() }
    }

    @Test fun eligibleExcludesEntitiesRssSuppressedAndHiddenPrivate() = withDb { db ->
        db.bookmarkDao().insertAll(listOf(
            bookmark("survivor"), bookmark("tagged", listOf("Kotlin")), bookmark("rss", rssFeedId = "feed"),
            bookmark("snoozed"), bookmark("never"), bookmark("private", isPrivate = true)
        ))
        db.discoverDao().upsertSuppression(RediscoverySuppressionEntity("snoozed", until = now + day, permanent = false))
        db.discoverDao().upsertSuppression(RediscoverySuppressionEntity("never", until = null, permanent = true))
        val dao = db.taggingSessionDao()
        assertEquals(listOf("survivor"), dao.eligible(showPrivate = false, now = now).map { it.id })
        assertEquals(setOf("survivor", "private"), dao.eligible(showPrivate = true, now = now).map { it.id }.toSet())
    }

    @Test fun expiredSnoozeIsEligibleAgain() = withDb { db ->
        db.bookmarkDao().insertAll(listOf(bookmark("snoozed")))
        db.discoverDao().upsertSuppression(RediscoverySuppressionEntity("snoozed", until = now - 1, permanent = false))
        assertEquals(listOf("snoozed"), db.taggingSessionDao().eligible(false, now).map { it.id })
    }

    @Test fun orderPutsNeverOpenedFirstThenOldest() = withDb { db ->
        db.bookmarkDao().insertAll(listOf(
            bookmark("opened-old", createdAt = day, opened = 5 * day),
            bookmark("new", createdAt = 3 * day),
            bookmark("old", createdAt = 2 * day),
            bookmark("opened-new", createdAt = 4 * day, opened = 6 * day)
        ))
        assertEquals(listOf("old", "new", "opened-old", "opened-new"), db.taggingSessionDao().eligible(false, now).map { it.id })
    }

    @Test fun countFollowsPrivateVisibility() = withDb { db ->
        db.bookmarkDao().insertAll(listOf(bookmark("a"), bookmark("p", isPrivate = true)))
        val dao = db.taggingSessionDao()
        assertEquals(1, dao.observeEligibleIds(showPrivate = false, now = now).first().size)
        assertEquals(2, dao.observeEligibleIds(showPrivate = true, now = now).first().size)
    }

    @Test fun vocabularyRanksByFrequency() = withDb { db ->
        db.bookmarkDao().insertAll(listOf(
            bookmark("a", listOf("Kotlin", "Android")), bookmark("b", listOf("Kotlin", "Rust")), bookmark("c", listOf("Kotlin", "Android"))
        ))
        val dao = db.taggingSessionDao()
        assertEquals(listOf("Kotlin", "Android", "Rust"), dao.topEntities(showPrivate = false, limit = 30))
        assertEquals(listOf("Kotlin", "Android"), dao.topEntities(showPrivate = false, limit = 2))
    }

    @Test fun vocabularyExcludesPrivateOnlyEntitiesWhenHidden() = withDb { db ->
        db.bookmarkDao().insertAll(listOf(
            bookmark("public", listOf("Shared")), bookmark("p", listOf("Secret", "Shared"), isPrivate = true)
        ))
        val dao = db.taggingSessionDao()
        assertEquals(listOf("Shared"), dao.topEntities(showPrivate = false, limit = 30))
        assertEquals(listOf("Shared", "Secret"), dao.topEntities(showPrivate = true, limit = 30))
    }
}
