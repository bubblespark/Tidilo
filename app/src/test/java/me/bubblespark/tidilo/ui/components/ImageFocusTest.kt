package me.bubblespark.tidilo.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageFocusTest {
    @Test
    fun aFrameNobodySawIsNeverLate() {
        assertFalse(EmptyFrame().takeLate(10_000))
    }

    @Test
    fun anImageIsLateOnlyAfterTheLimit() {
        assertFalse(EmptyFrame().apply { onDrawn(0) }.takeLate(LATE_IMAGE_MS))
        assertTrue(EmptyFrame().apply { onDrawn(0) }.takeLate(LATE_IMAGE_MS + 1))
    }

    @Test
    fun theWaitStartsWithTheFirstDraw() {
        val frame = EmptyFrame()
        frame.onDrawn(0)
        frame.onDrawn(LATE_IMAGE_MS - 10)

        assertTrue(frame.takeLate(LATE_IMAGE_MS + 1))
    }

    @Test
    fun aSecondWaitIsMeasuredFromItsOwnFirstDraw() {
        val frame = EmptyFrame()
        frame.onDrawn(0)
        assertTrue(frame.takeLate(5_000))

        assertFalse("nothing was empty since", frame.takeLate(9_000))
        frame.onDrawn(10_000)
        assertFalse(frame.takeLate(10_000 + LATE_IMAGE_MS))
        frame.onDrawn(20_000)
        assertTrue(frame.takeLate(20_001 + LATE_IMAGE_MS))
    }
}
