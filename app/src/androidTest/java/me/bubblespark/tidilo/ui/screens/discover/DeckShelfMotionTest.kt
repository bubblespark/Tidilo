package me.bubblespark.tidilo.ui.screens.discover

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import me.bubblespark.tidilo.data.TestMediaCache
import me.bubblespark.tidilo.data.discover.DiscoverShelf
import me.bubblespark.tidilo.data.tinyPng
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Deterministic motion, preloading, and rapid-tap tests for [DeckShelf] under virtual time. */
class DeckShelfMotionTest {
    @get:Rule
    val composeRule = createComposeRule(
        ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val domain = "${UUID.randomUUID().toString().take(8)}.example"
    private val ogLoads = ConcurrentHashMap<String, AtomicInteger>()
    private lateinit var caches: TestMediaCache

    @Before
    fun setupCache() {
        caches = TestMediaCache(
            instrumentation.targetContext,
            ogImage = { url ->
                ogLoads.computeIfAbsent(url) { AtomicInteger() }.incrementAndGet()
                tinyPng(16, 9, AndroidColor.RED)
            }
        )
    }

    @After
    fun teardownCache() {
        caches.close()
    }

    private fun imageUrl(id: String) = "https://$domain/wide-$id.png"

    private fun item(id: String, title: String = "Title of $id", withImage: Boolean = true) = BookmarkItem(
        id = id,
        title = title,
        url = "https://$domain/$id",
        description = "",
        tag = Tag.createEmpty(),
        createdAt = System.currentTimeMillis() - 40L * 86_400_000,
        ogImageUrl = if (withImage) imageUrl(id) else null
    )

    private class Harness(
        initialDeck: DeckState,
        initialReducedMotion: Boolean = false
    ) {
        val deckState = mutableStateOf(initialDeck)
        val reducedMotionState = mutableStateOf(initialReducedMotion)
        val visibleState = mutableStateOf(true)
        var onNextHook: ((String) -> Boolean)? = null
        val flicks = CopyOnWriteArrayList<String>()
        val impressions = CopyOnWriteArrayList<Pair<String, DiscoverShelf>>()
        val dealClicks = AtomicInteger()
        val actions = DiscoverActions(
            onOpen = { _, _ -> },
            onImpression = { id, shelf -> impressions += id to shelf },
            onEntity = {},
            onSaveUrl = {},
            onRetryImport = {},
            onToggleDeckLike = {},
            onNextCard = { id ->
                if (onNextHook?.invoke(id) != false) {
                    val current = deckState.value
                    if (current.current?.id == id) {
                        flicks += id
                        deckState.value = current.next()
                    }
                }
            },
            onDealAnother = { dealClicks.incrementAndGet() },
            onPeek = { _, _ -> },
            onMute = {}
        )
    }

    private fun mount(harness: Harness) {
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalCacheVisualSource provides caches.source) {
                    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(vertical = 16.dp)) {
                        if (harness.visibleState.value) {
                            DeckShelf(
                                deck = harness.deckState.value,
                                actions = harness.actions,
                                reducedMotion = harness.reducedMotionState.value
                            )
                        }
                    }
                }
            }
        }
    }

    private fun clickNextDirectly() {
        val node = composeRule.onNodeWithTag("discover_deck_next", useUnmergedTree = true).fetchSemanticsNode()
        composeRule.runOnUiThread { node.config[SemanticsActions.OnClick].action?.invoke() }
    }

    private fun hasRedPixels(tag: String): Boolean {
        val bitmap = composeRule.onNodeWithTag(tag, useUnmergedTree = true).captureToImage().asAndroidBitmap()
        return try {
            for (y in 0 until bitmap.height step 4) {
                for (x in 0 until bitmap.width step 4) {
                    val c = bitmap.getPixel(x, y)
                    if (AndroidColor.red(c) > 200 && AndroidColor.green(c) < 60 && AndroidColor.blue(c) < 60) {
                        return true
                    }
                }
            }
            false
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun nextButtonAnimatesThrowAndRapidTapsAdvanceWithoutDrop() {
        composeRule.mainClock.autoAdvance = false
        val harness = Harness(DeckState(listOf(item("d0"), item("d1"), item("d2"))))
        mount(harness)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        val initialLeft = composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left

        clickNextDirectly()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(80)
        composeRule.mainClock.advanceTimeByFrame()

        assertTrue("d0 must still be in-flight at 80ms", harness.flicks.isEmpty())
        val midThrowLeft = composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left
        assertTrue("Card must translate left during throw: $initialLeft -> $midThrowLeft", midThrowLeft < initialLeft - 5f)

        // Tap twice before recomposition delivers d1 (tests rapid 2nd tap + 3rd tap in recomposition window).
        clickNextDirectly()
        clickNextDirectly()

        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("d0", "d1", "d2"), harness.flicks.toList())
        assertTrue(composeRule.onAllNodes(hasTestTag("discover_deck_deal"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun nextButtonAdvancesImmediatelyUnderReducedMotion() {
        composeRule.mainClock.autoAdvance = false
        val harness = Harness(DeckState(listOf(item("d0"), item("d1"))), initialReducedMotion = true)
        mount(harness)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        clickNextDirectly()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("d0"), harness.flicks.toList())
        assertTrue(composeRule.onAllNodes(hasTestTag("discover_card_d1"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun midDragNextButtonWinsOverActiveGesture() {
        composeRule.mainClock.autoAdvance = false
        val harness = Harness(DeckState(listOf(item("d0"), item("d1"))))
        mount(harness)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true).performTouchInput {
            down(Offset(centerX, centerY))
            moveBy(Offset(80f, 0f))
        }
        composeRule.mainClock.advanceTimeByFrame()

        clickNextDirectly()
        composeRule.mainClock.advanceTimeByFrame()

        // Releasing the original drag must not cancel the active button throw.
        composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true).performTouchInput {
            moveBy(Offset(20f, 0f))
            up()
        }
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("d0"), harness.flicks.toList())
        assertTrue(composeRule.onAllNodes(hasTestTag("discover_card_d1"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun externalCardRemovalMidThrowDoesNotLeakPendingThrow() {
        composeRule.mainClock.autoAdvance = false
        val harness = Harness(DeckState(listOf(item("d0"), item("d1"), item("d2"))))
        mount(harness)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        clickNextDirectly()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(80)
        composeRule.mainClock.advanceTimeByFrame()

        // Simulate Peek hide or Private toggle removing d0 externally mid-throw.
        composeRule.runOnUiThread { harness.deckState.value = harness.deckState.value.remove("d0") }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.mainClock.advanceTimeByFrame()

        assertTrue(harness.flicks.isEmpty())
        assertTrue(composeRule.onAllNodes(hasTestTag("discover_card_d1"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())

        clickNextDirectly()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("d1"), harness.flicks.toList())
        assertTrue(composeRule.onAllNodes(hasTestTag("discover_card_d2"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun peekingCardPreloadsWithoutPrematureTagOrImpressionAndReusesNodeOnPromotion() {
        val harness = Harness(DeckState(listOf(item("d0"), item("d1"))))
        mount(harness)

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasTestTag("discover_card_d0"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                (ogLoads[imageUrl("d1")]?.get() ?: 0) == 1
        }
        assertTrue(composeRule.onAllNodes(hasTestTag("discover_card_d1"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

        // Wait past the 1s impression dwell threshold; only d0 may record an impression.
        composeRule.waitUntil(5_000) { ("d0" to DiscoverShelf.DECK) in harness.impressions }
        assertFalse(("d1" to DiscoverShelf.DECK) in harness.impressions)

        clickNextDirectly()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasTestTag("discover_card_d1"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, ogLoads[imageUrl("d1")]?.get())
    }

    @Test
    fun heightStaysUniformAcrossTitleLengthsAndExhaustedState() {
        val harness = Harness(
            DeckState(
                listOf(
                    item("d0", title = "Short"),
                    item("d1", title = "A much longer bookmark title designed to wrap cleanly across two lines inside the postcard frame")
                )
            ),
            initialReducedMotion = true
        )
        mount(harness)
        composeRule.waitForIdle()

        val deckHeight0 = composeRule.onNodeWithTag("discover_deck", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.height

        clickNextDirectly()
        composeRule.waitForIdle()
        val deckHeight1 = composeRule.onNodeWithTag("discover_deck", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.height
        assertEquals(deckHeight0, deckHeight1, 1f)
        // EndOfDeckCard behind the final card must not expose semantics or text in the merged accessibility tree.
        assertTrue(composeRule.onAllNodes(hasText("That’s the whole deck"), useUnmergedTree = false).fetchSemanticsNodes().isEmpty())

        clickNextDirectly()
        composeRule.waitForIdle()
        val deckHeight2 = composeRule.onNodeWithTag("discover_deck", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.height
        assertEquals(deckHeight0, deckHeight2, 1f)
        assertTrue(composeRule.onAllNodes(hasText("That’s the whole deck"), useUnmergedTree = false).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun reDealStackInHidesContentOnFirstFrameAndDoesNotReplayOnReentry() {
        composeRule.mainClock.autoAdvance = false
        val harness = Harness(DeckState(listOf(item("d0")), dealGeneration = 0))
        mount(harness)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        // Explicit 1-card re-deal: Frame 1 must not reveal card content or EndOfDeckCard prematurely.
        composeRule.runOnUiThread { harness.deckState.value = DeckState(listOf(item("d1")), dealGeneration = 1) }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        assertFalse("Frame 1 of re-deal must hide card plate content", hasRedPixels("discover_deck"))
        assertTrue(composeRule.onAllNodes(hasText("That’s the whole deck"), useUnmergedTree = false).fetchSemanticsNodes().isEmpty())

        // Let the stack-in and content fade-in complete (poll/advance until image loads and settles).
        composeRule.mainClock.autoAdvance = true
        composeRule.waitUntil(5_000) { hasRedPixels("discover_deck") }

        // Leaving and re-entering composition (scroll-away / Detail round-trip) must not replay stack-in.
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { harness.visibleState.value = false }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.runOnUiThread { harness.visibleState.value = true }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        assertTrue("Re-entering composition must show content immediately without replay", hasRedPixels("discover_deck"))
    }

    @Test
    fun newDragAfterCompletedThrowMovesCardAndAppliesRelease() {
        composeRule.mainClock.autoAdvance = false
        val harness = Harness(DeckState(listOf(item("d0"), item("d1"))))
        var dropAdvance = true
        harness.onNextHook = { !dropAdvance }
        mount(harness)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        val deckBounds = composeRule.onNodeWithTag("discover_deck", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val initialBounds = composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val initialLeft = initialBounds.left
        val cardCenterInDeck = Offset(
            initialBounds.center.x - deckBounds.left,
            initialBounds.center.y - deckBounds.top
        )

        // Let the button throw finish without changing the card (simulating pre-swap or deferred advance).
        clickNextDirectly()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.mainClock.advanceTimeByFrame()

        // Starting a new drag in the deck area must cancel the completed throw and move the card normally.
        composeRule.onNodeWithTag("discover_deck", useUnmergedTree = true).performTouchInput {
            down(cardCenterInDeck)
            moveBy(Offset(120f, 0f))
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        val movedLeft = composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left
        assertTrue("Drag after completed throw must move card right: $initialLeft -> $movedLeft", movedLeft > initialLeft + 50f)

        // Sub-threshold release must spring the card back to rest instead of ignoring the release.
        composeRule.onNodeWithTag("discover_deck", useUnmergedTree = true).performTouchInput { up() }
        composeRule.mainClock.advanceTimeBy(400)
        composeRule.mainClock.advanceTimeByFrame()
        val settledLeft = composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left
        assertEquals(initialLeft, settledLeft, 2f)

        // Re-enable advance and verify a full flick drag advances normally.
        dropAdvance = false
        composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true).performTouchInput {
            swipe(Offset(left + 40f, centerY), Offset(left + 40f + width * 0.5f, centerY), durationMillis = 72)
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(listOf("d0"), harness.flicks.toList())
        assertTrue(composeRule.onAllNodes(hasTestTag("discover_card_d1"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun tapAfterCompletedThrowBeforeRecompositionAdvancesNextCard() {
        composeRule.mainClock.autoAdvance = false
        val harness = Harness(DeckState(listOf(item("d0"), item("d1"))))
        harness.onNextHook = { id ->
            harness.flicks += id
            false // Keep current deckState in place to inspect the pre-recomposition frame window.
        }
        mount(harness)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        clickNextDirectly()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(300)
        composeRule.mainClock.advanceTimeByFrame()
        assertEquals(listOf("d0"), harness.flicks.toList())

        // Tap again after throw completion before recomposition delivers d1.
        clickNextDirectly()
        assertEquals(listOf("d0", "d1"), harness.flicks.toList())

        // Extra tap past the end of the 2-card deck must be a no-op.
        clickNextDirectly()
        assertEquals(listOf("d0", "d1"), harness.flicks.toList())
    }

    @Test
    fun explicitReDealWithSameTopCardCancelsInFlightThrow() {
        composeRule.mainClock.autoAdvance = false
        val harness = Harness(DeckState(listOf(item("d0"), item("d1")), dealGeneration = 0))
        mount(harness)
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        val initialLeft = composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left

        clickNextDirectly()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(80)
        composeRule.mainClock.advanceTimeByFrame()

        // Explicit re-deal returning the same top card ID must cancel the in-flight throw cleanly.
        composeRule.runOnUiThread {
            harness.deckState.value = DeckState(listOf(item("d0"), item("d2")), dealGeneration = 1)
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(800)
        composeRule.mainClock.advanceTimeByFrame()

        assertTrue("Re-dealt top card must not be auto-flicked", harness.flicks.isEmpty())
        val finalLeft = composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left
        assertEquals(initialLeft, finalLeft, 2f)
    }

    @Test
    fun talkBackNextActionSettlesReDealStackIn() {
        val harness = Harness(DeckState(listOf(item("d0"), item("d1")), dealGeneration = 0))
        mount(harness)
        composeRule.waitUntil(5_000) {
            (ogLoads[imageUrl("d1")]?.get() ?: 0) == 1 && hasRedPixels("discover_deck")
        }

        // Trigger explicit re-deal with autoAdvance paused so Frame 1 content stays hidden.
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread {
            harness.deckState.value = DeckState(listOf(item("d0"), item("d1")), dealGeneration = 1)
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        assertFalse("Frame 1 of re-deal must hide card plate content", hasRedPixels("discover_deck"))

        val cardNode = composeRule.onNodeWithTag("discover_card_d0", useUnmergedTree = true).fetchSemanticsNode()
        val nextAction = cardNode.config[SemanticsActions.CustomActions].first { it.label == "Next card" }
        composeRule.runOnUiThread { nextAction.action() }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals(listOf("d0"), harness.flicks.toList())
        assertTrue(composeRule.onAllNodes(hasTestTag("discover_card_d1"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue("TalkBack Next card must settle stack-in and reveal promoted card immediately", hasRedPixels("discover_deck"))
    }
}
