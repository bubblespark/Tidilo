package me.bubblespark.tidilo.ui.screens.settings

import com.google.mlkit.genai.common.FeatureStatus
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
import me.bubblespark.tidilo.config.AiAnalysisMode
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
    private val kotlinReversed = MergeSuggestion(kotlin.target, kotlin.source, MergeReason.TEXT)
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
    private val aiMode = MutableStateFlow(AiAnalysisMode.AICORE)
    private val aiStatus = MutableStateFlow<Int?>(FeatureStatus.AVAILABLE)
    private fun model() = KeywordsViewModel(source, visible, aiMode, aiStatus)
    private fun KeywordsViewModel.row(index: Int = 0) = state.value.suggestions[index]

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

    @Test fun askAiRunsOneCheckAtATimeWhileReady() {
        val gate = CompletableDeferred<Unit>()
        source.aiGate = gate
        val model = model()
        assertTrue(model.state.value.canAskAi)
        model.askAi(compose)
        assertEquals(AiCheck.Running, model.row(1).ai)
        assertEquals(AiCheck.Idle, model.row(0).ai)
        assertFalse(model.state.value.canAskAi)
        assertTrue(model.state.value.aiReady)
        model.askAi(kotlin)
        assertEquals(listOf("ai compose jetpackcompose"), source.calls)
        gate.complete(Unit)
        assertTrue(model.state.value.canAskAi)
        model.askAi(kotlin)
        assertEquals(listOf("ai compose jetpackcompose", "ai コトリン kotlin"), source.calls)
        aiMode.value = AiAnalysisMode.DISABLE
        assertFalse(model.state.value.aiReady)
        assertFalse(model.state.value.canAskAi)
    }

    @Test fun askAiLimitHoldsWhenRunningSuggestionLeavesList() {
        val gate = CompletableDeferred<Unit>()
        source.aiGate = gate
        source.suggestionsByVisibility = { if (it) listOf(kotlin, compose) else listOf(compose) }
        val model = model()
        model.askAi(kotlin)
        visible.value = false // recomputes away the running kotlin row while source.askAi is still in flight
        assertEquals(listOf(compose), model.state.value.suggestions.map { it.suggestion })
        assertFalse(model.state.value.canAskAi)
        model.askAi(compose)
        assertEquals(listOf("ai コトリン kotlin"), source.calls)
        source.aiGate = null
        gate.complete(Unit)
        assertEquals(AiCheck.Idle, model.row().ai)
        assertTrue(model.state.value.canAskAi)
        model.askAi(compose)
        assertEquals(listOf("ai コトリン kotlin", "ai compose jetpackcompose"), source.calls)
    }

    @Test fun askAiSameKeepsChosenSpellingAndSetsDirection() {
        for ((answer, kept) in listOf(MergeChoice.A to "コトリン", MergeChoice.B to "kotlin")) {
            source.aiAnswer = { answer }
            val model = model()
            model.askAi(kotlin)
            assertEquals(AiCheck.Same(kept), model.row().ai)
            assertEquals(kept, model.row().to.key)
        }
        assertFalse(source.calls.any { it.startsWith("merge") || it.startsWith("dismiss") })
    }

    @Test fun swapAfterSameKeepsTheAnswer() {
        val model = model()
        model.askAi(kotlin) // B: Kotlin
        model.flip(kotlin)
        assertEquals("コトリン", model.row().to.key)
        assertEquals(AiCheck.Same("kotlin"), model.row().ai)
    }

    @Test fun askAiUndecidedChangesNothing() {
        val model = model()
        source.aiAnswer = { MergeChoice.UNDECIDED }
        model.askAi(kotlin)
        assertEquals("kotlin", model.row().to.key)
        assertEquals(AiCheck.Undecided, model.row().ai)
        assertEquals(1, source.calls.size)
    }

    @Test fun askAiDifferentStaysUntilUserKeepsSeparate() {
        val model = model()
        source.aiAnswer = { MergeChoice.NEITHER }
        model.askAi(kotlin)
        assertEquals(listOf(kotlin, compose), model.state.value.suggestions.map { it.suggestion })
        assertEquals(AiCheck.Different, model.row().ai)
        assertEquals("kotlin", model.row().to.key)
        assertEquals(listOf("ai コトリン kotlin"), source.calls)
        assertEquals(1, source.suggestionCalls.size)
        model.notTheSame(kotlin)
        assertEquals("dismiss コトリン kotlin ${EntityMergeDismissalEntity.USER}", source.calls.last())
    }

    @Test fun askAiDifferentKeepsPendingUndo() {
        val (model, notice) = mergedModel()
        source.aiAnswer = { MergeChoice.NEITHER }
        model.askAi(compose)
        assertEquals(AiCheck.Different, model.row(1).ai)
        model.undo(notice)
        assertEquals("undo コトリン", source.calls.last())
    }

    @Test fun askAiNullShowsFailedAndAllowsRetry() {
        val model = model()
        source.aiAnswer = { null }
        model.askAi(kotlin)
        assertEquals(AiCheck.Failed, model.row().ai)
        assertTrue(model.state.value.canAskAi)
        source.aiAnswer = { MergeChoice.B }
        model.askAi(kotlin)
        assertEquals(AiCheck.Same("kotlin"), model.row().ai)
    }

    @Test fun failedReadinessCheckKeepsFailureRetryAndOtherButtons() {
        val model = model()
        // The check itself records that the status could not be read.
        source.aiAnswer = { aiStatus.value = null; null }
        model.askAi(kotlin)
        assertEquals(AiCheck.Failed, model.row(0).ai)
        assertEquals(AiCheck.Idle, model.row(1).ai)
        assertTrue(model.state.value.aiReady)
        assertTrue(model.state.value.canAskAi)
        model.askAi(kotlin)
        assertEquals(2, source.calls.size)
        aiMode.value = AiAnalysisMode.DISABLE
        assertFalse(model.state.value.aiReady)
    }

    @Test fun reopeningResetsRememberedReadiness() {
        val model = model()
        aiStatus.value = FeatureStatus.DOWNLOADABLE
        assertTrue(model.state.value.aiReady)
        val reopened = model()
        assertFalse(reopened.state.value.aiReady)
        aiStatus.value = FeatureStatus.AVAILABLE
        assertTrue(reopened.state.value.aiReady)
    }

    /** Runs [choose], then a recompute whose default direction is the other way around. */
    private fun directionAfterReversedDefault(choose: (KeywordsViewModel) -> Unit): SuggestionUi {
        source.suggestionsByVisibility = { listOf(kotlin, compose) }
        val model = model()
        choose(model)
        source.suggestionsByVisibility = { listOf(kotlinReversed, compose) }
        model.deleteAlias("x")
        assertEquals(kotlinReversed, model.row().suggestion)
        return model.row()
    }

    @Test fun chosenDirectionSurvivesReversedDefault() {
        source.aiAnswer = { MergeChoice.B }
        val ai = directionAfterReversedDefault { it.askAi(kotlin) }
        assertEquals("kotlin", ai.to.key)
        assertEquals("コトリン", ai.from.key)
        assertEquals(AiCheck.Same("kotlin"), ai.ai)

        val swappedTwice = directionAfterReversedDefault { it.flip(kotlin); it.flip(kotlin) }
        assertEquals("kotlin", swappedTwice.to.key)

        val swappedAfterAi = directionAfterReversedDefault { it.askAi(kotlin); it.flip(kotlin) }
        assertEquals("コトリン", swappedAfterAi.to.key)
        assertEquals(AiCheck.Same("kotlin"), swappedAfterAi.ai)

        val aiAfterSwap = directionAfterReversedDefault { it.flip(kotlin); source.aiAnswer = { MergeChoice.A }; it.askAi(kotlin) }
        assertEquals("kotlin", aiAfterSwap.to.key) // asked as Kotlin → コトリン, so A is Kotlin
    }

    @Test fun defaultDirectionFollowsRecompute() {
        assertEquals("コトリン", directionAfterReversedDefault { }.to.key)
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
        source.suggestionsByVisibility = { emptyList() }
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

    @Test fun manualMergeFollowsSuggestionDirectionInEitherOrderAndAfterSwap() {
        val containers = MergeSuggestion(side("containers", "Containers", 3), side("container", "Container", 2), MergeReason.PLURAL)
        source.suggestionsByVisibility = { listOf(containers) }
        source.keywordRows.value = listOf(KeywordRow("containers", "Containers", 3), KeywordRow("container", "Container", 2))
        val model = model()

        model.toggleSelection("containers")
        model.toggleSelection("container")
        model.requestManualMerge()
        assertEquals(MergeRequest("containers", "Containers", "container", "Container"), model.state.value.confirm)

        model.dismissConfirm()
        model.toggleSelection("containers")
        model.toggleSelection("container")
        model.toggleSelection("container")
        model.toggleSelection("containers")
        model.requestManualMerge()
        assertEquals(MergeRequest("containers", "Containers", "container", "Container"), model.state.value.confirm)

        model.dismissConfirm()
        model.flip(containers)
        model.requestManualMerge()
        assertEquals(MergeRequest("container", "Container", "containers", "Containers"), model.state.value.confirm)
    }

    @Test fun manualMergeFollowsAiChosenDirectionAndLaterSwap() {
        val containers = MergeSuggestion(side("containers", "Containers", 3), side("container", "Container", 2), MergeReason.PLURAL)
        source.suggestionsByVisibility = { listOf(containers) }
        source.keywordRows.value = listOf(KeywordRow("containers", "Containers", 3), KeywordRow("container", "Container", 2))
        source.aiAnswer = { MergeChoice.A } // A is Containers (shown from), so AI keeps Containers
        val model = model()

        model.askAi(containers)
        model.toggleSelection("container")
        model.toggleSelection("containers")
        model.requestManualMerge()
        assertEquals(MergeRequest("container", "Container", "containers", "Containers"), model.state.value.confirm)

        model.dismissConfirm()
        model.flip(containers)
        model.requestManualMerge()
        assertEquals(MergeRequest("containers", "Containers", "container", "Container"), model.state.value.confirm)
    }

    @Test fun manualMergeFallsBackAfterSuggestionDismissed() {
        val containers = MergeSuggestion(side("containers", "Containers", 3), side("container", "Container", 2), MergeReason.PLURAL)
        source.suggestionsByVisibility = { listOf(containers) }
        source.keywordRows.value = listOf(KeywordRow("containers", "Containers", 3), KeywordRow("container", "Container", 2))
        val model = model()

        source.suggestionsByVisibility = { emptyList() }
        model.notTheSame(containers)
        model.toggleSelection("container")
        model.toggleSelection("containers")
        model.requestManualMerge()
        assertEquals(MergeRequest("container", "Container", "containers", "Containers"), model.state.value.confirm)
    }

    @Test fun suggestedPartnersMarksBothSidesAndPreservesOrderForMultipleSuggestions() {
        val s1 = SuggestionUi(MergeSuggestion(side("a", "A"), side("b", "B"), MergeReason.MIDDLE_DOT))
        val s2 = SuggestionUi(MergeSuggestion(side("c", "C"), side("a", "A"), MergeReason.PLURAL))
        val s3 = SuggestionUi(MergeSuggestion(side("a", "A"), side("d", "D"), MergeReason.SUBSET))
        val s4 = SuggestionUi(MergeSuggestion(side("a", "A"), side("e", "E"), MergeReason.TEXT))
        val keywords = listOf("a" to "A", "b" to "B", "c" to "C", "d" to "D", "e" to "E").map { (k, v) -> KeywordRow(k, v, 1) }

        val partners = suggestedPartners(listOf(s1, s2, s3, s4), keywords)
        assertEquals(listOf("b", "c", "d", "e"), partners["a"]?.map { it.key })
        assertEquals(listOf("a"), partners["b"]?.map { it.key })
        assertEquals(listOf("a"), partners["c"]?.map { it.key })
        assertEquals(listOf("a"), partners["d"]?.map { it.key })
        assertEquals(listOf("a"), partners["e"]?.map { it.key })
    }

    @Test fun suggestedPartnersExcludesKeywordsNotInVisibleList() {
        val privatePair = SuggestionUi(MergeSuggestion(side("public", "Public"), side("secret", "Secret"), MergeReason.TEXT))
        val visibleOnly = listOf(
            KeywordRow("public", "Public", 2),
            KeywordRow("kotlin", "Kotlin", 3),
            KeywordRow("コトリン", "コトリン", 1)
        )
        val partners = suggestedPartners(listOf(privatePair, SuggestionUi(kotlin)), visibleOnly)
        assertNull(partners["public"])
        assertNull(partners["secret"])
        assertEquals(listOf("コトリン"), partners["kotlin"]?.map { it.key })
    }

    @Test fun hidingPrivateClearsSuggestionsAndPartnersBeforeAsyncLoadsFinish() {
        val privatePair = MergeSuggestion(side("public", "Public"), side("secret", "Secret"), MergeReason.TEXT)
        source.suggestionsByVisibility = { if (it) listOf(privatePair, kotlin) else listOf(kotlin) }
        val publicKeywords = MutableSharedFlow<List<KeywordRow>>(extraBufferCapacity = 1)
        val initialKeywords = listOf(
            KeywordRow("public", "Public", 2),
            KeywordRow("secret", "Secret", 1),
            KeywordRow("kotlin", "Kotlin", 3),
            KeywordRow("コトリン", "コトリン", 1)
        )
        source.keywordsFlow = publicKeywords
        val model = model()
        publicKeywords.tryEmit(initialKeywords)
        assertEquals(listOf("secret"), suggestedPartners(model.state.value.suggestions, model.state.value.keywords)["public"]?.map { it.key })

        // Private turns off while BOTH the filtered keywords flow and recompute() are still pending.
        val recomputeGate = CompletableDeferred<Unit>()
        source.suggestionGates += recomputeGate
        visible.value = false
        assertTrue(model.state.value.suggestions.isEmpty())
        assertTrue(suggestedPartners(model.state.value.suggestions, model.state.value.keywords).isEmpty())

        // Filtered keywords arrive and recompute finishes: only non-private suggestions and partners return.
        publicKeywords.tryEmit(initialKeywords.filterNot { it.key == "secret" })
        recomputeGate.complete(Unit)
        val afterRecompute = suggestedPartners(model.state.value.suggestions, model.state.value.keywords)
        assertNull(afterRecompute["public"])
        assertNull(afterRecompute["secret"])
        assertEquals(listOf("コトリン"), afterRecompute["kotlin"]?.map { it.key })
    }

    @Test fun hidingPrivatePreservesPublicPairDirectionAndAiResult() {
        val privatePair = MergeSuggestion(side("public", "Public"), side("secret", "Secret"), MergeReason.TEXT)
        source.suggestionsByVisibility = { if (it) listOf(privatePair, kotlin, compose) else listOf(kotlin, compose) }
        source.keywordRows.value = listOf(
            KeywordRow("public", "Public", 2),
            KeywordRow("secret", "Secret", 1),
            KeywordRow("kotlin", "Kotlin", 3),
            KeywordRow("コトリン", "コトリン", 1),
            KeywordRow("compose", "Compose", 1),
            KeywordRow("jetpackcompose", "Jetpack Compose", 4)
        )
        source.aiAnswer = { MergeChoice.A } // A is Compose
        val model = model()
        model.flip(kotlin)
        model.askAi(compose)
        assertEquals("コトリン", model.row(1).to.key)
        assertEquals(AiCheck.Same("compose"), model.row(2).ai)

        // Hide Private while recompute is gated: suggestions clear immediately, then public state restores on recompute.
        val recomputeGate = CompletableDeferred<Unit>()
        source.suggestionGates += recomputeGate
        visible.value = false
        assertTrue(model.state.value.suggestions.isEmpty())
        assertTrue(suggestedPartners(model.state.value.suggestions, model.state.value.keywords).isEmpty())

        recomputeGate.complete(Unit)
        assertEquals(listOf(kotlin, compose), model.state.value.suggestions.map { it.suggestion })
        assertEquals("コトリン", model.row(0).to.key)
        assertEquals("compose", model.row(1).to.key)
        assertEquals(AiCheck.Same("compose"), model.row(1).ai)

        // Manual merge on the swapped public pair still follows the preserved direction.
        model.toggleSelection("kotlin")
        model.toggleSelection("コトリン")
        model.requestManualMerge()
        assertEquals(MergeRequest("kotlin", "Kotlin", "コトリン", "コトリン"), model.state.value.confirm)
    }

    @Test fun aiAnswerArrivingWhilePrivateIsHidingPreservesPublicPairResult() {
        val privatePair = MergeSuggestion(side("public", "Public"), side("secret", "Secret"), MergeReason.TEXT)
        source.suggestionsByVisibility = { if (it) listOf(privatePair, compose) else listOf(compose) }
        val aiGate = CompletableDeferred<Unit>()
        source.aiGate = aiGate
        source.aiAnswer = { MergeChoice.A } // A is Compose
        val model = model()
        model.askAi(compose)

        val recomputeGate = CompletableDeferred<Unit>()
        source.suggestionGates += recomputeGate
        visible.value = false
        assertTrue(model.state.value.suggestions.isEmpty())

        // AI answer lands while rows are stashed, before recompute finishes.
        aiGate.complete(Unit)
        recomputeGate.complete(Unit)
        assertEquals(listOf(compose), model.state.value.suggestions.map { it.suggestion })
        assertEquals("compose", model.row(0).to.key)
        assertEquals(AiCheck.Same("compose"), model.row(0).ai)
    }

    @Test fun hideShowHideBeforeRecomputePreservesSwappedPublicDirection() {
        val privatePair = MergeSuggestion(side("public", "Public"), side("secret", "Secret"), MergeReason.TEXT)
        source.suggestionsByVisibility = { if (it) listOf(privatePair, kotlin) else listOf(kotlin) }
        val model = model()
        model.flip(kotlin)
        assertEquals("コトリン", model.row(1).to.key)

        val gate1 = CompletableDeferred<Unit>()
        val gate2 = CompletableDeferred<Unit>()
        val gate3 = CompletableDeferred<Unit>()
        source.suggestionGates += listOf(gate1, gate2, gate3)
        visible.value = false
        visible.value = true
        visible.value = false
        assertTrue(model.state.value.suggestions.isEmpty())

        gate3.complete(Unit)
        assertEquals(listOf(kotlin), model.state.value.suggestions.map { it.suggestion })
        assertEquals("コトリン", model.row(0).to.key)
    }

    @Test fun loadingEndsWithPartnersReadyImmediately() {
        val gate = CompletableDeferred<Unit>()
        source.suggestionGates += gate
        source.keywordRows.value = listOf(
            KeywordRow("kotlin", "Kotlin", 3),
            KeywordRow("コトリン", "コトリン", 1),
            KeywordRow("compose", "Compose", 1),
            KeywordRow("jetpackcompose", "Jetpack Compose", 4)
        )
        val model = model()
        assertTrue(model.state.value.loading)
        gate.complete(Unit)
        assertFalse(model.state.value.loading)
        val partners = suggestedPartners(model.state.value.suggestions, model.state.value.keywords)
        assertEquals(listOf("コトリン"), partners["kotlin"]?.map { it.key })
        assertEquals(listOf("kotlin"), partners["コトリン"]?.map { it.key })
        assertEquals(listOf("jetpackcompose"), partners["compose"]?.map { it.key })
        assertEquals(listOf("compose"), partners["jetpackcompose"]?.map { it.key })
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
        assertEquals(AiCheck.Same("コトリン"), row.ai)
    }

    @Test fun askAiDifferentWhileBusyIsShownAndWritesNothing() {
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
        assertEquals(AiCheck.Different, model.row().ai)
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
