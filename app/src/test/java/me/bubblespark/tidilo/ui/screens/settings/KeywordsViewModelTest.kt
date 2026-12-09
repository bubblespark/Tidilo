package me.bubblespark.tidilo.ui.screens.settings

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
    private val kotlin = MergeSuggestion(side("コトリン", "コトリン"), side("kotlin", "Kotlin", 3), MergeReason.TEXT, evidenceThin = true)
    private val compose = MergeSuggestion(side("compose", "Compose"), side("jetpackcompose", "Jetpack Compose"), MergeReason.SUBSET, evidenceThin = false)
    private fun undoOf(from: String, to: String) = MergeUndo(from, to, from, to, emptyList(), emptyMap(),
        MergeTables(emptyList(), emptySet(), emptyList()), MergeTables(emptyList(), emptySet(), emptyList()))

    private class FakeSource : KeywordsSource {
        var suggestionsByVisibility: (Boolean) -> List<MergeSuggestion> = { emptyList() }
        val suggestionCalls = mutableListOf<Boolean>()
        val keywordRows = MutableStateFlow<List<KeywordRow>>(emptyList())
        val calls = mutableListOf<String>()
        var mergeResult: () -> MergeUndo? = { null }
        var undoResult = true
        var aiAnswer: () -> MergeChoice? = { MergeChoice.B }
        var aiGate: CompletableDeferred<Unit>? = null
        var mergeGate: CompletableDeferred<Unit>? = null

        override suspend fun suggestions(showPrivate: Boolean): List<MergeSuggestion> {
            suggestionCalls += showPrivate
            return suggestionsByVisibility(showPrivate)
        }
        override fun keywords(showPrivate: Boolean): Flow<List<KeywordRow>> = keywordRows
        override fun aliases(showPrivate: Boolean): Flow<List<AliasRow>> = keywordRows.map { emptyList() }
        override fun dismissals(showPrivate: Boolean): Flow<List<DismissalRow>> = keywordRows.map { emptyList() }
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
        assertFalse(model.state.value.loadingSuggestions)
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

    @Test fun askAiShownOnlyWhenReadyAndThin() {
        val model = model()
        val (thin, decisive) = model.state.value.suggestions
        assertTrue(model.state.value.canAskAi(thin))
        assertFalse(model.state.value.canAskAi(decisive))
        aiReady.value = false
        assertFalse(model.state.value.canAskAi(model.state.value.suggestions[0]))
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
}
