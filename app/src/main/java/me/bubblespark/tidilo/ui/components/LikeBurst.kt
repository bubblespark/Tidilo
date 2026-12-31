package me.bubblespark.tidilo.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.toOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val SCATTER_MS = 750
/** How far a heart falls on its way, in dp. */
internal const val HEART_FALL_DP = 16f
private const val LAST_DELAY = 0.1f

/** [angle] in degrees, where -90 is up; [distance] and [size] in dp. */
private class Heart(val angle: Float, val distance: Float, val size: Float, val turn: Float)

/** Up and to the left: the finger covers what is below the icon, and most icons are near the right edge. */
private val Hearts = listOf(
    Heart(-98f, 64f, 20f, -10f), Heart(-142f, 64f, 16f, -26f), Heart(-64f, 60f, 16f, 20f),
    Heart(-170f, 60f, 13f, -34f), Heart(-120f, 88f, 14f, -6f), Heart(-80f, 92f, 12f, 14f),
    Heart(-152f, 90f, 11f, -20f), Heart(-42f, 48f, 11f, 30f), Heart(-104f, 40f, 9f, -14f)
)

/** One heart in px: it flies from the icon to [end], before the fall. [delay] is a share of the whole flight. */
internal class HeartPath(val end: Offset, val size: Float, val turn: Float, val delay: Float, val light: Boolean)

/** The hearts around an icon at [origin], mirrored when the icon is in the left half, and kept inside [bounds]. */
internal fun heartPaths(origin: Offset, bounds: Size, density: Float): List<HeartPath> {
    val side = if (origin.x < bounds.width / 2) -1f else 1f
    return Hearts.mapIndexed { index, heart ->
        val angle = heart.angle * PI.toFloat() / 180f
        val size = heart.size * density
        val end = origin + Offset(side * cos(angle), sin(angle)) * (heart.distance * density)
        HeartPath(
            end = Offset(
                end.x.coerceAtMost(bounds.width - size / 2).coerceAtLeast(size / 2),
                end.y.coerceAtMost(bounds.height - size / 2 - HEART_FALL_DP * density).coerceAtLeast(size / 2)
            ),
            size = size, turn = side * heart.turn, delay = index % 3 * LAST_DELAY / 2, light = index % 3 == 2
        )
    }
}

/** Scatters hearts around a tapped Like icon. [LikeBurstLayer] draws them above content that clips. */
@Stable
internal class LikeBurst(private val scope: CoroutineScope, private val density: Float) {
    internal class Flight(val origin: Offset, val hearts: List<HeartPath>) {
        val progress = Animatable(0f)
    }

    internal val flights = mutableStateListOf<Flight>()
    internal var layer: LayoutCoordinates? = null

    fun start(iconInWindow: Offset) {
        val layer = layer?.takeIf { it.isAttached } ?: return
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val origin = layer.windowToLocal(iconInWindow)
        val flight = Flight(origin, heartPaths(origin, Size(layer.size.width.toFloat(), layer.size.height.toFloat()), density))
        flights += flight
        scope.launch {
            try {
                flight.progress.animateTo(1f, tween(SCATTER_MS, easing = LinearEasing))
            } finally {
                flights -= flight
            }
        }
    }
}

/** Null where no layer is drawn: Like then works without hearts. */
internal val LocalLikeBurst = staticCompositionLocalOf<LikeBurst?> { null }

@Composable
internal fun rememberLikeBurst(): LikeBurst {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    return remember(scope, density) { LikeBurst(scope, density) }
}

/** Draws only while hearts fly, takes no touches, and is not in the semantics tree. */
@Composable
internal fun LikeBurstLayer(burst: LikeBurst, modifier: Modifier = Modifier) {
    val image = ImageVector.vectorResource(R.drawable.ic_favorite_filled)
    val heart = remember(image) { image.root.filterIsInstance<VectorPath>().first().pathData.toPath() }
    val strong = MaterialTheme.colorScheme.error
    val light = lerp(MaterialTheme.colorScheme.surface, strong, 0.6f)
    Spacer(modifier.onPlaced { burst.layer = it }.drawBehind {
        burst.flights.forEach { flight ->
            val progress = flight.progress.value
            flight.hearts.forEach { drawHeart(heart, image.viewportWidth, flight.origin, it, progress, if (it.light) light else strong) }
        }
    })
}

private fun DrawScope.drawHeart(shape: Path, viewport: Float, origin: Offset, heart: HeartPath, progress: Float, color: Color) {
    val t = ((progress - heart.delay) / (1f - LAST_DELAY)).coerceIn(0f, 1f)
    if (t == 0f || t == 1f) return
    val out = 1f - (1f - t) * (1f - t) * (1f - t)
    val leaving = ((t - 0.6f) / 0.4f).coerceAtLeast(0f)
    val at = origin + (heart.end - origin) * out
    val scale = (t / 0.18f).coerceAtMost(1f) * (1f - leaving / 2) * heart.size / viewport
    val fall = HEART_FALL_DP * density * t * t
    withTransform({
        translate(at.x, at.y + fall)
        rotate(heart.turn * out, Offset.Zero)
        scale(scale, scale, Offset.Zero)
        translate(-viewport / 2, -viewport / 2)
    }) { drawPath(shape, color, alpha = 1f - leaving) }
}

/** What a tap on Like does besides toggling: haptics, hearts around [anchor], and [pop] for the icon. */
@Stable
internal class LikeTouch(private val pop: IconPop, private val burst: LikeBurst?, private val haptic: HapticFeedback) {
    private var icon: LayoutCoordinates? = null

    /** For the element centered on the icon. */
    val anchor: Modifier = Modifier.onPlaced { icon = it }

    /** Driven by the tap: a stored flag that arrives late must not start hearts. */
    fun onTap(turnsOn: Boolean) {
        haptic.performHapticFeedback(if (turnsOn) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
        pop.arm()
        val icon = icon?.takeIf { it.isAttached } ?: return
        if (turnsOn) burst?.start(icon.localToWindow(icon.size.center.toOffset()))
    }
}

@Composable
internal fun rememberLikeTouch(pop: IconPop): LikeTouch {
    val burst = LocalLikeBurst.current
    val haptic = LocalHapticFeedback.current
    return remember(pop, burst, haptic) { LikeTouch(pop, burst, haptic) }
}
