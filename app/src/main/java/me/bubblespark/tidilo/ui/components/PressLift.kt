package me.bubblespark.tidilo.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer

private const val PRESS_LIFT = 1.054f

/** The touches of a card and how far it is pressed, for the parts of the card that move. */
@Stable
internal class CardPress(val interaction: MutableInteractionSource, val progress: State<Float>)

@Composable
internal fun rememberCardPress(): CardPress {
    val interaction = remember { MutableInteractionSource() }
    val progress = rememberPressProgress(interaction)
    return remember(interaction, progress) { CardPress(interaction, progress) }
}

/** 0 at rest and 1 while pressed. It stays 0 when system animations are removed. */
@Composable
private fun rememberPressProgress(interaction: InteractionSource): State<Float> {
    val pressed by interaction.collectIsPressedAsState()
    // Read at the press: rememberReducedMotion() would add a lifecycle observer to every card of a list.
    val target = if (pressed && ValueAnimator.areAnimatorsEnabled()) 1f else 0f
    return animateFloatAsState(target, MaterialTheme.motionScheme.fastSpatialSpec(), label = "press")
}

internal fun CardPress.liftScale(): Float = 1f + (PRESS_LIFT - 1f) * progress.value

/** Raises a pressed card. A plate in a clipped row grows from its [origin] edge, where the row would cut it off. */
internal fun Modifier.pressLift(press: CardPress, origin: TransformOrigin = TransformOrigin.Center): Modifier = graphicsLayer {
    val scale = press.liftScale()
    scaleX = scale
    scaleY = scale
    transformOrigin = origin
}

internal val LiftFromStart = TransformOrigin(0f, 0.5f)
