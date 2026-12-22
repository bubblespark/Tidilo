package me.bubblespark.tidilo.ui.components

import me.bubblespark.tidilo.config.BackgroundMotion
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundStrengthTest {

    @Test
    fun everyMotionIsStrongestOnDiscoverAndCalmestOnSearch() {
        for (motion in BackgroundMotion.entries - BackgroundMotion.NONE) for (dark in listOf(false, true)) {
            val (discover, library, search) = BackgroundPlace.entries.map { motion.requestedStrength(it, dark) }
            assertTrue("$motion dark=$dark: $discover, $library, $search", discover > library && library > search && search > 0f)
        }
    }
}
