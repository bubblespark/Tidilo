package me.bubblespark.tidilo.ui.screens.howto

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.onVisibilityChanged
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.flow.collectLatest
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion
import me.bubblespark.tidilo.ui.theme.OnTidiloOrange
import me.bubblespark.tidilo.ui.theme.TidiloCream
import me.bubblespark.tidilo.ui.theme.TidiloOrange

/** 0 before [from], 1 after [to], straight in between. */
internal fun ramp(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

/** [ramp] with a soft start and end. */
internal fun ease(t: Float, from: Float, to: Float): Float = ramp(t, from, to).let { it * it * (3 - 2 * it) }

/** Rises from 0 to 1 and falls back to 0 between [from] and [to]. */
internal fun bump(t: Float, from: Float, to: Float): Float = sin(PI.toFloat() * ramp(t, from, to)).coerceAtLeast(0f)

/**
 * A looping picture. [draw] uses [viewBox] units and gets the progress, 0..1, of one run of [durationMillis].
 * [poster] is the progress to show while animations are off.
 */
internal class Scene(
    val viewBox: Size,
    val durationMillis: Int,
    val poster: Float,
    val draw: DrawScope.(t: Float, c: SceneColors) -> Unit
)

/** Progress of a scene. Read [value] only while drawing, or through `computedStateOf`. */
@Stable
internal class SceneProgress(initial: Float) : State<Float> {
    override var value by mutableFloatStateOf(initial)
    var pictureInSight by mutableStateOf(false)
    var stepsInSight by mutableStateOf(false)
}

/** Runs while the picture or the steps of [scene] are in sight. A list item can stay on screen without them. */
@Composable
internal fun rememberSceneProgress(scene: Scene, reducedMotion: Boolean = rememberReducedMotion()): SceneProgress {
    // Kept when an input changes: what is in sight is reported only when it changes.
    val progress = remember { SceneProgress(if (reducedMotion) scene.poster else 0f) }
    LaunchedEffect(scene, reducedMotion) {
        if (reducedMotion) {
            progress.value = scene.poster
            return@LaunchedEffect
        }
        snapshotFlow { progress.pictureInSight || progress.stepsInSight }.collectLatest { inSight ->
            if (inSight) {
                val done = StartOffset((progress.value * scene.durationMillis).toInt(), StartOffsetType.FastForward)
                animate(0f, 1f, animationSpec = infiniteRepeatable(tween(scene.durationMillis, easing = LinearEasing),
                    initialStartOffset = done)) { value, _ -> progress.value = value }
            }
        }
    }
    return progress
}

/** Draws [scene] at its aspect ratio. It has no semantics: the text next to it says the same. */
@Composable
internal fun HowToScene(scene: Scene, modifier: Modifier = Modifier, progress: SceneProgress = rememberSceneProgress(scene)) {
    val scheme = MaterialTheme.colorScheme
    val colors = remember(scheme) { SceneColors(scheme) }
    val seen = Modifier.onVisibilityChanged(minFractionVisible = 0f) { progress.pictureInSight = it }
    Spacer(modifier.then(seen).aspectRatio(scene.viewBox.width / scene.viewBox.height).drawBehind {
        val unit = size.width / scene.viewBox.width
        // Phones reach below the picture.
        withTransform({
            clipRect()
            scale(unit, unit, Offset.Zero)
        }) { scene.draw(this, progress.value, colors) }
    })
}

/** The two shades of a page picture. */
internal class Tint(val light: Color, val deep: Color)

/** Theme roles as the pictures use them. */
internal class SceneColors(scheme: ColorScheme) {
    private val dark = scheme.surface.luminance() < 0.5f
    val panel = scheme.primaryContainer
    val screen = if (dark) scheme.surfaceContainerLow else scheme.surfaceContainerLowest
    val bar = if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainer
    val sheet = if (dark) scheme.surfaceContainerHigh else scheme.surfaceContainerLow
    val line = scheme.outlineVariant
    val mute = lerp(scheme.surface, scheme.onSurfaceVariant, 0.38f)
    val phone = if (dark) scheme.surfaceContainerLowest else scheme.inverseSurface
    val ink = scheme.onSurface
    val onInk = scheme.surface
    val accent = scheme.primary
    val onAccent = scheme.onPrimary
    val scrim = scheme.scrim
    /** Near white in every theme, for details on the colored parts. */
    val light = if (dark) scheme.onSurface else scheme.surfaceContainerLowest
    val blue = tint(scheme.primaryContainer, scheme.primary)
    val green = tint(scheme.secondaryContainer, scheme.secondary)
    val violet = tint(scheme.tertiaryContainer, scheme.tertiary)

    private fun tint(container: Color, strong: Color) =
        if (dark) Tint(lerp(container, strong, 0.5f), lerp(container, strong, 0.22f))
        else Tint(lerp(container, strong, 0.35f), lerp(container, strong, 0.6f))
}

/** Outlines and strokes shared by the scenes. Built once, so a frame allocates none. */
internal object SceneShapes {
    val line = Stroke(2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val thickLine = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val dashes = Stroke(2.2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)))
    val dots = Stroke(2.5f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1f, 7f)))

    val check = svg("M-6 0L-2 4.5L6-4.5")
    val star = svg("M0-6L1.8-2L6-1.6L2.8 1.2L3.8 5.4L0 3.2L-3.8 5.4L-2.8 1.2L-6-1.6L-1.8-2Z")
    val ribbon = svg("M0 0H18V40L9 30.1L0 40Z")

    // The launcher icon, on its 108 unit grid.
    val iconBars = svg("M34.2 40H37.8A2.2 2.2 0 0 1 40 42.2V71.8A2.2 2.2 0 0 1 37.8 74H34.2A2.2 2.2 0 0 1 32 71.8V42.2A2.2 2.2 0 0 1 34.2 40Z " +
        "M45.7 33H49.3A2.2 2.2 0 0 1 51.5 35.2V71.8A2.2 2.2 0 0 1 49.3 74H45.7A2.2 2.2 0 0 1 43.5 71.8V35.2A2.2 2.2 0 0 1 45.7 33Z " +
        "M70.44 44H73.3A2.2 2.2 0 0 1 75.5 46.2V71.8A2.2 2.2 0 0 1 73.3 74H69.7A2.2 2.2 0 0 1 67.5 71.8V56.74Z " +
        "M31.5 76H76.5A1.5 1.5 0 0 1 76.5 79H31.5A1.5 1.5 0 0 1 31.5 76Z")
    val iconRibbon = svg("M55 31A2.2 2.2 0 0 1 57.2 28.8H60.8A2.2 2.2 0 0 1 63 31V70L59 65.2L55 70Z")

    fun svg(data: String): Path = PathParser().parsePathString(data).toPath()
    fun rounded(x: Float, y: Float, w: Float, h: Float, r: Float): Path =
        Path().apply { addRoundRect(RoundRect(Rect(Offset(x, y), Size(w, h)), CornerRadius(r))) }

    /** Reused by [part]; drawing records a copy of it. */
    val fade = Paint()
}

/**
 * Draws [content] around [x], [y]. A partly transparent part is blended as one layer that reaches [reach] units from
 * its center.
 */
internal inline fun DrawScope.part(
    x: Float, y: Float, scale: Float = 1f, alpha: Float = 1f, reach: Float = 60f, content: DrawScope.() -> Unit
) {
    if (alpha <= 0f || scale <= 0f) return
    withTransform({
        translate(x, y)
        if (scale != 1f) scale(scale, scale, Offset.Zero)
    }) {
        if (alpha >= 1f) {
            content()
        } else {
            val canvas = drawContext.canvas
            canvas.saveLayer(Rect(-reach, -reach, reach, reach), SceneShapes.fade.apply { this.alpha = alpha })
            content()
            canvas.restore()
        }
    }
}

internal fun DrawScope.box(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float, alpha: Float = 1f) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r), alpha = alpha)

internal fun DrawScope.outline(color: Color, x: Float, y: Float, w: Float, h: Float, r: Float, stroke: Stroke = SceneShapes.line) =
    drawRoundRect(color, Offset(x, y), Size(w, h), CornerRadius(r), style = stroke)

/** A line of text, drawn as a bar with round ends. */
internal fun DrawScope.words(color: Color, x: Float, y: Float, w: Float, h: Float, alpha: Float = 1f) =
    box(color, x, y, w, h, h / 2, alpha)

/** A landscape photo in a rounded frame. */
internal class Photo(private val x: Float, private val y: Float, private val w: Float, private val h: Float, private val r: Float) {
    private val hills = Path().apply {
        val outline = Path().apply {
            moveTo(x, y + h)
            lineTo(x + w * 0.34f, y + h * 0.42f)
            lineTo(x + w * 0.55f, y + h * 0.75f)
            lineTo(x + w * 0.7f, y + h * 0.56f)
            lineTo(x + w, y + h)
            close()
        }
        op(outline, SceneShapes.rounded(x, y, w, h, r), PathOperation.Intersect)
    }

    fun draw(scope: DrawScope, c: SceneColors, tint: Tint) = with(scope) {
        box(tint.light, x, y, w, h, r)
        drawCircle(c.light, h * 0.13f, Offset(x + w * 0.72f, y + h * 0.32f), alpha = 0.8f)
        drawPath(hills, tint.deep)
    }
}

/** A saved page as a small card around 0, 0. */
internal class PageCard(private val w: Float, private val h: Float) {
    private val photo = Photo(-w / 2 + 4, -h / 2 + 4, w - 8, h * 0.5f, 5f)

    fun draw(scope: DrawScope, c: SceneColors, tint: Tint, ribbon: Boolean = false) = with(scope) {
        box(c.screen, -w / 2, -h / 2, w, h, 8f)
        photo.draw(this, c, tint)
        words(c.mute, -w / 2 + 6, h * 0.12f, w - 14, 4f)
        words(c.mute, -w / 2 + 6, h * 0.12f + 9, w - 24, 4f)
        if (ribbon) ribbon(w / 2 - 17, -h / 2, 0.5f)
    }
}

/** The bookmark ribbon, 18 by 40 units at [scale] 1. */
internal fun DrawScope.ribbon(x: Float, y: Float, scale: Float = 1f, scaleY: Float = scale) =
    withTransform({
        translate(x, y)
        scale(scale, scaleY, Offset.Zero)
    }) { drawPath(SceneShapes.ribbon, TidiloOrange) }

/** The launcher icon around 0, 0. */
internal fun DrawScope.tidiloIcon(size: Float) = withTransform({
    scale(size / 72f, size / 72f, Offset.Zero)
    translate(-54f, -54f)
}) {
    box(OnTidiloOrange, 18f, 18f, 72f, 72f, 20f)
    withTransform({
        translate(4.32f, 5.85f)
        scale(0.9f, 0.9f, Offset.Zero)
    }) {
        drawPath(SceneShapes.iconBars, TidiloCream)
        withTransform({ rotate(13f, Offset(62f, 69f)) }) { drawPath(SceneShapes.iconRibbon, TidiloOrange) }
    }
}

/** Where a finger touches. */
internal fun DrawScope.touch() {
    drawCircle(TidiloOrange, 15f, Offset.Zero, alpha = 0.28f)
    drawCircle(TidiloOrange, 15f, Offset.Zero, style = SceneShapes.line)
}

/** An orange disc that stands out from the panel, with [glyph] on it. */
internal inline fun DrawScope.badge(c: SceneColors, r: Float, glyph: DrawScope.() -> Unit) {
    drawCircle(c.panel, r + 1.5f, Offset.Zero)
    drawCircle(TidiloOrange, r - 1.5f, Offset.Zero)
    glyph()
}

internal fun DrawScope.check(color: Color) = drawPath(SceneShapes.check, color, style = SceneShapes.thickLine)
