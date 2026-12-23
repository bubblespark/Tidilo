package me.bubblespark.tidilo.ui.screens.howto

import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Test

class HowToSceneTimingTest {
    @Test
    fun saveStepFollowsTheSheet() {
        // The share sheet opens at 0.22 and is gone at 0.57.
        val steps = mapOf(0f to 0, 0.21f to 0, 0.22f to 1, 0.56f to 1, 0.57f to 2, 1f to 2)
        for ((progress, step) in steps) assertEquals("At $progress", step, saveStep(progress))
    }

    @Test
    fun rowsOfAPageShareTheLoop() {
        val scene = Scene(Size(1f, 1f), 1, 0f) { _, _ -> }
        val tabs = HowToPart(scene, List(4) { HowToRow(0) })
        val steps = HowToPart(scene, List(3) { HowToRow(0) })
        assertEquals(listOf(0, 0, 1, 2, 3, 3), listOf(0f, 0.24f, 0.25f, 0.5f, 0.99f, 1f).map(tabs::row))
        assertEquals(listOf(0, 0, 1, 1, 2, 2), listOf(0f, 0.33f, 0.34f, 0.66f, 0.67f, 1f).map(steps::row))
    }

    @Test
    fun timingHelpersStayInRange() {
        fun values(timing: (Float, Float, Float) -> Float) = listOf(0f, 0.2f, 0.3f, 0.4f, 1f).map { timing(it, 0.2f, 0.4f) }
        fun check(expected: List<Float>, actual: List<Float>) =
            expected.zip(actual).forEach { (want, got) -> assertEquals("$actual", want, got, 0.001f) }
        check(listOf(0f, 0f, 0.5f, 1f, 1f), values(::ramp))
        check(listOf(0f, 0f, 0.5f, 1f, 1f), values(::ease))
        check(listOf(0f, 0f, 1f, 0f, 0f), values(::bump))
    }
}
