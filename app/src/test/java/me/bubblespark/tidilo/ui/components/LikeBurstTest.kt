package me.bubblespark.tidilo.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LikeBurstTest {
    private val densities = listOf(1f, 2.75f)

    private fun hearts(density: Float, x: Float, y: Float, width: Float = 412f, height: Float = 915f) =
        heartPaths(Offset(x * density, y * density), Size(width * density, height * density), density)

    private fun assertInside(hearts: List<HeartPath>, density: Float, width: Float, height: Float) = hearts.forEach {
        val reach = it.size / 2
        assertTrue("left ${it.end}", it.end.x - reach >= -0.01f)
        assertTrue("right ${it.end}", it.end.x + reach <= width * density + 0.01f)
        assertTrue("top ${it.end}", it.end.y - reach >= -0.01f)
        assertTrue("bottom ${it.end}", it.end.y + reach + HEART_FALL_DP * density <= height * density + 0.01f)
    }

    @Test fun heartsLeaveTheFingerAndLeanAwayFromTheRightEdge() = densities.forEach { density ->
        val origin = Offset(366f * density, 400f * density)
        val hearts = hearts(density, 366f, 400f)
        assertEquals(9, hearts.size)
        hearts.forEach {
            assertTrue(it.size / density in 8.99f..20.01f)
            assertTrue((it.end - origin).getDistance() / density in 39.99f..92.01f)
        }
        assertTrue(hearts.count { it.end.x < origin.x } > hearts.count { it.end.x > origin.x })
        assertInside(hearts, density, 412f, 915f)
    }

    @Test fun nearTheLeftEdgeTheyLeanToTheRight() = densities.forEach { density ->
        val right = hearts(density, 412f - 57f, 400f)
        val left = hearts(density, 57f, 400f)
        right.zip(left).forEach { (a, b) ->
            assertEquals(412f * density - a.end.x, b.end.x, 0.05f)
            assertEquals(a.end.y, b.end.y, 0.05f)
            assertEquals(-a.turn, b.turn, 0f)
        }
        assertInside(left, density, 412f, 915f)
    }

    @Test fun heartsStayOnTheScreenNearItsEdges() = densities.forEach { density ->
        assertInside(hearts(density, 366f, 40f), density, 412f, 915f)
        assertInside(hearts(density, 366f, 905f), density, 412f, 915f)
        assertInside(hearts(density, 880f, 30f, 915f, 412f), density, 915f, 412f)
        assertInside(hearts(density, 5f, 400f, 915f, 412f), density, 915f, 412f)
    }
}
