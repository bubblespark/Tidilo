package me.bubblespark.tidilo.data

import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.db.EntityAliasEntity
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.data.db.TaggingSessionDao
import me.bubblespark.tidilo.parser.PreparedArticle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaggingReadinessTest {
    @Test
    fun readyOnlyForAicoreAndAvailable() {
        assertTrue(isTaggingAiReady(AiAnalysisMode.AICORE, FeatureStatus.AVAILABLE))
        assertFalse(isTaggingAiReady(AiAnalysisMode.DISABLE, FeatureStatus.AVAILABLE))
        assertFalse(isTaggingAiReady(AiAnalysisMode.AICORE, FeatureStatus.DOWNLOADABLE))
        assertFalse(isTaggingAiReady(AiAnalysisMode.AICORE, null))
    }

    @Test
    fun emptyAxis() {
        assertTrue(isEmptyAxis(null))
        assertTrue(isEmptyAxis(" "))
        assertTrue(isEmptyAxis("None"))
        assertFalse(isEmptyAxis("Tech"))
    }

    private class FakeDao(val ids: List<String>) : TaggingSessionDao {
        var queried = false
        override fun observeEligibleIds(showPrivate: Boolean, now: Long) = flowOf(ids).also { queried = true }
        override suspend fun eligible(showPrivate: Boolean, now: Long) = emptyList<SessionBookmarkRow>()
        override suspend fun entitiesByFrequency(showPrivate: Boolean) = emptyList<String>()
    }

    private fun repository(
        dao: TaggingSessionDao, skips: TaggingSkipStore, clock: () -> Long = { 1_000L }, ticks: Flow<Unit> = flowOf(Unit),
        aliases: List<EntityAliasEntity> = emptyList()
    ) = TaggingSessionRepository(dao, skips, bookmarks = unusedBookmarks(), aliases = { aliases }, clock = clock, clockTicks = ticks)

    // The count never touches BookmarkRepository.
    private fun unusedBookmarks(): BookmarkRepository = BookmarkRepository(fakeAppDatabase(), autoInitialize = false)

    @Test
    fun entryCountReReadsTheClockOnEachTick() = runBlocking {
        var now = 1_000L
        val seen = mutableListOf<Long>()
        val dao = object : TaggingSessionDao {
            override fun observeEligibleIds(showPrivate: Boolean, now: Long) = flowOf(listOf("a", "b")).also { seen += now }
            override suspend fun eligible(showPrivate: Boolean, now: Long) = emptyList<SessionBookmarkRow>()
            override suspend fun entitiesByFrequency(showPrivate: Boolean) = emptyList<String>()
        }
        val day = 86_400_000L
        val skips = TaggingSkipStore(mapOf("b" to 0L), null)
        val ticks = MutableSharedFlow<Unit>(replay = 1).apply { tryEmit(Unit) }
        val counts = mutableListOf<Int?>()
        val job = launch(Dispatchers.Unconfined) {
            repository(dao, skips, { now }, ticks)
                .observeEntryCount(flowOf(AiAnalysisMode.AICORE), flowOf(FeatureStatus.AVAILABLE), flowOf(false))
                .collect { counts += it }
        }
        assertEquals(listOf<Int?>(1), counts)
        now = 30 * day + 1 // the skip of "b" has expired
        ticks.emit(Unit)
        assertEquals(listOf<Int?>(1, 2), counts)
        assertEquals(listOf(1_000L, 30 * day + 1), seen)
        job.cancel()
    }

    @Test
    fun vocabularyLeavesOutPrivateOnlyEntitiesAndAliases() = runBlocking {
        val dao = object : TaggingSessionDao {
            override fun observeEligibleIds(showPrivate: Boolean, now: Long) = flowOf(emptyList<String>())
            override suspend fun eligible(showPrivate: Boolean, now: Long) = emptyList<SessionBookmarkRow>()
            override suspend fun entitiesByFrequency(showPrivate: Boolean) = if (showPrivate) listOf("Kotlin", "Secret") else listOf("Kotlin")
        }
        val repository = repository(dao, TaggingSkipStore(emptyMap(), null), aliases = listOf(
            EntityAliasEntity("kt", "KT", fromPrivateOnly = false, "kotlin", "Kotlin", 1L),
            EntityAliasEntity("hush", "Hush", fromPrivateOnly = true, "kotlin", "Kotlin", 1L),
            EntityAliasEntity("sec", "Sec", fromPrivateOnly = false, "secret", "Secret", 1L)
        ))
        suspend fun spellings(showPrivate: Boolean) = listOf("kt", "hush", "sec", "Secret").map { body ->
            repository.vocabulary(showPrivate)
                .spellingsIn(PreparedArticle("https://fixture.invalid/a", "", "", "", body, null, false)).singleOrNull()
        }
        assertEquals(listOf("Kotlin", null, null, null), spellings(showPrivate = false))
        assertEquals(listOf("Kotlin", "Kotlin", "Secret", "Secret"), spellings(showPrivate = true))
    }

    @Test
    fun entryCountIsNullWhenNotReady() = runBlocking {
        val dao = FakeDao(listOf("a"))
        val count = repository(dao, TaggingSkipStore(emptyMap(), null))
            .observeEntryCount(flowOf(AiAnalysisMode.AICORE), flowOf(FeatureStatus.DOWNLOADING), flowOf(true)).first()
        assertNull(count)
        assertFalse(dao.queried)
    }

    @Test
    fun entryCountSubtractsRecentSkips() = runBlocking {
        val skips = TaggingSkipStore(mapOf("b" to 900L), null)
        val count = repository(FakeDao(listOf("a", "b", "c")), skips)
            .observeEntryCount(MutableStateFlow(AiAnalysisMode.AICORE), flowOf(FeatureStatus.AVAILABLE), flowOf(false)).first()
        assertEquals(2, count)
    }

    @Test
    fun requestDiscoverRefreshRunsAndSwallowsFailure() = runBlocking {
        var calls = 0
        val scope = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined)
        val okRepo = TaggingSessionRepository(
            FakeDao(emptyList()), TaggingSkipStore(emptyMap(), null), unusedBookmarks(),
            aliases = { emptyList() }, refreshDiscover = { calls++ }, refreshScope = scope
        )
        okRepo.requestDiscoverRefresh()
        assertEquals(1, calls)

        val failingRepo = TaggingSessionRepository(
            FakeDao(emptyList()), TaggingSkipStore(emptyMap(), null), unusedBookmarks(),
            aliases = { emptyList() }, refreshDiscover = { calls++; error("recompute failed") }, refreshScope = scope
        )
        failingRepo.requestDiscoverRefresh()
        assertEquals(2, calls)
    }
}
