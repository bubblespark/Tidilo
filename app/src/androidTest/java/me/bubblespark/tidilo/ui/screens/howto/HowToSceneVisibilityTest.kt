package me.bubblespark.tidilo.ui.screens.howto

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

/** The picture, the steps, and the space below them share one list item, as in the empty Discover. */
class HowToSceneVisibilityTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val list = LazyListState()
    private lateinit var progress: SceneProgress
    // Not the setting of the device, which test devices often turn off.
    private var reducedMotion by mutableStateOf(false)
    private var poster = 0f

    private fun show() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                LazyColumn(Modifier.fillMaxSize(), list) {
                    item {
                        val scene = rememberSaveScene()
                        poster = scene.poster
                        progress = rememberSceneProgress(scene, reducedMotion)
                        Column {
                            HowToScene(scene, Modifier.width(300.dp), progress)
                            Spacer(Modifier.height(200.dp))
                            SaveSteps(progress, 300.dp)
                            Spacer(Modifier.height(3000.dp))
                        }
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(500)
    }

    private fun scrollTo(offsetDp: Int) {
        val offset = (offsetDp * composeRule.activity.resources.displayMetrics.density).toInt()
        composeRule.runOnUiThread { runBlocking { list.scrollToItem(0, offset) } }
        composeRule.mainClock.advanceTimeBy(100)
    }

    /** Progress before and after 500 ms. */
    private fun run(): Pair<Float, Float> {
        val before = progress.value
        composeRule.mainClock.advanceTimeBy(500)
        return before to progress.value
    }

    @Test fun sceneStopsOutOfSightAndGoesOnWhenItIsBack() {
        show()
        run().let { (before, after) -> assertNotEquals("Runs in sight", before, after) }
        // Beyond the picture (237dp) and the steps, while their item is still on screen.
        scrollTo(1000)
        val (stopped, later) = run()
        assertEquals("Stops out of sight", stopped, later)
        scrollTo(0)
        val (resumed, after) = run()
        assertEquals("Goes on where it stopped", stopped, resumed, 0.05f)
        assertNotEquals("Runs again", resumed, after)
    }

    @Test fun sceneRunsAgainWhenAnimationsAreRestored() {
        show()
        composeRule.runOnUiThread { reducedMotion = true }
        composeRule.mainClock.advanceTimeBy(100)
        run().let { (before, after) ->
            assertEquals("Shows the poster", poster, before, 0f)
            assertEquals("Stands still", before, after)
        }
        composeRule.runOnUiThread { reducedMotion = false }
        composeRule.mainClock.advanceTimeBy(100)
        run().let { (before, after) -> assertNotEquals("Runs without scrolling", before, after) }
    }

    @Test fun stepsInSightKeepTheirHiddenSceneRunning() {
        show()
        scrollTo(300)
        run().let { (before, after) -> assertNotEquals(before, after) }
    }
}
