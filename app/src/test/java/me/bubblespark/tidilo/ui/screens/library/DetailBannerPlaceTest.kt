package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageBitmapConfig
import androidx.compose.ui.graphics.colorspace.ColorSpace
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import me.bubblespark.tidilo.ui.components.DEFAULT_OG_ASPECT_RATIO
import me.bubblespark.tidilo.ui.components.LATE_IMAGE_MS
import me.bubblespark.tidilo.ui.components.initialOgImageState
import me.bubblespark.tidilo.ui.components.resolvedOgImageState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetailBannerPlaceTest {
    private val waiting = initialOgImageState(cached = null, ogFilename = "image.webp")
    private val noAddress = initialOgImageState(cached = null, ogFilename = null)
    private val failed = resolvedOgImageState(null)
    private val square = resolvedOgImageState(FakeBitmap(800, 800))

    private fun opened() = DetailBannerPlace().apply { onDrawn(0) }

    @Test
    fun theFirstFrameFollowsWhatIsKnown() {
        assertEquals(DEFAULT_OG_ASPECT_RATIO, DetailBannerPlace().ratioFor(waiting, 0))
        assertEquals(1f, DetailBannerPlace().ratioFor(square, 0))
        assertNull(DetailBannerPlace().ratioFor(noAddress, 0))
    }

    @Test
    fun anAnswerWithinTheLimitSetsTheLayout() {
        val image = opened().apply { ratioFor(waiting, 0) }
        assertEquals(1f, image.ratioFor(square, LATE_IMAGE_MS))

        val failure = opened().apply { ratioFor(waiting, 0) }
        assertNull(failure.ratioFor(failed, LATE_IMAGE_MS))
    }

    @Test
    fun aLaterAnswerKeepsThePlace() {
        val image = opened().apply { ratioFor(waiting, 0) }
        assertEquals(DEFAULT_OG_ASPECT_RATIO, image.ratioFor(square, LATE_IMAGE_MS + 1))

        val failure = opened().apply { ratioFor(waiting, 0) }
        assertEquals(DEFAULT_OG_ASPECT_RATIO, failure.ratioFor(failed, LATE_IMAGE_MS + 1))
    }

    @Test
    fun anImageThatComesToAPageWithoutOneWaitsForTheNextOpening() {
        val place = opened().apply { ratioFor(noAddress, 0) }
        assertNull(place.ratioFor(square, LATE_IMAGE_MS + 1))
    }

    @Test
    fun anEvictedImageKeepsItsPlace() {
        val place = opened().apply { ratioFor(square, 0) }
        assertEquals(1f, place.ratioFor(waiting, 5_000))
        assertEquals(1f, place.ratioFor(failed, 6_000))
    }

    @Test
    fun theLimitStartsWhenThePageIsFirstDrawn() {
        val place = DetailBannerPlace().apply { ratioFor(waiting, 0) }
        assertEquals("the page was not visible yet", 1f, place.ratioFor(square, 5_000))

        val drawnTwice = DetailBannerPlace().apply { onDrawn(0); ratioFor(waiting, 0); onDrawn(LATE_IMAGE_MS) }
        assertEquals(DEFAULT_OG_ASPECT_RATIO, drawnTwice.ratioFor(square, LATE_IMAGE_MS + 1))
    }

    @Test
    fun aRestoredPageKeepsItsPlace() {
        assertEquals(DEFAULT_OG_ASPECT_RATIO, restored(opened().apply { ratioFor(waiting, 0) }).ratioFor(square, 0))
        assertNull(restored(opened().apply { ratioFor(noAddress, 0) }).ratioFor(square, 0))
    }

    private fun restored(place: DetailBannerPlace): DetailBannerPlace = with(DetailBannerPlace.Saver) {
        restore(requireNotNull(SaverScope { true }.save(place)))!!
    }

    private class FakeBitmap(override val width: Int, override val height: Int) : ImageBitmap {
        override val colorSpace: ColorSpace = ColorSpaces.Srgb
        override val config: ImageBitmapConfig = ImageBitmapConfig.Argb8888
        override val hasAlpha: Boolean = false
        override fun prepareToDraw() = Unit
        override fun readPixels(
            buffer: IntArray, startX: Int, startY: Int, width: Int, height: Int, bufferOffset: Int, stride: Int
        ) = Unit
    }
}
