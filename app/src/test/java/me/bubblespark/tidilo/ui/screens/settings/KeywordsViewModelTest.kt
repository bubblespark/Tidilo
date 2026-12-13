package me.bubblespark.tidilo.ui.screens.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import me.bubblespark.tidilo.data.MergeReason
import me.bubblespark.tidilo.data.MergeSide
import me.bubblespark.tidilo.data.MergeSuggestion
import me.bubblespark.tidilo.data.MergeTables
import me.bubblespark.tidilo.data.MergeUndo
import me.bubblespark.tidilo.data.db.AliasRow
import me.bubblespark.tidilo.data.db.DismissalRow
import me.bubblespark.tidilo.data.db.EntityMergeDismissalEntity
import me.bubblespark.tidilo.data.db.KeywordRow
import me.bubblespark.tidilo.service.MergeChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeywordsViewModelTest {
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun side(key: String, value: String, holders: Int = 1) = MergeSide(key, value, holders, 1, 0)
    private val kotlin = MergeSuggestion(side("コトリン", "コトリン"), side("kotlin", "Kotlin", 3), MergeReason.TEXT)
    private val compose = MergeSuggestion(side("compose", "Compose"), side("jetpackcompose", "Jetpack Compose"), MergeReason.SUBSET)
    private fun undoOf(from: String, to: String) = MergeUndo(from, to, from, to, emptyList(), emptyMap(),
        MergeTables(emptyList(), emptySet(), emptyList()), MergeTables(emptyList(), emptySet(), emptyList()))

    private class FakeSource : KeywordsSource {
        var suggestionsByVisibility: (Boolean) -> List<MergeSuggestion> = { emptyList() }
        val suggestionCalls = mutableListOf<Boolean>()
        val keywordRows = MutableStateFlow<List<KeywordRow>>(emptyList())
        var keywordsFlow: Flow<List<KeywordRow>>? = null
        var aliasesFlow: Flow<List<AliasRow>>? = null
        var dismissalsFlow: Flow<List<DismissalRow>>? = null
        val calls = mutableListOf<String>()
        var mergeResult: () -> MergeUndo? = { null }
        var undoResult = true
        var aiAnswer: () -> MergeChoice? = { MergeChoice.B }
        var aiGate: CompletableDeferred<Unit>? = null
        var mergeGate: CompletableDeferred<Unit>? = null

        /** Gates for the next suggestion calls, in order; a null entry lets that call through. */
        val suggestionGates = ArrayDeque<CompletableDeferred<Unit>?>()

        override suspend fun suggestions(showPrivate: Boolean): List<MergeSuggestion> {
            suggestionCalls += showPrivate
            suggestionGates.removeFirstOrNull()?.await()
            return suggestionsByVisibility(showPrivate)
        }
        override fun keywords(showPrivate: Boolean): Flow<List<KeywordRow>> = keywordsFlow ?: keywordRows
        override fun aliases(showPrivate: Boolean): Flow<List<AliasRow>> = aliasesFlow ?: keywordRows.map { emptyList() }
        override fun dismissals(showPrivate: Boolean): Flow<List<DismissalRow>> = dismissalsFlow ?: keywordRows.map { emptyList() }
        override suspend fun merge(fromKey: String, fromValue: String, toKey: String): MergeUndo? {
            calls += "merge $fromKey->$toKey"
            mergeGate?.await()
            return mergeResult()
        }
        override suspend fun undo(undo: MergeUndo): Boolean { calls += "undo ${undo.fromKey}"; return undoResult }
        override suspend fun deleteAlias(fromKey: String) { calls += "deleteAlias $fromKey" }
        override suspend fun dismiss(a: String, b: String, reason: String) { calls += "dismiss $a $b $reason" }
        override suspend fun restoreDismissal(firstKey: String, secondKey: String) { calls += "restore $firstKey $secondKey" }
        override suspend fun askAi(a: MergeSide, b: MergeSide, showPrivate: Boolean): MergeChoice? {
            calls += "ai ${a.key} ${b.key}"
            aiGate?.await()
            return aiAnswer()
        }
    }

    private val source = FakeSource().apply { suggestionsByVisibility = { listOf(kotlin, compose) } }
    private val visible = MutableStateFlow(true)
    private val aiReady = MutableStateFlow(true)
    private fun model() = KeywordsViewModel(source, visible, aiReady)

    @Test fun loadsSuggestionsOnStart() {
        val model = model()
        assertEquals(listOf(kotlin, compose), model.state.value.suggestions.map { it.suggestion })
        assertFalse(model.state.value.loading)
    }

    @Test fun loadingWaitsForListsAndSuggestions() {
        // Case A: lists emit first, suggestions are still running.
        val gate = CompletableDeferred<Unit>()
        source.suggestionGates += gate
        source.keywordRows.value = listOf(KeywordRow("kotlin", "Kotlin", 3))
        val waitingOnSuggestions = model()
        assertTrue(waitingOnSuggestions.state.value.loading)
        gate.complete(Unit)
        assertFalse(waitingOnSuggestions.state.value.loading)
        assertEquals(listOf(kotlin, compose), waitingOnSuggestions.state.value.suggestions.map { it.suggestion })

        // Case B: suggestions finish first, Room lists emit one by one.
        val kw = MutableSharedFlow<List<KeywordRow>>(extraBufferCapacity = 1)
        val al = MutableSharedFlow<List<AliasRow>>(extraBufferCapacity = 1)
        val di = MutableSharedFlow<List<DismissalRow>>(extraBufferCapacity = 1)
        source.keywordsFlow = kw
        source.aliasesFlow = al
        source.dismissalsFlow = di
        val waitingOnLists = model()
        assertTrue(waitingOnLists.state.value.loading)
        kw.tryEmit(listOf(KeywordRow("kotlin", "Kotlin", 3)))
        assertTrue(waitingOnLists.state.value.loading)
        al.tryEmit(listOf(AliasRow("googlellc", "Google LLC", "Google")))
        assertTrue(waitingOnLists.state.value.loading)
        di.tryEmit(listOf(DismissalRow("a", "b", "A", "B", EntityMergeDismissalEntity.USER)))
        assertFalse(waitingOnLists.state.value.loading)
        assertEquals(1, waitingOnLists.state.value.keywords.size)
        assertEquals(1, waitingOnLists.state.value.aliases.size)
        assertEquals(1, waitingOnLists.state.value.dismissals.size)
        assertEquals(listOf(kotlin, compose), waitingOnLists.state.value.suggestions.map { it.suggestion })
    }

    @Test fun loadingEndsWhenInitialSuggestionsFail() {
        source.keywordRows.value = listOf(KeywordRow("kotlin", "Kotlin", 3))
        source.suggestionsByVisibility = { throw IllegalStateException("boom") }
        val model = model()
        assertFalse(model.state.value.loading)
        assertEquals(emptyList<SuggestionUi>(), model.state.value.suggestions)
        assertEquals(listOf(KeywordRow("kotlin", "Kotlin", 3)), model.state.value.keywords)
    }

    @Test fun emptyLibraryStartsLoadingThenEndsLoading() {
        val kw = MutableSharedFlow<List<KeywordRow>>(extraBufferCapacity = 1)
        val al = MutableSharedFlow<List<AliasRow>>(extraBufferCapacity = 1)
        val di = MutableSharedFlow<List<DismissalRow>>(extraBufferCapacity = 1)
        val gate = CompletableDeferred<Unit>()
        source.keywordsFlow = kw
        source.aliasesFlow = al
        source.dismissalsFlow = di
        source.suggestionsByVisibility = { emptyList() }
        source.suggestionGates += gate
        val model = model()
        assertTrue(model.state.value.loading)
        kw.tryEmit(emptyList())
        al.tryEmit(emptyList())
        di.tryEmit(emptyList())
        assertTrue(model.state.value.loading)
        gate.complete(Unit)
        assertFalse(model.state.value.loading)
        assertTrue(model.state.value.keywords.isEmpty())
        assertTrue(model.state.value.suggestions.isEmpty())
    }

    @Test fun mutationsDoNotReenterLoading() {
        source.mergeResult = { undoOf("コトリン", "kotlin") }
        val model = model()
        assertFalse(model.state.value.loading)

        val mergeRecompute = CompletableDeferred<Unit>()
        source.suggestionGates += mergeRecompute
        model.requestMerge(kotlin)
        model.confirmMerge()
        assertFalse(model.state.value.loading)
        mergeRecompute.complete(Unit)
        val notice = model.state.value.notice as KeywordsNotice.Merged
        model.noticeShown()

        val undoRecompute = CompletableDeferred<Unit>()
        source.suggestionGates += undoRecompute
        model.undo(notice)
        assertFalse(model.state.value.loading)
        undoRecompute.complete(Unit)

        val dismissRecompute = CompletableDeferred<Unit>()
        source.suggestionGates += dismissRecompute
        model.notTheSame(compose)
        assertFalse(model.state.value.loading)
        dismissRecompute.complete(Unit)

        val restoreRecompute = CompletableDeferred<Unit>()
        source.suggestionGates += restoreRecompute
        model.restoreDismissal(DismissalRow("a", "b", "A", "B", EntityMergeDismissalEntity.USER))
        assertFalse(model.state.value.loading)
        restoreRecompute.complete(Unit)

        val deleteRecompute = CompletableDeferred<Unit>()
        source.suggestionGates += deleteRecompute
        model.deleteAlias("x")
        assertFalse(model.state.value.loading)
        deleteRecompute.complete(Unit)

        val visibilityRecompute = CompletableDeferred<Unit>()
        source.suggestionGates += visibilityRecompute
        visible.value = false
        assertFalse(model.state.value.loading)
        visibilityRecompute.complete(Unit)
    }

    @Test fun privateVisibilityChangeRecomputesSuggestions() {
        source.suggestionsByVisibility = { if (it) listOf(kotlin, compose) else listOf(compose) }
        val model = model()
        visible.value = false
        assertEquals(listOf(true, false), source.suggestionCalls)
        assertEquals(listOf(compose), model.state.value.suggestions.map { it.suggestion })
    }

    @Test fun flipSwapsDirectionInConfirm() {
        val model = model()
        model.flip(kotlin)
        model.requestMerge(kotlin)
        assertEquals(MergeRequest("kotlin", "Kotlin", "コトリン", "コトリン"), model.state.value.confirm)
        model.flipConfirm()
        assertEquals(MergeRequest("コトリン", "コトリン", "kotlin", "Kotlin"), model.state.value.confirm)
    }

    @Test fun confirmMergeCallsSourceAndPostsNotice() {
        val undo = undoOf("コトリン", "kotlin")
        source.mergeResult = { undo }
        val model = model()
        model.requestMerge(kotlin)
        model.confirmMerge()
        assertEquals(listOf("merge コトリン->kotlin"), source.calls)
        assertNull(model.state.value.confirm)
        assertEquals(KeywordsNotice.Merged("コトリン", "kotlin", undo), model.state.value.notice)
        assertEquals(2, source.suggestionCalls.size)
        assertFalse(model.state.value.busy)
    }

    private fun mergedModel(): Pair<KeywordsViewModel, KeywordsNotice.Merged> {
        source.mergeResult = { undoOf("コトリン", "kotlin") }
        val model = model()
        model.requestMerge(kotlin)
        model.confirmMerge()
        val notice = model.state.value.notice as KeywordsNotice.Merged
        model.noticeShown()
        return model to notice
    }

    @Test fun undoCallsSourceAndRecomputes() {
        val (model, notice) = mergedModel()
        model.undo(notice)
        assertEquals("undo コトリン", source.calls.last())
        assertEquals(3, source.suggestionCalls.size)
        assertNull(model.state.value.notice)
    }

    @Test fun rejectedUndoShowsNotice() {
        val (model, notice) = mergedModel()
        source.undoResult = false
        model.undo(notice)
        assertEquals(KeywordsNotice.UndoRejected, model.state.value.notice)
    }

    @Test fun askAiShownOnEverySuggestionWhileReady() {
        val gate = CompletableDeferred<Unit>()
        source.aiGate = gate
        val model = model()
        val (textRow, subsetRow) = model.state.value.suggestions
        assertTrue(model.state.value.canAskAi(textRow))
        assertTrue(model.state.value.canAskAi(subsetRow))
        model.askAi(compose)
        assertFalse(model.state.value.canAskAi(model.state.value.suggestions[0]))
        assertFalse(model.state.value.canAskAi(model.state.value.suggestions[1]))
        model.askAi(kotlin)
        assertEquals(listOf("ai compose jetpackcompose"), source.calls)
        gate.complete(Unit)
        assertTrue(model.state.value.canAskAi(model.state.value.suggestions[0]))
        assertTrue(model.state.value.canAskAi(model.state.value.suggestions[1]))
        source.aiGate = null
        model.askAi(kotlin)
        assertEquals(listOf("ai compose jetpackcompose", "ai コトリン kotlin"), source.calls)
        aiReady.value = false
        assertFalse(model.state.value.canAskAi(model.state.value.suggestions[0]))
        assertFalse(model.state.value.canAskAi(model.state.value.suggestions[1]))
    }

    @Test fun askAiLimitHoldsWhenRunningSuggestionLeavesList() {
        val gate = CompletableDeferred<Unit>()
        source.aiGate = gate
        source.suggestionsByVisibility = { if (it) listOf(kotlin, compose) else listOf(compose) }
        val model = model()
        model.askAi(kotlin)
        visible.value = false // recomputes away the running kotlin row while source.askAi is still in flight
        assertEquals(listOf(compose), model.state.value.suggestions.map { it.suggestion })
        assertFalse(model.state.value.canAskAi(model.state.value.suggestions.single()))
        model.askAi(compose)
        assertEquals(listOf("ai コトリン kotlin"), source.calls)
        source.aiGate = null
        gate.complete(Unit)
        assertTrue(model.state.value.canAskAi(model.state.value.suggestions.single()))
        model.askAi(compose)
        assertEquals(listOf("ai コトリン kotlin", "ai compose jetpackcompose"), source.calls)
    }

    @Test fun askAiAnswerSetsDirection() {
        val model = model()
        source.aiAnswer = { MergeChoice.A }
        model.askAi(kotlin)
        assertEquals("ai コトリン kotlin", source.calls.single())
        assertTrue(model.state.value.suggestions[0].flipped)
        assertEquals(AiCheck.Answered(MergeChoice.A), model.state.value.suggestions[0].ai)
        source.aiAnswer = { MergeChoice.B }
        model.askAi(kotlin)
        // The second ask names the displayed (flipped) direction; B keeps it.
        assertEquals("ai kotlin コトリン", source.calls.last())
        assertTrue(model.state.value.suggestions[0].flipped)
    }

    @Test fun askAiUndecidedChangesNothing() {
        val model = model()
        source.aiAnswer = { MergeChoice.UNDECIDED }
        model.askAi(kotlin)
        assertFalse(model.state.value.suggestions[0].flipped)
        assertEquals(AiCheck.Answered(MergeChoice.UNDECIDED), model.state.value.suggestions[0].ai)
        assertEquals(1, source.calls.size)
    }

    @Test fun askAiNeitherRecordsAiDismissalAndRecomputes() {
        val model = model()
        source.aiAnswer = { MergeChoice.NEITHER }
        model.askAi(kotlin)
        assertEquals("dismiss コトリン kotlin ${EntityMergeDismissalEntity.AI}", source.calls.last())
        assertEquals(2, source.suggestionCalls.size)
        model.askAi(compose)
        assertEquals("dismiss compose jetpackcompose ${EntityMergeDismissalEntity.AI}", source.calls.last())
        assertEquals(3, source.suggestionCalls.size)
    }

    @Test fun askAiNullShowsFailedAndAllowsRetry() {
        val model = model()
        source.aiAnswer = { null }
        model.askAi(kotlin)
        assertEquals(AiCheck.Failed, model.state.value.suggestions[0].ai)
        assertTrue(model.state.value.canAskAi(model.state.value.suggestions[0]))
    }

    @Test fun notTheSameRecordsUserDismissalAndRecomputes() {
        val model = model()
        model.notTheSame(kotlin)
        assertEquals("dismiss コトリン kotlin ${EntityMergeDismissalEntity.USER}", source.calls.single())
        assertEquals(2, source.suggestionCalls.size)
    }

    @Test fun restoreDismissalRecomputes() {
        val model = model()
        model.restoreDismissal(DismissalRow("a", "b", "A", "B", EntityMergeDismissalEntity.USER))
        assertEquals("restore a b", source.calls.single())
        assertEquals(2, source.suggestionCalls.size)
    }

    @Test fun dismissInvalidatesPendingUndo() {
        val (model, notice) = mergedModel()
        model.notTheSame(compose)
        model.undo(notice)
        assertFalse(source.calls.any { it.startsWith("undo") })
    }

    @Test fun manualSelectionAllowsOnlyTwo() {
        val model = model()
        model.toggleSelection("a")
        model.toggleSelection("b")
        model.toggleSelection("c")
        assertEquals(listOf("a", "b"), model.state.value.selected)
        model.toggleSelection("a")
        assertEquals(listOf("b"), model.state.value.selected)
    }

    @Test fun manualMergeTargetsMoreHolders() {
        source.keywordRows.value = listOf(KeywordRow("kotlin", "Kotlin", 5), KeywordRow("コトリン", "コトリン", 1))
        val model = model()
        model.toggleSelection("kotlin")
        model.toggleSelection("コトリン")
        model.requestManualMerge()
        assertEquals(MergeRequest("コトリン", "コトリン", "kotlin", "Kotlin"), model.state.value.confirm)
        source.mergeResult = { undoOf("コトリン", "kotlin") }
        model.confirmMerge()
        assertEquals(emptyList<String>(), model.state.value.selected)
    }

    @Test fun deleteAliasRecomputes() {
        val model = model()
        model.deleteAlias("コトリン")
        assertEquals("deleteAlias コトリン", source.calls.single())
        assertEquals(2, source.suggestionCalls.size)
    }

    @Test fun newMergeInvalidatesPendingUndo() {
        val (model, notice) = mergedModel()
        model.requestMerge(compose)
        model.confirmMerge()
        model.undo(notice)
        assertFalse(source.calls.any { it.startsWith("undo") })
    }

    @Test fun aliasDeleteInvalidatesPendingUndo() {
        val (model, notice) = mergedModel()
        model.deleteAlias("x")
        model.undo(notice)
        assertFalse(source.calls.any { it.startsWith("undo") })
    }

    @Test fun confirmIgnoredWhileBusy() {
        val gate = CompletableDeferred<Unit>()
        source.mergeGate = gate
        val model = model()
        model.requestMerge(kotlin)
        model.confirmMerge()
        assertTrue(model.state.value.busy)
        model.requestMerge(compose)
        assertNull(model.state.value.confirm)
        model.deleteAlias("x")
        gate.complete(Unit)
        assertEquals(listOf("merge コトリン->kotlin"), source.calls)
        assertFalse(model.state.value.busy)
    }

    @Test fun failedMergeShowsFailureNotice() {
        val model = model()
        model.requestMerge(kotlin)
        model.confirmMerge()
        assertEquals(KeywordsNotice.Failed, model.state.value.notice)
        model.noticeShown()
        source.mergeResult = { throw IllegalStateException("boom") }
        model.requestMerge(kotlin)
        model.confirmMerge()
        assertEquals(KeywordsNotice.Failed, model.state.value.notice)
        assertFalse(model.state.value.busy)
    }

    @Test fun askAiAppliesChosenSpellingAfterSwapDuringCheck() {
        val gate = CompletableDeferred<Unit>()
        source.aiGate = gate
        source.aiAnswer = { MergeChoice.A }
        val model = model()
        model.askAi(kotlin)                      // A = コトリン (shown source), B = Kotlin
        model.flip(kotlin)                       // the user swaps while AI runs
        gate.complete(Unit)
        val row = model.state.value.suggestions[0]
        assertEquals("コトリン", row.to.key)       // A was chosen: コトリン is kept
        assertEquals(AiCheck.Answered(MergeChoice.A), row.ai)
    }

    @Test fun askAiNeitherWhileBusyIsDroppedAndNotLeftRunning() {
        val aiGate = CompletableDeferred<Unit>()
        val mergeGate = CompletableDeferred<Unit>()
        source.aiGate = aiGate
        source.mergeGate = mergeGate
        source.aiAnswer = { MergeChoice.NEITHER }
        val model = model()
        model.askAi(kotlin)
        model.requestMerge(compose)
        model.confirmMerge()
        aiGate.complete(Unit)
        assertEquals(AiCheck.Idle, model.state.value.suggestions[0].ai)
        assertFalse(source.calls.any { it.startsWith("dismiss") })
        mergeGate.complete(Unit)
        assertFalse(model.state.value.busy)
    }

    @Test fun askAiNeitherForRemovedPairWritesNothingAndKeepsUndo() {
        val gate = CompletableDeferred<Unit>()
        source.aiGate = gate
        source.aiAnswer = { MergeChoice.NEITHER }
        source.mergeResult = { undoOf("コトリン", "kotlin") }
        val model = model()
        model.askAi(kotlin)
        source.suggestionsByVisibility = { listOf(compose) }
        model.requestMerge(kotlin)
        model.confirmMerge()
        val notice = model.state.value.notice as KeywordsNotice.Merged
        gate.complete(Unit)
        assertFalse(source.calls.any { it.startsWith("dismiss") })
        model.undo(notice)
        assertEquals("undo コトリン", source.calls.last())
    }

    @Test fun staleRecomputeDoesNotOverwriteNewerSuggestions() {
        val slow = CompletableDeferred<Unit>()
        source.suggestionGates += slow           // the initial load (Private shown) is slow
        source.suggestionsByVisibility = { if (it) listOf(kotlin, compose) else listOf(compose) }
        val model = model()
        model.deleteAlias("x")                   // a mutation recomputes while the first load still runs
        visible.value = false
        slow.complete(Unit)
        assertEquals(listOf(compose), model.state.value.suggestions.map { it.suggestion })
        assertFalse(model.state.value.loading)
    }

    @Test fun lateRecomputeFromMutationDoesNotOverwriteVisibilityChange() {
        val model = model()
        val slow = CompletableDeferred<Unit>()
        source.suggestionGates += slow           // the mutation's recompute (Private shown) is slow
        source.suggestionsByVisibility = { if (it) listOf(kotlin, compose) else listOf(compose) }
        model.deleteAlias("x")
        visible.value = false                    // Private hidden: recomputed at once
        slow.complete(Unit)
        assertEquals(listOf(compose), model.state.value.suggestions.map { it.suggestion })
    }
}
