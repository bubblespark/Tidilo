package me.bubblespark.tidilo.ui.screens.discover

import me.bubblespark.tidilo.data.discover.DiscoverPick
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscoverMotionTest {
    @Test fun centerItemIsTheOneNearestTheViewportCenter() {
        assertNull(centerItemKey(0, 1000, emptyList()))
        assertEquals("only", centerItemKey(0, 1000, listOf(VisibleItem("only", -400, 500))))
        val items = listOf(VisibleItem("hero", -300, 700), VisibleItem("deck", 440, 400), VisibleItem("gems", 880, 600))
        assertEquals("deck", centerItemKey(0, 1000, items))
        // Content padding moves the viewport; the center follows it.
        assertEquals("gems", centerItemKey(600, 1600, items))
    }

    private fun item(id: String) = BookmarkItem(id, id, "https://fixture.invalid/$id", "", Tag.createEmpty(), createdAt = 1)

    @Test fun eachShelfIsLitByItsCurrentFirstCard() {
        val before = DiscoverUiState(hero = DiscoverPick(item("old-hero"), null),
            sleepingGems = listOf(DiscoverPick(item("gem-a"), null), DiscoverPick(item("gem-b"), null)),
            deck = DeckState(listOf(item("d0"), item("d1"))))
        assertEquals("old-hero", before.leadIds()[HERO_KEY])
        assertEquals("gem-a", before.leadIds()["discover_shelf_SLEEPING_GEMS"])
        assertEquals("d0", before.leadIds()["discover_shelf_DECK"])
        // A re-deal, a hidden first card, and a flick each move the lead.
        val after = before.copy(hero = DiscoverPick(item("new-hero"), null), sleepingGems = before.sleepingGems.drop(1),
            deck = before.deck.next())
        assertEquals("new-hero", after.leadIds()[HERO_KEY])
        assertEquals("gem-b", after.leadIds()["discover_shelf_SLEEPING_GEMS"])
        assertEquals("d1", after.leadIds()["discover_shelf_DECK"])
    }

    @Test fun deckLiftProgressNormalizesAndClamps() {
        assertEquals(0f, deckLiftProgress(0f, 300f), 1e-4f)
        assertEquals(0.5f, deckLiftProgress(-75f, 300f), 1e-4f)
        assertEquals(1f, deckLiftProgress(300f, 300f), 1e-4f)
        assertEquals(0f, deckLiftProgress(50f, 0f), 1e-4f)
    }

    @Test fun deckPeekingTransformInterpolatesFromRestToActive() {
        val rest = deckPeekingTransform(0f)
        assertEquals(-3f, rest.rotationZ, 1e-4f)
        assertEquals(0.96f, rest.scale, 1e-4f)
        assertEquals(0.10f, rest.scrimAlpha, 1e-4f)

        val mid = deckPeekingTransform(0.5f)
        assertEquals(-1.5f, mid.rotationZ, 1e-4f)
        assertEquals(0.98f, mid.scale, 1e-4f)
        assertEquals(0.05f, mid.scrimAlpha, 1e-4f)

        val active = deckPeekingTransform(1f)
        assertEquals(0f, active.rotationZ, 1e-4f)
        assertEquals(1f, active.scale, 1e-4f)
        assertEquals(0f, active.scrimAlpha, 1e-4f)

        assertEquals(rest, deckPeekingTransform(-0.5f))
        assertEquals(active, deckPeekingTransform(2f))

        assertEquals(3f, deckThirdCardRotation(0f), 1e-4f)
        assertEquals(0f, deckThirdCardRotation(0.5f), 1e-4f)
        assertEquals(-3f, deckThirdCardRotation(1f), 1e-4f)
        assertEquals(3f, deckThirdCardRotation(-1f), 1e-4f)
        assertEquals(-3f, deckThirdCardRotation(2f), 1e-4f)
    }

    @Test fun deckDealStackHelpersMatchBottomToTopOrder() {
        assertEquals(0, deckDealCardCount(0))
        assertEquals(1, deckDealCardCount(1))
        assertEquals(2, deckDealCardCount(2))
        assertEquals(3, deckDealCardCount(5))

        assertEquals(0f, deckDealSlotTargetRotation(0), 1e-4f)
        assertEquals(-3f, deckDealSlotTargetRotation(1), 1e-4f)
        assertEquals(3f, deckDealSlotTargetRotation(2), 1e-4f)

        assertEquals(0L, deckDealStaggerMs(2, 3))
        assertEquals(65L, deckDealStaggerMs(1, 3))
        assertEquals(130L, deckDealStaggerMs(0, 3))
        assertEquals(0L, deckDealStaggerMs(0, 1))
    }
}
