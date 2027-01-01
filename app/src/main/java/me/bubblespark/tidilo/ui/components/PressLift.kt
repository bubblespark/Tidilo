package me.bubblespark.tidilo.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private const val PRESS_LIFT = 1.054f

/**
 * How far a card is pressed, for the parts of the card that move. Every card of a scrolling list has one, so nothing is
 * observed, animated, or drawn in a layer of its own until the first touch.
 */
@Stable
internal class CardPress(private val spec: FiniteAnimationSpec<Float>) {
    private val held = mutableSetOf<PressInteraction.Press>()
    private var animation: Animatable<Float, AnimationVector1D>? = null
    private var turns = 0

    /** From a press until the card has settled back. */
    var moving by mutableStateOf(false)
        private set

    /** 0 at rest and 1 while pressed. It stays 0 when system animations are removed. */
    val progress: Float get() = if (moving) animation?.value ?: 0f else 0f

    /**
     * [shown], which also follows the presses. Give it to a clickable without an `interactionSource`, which creates it at
     * the first touch. With one, every card creates its ripple up front, and a scrolling list misses more frames.
     */
    fun indication(shown: Indication): Indication = PressIndication(this, shown as IndicationNodeFactory)

    fun follow(interaction: Interaction, scope: CoroutineScope) {
        when (interaction) {
            is PressInteraction.Press -> held += interaction
            is PressInteraction.Release -> held -= interaction.press
            is PressInteraction.Cancel -> held -= interaction.press
            else -> return
        }
        // Read at the press: rememberReducedMotion() would add a lifecycle observer to every card of a list.
        val pressed = held.isNotEmpty() && ValueAnimator.areAnimatorsEnabled()
        if (!pressed && !moving) return
        val animation = animation ?: Animatable(0f).also { animation = it }
        moving = true
        val turn = ++turns
        scope.launch {
            animation.animateTo(if (pressed) 1f else 0f, spec)
            // A new press can come between the last frame and this line.
            if (!pressed && turn == turns) moving = false
        }
    }

    /** The card went away, and with it the scope of the animation. */
    fun reset() {
        held.clear()
        animation = null
        moving = false
    }
}

@Composable
internal fun rememberCardPress(): CardPress {
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    return remember(spec) { CardPress(spec) }
}

private data class PressIndication(val press: CardPress, val shown: IndicationNodeFactory) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressIndicationNode(press, interactionSource, shown.create(interactionSource))
}

private class PressIndicationNode(
    private val press: CardPress, private val source: InteractionSource, shown: DelegatableNode
) : DelegatingNode() {
    init {
        delegate(shown)
    }

    override fun onAttach() {
        coroutineScope.launch { source.interactions.collect { press.follow(it, coroutineScope) } }
    }

    override fun onDetach() = press.reset()
}

/** Raises a pressed card. A plate in a clipped row grows [fromStart], since the row would cut off that edge. */
internal fun Modifier.pressLift(press: CardPress, fromStart: Boolean = false): Modifier =
    pressLayer(press, if (fromStart) LiftFromStart else LiftFromCenter)

private val LiftFromCenter: GraphicsLayerScope.(Float) -> Unit = { lift(it, TransformOrigin.Center) }
private val LiftFromStart: GraphicsLayerScope.(Float) -> Unit = { lift(it, TransformOrigin(0f, 0.5f)) }

internal fun GraphicsLayerScope.lift(progress: Float, origin: TransformOrigin) {
    val scale = 1f + (PRESS_LIFT - 1f) * progress
    scaleX = scale
    scaleY = scale
    transformOrigin = origin
}

/** `graphicsLayer` with the progress of [press], but only while it [CardPress.moving]; otherwise there is no layer. */
internal fun Modifier.pressLayer(press: CardPress, transform: GraphicsLayerScope.(Float) -> Unit): Modifier =
    this then PressLayerElement(press, transform)

private data class PressLayerElement(val press: CardPress, val transform: GraphicsLayerScope.(Float) -> Unit) :
    ModifierNodeElement<PressLayerNode>() {
    override fun create() = PressLayerNode(press, transform)
    override fun update(node: PressLayerNode) {
        node.press = press
        node.transform = transform
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "pressLayer"
    }
}

private class PressLayerNode(var press: CardPress, var transform: GraphicsLayerScope.(Float) -> Unit) :
    Modifier.Node(), LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val content = measurable.measure(constraints)
        return layout(content.width, content.height) {
            // A new block each time: the layer would keep the old transform for one it already has.
            if (press.moving) content.placeWithLayer(0, 0) { transform(press.progress) } else content.place(0, 0)
        }
    }
}
