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
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.data.db.TaggingSessionDao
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
        override suspend fun topEntities(showPrivate: Boolean, limit: Int) = emptyList<String>()
    }

    private fun repository(
        dao: TaggingSessionDao, skips: TaggingSkipStore, clock: () -> Long = { 1_000L }, ticks: Flow<Unit> = flowOf(Unit)
    ) = TaggingSessionRepository(dao, skips, bookmarks = unusedBookmarks(), clock = clock, clockTicks = ticks)

    // The count never touches BookmarkRepository.
    private fun unusedBookmarks(): BookmarkRepository = BookmarkRepository(fakeAppDatabase(), autoInitialize = false)

    @Test
    fun entryCountReReadsTheClockOnEachTick() = runBlocking {
        var now = 1_000L
        val seen = mutableListOf<Long>()
        val dao = object : TaggingSessionDao {
            override fun observeEligibleIds(showPrivate: Boolean, now: Long) = flowOf(listOf("a", "b")).also { seen += now }
            override suspend fun eligible(showPrivate: Boolean, now: Long) = emptyList<SessionBookmarkRow>()
            override suspend fun topEntities(showPrivate: Boolean, limit: Int) = emptyList<String>()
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
}
