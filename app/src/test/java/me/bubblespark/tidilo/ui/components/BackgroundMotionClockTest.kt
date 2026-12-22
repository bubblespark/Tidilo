package me.bubblespark.tidilo.ui.components

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundMotionClockTest {
    private val frames = BroadcastFrameClock()
    private val clock = BackgroundMotionClock()
    private var now = 0L

    private fun TestScope.start() = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler) + frames) { clock.run() }

    private fun frame(millis: Long) {
        now += millis * 1_000_000L
        frames.sendFrame(now)
    }

    private fun play(seconds: Int) = repeat(seconds * 1000 / 40) { frame(40) }

    @Test
    fun speedIsFullThenEasesToZero() {
        assertEquals(1f, motionSpeed(0f), 0f)
        assertEquals(1f, motionSpeed(27f), 0f)
        assertEquals(0.5f, motionSpeed(28.5f), 0.001f)
        assertEquals(0f, motionSpeed(30f), 0f)
        assertEquals(0f, motionSpeed(60f), 0f)
    }

    @Test
    fun nothingMovesBeforeTheFirstWake() = runTest {
        start()
        assertFalse(frames.hasAwaiters)
        clock.wake()
        assertTrue(frames.hasAwaiters)
    }

    @Test
    fun settlesWithoutAskingForFrames_andContinuesFromTheSamePicture() = runTest {
        start()
        clock.wake()
        var previous = 0f
        repeat(800) {
            if (frames.hasAwaiters) frame(40)
            assertTrue(clock.seconds.floatValue >= previous)
            previous = clock.seconds.floatValue
        }
        assertFalse(frames.hasAwaiters)
        assertEquals(28.5f, previous, 0.1f)

        now += 600_000_000_000L // Ten minutes later
        clock.wake()
        frame(16)
        assertEquals(previous, clock.seconds.floatValue, 0f)
        frame(40)
        assertEquals(previous + 0.04f, clock.seconds.floatValue, 0.001f)
    }

    @Test
    fun useKeepsItMoving() = runTest {
        start()
        clock.wake()
        repeat(4) {
            play(20)
            clock.wake()
        }
        assertTrue(frames.hasAwaiters)
        assertEquals(80f, clock.seconds.floatValue, 0.2f)
    }

    @Test
    fun aLateFrameDoesNotJump() = runTest {
        start()
        clock.wake()
        frame(16)
        frame(2000)
        assertEquals(0.1f, clock.seconds.floatValue, 0.001f)
    }

    @Test
    fun updatesAtMostThirtyTimesASecond() = runTest {
        start()
        clock.wake()
        frame(16)
        var updates = 0
        var previous = clock.seconds.floatValue
        repeat(120) {
            now += 8_333_333L
            frames.sendFrame(now)
            if (clock.seconds.floatValue != previous) updates++
            previous = clock.seconds.floatValue
        }
        assertTrue("$updates updates", updates in 28..30)
    }

    @Test
    fun stoppingAndRunningAgainKeepsTheTime() = runTest {
        val job = start()
        clock.wake()
        frame(16)
        play(2)
        val stopped = clock.seconds.floatValue
        job.cancel()
        start()
        clock.wake()
        frame(5000)
        assertEquals(stopped, clock.seconds.floatValue, 0f)
    }
}
