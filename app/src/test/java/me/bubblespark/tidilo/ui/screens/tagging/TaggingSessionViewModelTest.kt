package me.bubblespark.tidilo.ui.screens.tagging

import com.google.mlkit.genai.common.GenAiException.ErrorCode
import java.net.SocketTimeoutException
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.SessionVocabulary
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.parser.ArticleAccessBlocked
import me.bubblespark.tidilo.parser.ArticleHttpFailure
import me.bubblespark.tidilo.parser.PageTagSource
import me.bubblespark.tidilo.parser.PreparedArticle
import me.bubblespark.tidilo.parser.StandardClassification
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.service.InferenceOutcome
import me.bubblespark.tidilo.service.SessionModel
import me.bubblespark.tidilo.service.TaggingFeatures
import me.bubblespark.tidilo.service.TaggingPrompt
import me.bubblespark.tidilo.service.TaggingProposal
import me.bubblespark.tidilo.ui.components.AxisChoice
import me.bubblespark.tidilo.ui.components.TagChip
import me.bubblespark.tidilo.ui.components.axisChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaggingSessionViewModelTest {
    private fun row(id: String, category: String? = null, subcategory: String? = null) =
        SessionBookmarkRow(id, "https://fixture.invalid/$id", id, "fixture.invalid", null, category, subcategory, 1L, null)

    private fun page(url: String, tags: List<String> = emptyList(), description: String = "") = WebArticle(
        PreparedArticle(url, "Kotlin title", "Site", description, "Body text. Second sentence.", null, false), StandardClassification(),
        tags.map { PageTagSource(it, delimited = false) }, null, null, null
    )

    private val proposed = InferenceOutcome.Proposed(TaggingProposal(listOf("Kotlin"), "Reference", "Tech"), parsed = true)

    private inner class FakeModel : SessionModel {
        override val features = TaggingFeatures(structuredOutput = false, prefixCaching = false)
        val prompts = mutableListOf<String>()
        val sent = mutableListOf<TaggingPrompt>()
        var gate: CompletableDeferred<Unit>? = null
        var outcome: (String) -> InferenceOutcome = { proposed }
        var closed = false
        override suspend fun propose(prompt: TaggingPrompt): InferenceOutcome {
            val id = prompt.suffix.substringAfter("fixture.invalid/").substringBefore("\n")
            prompts += id
            sent += prompt
            gate?.await()
            return outcome(id)
        }
        override fun close() { closed = true }
    }

    private inner class FakeSource(var queue: List<SessionBookmarkRow>) : TaggingSessionSource {
        val model = FakeModel()
        var starts = 0
        var startGate: CompletableDeferred<Unit>? = null
        var available = true
        val fetched = mutableListOf<String>()
        var fetchError: (String) -> Exception? = { null }
        var pageTags: List<String> = emptyList()
        var description: (String) -> String = { "" }
        var vocabulary = SessionVocabulary(listOf("Kotlin"), emptyMap())
        val accepted = mutableListOf<List<Any?>>()
        val skipped = mutableListOf<String>()
        var missing = emptySet<String>()
        var storedEntities: (String, List<String>) -> List<String> = { _, entities -> entities }
        var acceptGate: CompletableDeferred<Unit>? = null
        var discoverRefreshes = 0

        override suspend fun start(): SessionStart? {
            starts++
            startGate?.await()
            return if (available) SessionStart(model, queue, vocabulary) else null
        }
        override suspend fun fetch(url: String): WebArticle {
            val id = url.substringAfterLast('/')
            fetched += id
            fetchError(id)?.let { throw it }
            return page(url, pageTags, description(id))
        }
        override suspend fun accept(id: String, entities: List<String>, category: String?, subcategory: String?): List<String>? {
            acceptGate?.await()
            accepted += listOf(id, entities, category, subcategory)
            return if (id in missing) null else storedEntities(id, entities)
        }
        override fun skip(id: String) { skipped += id }
        override fun requestDiscoverRefresh() { discoverRefreshes++ }
    }

    private fun TestScope.session(source: FakeSource): TaggingSessionViewModel =
        TaggingSessionViewModel(source, backgroundScope, StandardTestDispatcher(testScheduler)).also { it.setForeground(true); runCurrent() }

    private fun TaggingSessionViewModel.ready() = state.value.card as SessionCard.Ready

    private fun rows(n: Int) = (1..n).map { row("b$it") }

    @Test
    fun startUnavailableEnds() = runTest {
        val vm = session(FakeSource(rows(3)).apply { available = false })
        assertEquals(SessionEnd.Unavailable, vm.state.value.finished)
    }

    @Test
    fun reviewsInQueueOrder() = runTest {
        val source = FakeSource(rows(3))
        val vm = session(source)
        repeat(3) { vm.skip(); runCurrent() }
        assertEquals(listOf("b1", "b2", "b3"), source.skipped)
        assertEquals(SessionEnd.NothingLeft(3), vm.state.value.finished)
    }

    @Test
    fun stopsAfterTenReviews() = runTest {
        val source = FakeSource(rows(12))
        val vm = session(source)
        repeat(10) { vm.skip(); runCurrent() }
        assertEquals(SessionEnd.Completed(10, remaining = 2), vm.state.value.finished)
        assertFalse("b11" in source.fetched)
    }

    @Test
    fun totalNeverExceedsWhatIsLeft() = runTest {
        assertEquals(6, session(FakeSource(rows(6))).state.value.total)
        assertEquals(10, session(FakeSource(rows(12))).state.value.total)
    }

    @Test
    fun emptyQueueEndsNothingLeft() = runTest {
        assertEquals(SessionEnd.NothingLeft(0), session(FakeSource(emptyList())).state.value.finished)
    }

    @Test
    fun fetchFailureShowsReasonAndDoesNotCount() = runTest {
        val source = FakeSource(rows(3)).apply { fetchError = { if (it == "b1") ArticleHttpFailure(404) else null } }
        val vm = session(source)
        assertEquals(SessionCard.Failed(row("b1"), CardFailure.HTTP), vm.state.value.card)
        vm.next(); runCurrent()
        assertEquals("b2", vm.ready().bookmark.id)
        assertEquals(0, vm.state.value.reviewed)
    }

    @Test
    fun blockedAndIoErrorsAreClassified() {
        assertEquals(CardFailure.BLOCKED, failureOf(ArticleAccessBlocked()))
        assertEquals(CardFailure.HTTP, failureOf(ArticleHttpFailure(500)))
        assertEquals(CardFailure.OFFLINE, failureOf(SocketTimeoutException()))
        assertEquals(CardFailure.EXTRACTION, failureOf(IllegalArgumentException("Article is not HTML")))
        assertEquals(CardFailure.EXTRACTION, failureOf(IllegalStateException()))
    }

    @Test
    fun threeFailuresInARowEnd() = runTest {
        val source = FakeSource(rows(5)).apply { fetchError = { ArticleHttpFailure(500) } }
        val vm = session(source)
        vm.next(); runCurrent()
        vm.next(); runCurrent()
        assertEquals(SessionEnd.TooManyFailures(0), vm.state.value.finished)
    }

    @Test
    fun failureCounterResetsAfterAReadyCard() = runTest {
        val source = FakeSource(rows(6)).apply { fetchError = { if (it in setOf("b1", "b2", "b4", "b5")) ArticleHttpFailure(500) else null } }
        val vm = session(source)
        vm.next(); runCurrent()
        vm.next(); runCurrent()
        assertEquals("b3", vm.ready().bookmark.id)
        vm.skip(); runCurrent()
        vm.next(); runCurrent()
        assertTrue(vm.state.value.card is SessionCard.Failed)
        assertNull(vm.state.value.finished)
    }

    @Test
    fun prefetchStartsWhenCardIsReady() = runTest {
        val source = FakeSource(rows(3))
        source.model.gate = CompletableDeferred()
        val vm = session(source)
        assertEquals(listOf("b1"), source.fetched)
        source.model.gate!!.complete(Unit); runCurrent()
        assertEquals(listOf("b1", "b2"), source.fetched)
        vm.accept(); runCurrent()
        assertEquals("b2", vm.ready().bookmark.id)
        assertEquals(listOf("b1", "b2", "b3"), source.fetched)
    }

    @Test
    fun acceptWritesSelectedEntitiesAndKeptAxes() = runTest {
        val source = FakeSource(listOf(row("b1"), row("b2")))
        source.pageTags = listOf("Android")
        val vm = session(source)
        vm.toggleChip("Android")
        vm.toggleSubcategory()
        vm.accept(); runCurrent()
        assertEquals(listOf(listOf("b1", listOf("Kotlin", "Android"), "Reference", null)), source.accepted)
        assertEquals(1, vm.state.value.reviewed)
    }

    private fun proposing(vararg entities: String): (String) -> InferenceOutcome =
        { InferenceOutcome.Proposed(TaggingProposal(entities.toList(), null, null), parsed = true) }

    private fun TaggingPrompt.preferred() = suffix.lineSequence().firstOrNull { it.startsWith("Preferred spellings") }?.substringAfterLast(": ")

    @Test
    fun promptCarriesOnlyEntitiesThePageMentionsAndKeepsItsPrefix() = runTest {
        val source = FakeSource(rows(3)).apply {
            vocabulary = SessionVocabulary(listOf("Kotlin", "Docker", "Rust"), emptyMap())
            description = { if (it == "b2") "Docker images" else "" }
        }
        val vm = session(source)
        repeat(2) { vm.skip(); runCurrent() }
        assertEquals(listOf("Kotlin", "Kotlin, Docker", "Kotlin"), source.model.sent.map { it.preferred() })
        assertEquals(1, source.model.sent.map { it.prefix }.distinct().size)
    }

    @Test
    fun keywordMissingFromThePageStartsUnselected() = runTest {
        val source = FakeSource(rows(2))
        source.model.outcome = proposing("Kotlin", "React")
        val vm = session(source)
        assertEquals(listOf(TagChip("Kotlin", false, true), TagChip("React", false, false)), vm.ready().chips)
        vm.accept(); runCurrent()
        vm.toggleChip("React")
        vm.accept(); runCurrent()
        assertEquals(listOf(listOf("Kotlin"), listOf("Kotlin", "React")), source.accepted.map { it[1] })
    }

    @Test
    fun aliasInTheTextSelectsItsTarget() = runTest {
        val source = FakeSource(rows(1)).apply {
            vocabulary = SessionVocabulary(listOf("Kubernetes"), mapOf("k8s" to "kubernetes"))
            description = { "Running k8s" }
        }
        source.model.outcome = proposing("Kubernetes")
        assertTrue(session(source).ready().chips.single().selected)
    }

    @Test
    fun nothingGroundedLeavesAcceptUnavailable() = runTest {
        val source = FakeSource(rows(2))
        source.model.outcome = proposing("React")
        val vm = session(source)
        assertFalse(vm.ready().hasSelection)
        vm.accept(); runCurrent()
        assertTrue(source.accepted.isEmpty())
        vm.skip(); runCurrent()
        assertEquals("b2", vm.ready().bookmark.id)
    }

    @Test
    fun dropsUngroundedPromptExamplesAndKeepsMentionedOnes() = runTest {
        val unmentioned = FakeSource(rows(1)).apply {
            model.outcome = proposing("Kotlin", "MDN", "Android Docs", "Wikipedia", "React")
        }
        assertEquals(
            listOf(TagChip("Kotlin", false, true), TagChip("React", false, false)),
            session(unmentioned).ready().chips
        )

        val mentioned = FakeSource(rows(1)).apply {
            description = { "About Wikipedia and X（旧Twitter）" }
            model.outcome = proposing("Kotlin", "MDN", "Wikipedia", "X")
        }
        assertEquals(
            listOf(TagChip("Kotlin", false, true), TagChip("Wikipedia", false, true), TagChip("X", false, true)),
            session(mentioned).ready().chips
        )

        val xmlOnly = FakeSource(rows(1)).apply {
            description = { "XML parser" }
            model.outcome = proposing("Kotlin", "X")
        }
        assertEquals(listOf(TagChip("Kotlin", false, true)), session(xmlOnly).ready().chips)

        val withPageTag = FakeSource(rows(1)).apply {
            pageTags = listOf("Wikipedia")
            model.outcome = proposing("Kotlin", "Wikipedia")
        }
        assertEquals(
            listOf(TagChip("Kotlin", false, true), TagChip("Wikipedia", true, false)),
            session(withPageTag).ready().chips
        )
    }

    @Test
    fun axisPreselectedOnlyWhenEmpty() {
        assertEquals(AxisChoice("Tool", selected = false), axisChoice("Tool", "Reference"))
        assertEquals(AxisChoice("Tool", selected = true), axisChoice("Tool", "None"))
        assertEquals(AxisChoice("Tool", selected = true), axisChoice("Tool", null))
    }

    @Test
    fun matchingAxisIsNotOffered() = runTest {
        val vm = session(FakeSource(listOf(row("b1", category = "reference"))))
        assertNull(vm.ready().category)
        assertEquals(AxisChoice("Tech", selected = true), vm.ready().subcategory)
    }

    @Test
    fun pageTagsAppearUnselectedAndDedupedAgainstModel() = runTest {
        val source = FakeSource(rows(1)).apply { pageTags = listOf("kotlin", "Android") }
        val vm = session(source)
        assertEquals(listOf(TagChip("Kotlin", false, true), TagChip("Android", true, false)), vm.ready().chips)
    }

    @Test
    fun selectionStopsAtTenChips() = runTest {
        val source = FakeSource(rows(1)).apply { pageTags = listOf("P1", "P2"); description = { (1..10).joinToString(" ") { "E$it" } } }
        source.model.outcome = {
            InferenceOutcome.Proposed(TaggingProposal((1..10).map { "E$it" }, null, null), parsed = true)
        }
        val vm = session(source)
        vm.toggleChip("P1")
        assertEquals(10, vm.ready().chips.count { it.selected })
        vm.toggleChip("E1"); vm.toggleChip("P1")
        assertTrue(vm.ready().chips.first { it.value == "P1" }.selected)
    }

    @Test
    fun skipRecordsAndWritesNothing() = runTest {
        val source = FakeSource(rows(2))
        val vm = session(source)
        vm.skip(); runCurrent()
        assertEquals(listOf("b1"), source.skipped)
        assertTrue(source.accepted.isEmpty())
        assertEquals(1, vm.state.value.reviewed)
    }

    @Test
    fun doubleAcceptCommitsOnce() = runTest {
        val source = FakeSource(rows(3)).apply { acceptGate = CompletableDeferred() }
        val vm = session(source)
        vm.accept(); vm.accept(); vm.skip(); runCurrent()
        source.acceptGate!!.complete(Unit); runCurrent()
        assertEquals(1, source.accepted.size)
        assertTrue(source.skipped.isEmpty())
        assertEquals("b2", vm.ready().bookmark.id)
    }

    @Test
    fun selectionFrozenWhileCommittingAndEditableAfterAFailedSave() = runTest {
        val source = FakeSource(rows(2)).apply { acceptGate = CompletableDeferred(); pageTags = listOf("Android") }
        val vm = session(source)
        vm.accept(); runCurrent()
        vm.toggleChip("Android"); vm.toggleCategory()
        assertFalse(vm.ready().chips.last().selected)
        assertEquals(true, vm.ready().category?.selected)
        source.acceptGate!!.completeExceptionally(IllegalStateException("disk full")); runCurrent()
        assertFalse(vm.state.value.committing)
        vm.toggleChip("Android")
        assertTrue(vm.ready().chips.last().selected)
    }

    @Test
    fun queueEndAfterAFailureSaysSo() = runTest {
        val source = FakeSource(rows(2)).apply { fetchError = { if (it == "b1") ArticleHttpFailure(500) else null } }
        val vm = session(source)
        vm.next(); runCurrent()
        vm.skip(); runCurrent()
        assertEquals(SessionEnd.NothingLeft(1, hadFailures = true), vm.state.value.finished)
    }

    @Test
    fun acceptOnMissingBookmarkAdvancesWithoutCounting() = runTest {
        val source = FakeSource(rows(2)).apply { missing = setOf("b1") }
        val vm = session(source)
        vm.accept(); runCurrent()
        assertEquals(0, vm.state.value.reviewed)
        assertEquals("b2", vm.ready().bookmark.id)
    }

    @Test
    fun stopDuringStartCancelsAndRestarts() = runTest {
        val source = FakeSource(rows(2)).apply { startGate = CompletableDeferred() }
        val vm = session(source)
        assertTrue(vm.state.value.starting)
        vm.setForeground(false); runCurrent()
        source.startGate = null
        vm.setForeground(true); runCurrent()
        assertEquals(2, source.starts)
        assertEquals("b1", vm.ready().bookmark.id)
    }

    @Test
    fun backgroundCancelsInferenceAndPrefetchThenResumes() = runTest {
        val source = FakeSource(rows(3))
        val gate = CompletableDeferred<Unit>()
        source.model.gate = gate
        val vm = session(source)
        vm.setForeground(false); runCurrent()
        assertEquals(SessionCard.Paused(row("b1")), vm.state.value.card)
        source.model.gate = null
        vm.setForeground(true); runCurrent()
        assertEquals(listOf("b1", "b1"), source.model.prompts)
        assertEquals("b1", vm.ready().bookmark.id)
        assertTrue(source.accepted.isEmpty())

        // A Ready card keeps its selection across a stop; its prefetch is restarted.
        vm.toggleChip("Kotlin")
        vm.setForeground(false); runCurrent()
        vm.setForeground(true); runCurrent()
        assertFalse(vm.ready().chips.single().selected)
        assertEquals(listOf("b1", "b1", "b2", "b2"), source.fetched)
    }

    @Test
    fun pausedOutcomeWaitsForResume() = runTest {
        val source = FakeSource(rows(2))
        source.model.outcome = { InferenceOutcome.Paused }
        val vm = session(source)
        assertEquals(SessionCard.Paused(row("b1")), vm.state.value.card)
        source.model.outcome = { proposed }
        vm.resume(); runCurrent()
        assertEquals("b1", vm.ready().bookmark.id)
        assertEquals(0, vm.state.value.reviewed)
    }

    @Test
    fun quotaOnFirstCardEndsWithResumeTime() = runTest {
        val at = Instant.parse("2026-12-07T11:00:00Z")
        val source = FakeSource(rows(2))
        source.model.outcome = { InferenceOutcome.Quota(at) }
        val vm = session(source)
        assertEquals(SessionEnd.Quota(0, at), vm.state.value.finished)
        assertTrue(source.accepted.isEmpty())
        assertTrue(source.model.closed)
    }

    @Test
    fun unavailableOutcomeEndsSession() = runTest {
        val source = FakeSource(rows(2))
        source.model.outcome = { InferenceOutcome.Unavailable }
        assertEquals(SessionEnd.Unavailable, session(source).state.value.finished)
    }

    @Test
    fun busyFailureIsAnAiBusyCard() = runTest {
        val source = FakeSource(rows(2))
        source.model.outcome = { InferenceOutcome.Failed(ErrorCode.BUSY) }
        assertEquals(SessionCard.Failed(row("b1"), CardFailure.AI_BUSY), session(source).state.value.card)
    }

    @Test
    fun readyCardCarriesExcerpt() {
        val row = row("b1")
        val proposed = InferenceOutcome.Proposed(TaggingProposal.EMPTY, parsed = true)
        assertEquals("About Kotlin", readyCard(row, page(row.url, description = "About Kotlin"), proposed, emptySet()).excerpt)
        assertEquals("Body text. Second sentence.", readyCard(row, page(row.url), proposed, emptySet()).excerpt)
    }

    @Test
    fun parseFailureShowsPageTagsOnly() = runTest {
        val source = FakeSource(rows(1)).apply { pageTags = listOf("Android") }
        source.model.outcome = { InferenceOutcome.Proposed(TaggingProposal.EMPTY, parsed = false) }
        val card = session(source).ready()
        assertEquals(listOf(TagChip("Android", true, false)), card.chips)
        assertNull(card.category)
        assertFalse(card.parsed)
    }

    @Test
    fun summaryMatchesStoredCanonicalKeywordsAndDeduplicatesAcrossBookmarks() = runTest {
        val source = FakeSource(rows(2)).apply {
            storedEntities = { id, _ ->
                if (id == "b1") listOf("Kubernetes", "Kotlin") else listOf("kotlin", "Compose")
            }
        }
        val vm = session(source)
        vm.accept(); runCurrent()
        vm.accept(); runCurrent()
        assertEquals(SessionSummary(bookmarksTagged = 2, keywords = listOf("Kubernetes", "Kotlin", "Compose")), vm.state.value.summary)
    }

    @Test
    fun classificationOnlyAcceptRefreshesDiscoverWithZeroKeywords() = runTest {
        val source = FakeSource(rows(1)).apply { storedEntities = { _, _ -> emptyList() } }
        val vm = session(source)
        vm.toggleChip("Kotlin")
        vm.accept(); runCurrent()
        assertEquals(SessionEnd.NothingLeft(1), vm.state.value.finished)
        assertEquals(SessionSummary(), vm.state.value.summary)
        assertEquals(1, source.discoverRefreshes)
    }

    @Test
    fun missingBookmarkAcceptDoesNotCountOrRefreshDiscover() = runTest {
        val source = FakeSource(rows(1)).apply { missing = setOf("b1") }
        val vm = session(source)
        vm.accept(); runCurrent()
        assertEquals(SessionEnd.NothingLeft(0), vm.state.value.finished)
        assertEquals(SessionSummary(), vm.state.value.summary)
        assertEquals(0, source.discoverRefreshes)
    }

    @Test
    fun completedRemainingComputesNextBatchUpToTen() = runTest {
        val vm42 = session(FakeSource(rows(42)))
        repeat(10) { vm42.skip(); runCurrent() }
        assertEquals(SessionEnd.Completed(10, remaining = 32), vm42.state.value.finished)
        assertEquals(10, (vm42.state.value.finished as SessionEnd.Completed).nextBatch)

        val vm14 = session(FakeSource(rows(14)))
        repeat(10) { vm14.skip(); runCurrent() }
        assertEquals(SessionEnd.Completed(10, remaining = 4), vm14.state.value.finished)
        assertEquals(4, (vm14.state.value.finished as SessionEnd.Completed).nextBatch)

        val vm10 = session(FakeSource(rows(10)))
        repeat(10) { vm10.skip(); runCurrent() }
        assertEquals(SessionEnd.Completed(10, remaining = 0), vm10.state.value.finished)
        assertEquals(0, (vm10.state.value.finished as SessionEnd.Completed).nextBatch)
    }

    @Test
    fun completedRemainingExcludesFailedCardsAndHidesContinueAtZero() = runTest {
        val source = FakeSource(rows(12)).apply { fetchError = { if (it in setOf("b1", "b2")) ArticleHttpFailure(500) else null } }
        val vm = session(source)
        vm.next(); runCurrent()
        vm.next(); runCurrent()
        repeat(10) { vm.skip(); runCurrent() }
        assertEquals(SessionEnd.Completed(10, remaining = 0), vm.state.value.finished)
        assertEquals(0, (vm.state.value.finished as SessionEnd.Completed).nextBatch)
    }

    @Test
    fun continueSkipsCardsThatFailedInPreviousBatch() = runTest {
        val source = FakeSource(rows(14)).apply { fetchError = { if (it == "b1") ArticleHttpFailure(500) else null } }
        val vm = session(source)
        vm.next(); runCurrent()
        repeat(10) { vm.skip(); runCurrent() }
        assertEquals(SessionEnd.Completed(10, remaining = 3), vm.state.value.finished)

        // Eligible query still returns the failed card first alongside the 3 unvisited bookmarks.
        source.queue = listOf(row("b1"), row("b12"), row("b13"), row("b14"))
        vm.continueSession(); runCurrent()
        assertEquals("b12", vm.ready().bookmark.id)
        assertEquals(3, vm.state.value.total)
        repeat(3) { vm.skip(); runCurrent() }
        assertEquals(SessionEnd.NothingLeft(3), vm.state.value.finished)
    }

    @Test
    fun continueStartsFreshSessionAndRefreshesPerSession() = runTest {
        val source = FakeSource(rows(12))
        val vm = session(source)
        repeat(10) { vm.accept(); runCurrent() }
        assertEquals(1, source.discoverRefreshes)
        assertEquals(10, vm.state.value.summary.bookmarksTagged)

        source.queue = rows(2)
        vm.continueSession(); runCurrent()
        assertEquals(2, source.starts)
        assertEquals(0, vm.state.value.reviewed)
        assertEquals(SessionSummary(), vm.state.value.summary)
        assertEquals("b1", vm.ready().bookmark.id)

        // Skip-only second session does not refresh Discover again.
        repeat(2) { vm.skip(); runCurrent() }
        assertEquals(SessionEnd.NothingLeft(2), vm.state.value.finished)
        assertEquals(1, source.discoverRefreshes)

        // Continue is a no-op after NothingLeft.
        vm.continueSession(); runCurrent()
        assertEquals(2, source.starts)
    }

    @Test
    fun recomputesDiscoverOnceWhenSessionEnds() = runTest {
        val source = FakeSource(rows(3))
        val vm = session(source)
        vm.accept(); runCurrent()
        vm.accept(); runCurrent()
        assertEquals(0, source.discoverRefreshes)
        vm.accept(); runCurrent()
        assertEquals(1, source.discoverRefreshes)
        vm.onLeave()
        assertEquals(1, source.discoverRefreshes)
    }

    @Test
    fun earlyLeaveAfterAcceptRefreshesDiscoverOnce() = runTest {
        val source = FakeSource(rows(3))
        val vm = session(source)
        vm.accept(); runCurrent()
        assertEquals(0, source.discoverRefreshes)
        vm.onLeave()
        vm.onLeave()
        assertEquals(1, source.discoverRefreshes)
    }

    @Test
    fun leaveWhileAcceptIsInFlightRefreshesAfterWrite() = runTest {
        val source = FakeSource(rows(2)).apply { acceptGate = CompletableDeferred() }
        val vm = session(source)
        vm.accept(); runCurrent()
        vm.onLeave()
        assertEquals(0, source.discoverRefreshes)
        source.acceptGate!!.complete(Unit); runCurrent()
        assertEquals(1, source.discoverRefreshes)
    }

    @Test
    fun leaveDuringSecondAcceptRefreshesDiscoverExactlyOnceAcrossOutcomes() = runTest {
        // Case 1: second Accept stores
        val storedSource = FakeSource(rows(3))
        val vmStored = session(storedSource)
        vmStored.accept(); runCurrent()
        storedSource.acceptGate = CompletableDeferred()
        vmStored.accept(); runCurrent()
        vmStored.onLeave()
        assertEquals(0, storedSource.discoverRefreshes)
        storedSource.acceptGate!!.complete(Unit); runCurrent()
        assertEquals(1, storedSource.discoverRefreshes)

        // Case 2: second Accept finds bookmark gone
        val goneSource = FakeSource(rows(3)).apply { missing = setOf("b2") }
        val vmGone = session(goneSource)
        vmGone.accept(); runCurrent()
        goneSource.acceptGate = CompletableDeferred()
        vmGone.accept(); runCurrent()
        vmGone.onLeave()
        assertEquals(0, goneSource.discoverRefreshes)
        goneSource.acceptGate!!.complete(Unit); runCurrent()
        assertEquals(1, goneSource.discoverRefreshes)

        // Case 3: second Accept fails
        val failSource = FakeSource(rows(3))
        val vmFail = session(failSource)
        vmFail.accept(); runCurrent()
        failSource.acceptGate = CompletableDeferred()
        vmFail.accept(); runCurrent()
        vmFail.onLeave()
        assertEquals(0, failSource.discoverRefreshes)
        failSource.acceptGate!!.completeExceptionally(IllegalStateException("disk full")); runCurrent()
        assertEquals(1, failSource.discoverRefreshes)
    }

    @Test
    fun skipOnlySessionNeverRefreshesDiscover() = runTest {
        val source = FakeSource(rows(3))
        val vm = session(source)
        repeat(3) { vm.skip(); runCurrent() }
        vm.onLeave()
        assertEquals(0, source.discoverRefreshes)
    }

    @Test
    fun quotaAfterAcceptRefreshesAndKeepsSummaryWithoutContinue() = runTest {
        val at = Instant.parse("2026-12-07T11:00:00Z")
        val source = FakeSource(rows(3))
        source.model.outcome = { id -> if (id == "b2") InferenceOutcome.Quota(at) else proposed }
        val vm = session(source)
        vm.accept(); runCurrent()
        assertEquals(SessionEnd.Quota(1, at), vm.state.value.finished)
        assertEquals(SessionSummary(1, listOf("Kotlin")), vm.state.value.summary)
        assertEquals(1, source.discoverRefreshes)
        vm.continueSession(); runCurrent()
        assertEquals(1, source.starts)
    }

    @Test
    fun backgroundPauseDoesNotRefreshDiscover() = runTest {
        val source = FakeSource(rows(3))
        val vm = session(source)
        vm.accept(); runCurrent()
        vm.setForeground(false); runCurrent()
        assertEquals(0, source.discoverRefreshes)
        vm.onLeave()
        assertEquals(1, source.discoverRefreshes)
    }
}
