package me.bubblespark.tidilo.ui.screens.discover

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Reduced motion (§7): the system animator scale is 0, which "Remove animations" also sets. The user
 * changes it in system settings, outside the app, so it is read again on every resume.
 */
@Composable
internal fun rememberReducedMotion(): Boolean {
    var reduced by remember { mutableStateOf(!ValueAnimator.areAnimatorsEnabled()) }
    LifecycleResumeEffect(Unit) {
        reduced = !ValueAnimator.areAnimatorsEnabled()
        onPauseOrDispose {}
    }
    return reduced
}

/** One visible list item for [centerItemKey]: its key and its main-axis offset and size in px. */
internal data class VisibleItem(val key: Any, val offset: Int, val size: Int)

/** The key of the visible item whose center is nearest the viewport center, or null when none is visible. */
internal fun centerItemKey(viewportStart: Int, viewportEnd: Int, items: List<VisibleItem>): Any? {
    val center = (viewportStart + viewportEnd) / 2
    return items.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - center) }?.key
}

/**
 * Ambient colors reported by Discover plates (§7.1), keyed by bookmark id. The screen gives a
 * moving background in card colors the color of the centered shelf's current first card, so a re-deal, a flick, or a
 * hidden card changes the color as soon as the new first plate reports its own.
 */
@Stable
internal class DiscoverAmbient {
    val colors = mutableStateMapOf<String, Color>()
}

/** Null outside Discover, so plates elsewhere report nothing. */
internal val LocalDiscoverAmbient = staticCompositionLocalOf<DiscoverAmbient?> { null }

@Composable
internal fun ReportAmbientColor(bookmarkId: String, color: Color) {
    val registry = LocalDiscoverAmbient.current ?: return
    if (color == Color.Unspecified || color == Color.Transparent) return
    SideEffect { if (registry.colors[bookmarkId] != color) registry.colors[bookmarkId] = color }
}

/** Re-deal flip state shared by the snapshot shelves (§7.3). Read in effects only, never in composition. */
@Stable
internal class DealFlipState {
    var reDealing by mutableStateOf(false)
    var dealtAt by mutableLongStateOf(Long.MIN_VALUE / 2)
    fun justDealt() = SystemClock.uptimeMillis() - dealtAt < DEAL_IN_WINDOW_MS
}

private const val DEAL_IN_WINDOW_MS = 600L

/** The flip state and the shelf's stagger [order]. */
internal class DealFlip(val state: DealFlipState, val order: Int)

/** Null on shelves that never flip (Just saved, deck, Fresh RSS, map) and under reduced motion. */
internal val LocalDealFlip = staticCompositionLocalOf<DealFlip?> { null }

/**
 * Flips a snapshot card face-down while a re-deal runs, then deals it in from −90°, shelves staggered
 * 30 ms apart. A card composed during or just after the re-deal starts edge-on so it deals in too.
 */
@Composable
internal fun Modifier.dealFlip(): Modifier {
    val slot = LocalDealFlip.current ?: return this
    val flip = slot.state
    val order = slot.order
    val dealIn = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val rotation = remember {
        Animatable(Snapshot.withoutReadObservation { if (flip.reDealing || flip.justDealt()) -90f else 0f })
    }
    val cameraDistance = with(LocalDensity.current) { 48.dp.toPx() }
    LaunchedEffect(flip) {
        snapshotFlow { flip.reDealing }.collectLatest { reDealing ->
            delay(order * 30L)
            if (reDealing) {
                rotation.animateTo(90f, tween(150))
            } else if (rotation.value != 0f) {
                if (rotation.value > 0f) rotation.snapTo(-90f)
                rotation.animateTo(0f, dealIn)
            }
        }
    }
    return graphicsLayer {
        rotationY = rotation.value
        this.cameraDistance = cameraDistance
    }
}

/**
 * First-open entrance (§7.6): rises 24dp and fades in, staggered 40 ms by [order]. [play] is read once,
 * when the item is first composed, so a running entrance never stops halfway.
 */
@Composable
internal fun Modifier.entrance(play: Boolean, order: Int): Modifier {
    if (!remember { play }) return this
    val progress = remember { Animatable(0f) }
    val spec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    LaunchedEffect(Unit) {
        delay(order * 40L)
        progress.animateTo(1f, spec)
    }
    val rise = with(LocalDensity.current) { 24.dp.toPx() }
    return graphicsLayer {
        val p = progress.value
        translationY = (1f - p) * rise
        alpha = p.coerceIn(0f, 1f)
    }
}

/**
 * Rows of [items] in order. Under [animate], a row that leaves [items] stays in place while it fades out
 * and collapses, so the rows below slide up into its slot (§7); otherwise it goes at once.
 */
@Composable
internal fun <T> LeavingRows(items: List<T>, keyOf: (T) -> Any, animate: Boolean, row: @Composable (T) -> Unit) {
    var shown by remember { mutableStateOf(items) }
    val rows = if (animate) withLeavingRows(shown, items, keyOf) else items
    SideEffect { shown = rows }
    val current = items.mapTo(HashSet(), keyOf)
    val motion = MaterialTheme.motionScheme
    val exit = fadeOut(motion.fastEffectsSpec()) + shrinkVertically(motion.defaultSpatialSpec(), shrinkTowards = Alignment.Top)
    for (item in rows) {
        val rowKey = keyOf(item)
        key(rowKey) {
            val visible = remember { MutableTransitionState(true) }
            visible.targetState = rowKey in current
            AnimatedVisibility(visible, enter = EnterTransition.None, exit = exit) { row(item) }
            if (visible.isIdle && !visible.currentState) {
                LaunchedEffect(Unit) { shown = shown.filterNot { keyOf(it) == rowKey } }
            }
        }
    }
}

/** [current] in order, with each row of [previous] that it no longer holds kept right after the row it followed. */
internal fun <T> withLeavingRows(previous: List<T>, current: List<T>, keyOf: (T) -> Any): List<T> {
    val currentKeys = current.mapTo(HashSet(), keyOf)
    if (previous.all { keyOf(it) in currentKeys }) return current
    val rows = current.toMutableList()
    var anchor = -1
    for (item in previous) {
        val rowKey = keyOf(item)
        if (rowKey in currentKeys) {
            anchor = rows.indexOfFirst { keyOf(it) == rowKey }
        } else {
            anchor++
            rows.add(anchor, item)
        }
    }
    return rows
}

internal const val DECK_LIFT_SPAN_FRACTION = 0.5f
internal const val DECK_CARD_REST_TILT_DEG = 3f
internal const val DECK_SECOND_CARD_REST_ROTATION = -DECK_CARD_REST_TILT_DEG
internal const val DECK_SECOND_CARD_REST_SCALE = 0.98f
internal const val DECK_SECOND_CARD_REST_SCRIM = 0.10f
internal const val DECK_THIRD_CARD_ROTATION = DECK_CARD_REST_TILT_DEG
internal const val DECK_THIRD_CARD_REST_SCALE = 0.95f
internal const val DECK_THIRD_CARD_REST_SCRIM = 0.16f
internal const val DECK_FOURTH_CARD_REST_SCALE = 0.92f
internal const val DECK_DEAL_STAGGER_MS = 65L

/** Visual state of a deck card behind the active top card in Shuffle deck. */
internal data class DeckPeekingTransform(val rotationZ: Float, val scale: Float, val scrimAlpha: Float)

/** Visual state of the incoming 4th deck card fading in behind the 3rd card during a swipe. */
internal data class DeckIncomingBackTransform(val rotationZ: Float, val scale: Float, val scrimAlpha: Float, val alpha: Float)

/** Alternating resting angle for card at [cardIndex] (`-3°` for odd indices, `+3°` for even). */
internal fun deckCardRestRotation(cardIndex: Int): Float =
    if (cardIndex % 2 == 0) DECK_CARD_REST_TILT_DEG else -DECK_CARD_REST_TILT_DEG

/** Normalizes horizontal drag distance against [DECK_LIFT_SPAN_FRACTION] of [cardWidthPx], clamped to `0f..1f`. */
internal fun deckLiftProgress(dragPx: Float, cardWidthPx: Float): Float {
    if (cardWidthPx <= 0f) return 0f
    return (kotlin.math.abs(dragPx) / (cardWidthPx * DECK_LIFT_SPAN_FRACTION)).coerceIn(0f, 1f)
}

/** Interpolates the 2nd card's rotation, scale, and scrim from resting behind to active in front. */
internal fun deckPeekingTransform(
    progress: Float,
    restRotation: Float = DECK_SECOND_CARD_REST_ROTATION
): DeckPeekingTransform {
    val p = progress.coerceIn(0f, 1f)
    return DeckPeekingTransform(
        rotationZ = restRotation * (1f - p),
        scale = DECK_SECOND_CARD_REST_SCALE + (1f - DECK_SECOND_CARD_REST_SCALE) * p,
        scrimAlpha = DECK_SECOND_CARD_REST_SCRIM * (1f - p)
    )
}

/** Interpolates the 3rd card's scale and scrim into the 2nd-card resting pose while holding [restRotation]. */
internal fun deckThirdCardTransform(
    progress: Float,
    restRotation: Float = DECK_THIRD_CARD_ROTATION
): DeckPeekingTransform {
    val p = progress.coerceIn(0f, 1f)
    return DeckPeekingTransform(
        rotationZ = restRotation,
        scale = DECK_THIRD_CARD_REST_SCALE + (DECK_SECOND_CARD_REST_SCALE - DECK_THIRD_CARD_REST_SCALE) * p,
        scrimAlpha = DECK_THIRD_CARD_REST_SCRIM + (DECK_SECOND_CARD_REST_SCRIM - DECK_THIRD_CARD_REST_SCRIM) * p
    )
}

/** Interpolates the incoming 4th card into the 3rd-card resting pose as the top card is swiped away. */
internal fun deckIncomingBackTransform(
    progress: Float,
    restRotation: Float = DECK_SECOND_CARD_REST_ROTATION
): DeckIncomingBackTransform {
    val p = progress.coerceIn(0f, 1f)
    return DeckIncomingBackTransform(
        rotationZ = restRotation,
        scale = DECK_FOURTH_CARD_REST_SCALE + (DECK_THIRD_CARD_REST_SCALE - DECK_FOURTH_CARD_REST_SCALE) * p,
        scrimAlpha = DECK_THIRD_CARD_REST_SCRIM,
        alpha = p
    )
}

/** Number of visible paper layers animated during an explicit deck re-deal (at most 3). */
internal fun deckDealCardCount(cardCount: Int): Int = cardCount.coerceIn(0, 3)

/** Bottom-to-top stagger delay in ms for re-deal slot [slotFromTop] out of [visibleCount] cards. */
internal fun deckDealStaggerMs(slotFromTop: Int, visibleCount: Int): Long =
    (visibleCount - 1 - slotFromTop).coerceAtLeast(0) * DECK_DEAL_STAGGER_MS
