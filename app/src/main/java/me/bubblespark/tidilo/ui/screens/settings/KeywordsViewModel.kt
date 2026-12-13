package me.bubblespark.tidilo.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.runningReduce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.EntityMergeRepository
import me.bubblespark.tidilo.data.MergeSide
import me.bubblespark.tidilo.data.MergeSuggestion
import me.bubblespark.tidilo.data.MergeUndo
import me.bubblespark.tidilo.data.db.AliasRow
import me.bubblespark.tidilo.data.db.DismissalRow
import me.bubblespark.tidilo.data.db.EntityMergeDismissalEntity
import me.bubblespark.tidilo.data.db.KeywordRow
import me.bubblespark.tidilo.data.isTaggingAiReady
import me.bubblespark.tidilo.service.MergeChoice
import me.bubblespark.tidilo.service.MergeChoiceModel
import me.bubblespark.tidilo.service.chooseInBothOrders

/** What the Keywords screen reads and changes; [RepositoryKeywordsSource] in the app, a fake in tests. */
interface KeywordsSource {
    suspend fun suggestions(showPrivate: Boolean): List<MergeSuggestion>
    fun keywords(showPrivate: Boolean): Flow<List<KeywordRow>>
    fun aliases(showPrivate: Boolean): Flow<List<AliasRow>>
    fun dismissals(showPrivate: Boolean): Flow<List<DismissalRow>>
    suspend fun merge(fromKey: String, fromValue: String, toKey: String): MergeUndo?
    suspend fun undo(undo: MergeUndo): Boolean
    suspend fun deleteAlias(fromKey: String)
    suspend fun dismiss(a: String, b: String, reason: String)
    suspend fun restoreDismissal(firstKey: String, secondKey: String)
    /** Which of [a] and [b] to keep; null when AI could not answer. */
    suspend fun askAi(a: MergeSide, b: MergeSide, showPrivate: Boolean): MergeChoice?
}

internal class RepositoryKeywordsSource(
    private val repo: EntityMergeRepository,
    private val openModel: suspend () -> MergeChoiceModel?
) : KeywordsSource {
    override suspend fun suggestions(showPrivate: Boolean) = repo.suggestions(showPrivate)
    override fun keywords(showPrivate: Boolean) = repo.keywords(showPrivate)
    override fun aliases(showPrivate: Boolean) = repo.aliases(showPrivate)
    override fun dismissals(showPrivate: Boolean) = repo.dismissals(showPrivate)
    override suspend fun merge(fromKey: String, fromValue: String, toKey: String) = repo.merge(fromKey, fromValue, toKey)
    override suspend fun undo(undo: MergeUndo) = repo.undo(undo)
    override suspend fun deleteAlias(fromKey: String) = repo.deleteAlias(fromKey)
    override suspend fun dismiss(a: String, b: String, reason: String) = repo.dismiss(a, b, reason)
    override suspend fun restoreDismissal(firstKey: String, secondKey: String) = repo.restoreDismissal(firstKey, secondKey)

    override suspend fun askAi(a: MergeSide, b: MergeSide, showPrivate: Boolean): MergeChoice? {
        val aTitles = repo.titlesFor(a.key, showPrivate, AI_TITLES)
        val bTitles = repo.titlesFor(b.key, showPrivate, AI_TITLES)
        val model = openModel() ?: return null
        return try {
            model.chooseInBothOrders(a.value, b.value, aTitles, bTitles)
        } finally {
            model.close()
        }
    }

    private companion object { const val AI_TITLES = 3 }
}

sealed interface AiCheck {
    data object Idle : AiCheck
    data object Running : AiCheck
    /** AI judged both to be one thing, officially spelled as the keyword [keptKey]. */
    data class Same(val keptKey: String) : AiCheck
    data object Different : AiCheck
    data object Undecided : AiCheck
    data object Failed : AiCheck
}

/**
 * A suggestion as shown. [targetKey] is the keyword to merge into as last chosen by AI or the user, null for the
 * default direction; a key, not a flip flag, so the choice survives a recompute that reverses the default.
 */
data class SuggestionUi(val suggestion: MergeSuggestion, val targetKey: String? = null, val ai: AiCheck = AiCheck.Idle) {
    val from: MergeSide get() = if (to == suggestion.source) suggestion.target else suggestion.source
    val to: MergeSide get() = targetKey?.let(::side) ?: suggestion.target
    fun side(key: String): MergeSide = if (suggestion.source.key == key) suggestion.source else suggestion.target
}

data class MergeRequest(val fromKey: String, val fromValue: String, val toKey: String, val toValue: String) {
    fun flipped() = MergeRequest(toKey, toValue, fromKey, fromValue)
}

sealed interface KeywordsNotice {
    data class Merged(val fromValue: String, val toValue: String, val undo: MergeUndo) : KeywordsNotice
    data object Failed : KeywordsNotice
    data object UndoRejected : KeywordsNotice
}

data class KeywordsUiState(
    val loading: Boolean = true,
    val suggestions: List<SuggestionUi> = emptyList(),
    val keywords: List<KeywordRow> = emptyList(),
    val aliases: List<AliasRow> = emptyList(),
    val dismissals: List<DismissalRow> = emptyList(),
    /** Keys checked for a manual merge, in the order they were checked; at most two. */
    val selected: List<String> = emptyList(),
    val confirm: MergeRequest? = null,
    val notice: KeywordsNotice? = null,
    /** Check with AI is offered on every suggestion. */
    val aiReady: Boolean = false,
    /** An AI check is in flight, even if its suggestion leaves [suggestions] during a recompute. */
    val aiChecking: Boolean = false,
    /** A merge, Undo, alias delete, dismissal, or restore is running; new ones are ignored. */
    val busy: Boolean = false
) {
    val canAskAi: Boolean get() = aiReady && !aiChecking && !busy
}

/** A manual merge takes exactly two keywords. */
const val MAX_MANUAL_SELECTION = 2
internal const val INITIAL_SUGGESTIONS = 3
internal const val MAX_PARTNER_OFFERS = 3

/**
 * Suggested partners for each visible keyword key in [suggestions] order. Pairs whose partner is absent from
 * [keywords] are omitted so hidden Private-only keywords never leak while a recompute is in flight.
 */
internal fun suggestedPartners(
    suggestions: List<SuggestionUi>,
    keywords: List<KeywordRow>
): Map<String, List<MergeSide>> {
    if (suggestions.isEmpty() || keywords.isEmpty()) return emptyMap()
    val visible = keywords.mapTo(HashSet()) { it.key }
    val result = HashMap<String, MutableList<MergeSide>>()
    for (row in suggestions) {
        val source = row.suggestion.source
        val target = row.suggestion.target
        if (source.key !in visible || target.key !in visible) continue
        result.getOrPut(source.key) { mutableListOf() }.let { list -> if (list.none { it.key == target.key }) list += target }
        result.getOrPut(target.key) { mutableListOf() }.let { list -> if (list.none { it.key == source.key }) list += source }
    }
    return result
}

private fun MergeSuggestion.pairKey() = setOf(source.key, target.key)

/**
 * The Keywords screen. One mutation runs at a time; each one drops the pending Undo, since Undo is refused once
 * the alias, mute, or dismissal tables change. Suggestions are recomputed on start, on Private visibility change,
 * and after every mutation. An AI answer is only shown on its card: the user merges or keeps the pair separate.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class KeywordsViewModel(
    private val source: KeywordsSource,
    private val privateVisible: StateFlow<Boolean>,
    aiMode: Flow<AiAnalysisMode>,
    aiStatus: Flow<Int?>
) : ViewModel() {
    private val _state = MutableStateFlow(KeywordsUiState())
    val state: StateFlow<KeywordsUiState> = _state.asStateFlow()
    private var pendingUndo: MergeUndo? = null
    // Only the most recently started recompute may publish; an older one finishing late is dropped.
    private var recomputeGeneration = 0
    private var listsLoaded = false
    private var suggestionsLoaded = false
    // Carries per-pair targetKey/ai across the synchronous clear when Private visibility turns off.
    private var stashedSuggestions: Map<Set<String>, SuggestionUi> = emptyMap()

    init {
        viewModelScope.launch {
            privateVisible.collectLatest { visible ->
                // Drop stale suggestions synchronously when hiding Private content so marks and offers never leak while async loads run.
                if (!visible) {
                    _state.update { current ->
                        if (current.suggestions.isNotEmpty()) {
                            stashedSuggestions = current.suggestions.associateBy { it.suggestion.pairKey() }
                        }
                        current.copy(suggestions = emptyList())
                    }
                }
                recompute()
            }
        }
        viewModelScope.launch {
            privateVisible.flatMapLatest { visible ->
                combine(source.keywords(visible), source.aliases(visible), source.dismissals(visible), ::Triple)
            }.collect { (keywords, aliases, dismissals) ->
                listsLoaded = true
                val keys = keywords.mapTo(HashSet()) { it.key }
                _state.update {
                    it.copy(
                        loading = it.loading && !(listsLoaded && suggestionsLoaded),
                        keywords = keywords,
                        aliases = aliases,
                        dismissals = dismissals,
                        selected = it.selected.filter(keys::contains)
                    )
                }
            }
        }
        // Every AI check records the status again, so a failed one would hide its own failure text and Retry:
        // once available, AI stays offered for the life of this ViewModel.
        val rememberedStatus = aiStatus.runningReduce { kept, status -> if (kept == FeatureStatus.AVAILABLE) kept else status }
        viewModelScope.launch {
            combine(aiMode, rememberedStatus, ::isTaggingAiReady).collect { ready -> _state.update { it.copy(aiReady = ready) } }
        }
    }

    private suspend fun recompute() {
        val generation = ++recomputeGeneration
        val fresh = try {
            source.suggestions(privateVisible.value)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        if (generation != recomputeGeneration) return
        suggestionsLoaded = true
        _state.update { current ->
            val previous = stashedSuggestions + current.suggestions.associateBy { it.suggestion.pairKey() }
            stashedSuggestions = emptyMap()
            val rows = fresh.map { s -> previous[s.pairKey()]?.copy(suggestion = s) ?: SuggestionUi(s) }
            current.copy(loading = current.loading && !(listsLoaded && suggestionsLoaded), suggestions = rows)
        }
    }

    private fun updateRow(suggestion: MergeSuggestion, change: (SuggestionUi) -> SuggestionUi) = _state.update { s ->
        val key = suggestion.pairKey()
        stashedSuggestions[key]?.let { stashedSuggestions = stashedSuggestions + (key to change(it)) }
        s.copy(suggestions = s.suggestions.map { if (it.suggestion.pairKey() == key) change(it) else it })
    }

    private fun row(suggestion: MergeSuggestion) = _state.value.suggestions.firstOrNull { it.suggestion.pairKey() == suggestion.pairKey() }

    /** Runs [block] as the only mutation; its result becomes the notice. Failures show [KeywordsNotice.Failed]. */
    private fun mutate(block: suspend () -> KeywordsNotice?) {
        if (_state.value.busy) return
        pendingUndo = null
        _state.update { it.copy(busy = true, confirm = null) }
        viewModelScope.launch {
            val notice = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                KeywordsNotice.Failed
            }
            recompute()
            _state.update { it.copy(busy = false, notice = notice ?: it.notice) }
        }
    }

    fun flip(suggestion: MergeSuggestion) = updateRow(suggestion) { it.copy(targetKey = it.from.key) }

    fun notTheSame(suggestion: MergeSuggestion) = mutate {
        source.dismiss(suggestion.source.key, suggestion.target.key, EntityMergeDismissalEntity.USER)
        null
    }

    fun restoreDismissal(row: DismissalRow) = mutate {
        source.restoreDismissal(row.firstKey, row.secondKey)
        null
    }

    fun deleteAlias(fromKey: String) = mutate {
        source.deleteAlias(fromKey)
        null
    }

    fun askAi(suggestion: MergeSuggestion) {
        val shown = row(suggestion) ?: return
        if (!_state.value.canAskAi) return
        _state.update { s ->
            s.copy(
                aiChecking = true,
                suggestions = s.suggestions.map { if (it.suggestion.pairKey() == suggestion.pairKey()) it.copy(ai = AiCheck.Running) else it }
            )
        }
        viewModelScope.launch {
            val choice = try {
                source.askAi(shown.from, shown.to, privateVisible.value)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                _state.update { it.copy(aiChecking = false) }
            }
            when (choice) {
                null -> updateRow(suggestion) { it.copy(ai = AiCheck.Failed) }
                MergeChoice.UNDECIDED -> updateRow(suggestion) { it.copy(ai = AiCheck.Undecided) }
                MergeChoice.NEITHER -> updateRow(suggestion) { it.copy(ai = AiCheck.Different) }
                // The asked sides are fixed, so the kept spelling sets the direction even if the user swapped meanwhile.
                MergeChoice.A, MergeChoice.B -> {
                    val keptKey = if (choice == MergeChoice.A) shown.from.key else shown.to.key
                    updateRow(suggestion) { it.copy(targetKey = keptKey, ai = AiCheck.Same(keptKey)) }
                }
            }
        }
    }

    fun requestMerge(suggestion: MergeSuggestion) {
        if (_state.value.busy) return
        val shown = row(suggestion) ?: return
        _state.update { it.copy(confirm = MergeRequest(shown.from.key, shown.from.value, shown.to.key, shown.to.value)) }
    }

    fun toggleSelection(key: String) = _state.update {
        when {
            key in it.selected -> it.copy(selected = it.selected - key)
            it.selected.size < MAX_MANUAL_SELECTION -> it.copy(selected = it.selected + key)
            else -> it
        }
    }

    /**
     * Matches the shown suggestion's current direction (including user swaps and AI choices) when the two checked
     * keywords are a suggested pair; otherwise targets the keyword with more visible bookmarks (tie: first checked).
     */
    fun requestManualMerge() {
        val s = _state.value
        if (s.busy || s.selected.size != 2) return
        val (first, second) = s.selected.map { key -> s.keywords.firstOrNull { it.key == key } ?: return }
        val suggested = s.suggestions.firstOrNull { it.suggestion.pairKey() == setOf(first.key, second.key) }
        val request = if (suggested != null) {
            MergeRequest(suggested.from.key, suggested.from.value, suggested.to.key, suggested.to.value)
        } else {
            val (from, to) = if (second.count > first.count) first to second else second to first
            MergeRequest(from.key, from.value, to.key, to.value)
        }
        _state.update { it.copy(confirm = request) }
    }

    fun flipConfirm() = _state.update { it.copy(confirm = it.confirm?.flipped()) }

    fun dismissConfirm() = _state.update { it.copy(confirm = null) }

    fun confirmMerge() {
        val request = _state.value.confirm ?: return
        mutate {
            val undo = source.merge(request.fromKey, request.fromValue, request.toKey) ?: return@mutate KeywordsNotice.Failed
            pendingUndo = undo
            _state.update { it.copy(selected = emptyList()) }
            KeywordsNotice.Merged(undo.fromValue, undo.toValue, undo)
        }
    }

    /** Acts only on the merge still pending; a later mutation has already dropped older ones. */
    fun undo(notice: KeywordsNotice.Merged) {
        val undo = pendingUndo?.takeIf { it === notice.undo } ?: return
        mutate { if (source.undo(undo)) null else KeywordsNotice.UndoRejected }
    }

    fun noticeShown() = _state.update { it.copy(notice = null) }
}
