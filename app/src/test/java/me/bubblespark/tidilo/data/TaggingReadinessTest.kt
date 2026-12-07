package me.bubblespark.tidilo.data

import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.flow.MutableStateFlow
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

    private fun repository(dao: TaggingSessionDao, skips: TaggingSkipStore) =
        TaggingSessionRepository(dao, skips, bookmarks = unusedBookmarks(), clock = { 1_000L })

    // The count never touches BookmarkRepository.
    private fun unusedBookmarks(): BookmarkRepository = BookmarkRepository(fakeAppDatabase(), autoInitialize = false)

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
