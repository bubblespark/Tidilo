package me.bubblespark.tidilo.ui.screens.tagging

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.KEY_USE_PREFIX_CACHING
import me.bubblespark.tidilo.data.SessionVocabulary
import me.bubblespark.tidilo.data.TAGGING_PREFS_NAME
import me.bubblespark.tidilo.data.TaggingSessionRepository
import me.bubblespark.tidilo.data.bodyLead
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.data.selectPageTags
import me.bubblespark.tidilo.parser.ArticleAccessBlocked
import me.bubblespark.tidilo.parser.ArticleHttpFailure
import me.bubblespark.tidilo.parser.DirectArticleNetwork
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.parser.WebArticleExtractor
import me.bubblespark.tidilo.service.InferenceOutcome
import me.bubblespark.tidilo.service.SessionModel
import me.bubblespark.tidilo.service.buildTaggingPrompt
import me.bubblespark.tidilo.service.dropUngroundedPromptExamples
import me.bubblespark.tidilo.service.openSessionModel
import me.bubblespark.tidilo.ui.components.AxisChoice
import me.bubblespark.tidilo.ui.components.TagChip
import me.bubblespark.tidilo.ui.components.axisChoice
import me.bubblespark.tidilo.ui.components.toggled

internal const val SESSION_LIMIT = 10
internal const val MAX_CONSECUTIVE_FAILURES = 3

internal data class SessionStart(val model: SessionModel, val queue: List<SessionBookmarkRow>, val vocabulary: SessionVocabulary)

/** Everything a Tagging Session reads and writes, behind one seam so the ViewModel is JVM-testable. */
internal interface TaggingSessionSource {
    /** Opens the model and reads the queue and vocabulary; null when AI cannot run. */
    suspend fun start(): SessionStart?
    suspend fun fetch(url: String): WebArticle
    /** Stored canonicalized entities, or null when the bookmark no longer exists. */
    suspend fun accept(id: String, entities: List<String>, category: String?, subcategory: String?): List<String>?
    fun skip(id: String)
    /** Marks Discover stale and recomputes once outside the ViewModel lifecycle. */
    fun requestDiscoverRefresh() {}
}

enum class CardFailure { HTTP, OFFLINE, BLOCKED, EXTRACTION, AI_BUSY, AI_FAILED }

@Immutable
sealed interface SessionCard {
    val bookmark: SessionBookmarkRow

    data class Loading(override val bookmark: SessionBookmarkRow) : SessionCard
    data class Ready(
        override val bookmark: SessionBookmarkRow,
        /** The page's description, else a lead from its body; shown so the user can judge the proposal. */
        val excerpt: String,
        val chips: List<TagChip>,
        val category: AxisChoice?,
        val subcategory: AxisChoice?,
        val parsed: Boolean
    ) : SessionCard {
        val hasSelection: Boolean
            get() = chips.any { it.selected } || category?.selected == true || subcategory?.selected == true
    }
    data class Failed(override val bookmark: SessionBookmarkRow, val reason: CardFailure) : SessionCard
    /** Waiting for the foreground; inference restarts on the next start or [TaggingSessionViewModel.resume]. */
    data class Paused(override val bookmark: SessionBookmarkRow) : SessionCard
}

/** Distinct stored keywords and bookmarks tagged in the current session. */
data class SessionSummary(
    val bookmarksTagged: Int = 0,
    val keywords: List<String> = emptyList()
)

@Immutable
sealed interface SessionEnd {
    data class Completed(val reviewed: Int, val remaining: Int = 0) : SessionEnd {
        val nextBatch: Int get() = minOf(SESSION_LIMIT, remaining.coerceAtLeast(0))
    }
    /** The queue ran out; [hadFailures] when some bookmarks could not be read and still need keywords. */
    data class NothingLeft(val reviewed: Int, val hadFailures: Boolean = false) : SessionEnd
    data class TooManyFailures(val reviewed: Int) : SessionEnd
    data class Quota(val reviewed: Int, val resumeAt: Instant) : SessionEnd
    data object Unavailable : SessionEnd
}

/** [total] = `min(SESSION_LIMIT, reviewed + cards left in the queue)`, so it never promises more than remain. */
@Immutable
data class TaggingSessionUiState(
    val starting: Boolean = true,
    val reviewed: Int = 0,
    val total: Int = 0,
    val card: SessionCard? = null,
    val committing: Boolean = false,
    val finished: SessionEnd? = null,
    val summary: SessionSummary = SessionSummary()
)

/**
 * Foreground Tagging Session (§ docs/aicore.md): reviews up to [SESSION_LIMIT] bookmarks one card at a time.
 * Inference runs only while [setForeground] is true; the next page is prefetched while a card is reviewed.
 */
class TaggingSessionViewModel internal constructor(
    private val source: TaggingSessionSource,
    coroutineScope: CoroutineScope? = null,
    private val matchDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {
    constructor() : this(ProductionTaggingSessionSource(TidiloApplication.instance))

    private val scope = coroutineScope ?: viewModelScope
    private val _state = MutableStateFlow(TaggingSessionUiState())
    val state: StateFlow<TaggingSessionUiState> = _state.asStateFlow()
    private val _saveFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Accept could not be written; the card stays so the user can retry. */
    val saveFailures: SharedFlow<Unit> = _saveFailures.asSharedFlow()

    private var foreground = false
    private var session: SessionStart? = null
    private var startJob: Job? = null
    private var work: Job? = null
    private var prefetch: Pair<String, Deferred<Result<WebArticle>>>? = null
    private var position = 0
    private var consecutiveFailures = 0
    private var anyFailure = false
    private var dirty = false
    private var left = false
    private var acceptInFlight = false
    private val addedKeywords = LinkedHashMap<String, String>()
    /** Bookmarks that failed on this screen stay out of continued batches; leaving the screen resets them. */
    private val failedIds = mutableSetOf<String>()

    fun setForeground(value: Boolean) {
        foreground = value
        if (_state.value.finished != null) return
        if (value) {
            if (session == null) start() else resumeCard()
        } else {
            startJob?.cancel()
            work?.cancel()
            dropPrefetch()
            _state.update { state -> state.copy(card = (state.card as? SessionCard.Loading)?.let { SessionCard.Paused(it.bookmark) } ?: state.card) }
        }
    }

    fun resume() {
        if (foreground && _state.value.card is SessionCard.Paused) runCard()
    }

    fun toggleChip(value: String) = updateReady { it.copy(chips = it.chips.toggled(value)) }

    fun toggleCategory() = updateReady { it.copy(category = it.category?.toggled()) }

    fun toggleSubcategory() = updateReady { it.copy(subcategory = it.subcategory?.toggled()) }

    fun accept() {
        val current = _state.value
        val card = current.card as? SessionCard.Ready ?: return
        if (current.committing || !card.hasSelection) return
        _state.update { it.copy(committing = true) }
        acceptInFlight = true
        scope.launch {
            val stored = try {
                withContext(NonCancellable) {
                    try {
                        source.accept(
                            card.bookmark.id,
                            card.chips.filter { it.selected }.map { it.value },
                            card.category?.takeIf { it.selected }?.value,
                            card.subcategory?.takeIf { it.selected }?.value
                        ).also { result -> if (result != null) dirty = true }
                    } finally {
                        acceptInFlight = false
                        if (left) flushDiscoverRefresh()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _state.update { it.copy(committing = false) }
                _saveFailures.tryEmit(Unit)
                return@launch
            }
            _state.update { state ->
                if (stored == null) state.copy(committing = false)
                else {
                    val nextSummary = if (stored.isEmpty()) state.summary else {
                        stored.forEach { keyword -> addedKeywords.putIfAbsent(entitySkeletonKey(keyword), keyword) }
                        SessionSummary(state.summary.bookmarksTagged + 1, addedKeywords.values.toList())
                    }
                    state.copy(committing = false, reviewed = state.reviewed + 1, summary = nextSummary)
                }
            }
            showCard(position + 1)
        }
    }

    fun skip() {
        val current = _state.value
        val card = current.card as? SessionCard.Ready ?: return
        if (current.committing) return
        source.skip(card.bookmark.id)
        _state.update { it.copy(reviewed = it.reviewed + 1) }
        showCard(position + 1)
    }

    /** Leaves a failed card; it does not count as reviewed. */
    fun next() {
        if (_state.value.card is SessionCard.Failed) showCard(position + 1)
    }

    /** Starts a fresh batch without leaving the screen; allowed only after a completed batch with remaining bookmarks. */
    fun continueSession() {
        val completed = _state.value.finished as? SessionEnd.Completed ?: return
        if (completed.nextBatch <= 0) return
        work?.cancel()
        dropPrefetch()
        session?.model?.close()
        session = null
        position = 0
        consecutiveFailures = 0
        anyFailure = false
        dirty = false
        addedKeywords.clear()
        _state.value = TaggingSessionUiState(starting = true)
        if (foreground) start()
    }

    /** Refreshes Discover once if this session stored any change and has not flushed yet. */
    fun onLeave() {
        left = true
        if (!acceptInFlight) flushDiscoverRefresh()
    }

    private fun start() {
        if (startJob?.isActive == true) return
        _state.update { it.copy(starting = true) }
        startJob = scope.launch {
            val started = try {
                source.start()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (started == null) {
                finish(SessionEnd.Unavailable)
                return@launch
            }
            session = started.copy(queue = started.queue.filterNot { it.id in failedIds })
            _state.update { it.copy(starting = false) }
            showCard(0)
        }
    }

    private fun showCard(index: Int) {
        val queue = session?.queue ?: return
        val reviewed = _state.value.reviewed
        when {
            reviewed >= SESSION_LIMIT -> return finish(SessionEnd.Completed(reviewed, (queue.size - index).coerceAtLeast(0)))
            index >= queue.size -> return finish(SessionEnd.NothingLeft(reviewed, anyFailure))
        }
        position = index
        _state.update { it.copy(total = minOf(SESSION_LIMIT, reviewed + queue.size - index)) }
        runCard()
    }

    private fun resumeCard() {
        when (_state.value.card) {
            is SessionCard.Paused, is SessionCard.Loading -> runCard()
            is SessionCard.Ready -> startPrefetch()
            else -> Unit
        }
    }

    private fun runCard() {
        val active = session ?: return
        val bookmark = active.queue[position]
        work?.cancel()
        if (!foreground) {
            _state.update { it.copy(card = SessionCard.Paused(bookmark)) }
            return
        }
        _state.update { it.copy(card = SessionCard.Loading(bookmark)) }
        work = scope.launch {
            val page = try {
                takePrefetch(bookmark.id)?.getOrThrow() ?: source.fetch(bookmark.url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@launch fail(bookmark, failureOf(e))
            }
            val spellings = withContext(matchDispatcher) { active.vocabulary.spellingsIn(page.article) }
            val prompt = buildTaggingPrompt(spellings, page.article, active.model.features.structuredOutput)
            when (val outcome = active.model.propose(prompt)) {
                is InferenceOutcome.Proposed -> {
                    consecutiveFailures = 0
                    val grounded = withContext(matchDispatcher) { active.vocabulary.keysIn(page.article, outcome.proposal.entities) }
                    _state.update { it.copy(card = readyCard(bookmark, page, outcome, grounded)) }
                    startPrefetch()
                }
                InferenceOutcome.Paused -> _state.update { it.copy(card = SessionCard.Paused(bookmark)) }
                is InferenceOutcome.Quota -> finish(SessionEnd.Quota(_state.value.reviewed, outcome.resumeAt))
                InferenceOutcome.Unavailable -> finish(SessionEnd.Unavailable)
                is InferenceOutcome.Failed ->
                    fail(bookmark, if (outcome.errorCode == ErrorCode.BUSY) CardFailure.AI_BUSY else CardFailure.AI_FAILED)
            }
        }
    }

    private fun fail(bookmark: SessionBookmarkRow, reason: CardFailure) {
        failedIds += bookmark.id
        anyFailure = true
        consecutiveFailures++
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) finish(SessionEnd.TooManyFailures(_state.value.reviewed))
        else _state.update { it.copy(card = SessionCard.Failed(bookmark, reason)) }
    }

    private fun startPrefetch() {
        val queue = session?.queue ?: return
        val next = queue.getOrNull(position + 1) ?: return
        if (!foreground || prefetch != null || _state.value.reviewed + 1 >= SESSION_LIMIT) return
        prefetch = next.id to scope.async {
            try {
                Result.success(source.fetch(next.url))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private suspend fun takePrefetch(id: String): Result<WebArticle>? {
        val (prefetchedId, deferred) = prefetch ?: return null
        prefetch = null
        if (prefetchedId != id) return null.also { deferred.cancel() }
        return try {
            deferred.await()
        } catch (e: CancellationException) {
            deferred.cancel()
            throw e
        }
    }

    private fun dropPrefetch() {
        prefetch?.second?.cancel()
        prefetch = null
    }

    private fun finish(end: SessionEnd) {
        work?.cancel()
        dropPrefetch()
        session?.model?.close()
        session = null
        flushDiscoverRefresh()
        _state.update { it.copy(starting = false, card = null, committing = false, finished = end) }
    }

    private fun flushDiscoverRefresh() {
        if (!dirty) return
        dirty = false
        source.requestDiscoverRefresh()
    }

    /** Selection is frozen while Accept writes the snapshot it took; it unfreezes if the write fails. */
    private fun updateReady(transform: (SessionCard.Ready) -> SessionCard.Ready) =
        _state.update { state ->
            if (state.committing) state
            else (state.card as? SessionCard.Ready)?.let { state.copy(card = transform(it)) } ?: state
        }

    override fun onCleared() {
        onLeave()
        session?.model?.close()
        session = null
    }
}

/**
 * Model entities whose key is in [grounded] (found in the page) start selected; other model entities and page tags
 * new to the list start unselected. An axis matching the stored value is not offered.
 */
internal fun readyCard(
    bookmark: SessionBookmarkRow, page: WebArticle, outcome: InferenceOutcome.Proposed, grounded: Set<String>
): SessionCard.Ready {
    val proposal = outcome.proposal
    val entities = dropUngroundedPromptExamples(proposal.entities, grounded)
    val keys = entities.mapTo(mutableSetOf(), ::entitySkeletonKey)
    val chips = entities.map { TagChip(it, fromPage = false, selected = entitySkeletonKey(it) in grounded) } +
        selectPageTags(page.pageTagSources).filter { keys.add(entitySkeletonKey(it)) }
            .map { TagChip(it, fromPage = true, selected = false) }
    val excerpt = page.article.description.ifBlank { bodyLead(page.article.bodySnippet) }
    return SessionCard.Ready(bookmark, excerpt, chips, axisChoice(proposal.category, bookmark.category),
        axisChoice(proposal.subcategory, bookmark.subcategory), outcome.parsed)
}

internal fun failureOf(error: Exception): CardFailure = when (error) {
    is ArticleAccessBlocked -> CardFailure.BLOCKED
    is ArticleHttpFailure -> CardFailure.HTTP
    is IOException -> CardFailure.OFFLINE
    else -> CardFailure.EXTRACTION
}

private class ProductionTaggingSessionSource(private val context: Context) : TaggingSessionSource {
    private val repository = TaggingSessionRepository.getInstance(context)

    override suspend fun start(): SessionStart? {
        val usePrefix = withContext(Dispatchers.IO) {
            runCatching {
                context.getSharedPreferences(TAGGING_PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_USE_PREFIX_CACHING, true)
            }.getOrDefault(true)
        }
        val model = openSessionModel({ AppConfig.aiAnalysisMode.value }, AiCoreUsageRepository.getInstance(context), usePrefix)
            ?: return null
        try {
            val visible = AppConfig.isPrivateContentVisible.value
            return SessionStart(model, repository.queue(visible), repository.vocabulary(visible))
        } catch (e: Throwable) {
            model.close()
            throw e
        }
    }

    override suspend fun fetch(url: String): WebArticle =
        withContext(Dispatchers.IO) { WebArticleExtractor.extract(url, DirectArticleNetwork.shared(context)) }

    override suspend fun accept(id: String, entities: List<String>, category: String?, subcategory: String?): List<String>? =
        repository.accept(id, entities, category, subcategory)

    override fun skip(id: String) = repository.skip(id)

    override fun requestDiscoverRefresh() = repository.requestDiscoverRefresh()
}
