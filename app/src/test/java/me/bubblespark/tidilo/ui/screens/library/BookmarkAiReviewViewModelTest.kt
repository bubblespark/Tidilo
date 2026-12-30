package me.bubblespark.tidilo.ui.screens.library

import androidx.lifecycle.SavedStateHandle
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.service.AiCoreExecutionException
import me.bubblespark.tidilo.service.AiGenerationBlocked
import me.bubblespark.tidilo.service.AiProposalPageException
import me.bubblespark.tidilo.service.ProposedKeyword
import me.bubblespark.tidilo.service.TaggingResult
import me.bubblespark.tidilo.ui.components.AxisChoice
import me.bubblespark.tidilo.ui.components.TagChip
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BookmarkAiReviewViewModelTest {
    private val tag = Tag("Tool", "Tech", listOf("Kotlin"))

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun aWeakerFormOfACurrentKeywordIsNotOffered() {
        fun offered(current: String, vararg proposed: String) = reviewOf(
            TaggingResult(null, null, null, proposed.map { ProposedKeyword(it, inText = true) }), tag.copy(entities = listOf(current))
        ).proposedChips.map { it.value }
        assertEquals(listOf("Rust"), offered("Nintendo Switch 2", "Switch 2", "Rust"))
        assertEquals(listOf("Nintendo Switch 2"), offered("Switch 2", "Nintendo Switch 2"))
        assertEquals(emptyList<String>(), offered("Acme 1", "Acme 1（AB-1）"))
        assertEquals(listOf("Acme 1"), offered("Acme 1（AB-1）", "Acme 1"))
    }

    @Test fun restoredAttemptWaitsForAnExplicitRetry() = runTest {
        val model = BookmarkAiReviewViewModel(SavedStateHandle(mapOf("attemptStarted" to true)))
        val proposal = TaggingResult("Summary", null, null)

        model.generate(tag) { throw AssertionError("Restoring review must not start generation") }
        assertEquals(AiReviewUiState.RestoredAttempt, model.state.value)

        model.generate(tag, retry = true) { Result.success(proposal) }
        assertEquals(AiReviewUiState.Success(reviewOf(proposal, tag)), model.state.value)
    }

    @Test fun completedAttemptRestoresWithoutStartingAnotherProposal() = runTest {
        val savedState = SavedStateHandle()
        val proposal = TaggingResult("Summary", null, null)
        val original = BookmarkAiReviewViewModel(savedState)
        original.generate(tag) { Result.success(proposal) }
        assertEquals(AiReviewUiState.Success(reviewOf(proposal, tag)), original.state.value)

        val restored = BookmarkAiReviewViewModel(savedState)
        restored.generate(tag) { throw AssertionError("Restoring a completed review must not generate again") }
        assertEquals(AiReviewUiState.RestoredAttempt, restored.state.value)
    }

    @Test fun restoredAttemptShowsUnavailableWhenExplicitRetryIsBlocked() = runTest {
        val model = BookmarkAiReviewViewModel(SavedStateHandle(mapOf("attemptStarted" to true)))
        val readiness = AiCoreReadiness.Status(FeatureStatus.DOWNLOADABLE)
        var calls = 0
        val generate: suspend () -> Result<TaggingResult> = {
            calls++
            Result.failure(AiGenerationBlocked(readiness))
        }

        model.generate(tag, proposal = generate)
        assertEquals(0, calls)
        assertEquals(AiReviewUiState.RestoredAttempt, model.state.value)

        model.generate(tag, retry = true, proposal = generate)
        assertEquals(1, calls)
        assertEquals(AiReviewUiState.Unavailable(readiness), model.state.value)
    }

    @Test fun sdkExecutionErrorsSelectTheirReviewMessages() = runTest {
        val cases = mapOf(
            ErrorCode.BUSY to R.string.ai_review_busy,
            ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED to R.string.ai_review_quota,
            ErrorCode.BACKGROUND_USE_BLOCKED to R.string.ai_review_background,
            ErrorCode.STRUCTURED_OUTPUT_MAX_TOKENS_ERROR to R.string.ai_review_try_again,
            ErrorCode.UNKNOWN to R.string.ai_review_try_again
        )
        for ((code, message) in cases) {
            val model = BookmarkAiReviewViewModel(SavedStateHandle())
            model.generate(tag) { Result.failure(AiCoreExecutionException(code, "SDK error")) }
            assertEquals(AiReviewUiState.Error(message), model.state.value)
        }
    }

    @Test fun onlyPageAcquisitionFailuresOfferBrowserRecovery() = runTest {
        val model = BookmarkAiReviewViewModel(SavedStateHandle())
        model.generate(tag) { Result.failure(AiProposalPageException("HTTP error 403")) }
        assertEquals(AiReviewUiState.Error(R.string.ai_review_page_unavailable), model.state.value)

        model.generate(tag, retry = true) { Result.failure(IllegalArgumentException("Invalid proposal")) }
        assertEquals(AiReviewUiState.Error(R.string.ai_review_try_again), model.state.value)
    }

    private fun proposal(vararg keywords: Pair<String, Boolean>, category: String? = null, subcategory: String? = null) =
        TaggingResult(null, category, subcategory, keywords.map { (value, inText) -> ProposedKeyword(value, inText) })

    /** The review state after generating [result] for a bookmark holding [current], then [taps]. */
    private fun review(result: TaggingResult, current: Tag, taps: BookmarkAiReviewViewModel.() -> Unit = {}): AiReview {
        val model = BookmarkAiReviewViewModel(SavedStateHandle())
        model.generate(current) { Result.success(result) }
        model.taps()
        return (model.state.value as AiReviewUiState.Success).review
    }

    private fun keywords(count: Int) = Tag("Tool", "Tech", List(count) { "E$it" })

    /** Apply adds nothing and does not clear; only [AiReview.declined] could remove a stored keyword. */
    private fun assertKeepsKeywords(review: AiReview) {
        assertNull(review.entities)
        assertEquals(emptyList<String>(), review.added)
    }

    private fun List<TagChip>.selected() = filter { it.selected }.map { it.value }

    @Test fun currentKeywordsComeFirstAndRemainingPlacesGoToProposalsInTheText() = runTest {
        val review = review(proposal("D" to false, "A" to true, "B" to true, "C" to true), keywords(8))
        assertEquals(keywords(8).entities, review.currentChips.selected())
        assertEquals(listOf("D", "A", "B", "C"), review.proposedChips.map { it.value })
        assertEquals(listOf("A", "B"), review.proposedChips.selected())
        assertEquals(10, review.selectedCount)
        assertEquals(listOf("A", "B"), review.added)
        assertNull(review.entities)
    }

    @Test fun tenCurrentKeywordsStaySelected() = runTest {
        val review = review(proposal("A" to true), keywords(10))
        assertEquals(keywords(10).entities, review.currentChips.selected())
        assertEquals(emptyList<String>(), review.proposedChips.selected())
        assertKeepsKeywords(review)
    }

    @Test fun moreThanTenStoredKeywordsSelectNoProposal() = runTest {
        val review = review(proposal("A" to true), keywords(12))
        assertEquals(12, review.selectedCount)
        assertEquals(emptyList<String>(), review.proposedChips.selected())
        assertKeepsKeywords(review)
    }

    @Test fun aProposalMatchingACurrentKeywordAddsNoChip() = runTest {
        // The service has already resolved `コトリン` to `Kotlin`; a spelling variant matches by key.
        for (proposed in listOf("Kotlin", "kotlin")) {
            val before = review(proposal(proposed to true), tag)
            assertEquals(listOf(TagChip("Kotlin", selected = true)), before.currentChips)
            assertEquals(emptyList<TagChip>(), before.proposedChips)

            val after = review(proposal(proposed to true), tag) { toggleKeyword("Kotlin") }
            assertEquals(emptyList<String>(), after.entities)
            assertEquals(listOf("Kotlin"), after.declined)
        }
    }

    @Test fun anUntouchedSelectionWritesNoKeywords() = runTest {
        assertKeepsKeywords(review(proposal("React" to false), tag))
        val backAndForth = review(proposal("React" to false), tag) { repeat(2) { toggleKeyword("Kotlin") }; repeat(2) { toggleKeyword("React") } }
        assertKeepsKeywords(backAndForth)
        assertEquals(listOf("React"), backAndForth.declined)
    }

    @Test fun deselectingEveryProposalClearsKeywordsEvenWhenNoneWereStored() = runTest {
        val cleared = review(proposal("A" to true), Tag("Tool", "Tech")) { toggleKeyword("A") }
        assertEquals(emptyList<String>(), cleared.entities)
        assertKeepsKeywords(review(proposal("A" to false), Tag("Tool", "Tech")))
    }

    @Test fun aProposalTurnedOnAndOffAgainIsDeclined() = runTest {
        // "A" starts unselected because ten keywords are stored, "B" because the page does not mention it.
        val review = review(proposal("A" to true, "B" to false), keywords(10)) {
            toggleKeyword("E9"); repeat(2) { toggleKeyword("A") }; toggleKeyword("E9")
        }
        assertEquals(listOf("A"), review.declined)
        assertKeepsKeywords(review)
        assertEquals(emptyList<String>(), review(proposal("A" to false), tag) { repeat(3) { toggleKeyword("A") } }.declined)
    }

    @Test fun aChipKeepsItsGroupAndPositionWhenTurnedOff() = runTest {
        val review = review(proposal("A" to true, "B" to true), keywords(2)) { toggleKeyword("E0"); toggleKeyword("A") }
        assertEquals(listOf("E0", "E1"), review.currentChips.map { it.value })
        assertEquals(listOf("E1"), review.currentChips.selected())
        assertEquals(listOf("A", "B"), review.proposedChips.map { it.value })
        assertEquals(listOf("B"), review.proposedChips.selected())
        assertEquals(listOf("E0", "A"), review.declined)
    }

    @Test fun clearingEveryChipWritesAnEmptyList() = runTest {
        val review = review(proposal("A" to true), tag) { toggleKeyword("Kotlin"); toggleKeyword("A") }
        assertEquals(emptyList<String>(), review.entities)
    }

    @Test fun theEleventhKeywordIsRefusedWithTheLimit() = runTest {
        val refused = review(proposal("A" to true), keywords(10)) { toggleKeyword("A") }
        assertTrue(refused.limitReached)
        assertKeepsKeywords(refused)

        val freed = review(proposal("A" to true), keywords(10)) { toggleKeyword("A"); toggleKeyword("E9") }
        assertFalse(freed.limitReached)

        val swapped = review(proposal("A" to true), keywords(10)) { toggleKeyword("E9"); toggleKeyword("A") }
        assertFalse(swapped.limitReached)
        assertEquals(listOf("A") to listOf("E9"), swapped.added to swapped.declined)
    }

    @Test fun anAxisStartsSelectedOnlyWhenTheStoredOneIsEmpty() = runTest {
        val proposal = proposal(category = "Article", subcategory = "Game")
        val review = review(proposal, Tag("Tool", "None"))
        assertEquals(AxisChoice("Article", selected = false), review.category)
        assertEquals(AxisChoice("Game", selected = true), review.subcategory)

        val toggled = review(proposal, Tag("Tool", "None")) { toggleCategory() }
        assertEquals(AxisChoice("Article", selected = true), toggled.category)
        assertEquals(AxisChoice("Game", selected = true), toggled.subcategory)
        assertEquals(AxisChoice("Game", selected = false), review(proposal, Tag("Tool", "None")) { toggleSubcategory() }.subcategory)
        assertNull(review(proposal(category = "Tool"), tag).category)
        for (empty in listOf(null, " ")) assertEquals(AxisChoice("Game", selected = true), review(proposal, Tag("Tool", empty)).subcategory)
    }
}
