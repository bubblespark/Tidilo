package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class DeckFanTest {
    private class Sheet(val depth: Int, val left: Float, val top: Float, val right: Float, val bottom: Float)

    private val libraryDeck = listOf(Sheet(1, 7f, 7f, 7f, 21f), Sheet(2, 14f, 0f, 0f, 28f))
    private val collection = listOf(Sheet(1, 6f, 6f, 6f, 6f), Sheet(2, 12f, 0f, 0f, 12f))
    private val decks = listOf(
        Size(184f, 166f) to libraryDeck, Size(184f, 266f) to libraryDeck, Size(420f, 166f) to libraryDeck,
        Size(380f, 144f) to collection, Size(380f, 276f) to collection, Size(820f, 144f) to collection
    )

    /** Decks are 12dp apart sideways and 12 to 14dp apart vertically. */
    @Test fun fannedSheetsStayInTheGapBetweenDecks() = listOf(1f, 2.75f).forEach { density ->
        decks.forEach { (deck, sheets) ->
            sheets.forEach { sheet ->
                val width = deck.width - sheet.left - sheet.right
                val height = deck.height - sheet.top - sheet.bottom
                val pose = deckSheetPose(sheet.depth, Size(width * density, height * density), density)
                val turn = Math.toRadians(pose.degrees.toDouble())
                val corner = 20.0
                val reachX = (width / 2 - corner) * cos(turn) + (height / 2 - corner) * abs(sin(turn)) + corner
                val reachY = (height / 2 - corner) * cos(turn) + (width / 2 - corner) * abs(sin(turn)) + corner
                val pastRight = sheet.left + width / 2 + pose.x / density + reachX - deck.width
                val pastTop = reachY - (sheet.top + height / 2 + pose.y / density)
                assertTrue("$deck depth ${sheet.depth} right $pastRight", pastRight <= 12.0)
                assertTrue("$deck depth ${sheet.depth} top $pastTop", pastTop <= 11.0)
            }
        }
    }

    @Test fun aPhoneSizedDeckTurnsVisibly() {
        assertTrue(deckSheetPose(2, Size(170f, 138f), 1f).degrees > 4f)
        assertTrue(deckSheetPose(1, Size(170f, 138f), 1f).degrees > 1.5f)
    }
}
