package me.bubblespark.tidilo.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/** Springs an icon to its size when its state changes, but only once armed by a touch. */
@Stable
internal class IconPop(on: Boolean, private val always: Boolean, private val onFrom: Float, private val offFrom: Float) {
    private val animated = Animatable(1f)
    private var armed = always
    private var settled by mutableStateOf(on)
    internal var on by mutableStateOf(on)
    internal var hold by mutableStateOf(false)

    fun arm() {
        armed = true
    }

    private fun plays() = armed && !hold && on != settled && ValueAnimator.areAnimatorsEnabled()

    /** The first frame with the new icon already has the starting scale. */
    internal fun scale(): Float = if (plays()) from() else animated.value

    private fun from() = if (on) onFrom else offFrom

    internal suspend fun settle(spec: FiniteAnimationSpec<Float>) {
        if (!hold) {
            if (plays()) animated.snapTo(from())
            // One touch, one spring: a later change may come from elsewhere.
            if (on != settled) armed = always
            settled = on
        }
        if (animated.value != 1f) animated.animateTo(1f, spec)
    }
}

/**
 * The spring for an icon that shows [on]. Only the first change after [IconPop.arm] plays, or every one when [armed].
 * While [hold] is true, as under a sheet, the change waits until the icon can be seen.
 */
@Composable
internal fun rememberIconPop(
    on: Boolean,
    armed: Boolean = false,
    hold: Boolean = false,
    onFrom: Float = 0.44f,
    offFrom: Float = 0.78f
): IconPop {
    val pop = remember { IconPop(on, armed, onFrom, offFrom) }
    // With the applied composition, so the scale never shows before the new icon does.
    SideEffect {
        pop.on = on
        pop.hold = hold
    }
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    LaunchedEffect(pop, on, hold) { pop.settle(spec) }
    return pop
}

internal fun Modifier.iconPop(pop: IconPop): Modifier = graphicsLayer {
    val scale = pop.scale()
    scaleX = scale
    scaleY = scale
}
