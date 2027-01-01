package me.bubblespark.tidilo.ui.components

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.ui.navigation.LocalSharedTransitionScope
import me.bubblespark.tidilo.ui.screens.discover.LocalDealFlip

/** An image that arrives within this time of a visible empty frame is shown at once, like one from the disk. */
internal const val LATE_IMAGE_MS = 100L

private const val FOCUS_ZOOM = 1.25f
private const val NOT_DRAWN = -1L

/**
 * Since when a frame has been visible without its image. It counts from the first draw, because lists compose cards
 * before they scroll in. Nothing observes it, so drawing may write it.
 */
internal class EmptyFrame {
    private var since = NOT_DRAWN

    fun onDrawn(nowMs: Long = SystemClock.uptimeMillis()) {
        if (since == NOT_DRAWN) since = nowMs
    }

    /** Whether the image that arrives now is late. The next wait starts over. */
    fun takeLate(nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        val late = since != NOT_DRAWN && nowMs - since > LATE_IMAGE_MS
        since = NOT_DRAWN
        return late
    }
}

/** A late image on its way into focus. Read the values while drawing. */
internal class ImageFocus(zooms: Boolean) {
    private val fade = Animatable(0f)
    private val scale = Animatable(if (zooms) FOCUS_ZOOM else 1f)

    val alpha: Float get() = fade.value

    /** The spring overshoots, and below 1 the image would not fill its frame. */
    val zoom: Float get() = scale.value.coerceAtLeast(1f)

    @Composable
    fun Play() {
        val fadeSpec = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
        val zoomSpec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
        LaunchedEffect(this) {
            launch { fade.animateTo(1f, fadeSpec) }
            scale.animateTo(1f, zoomSpec)
        }
    }
}

/**
 * Plays the arrival of what has just replaced the empty [frame], or returns null to show it at once: when it was on
 * time, without system animations, while a plate morphs to or from Detail, and while the cards of Discover flip.
 * Call it where the image enters the composition, with a [frame] of its own for every bookmark.
 */
@Composable
internal fun rememberImageFocus(frame: EmptyFrame, zooms: Boolean): ImageFocus? {
    // Almost every image of a scrolling list is on time, so nothing else is looked up for those.
    val late = remember(frame) { frame.takeLate() }
    if (!late) return null
    val morph = LocalSharedTransitionScope.current
    val flip = LocalDealFlip.current?.state
    val focus = remember(frame) {
        val calm = Snapshot.withoutReadObservation {
            morph?.isTransitionActive != true && (flip == null || !flip.reDealing && !flip.justDealt())
        }
        if (calm && ValueAnimator.areAnimatorsEnabled()) ImageFocus(zooms) else null
    }
    focus?.Play()
    return focus
}

/** Fades the image in, cut to its frame so that [focusZoom] stays inside. */
internal fun Modifier.focusFade(focus: ImageFocus?): Modifier =
    if (focus == null) this else graphicsLayer {
        alpha = focus.alpha
        clip = true
    }

internal fun Modifier.focusZoom(focus: ImageFocus?): Modifier =
    if (focus == null) this else graphicsLayer {
        scaleX = focus.zoom
        scaleY = focus.zoom
    }
