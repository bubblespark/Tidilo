package me.bubblespark.tidilo.data

import android.content.Context
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.data.db.TaggingSessionDao
import me.bubblespark.tidilo.ui.screens.library.Tag

internal const val VOCABULARY_SIZE = 30

/** AI Analysis is on and the last passive Prompt API check reported the model as available. */
internal fun isTaggingAiReady(mode: AiAnalysisMode, status: Int?): Boolean =
    mode == AiAnalysisMode.AICORE && status == FeatureStatus.AVAILABLE

/** A classification axis with no stored value. */
internal fun isEmptyAxis(value: String?): Boolean = value.isNullOrBlank() || value == Tag.DEFAULT_TAG

/** Eligibility, order, vocabulary, skips, and Accept for the foreground Tagging Session. */
internal class TaggingSessionRepository(
    private val dao: TaggingSessionDao,
    private val skips: TaggingSkipStore,
    private val bookmarks: BookmarkRepository,
    private val clock: () -> Long = System::currentTimeMillis
) {
    /** Eligible bookmarks while AI is ready, or null when it is not (the settings entry is then hidden). */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeEntryCount(aiMode: Flow<AiAnalysisMode>, status: Flow<Int?>, privateVisible: Flow<Boolean>): Flow<Int?> =
        combine(aiMode, status, privateVisible) { mode, code, visible -> visible.takeIf { isTaggingAiReady(mode, code) } }
            .distinctUntilChanged()
            .flatMapLatest { visible ->
                if (visible == null) flowOf(null)
                else combine(dao.observeEligibleIds(visible, clock()), skips.changes) { ids, _ ->
                    val skipped = skips.recent(clock())
                    ids.count { it !in skipped }
                }
            }
            .distinctUntilChanged()

    suspend fun queue(showPrivate: Boolean): List<SessionBookmarkRow> = withContext(Dispatchers.IO) {
        val skipped = skips.recent(clock())
        dao.eligible(showPrivate, clock()).filterNot { it.id in skipped }
    }

    suspend fun vocabulary(showPrivate: Boolean): List<String> =
        withContext(Dispatchers.IO) { dao.topEntities(showPrivate, VOCABULARY_SIZE) }

    fun skip(id: String) = skips.record(id, clock())

    /** False when the bookmark is gone. An entity-less Accept also records a skip so it does not return at once. */
    suspend fun accept(id: String, entities: List<String>, category: String?, subcategory: String?): Boolean {
        val written = bookmarks.acceptTaggingProposal(id, entities, category, subcategory)
        if (written && entities.isEmpty()) skip(id)
        return written
    }

    companion object {
        @Volatile
        private var instance: TaggingSessionRepository? = null

        fun getInstance(context: Context = TidiloApplication.instance): TaggingSessionRepository =
            instance ?: synchronized(this) {
                instance ?: TaggingSessionRepository(
                    AppDatabase.getInstance(context.applicationContext).taggingSessionDao(),
                    TaggingSkipStore.shared,
                    BookmarkRepository.getInstance(context)
                ).also { instance = it }
            }
    }
}
