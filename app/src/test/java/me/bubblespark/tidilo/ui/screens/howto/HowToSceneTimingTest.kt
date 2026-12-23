package me.bubblespark.tidilo.ui.screens.howto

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
    fun timingHelpersStayInRange() {
        fun values(timing: (Float, Float, Float) -> Float) = listOf(0f, 0.2f, 0.3f, 0.4f, 1f).map { timing(it, 0.2f, 0.4f) }
        fun check(expected: List<Float>, actual: List<Float>) =
            expected.zip(actual).forEach { (want, got) -> assertEquals("$actual", want, got, 0.001f) }
        check(listOf(0f, 0f, 0.5f, 1f, 1f), values(::ramp))
        check(listOf(0f, 0f, 0.5f, 1f, 1f), values(::ease))
        check(listOf(0f, 0f, 1f, 0f, 0f), values(::bump))
    }
}
