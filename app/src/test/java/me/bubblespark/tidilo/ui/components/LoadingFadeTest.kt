package me.bubblespark.tidilo.ui.components

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoadingFadeTest {
    private val frames = BroadcastFrameClock()
    private val wait = LoadingWait()
    private var job: Job? = null
    private var loading = true
    private val spec: FiniteAnimationSpec<Float> = tween(100, easing = LinearEasing)

    /** Like the effect of a composition with another [loading]. */
    private fun TestScope.load(loading: Boolean, spec: FiniteAnimationSpec<Float>? = this@LoadingFadeTest.spec) {
        this@LoadingFadeTest.loading = loading
        job?.cancel()
        job = backgroundScope.launch(StandardTestDispatcher(testScheduler) + frames) { wait.follow(loading, spec) }
        runCurrent()
    }

    private fun TestScope.pass(millis: Int) = repeat(millis / 10) {
        advanceTimeBy(10)
        frames.sendFrame(testScheduler.currentTime * 1_000_000L)
        runCurrent()
    }

    private val fade get() = LoadingFade(loading, wait)

    @Test
    fun aShortLoadIsReplacedAtOnce() = runTest {
        load(true)
        pass(90)
        load(false)
        assertFalse(fade.showsLoading)
        pass(200)
        assertFalse(fade.showsLoading)
    }

    @Test
    fun aLongLoadFadesOnce() = runTest {
        load(true)
        pass(200)
        assertTrue(fade.showsLoading)
        assertFalse(fade.leaving)
        loading = false
        // The frame in which loading ends comes before the effect runs.
        assertTrue(fade.leaving)
        assertEquals(0f, wait.progress, 0f)
        load(false)
        pass(50)
        assertTrue(fade.leaving)
        assertEquals(0.5f, wait.progress, 0.11f)
        pass(80)
        assertFalse(fade.showsLoading)
    }

    @Test
    fun loadingAgainDuringTheFadeStartsOver() = runTest {
        load(true)
        pass(200)
        load(false)
        pass(50)
        load(true)
        assertTrue(fade.showsLoading)
        assertFalse(fade.leaving)
        pass(50)
        load(false)
        assertFalse(fade.showsLoading)
        load(true)
        pass(200)
        load(false)
        assertTrue(fade.leaving)
        assertEquals(0f, wait.progress, 0f)
    }

    @Test
    fun withoutAnimationsNothingFades() = runTest {
        load(true, spec = null)
        pass(500)
        load(false, spec = null)
        assertFalse(fade.showsLoading)
    }
}
