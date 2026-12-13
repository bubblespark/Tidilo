package me.bubblespark.tidilo.data

import android.content.Context
import android.util.Log
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.EntityAliasEntity
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.data.db.TaggingSessionDao
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.data.discover.minuteTicks
import me.bubblespark.tidilo.ui.screens.library.Tag

/** AI Analysis is on and the last passive Prompt API check reported the model as available. */
internal fun isTaggingAiReady(mode: AiAnalysisMode, status: Int?): Boolean =
    mode == AiAnalysisMode.AICORE && status == FeatureStatus.AVAILABLE

/** A classification axis with no stored value. */
internal fun isEmptyAxis(value: String?): Boolean = value.isNullOrBlank() || value == Tag.DEFAULT_TAG

/** Eligibility, order, vocabulary, skips, Accept, and Discover refresh for the foreground Tagging Session. */
internal class TaggingSessionRepository(
    private val dao: TaggingSessionDao,
    private val skips: TaggingSkipStore,
    private val bookmarks: BookmarkRepository,
    private val aliases: suspend () -> List<EntityAliasEntity>,
    private val markDiscoverStale: suspend () -> Unit = {},
    private val refreshDiscover: suspend () -> Unit = {},
    private val refreshScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
    private val clockTicks: Flow<Unit> = minuteTicks()
) {
    /**
     * Eligible bookmarks while AI is ready, or null when it is not (the settings entry is then hidden).
     * The tick re-reads the clock so Discover snoozes and skips that expire while observed are counted again.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeEntryCount(aiMode: Flow<AiAnalysisMode>, status: Flow<Int?>, privateVisible: Flow<Boolean>): Flow<Int?> =
        combine(aiMode, status, privateVisible) { mode, code, visible -> visible.takeIf { isTaggingAiReady(mode, code) } }
            .distinctUntilChanged()
            .flatMapLatest { visible ->
                if (visible == null) flowOf(null)
                else combine(clockTicks, skips.changes) { _, _ -> clock() }.flatMapLatest { now ->
                    dao.observeEligibleIds(visible, now).map { ids ->
                        val skipped = skips.recent(now)
                        ids.count { it !in skipped }
                    }
                }
            }
            .distinctUntilChanged()

    suspend fun queue(showPrivate: Boolean): List<SessionBookmarkRow> = withContext(Dispatchers.IO) {
        val skipped = skips.recent(clock())
        dao.eligible(showPrivate, clock()).filterNot { it.id in skipped }
    }

    /** Entities and aliases that exist only on Private bookmarks are left out while Private content is hidden. */
    suspend fun vocabulary(showPrivate: Boolean): SessionVocabulary = withContext(Dispatchers.IO) {
        SessionVocabulary(
            dao.entitiesByFrequency(showPrivate),
            aliases().filter { showPrivate || !it.fromPrivateOnly }.associate { it.fromKey to it.toKey }
        )
    }

    fun skip(id: String) = skips.record(id, clock())

    /** Stored canonicalized entities, or null when the bookmark is gone. Marks Discover stale and skips entity-less Accepts. */
    suspend fun accept(id: String, entities: List<String>, category: String?, subcategory: String?): List<String>? =
        // One non-cancellable unit, so a committed write persists the Discover stale mark (surviving process death) and entity-less writes get a skip.
        withContext(NonCancellable) {
            bookmarks.acceptTaggingProposal(id, entities, category, subcategory)?.also { stored ->
                if (stored.isEmpty()) skip(id)
                try {
                    markDiscoverStale()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val _ = runCatching { Log.w(TAG, "Failed to mark Discover stale after tagging accept", e) }
                }
            }
        }

    /** Marks Discover stale and recomputes once on [refreshScope]; a failure keeps the stale mark for the next refresh. */
    fun requestDiscoverRefresh() {
        refreshScope.launch {
            try {
                refreshDiscover()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val _ = runCatching { Log.w(TAG, "Discover recompute failed; the stale mark retries it on the next refresh", e) }
            }
        }
    }

    companion object {
        private const val TAG = "TaggingSessionRepository"

        @Volatile
        private var instance: TaggingSessionRepository? = null

        fun getInstance(context: Context = TidiloApplication.instance): TaggingSessionRepository =
            instance ?: synchronized(this) {
                instance ?: AppDatabase.getInstance(context.applicationContext).let { database ->
                    val discover = DiscoverRepository.getInstance(context.applicationContext)
                    TaggingSessionRepository(
                        database.taggingSessionDao(),
                        TaggingSkipStore.shared,
                        BookmarkRepository.getInstance(context),
                        database.entityMergeDao()::allAliases,
                        markDiscoverStale = discover::markStale,
                        refreshDiscover = discover::markStaleAndRecompute
                    )
                }.also { instance = it }
            }
    }
}
