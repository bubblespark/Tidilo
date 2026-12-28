package me.bubblespark.tidilo.ui.screens.share

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.theme.DeepTidiloOrange
import me.bubblespark.tidilo.ui.theme.OnTidiloOrange
import me.bubblespark.tidilo.ui.theme.TidiloOrange

private const val ENTER_MILLIS = 300
private const val CHANGE_MILLIS = 820
private const val LEAVE_MILLIS = 200
private const val MARK_MILLIS = 180
private const val INDICATOR_MILLIS = 200
private const val STAY_MILLIS = 2_500L

/** How far the bar moves in and out. Its host leaves this much room below, so nothing is cut. */
internal val ShareCardTravel = 16.dp
private val BarHeight = 68.dp
private val BarCorner = 28.dp
private val BarMaxWidth = 480.dp
private val DiscSize = 48.dp
private val DiscInset = 10.dp
private val TextStart = 70.dp
private val TextEnd = 24.dp

private enum class Part { INDICATOR, TEXT, OLD_TEXT }

/** What is on screen and how far it has changed. A null result is the loading indicator. */
@Stable
private class CardStage(first: ShareResult?, settled: Boolean) {
    /** The content before the running change; equal to [shown] when nothing changes. */
    var from by mutableStateOf(first)
        private set
    var shown by mutableStateOf(first)
        private set
    /** Sizes of the bar for [from] and [shown], written by the layout and read while placing and drawing. */
    var fromSize by mutableStateOf(Size.Zero)
    var shownSize by mutableStateOf(Size.Zero)
    val entered = Animatable(if (settled) 1f else 0f)
    val left = Animatable(0f)
    private val changed = Animatable(1f)

    /** Milliseconds since the change began; each part of the change takes its own span of it. */
    val time: Float get() = changed.value * CHANGE_MILLIS

    suspend fun changeTo(result: ShareResult) {
        changed.snapTo(0f)
        shown = result
        changed.animateTo(1f, tween(CHANGE_MILLIS, easing = LinearEasing))
        from = result
    }

    /** The bar inside [host]: centered, and standing on its lower edge. */
    fun bar(host: Size): Rect {
        val size = lerp(fromSize, shownSize, easeOut(ramp(time, 0f, 380f)))
        return Rect(Offset((host.width - size.width) / 2, host.height - size.height), size)
    }
}

/**
 * The answer to a share: a loading indicator that turns into a card with an animated check.
 *
 * [result] is null while saving, and again once the window closes, which the card ignores. Without [animate] the first
 * content is there at once and does not vibrate, for an Activity recreated after showing it. [onShown] gets each result
 * as the card begins to show it, and [onDone] runs when the card has left.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SavedCard(
    result: ShareResult?,
    animate: Boolean,
    onShown: (ShareResult) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val stage = remember { CardStage(result, settled = !animate) }
    val latest by rememberUpdatedState(result)
    val showing by rememberUpdatedState(onShown)
    val done by rememberUpdatedState(onDone)
    val haptics = LocalHapticFeedback.current
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(stage) {
        stage.shown?.let(showing)
        if (animate) stage.shown?.haptic?.let(haptics::performHapticFeedback)
        stage.entered.animateTo(1f, tween(ENTER_MILLIS, easing = LinearEasing))
        val stay = accessibility?.calculateRecommendedTimeoutMillis(STAY_MILLIS, containsIcons = true, containsText = true)
            ?: STAY_MILLIS
        suspend fun nextResult() = snapshotFlow { latest }.filterNotNull().first { it != stage.shown }
        do {
            stage.left.snapTo(0f)
            while (true) {
                val next = (if (stage.shown == null) nextResult() else withTimeoutOrNull(stay) { nextResult() }) ?: break
                launch {
                    delay(MARK_MILLIS.toLong())
                    next.haptic?.let(haptics::performHapticFeedback)
                }
                showing(next)
                stage.changeTo(next)
            }
            stage.left.animateTo(1f, tween(LEAVE_MILLIS, easing = LinearEasing))
        } while (latest != null && latest != stage.shown) // A result that came while "still saving" was leaving is shown after all.
        done()
    }

    val colors = MaterialTheme.colorScheme
    val description = stringResource(stage.shown?.text ?: R.string.discover_saving)
    val hasIndicator by remember(stage) {
        computedStateOf { stage.from == null && (stage.shown == null || stage.time < INDICATOR_MILLIS) }
    }
    Layout(
        content = {
            if (hasIndicator) LoadingIndicator(Modifier.layoutId(Part.INDICATOR), color = indicatorColor(colors.inverseSurface))
            val shown = stage.shown
            for (card in setOfNotNull(stage.from, shown)) key(card) {
                Text(stringResource(card.text), Modifier.layoutId(if (card == shown) Part.TEXT else Part.OLD_TEXT),
                    color = colors.inverseOnSurface, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            }
        },
        modifier = modifier
            .graphicsLayer {
                val entered = easeOut(stage.entered.value)
                val left = stage.left.value
                alpha = (entered * 1.5f).coerceAtMost(1f) * (1f - left)
                translationY = (1f - entered + left) * ShareCardTravel.toPx()
                scaleX = 0.92f + 0.08f * entered
                scaleY = scaleX
            }
            .clearAndSetSemantics {
                contentDescription = description
                liveRegion = LiveRegionMode.Polite
            }
            .drawWithCache {
                val outline = Path()
                onDrawWithContent {
                    val bar = stage.bar(size)
                    val round = BarCorner.toPx()
                    val corner = if (stage.from != null) round
                        else if (stage.shown == null) bar.height / 2
                        else lerp(BarHeight.toPx() / 2, round, easeOut(ramp(stage.time, 0f, 380f)))
                    outline.rewind()
                    outline.addRoundRect(RoundRect(bar, CornerRadius(corner)))
                    drawPath(outline, colors.inverseSurface)
                    clipPath(outline) {
                        this@onDrawWithContent.drawContent()
                        drawDisc(stage, Offset(bar.left + (DiscInset + DiscSize / 2).toPx(), bar.center.y), colors)
                    }
                }
            }
    ) { measurables, constraints ->
        val aside = TextStart.roundToPx() + TextEnd.roundToPx()
        val textWidth = minOf(constraints.maxWidth, BarMaxWidth.roundToPx()) - aside
        val disc = DiscSize.roundToPx()
        val inset = DiscInset.roundToPx()
        fun measure(part: Part, constraints: Constraints) =
            measurables.fastFirstOrNull { it.layoutId == part }?.measure(constraints)
        val indicator = measure(Part.INDICATOR, Constraints.fixed(disc, disc))
        val text = measure(Part.TEXT, Constraints(maxWidth = textWidth.coerceAtLeast(0)))
        val oldText = measure(Part.OLD_TEXT, Constraints(maxWidth = textWidth.coerceAtLeast(0)))
        fun barFor(text: Placeable?) = if (text == null) Size(BarHeight.toPx(), BarHeight.toPx())
            else Size((aside + text.width).toFloat(), maxOf(BarHeight.toPx(), text.height + 2f * inset))
        val shownSize = barFor(text)
        val fromSize = if (stage.from == stage.shown) shownSize else barFor(oldText)
        stage.shownSize = shownSize
        stage.fromSize = fromSize
        val host = Size(maxOf(shownSize.width, fromSize.width), maxOf(shownSize.height, fromSize.height))
        fun Placeable.PlacementScope.put(part: Placeable, start: Float, visible: () -> Float) = part.placeWithLayer(0, 0) {
            val bar = stage.bar(host)
            translationX = bar.left + start
            translationY = bar.center.y - part.height / 2f
            alpha = visible()
        }
        layout(host.width.toInt(), host.height.toInt()) {
            indicator?.let { put(it, inset.toFloat()) { if (stage.shown == null) 1f else 1f - ramp(stage.time, 60f, INDICATOR_MILLIS.toFloat()) } }
            oldText?.let { put(it, TextStart.toPx()) { 1f - ramp(stage.time, 0f, 140f) } }
            text?.let { put(it, TextStart.toPx()) { ramp(stage.time, 140f, 340f) } }
        }
    }
}

private fun DrawScope.drawDisc(stage: CardStage, center: Offset, colors: ColorScheme) {
    val shown = stage.shown ?: return
    val from = stage.from
    val time = stage.time
    val grown = if (from == null) lerp(0.6f, 1f, overshoot(ramp(time, 0f, 300f))) else 1f
    val color = if (from == null) shown.disc(colors) else lerp(from.disc(colors), shown.disc(colors), ramp(time, 0f, 300f))
    drawCircle(color, 22.dp.toPx() * grown, center, if (from == null) ramp(time, 0f, 90f) else 1f)
    if (from != null && from != shown) drawMark(from, center, 1f, from.ink(colors).copy(alpha = 1f - ramp(time, 0f, 140f)))
    drawMark(shown, center, ramp(time, MARK_MILLIS.toFloat(), 500f), shown.ink(colors))
    val ring = ramp(time, 300f, CHANGE_MILLIS.toFloat())
    if (shown.isSaved && ring > 0f && ring < 1f) {
        drawCircle(TidiloOrange, (22 + 11 * easeOut(ring)).dp.toPx(), center, 1f - ring, Stroke(4.dp.toPx() * (1f - ring)))
    }
}

/** The sign on the disc, drawn up to [part]. */
private fun DrawScope.drawMark(result: ShareResult, center: Offset, part: Float, ink: Color) {
    if (part <= 0f) return
    fun at(x: Float, y: Float) = center + Offset(x.dp.toPx(), y.dp.toPx())
    val drawn = easeOut(part)
    when {
        result.isSaved -> {
            // The short stroke is a third of the check.
            val turn = at(-3.3f, 7.5f)
            val width = 4.4.dp.toPx()
            drawLine(ink, at(-10f, 0.5f), lerp(at(-10f, 0.5f), turn, ramp(drawn, 0f, 0.33f)), width, StrokeCap.Round)
            if (drawn > 0.33f) drawLine(ink, turn, lerp(turn, at(10.5f, -7f), ramp(drawn, 0.33f, 1f)), width, StrokeCap.Round)
        }
        result == ShareResult.STILL_SAVING -> for (x in -1..1) drawCircle(ink, 2.6.dp.toPx() * drawn, at(8f * x, 0f))
        else -> {
            drawLine(ink, at(0f, -10f), lerp(at(0f, -10f), at(0f, 2.5f), ramp(drawn, 0f, 0.8f)), 4.8.dp.toPx(), StrokeCap.Round)
            drawCircle(ink, 2.4.dp.toPx() * ramp(drawn, 0.8f, 1f), at(0f, 9.5f))
        }
    }
}

/** The orange of Tidilo, deeper on the light bar of the dark theme, where [TidiloOrange] has less contrast than 3:1. */
internal fun indicatorColor(bar: Color) = if (bar.luminance() > 0.5f) DeepTidiloOrange else TidiloOrange

private val ShareResult.isSaved get() = this == ShareResult.SAVED || this == ShareResult.ALREADY_SAVED

private val ShareResult.haptic: HapticFeedbackType?
    get() = when (this) {
        ShareResult.SAVED, ShareResult.ALREADY_SAVED -> HapticFeedbackType.Confirm
        ShareResult.STILL_SAVING -> null
        ShareResult.FAILED, ShareResult.NO_LINK -> HapticFeedbackType.Reject
    }

private fun ShareResult.disc(colors: ColorScheme) = when {
    isSaved -> TidiloOrange
    this == ShareResult.STILL_SAVING -> colors.secondaryContainer
    else -> colors.errorContainer
}

private fun ShareResult.ink(colors: ColorScheme) = when {
    isSaved -> OnTidiloOrange
    this == ShareResult.STILL_SAVING -> colors.onSecondaryContainer
    else -> colors.onErrorContainer
}

/** How far [t] is between [from] and [to]. */
private fun ramp(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)

private fun easeOut(x: Float) = 1f - (1f - x) * (1f - x) * (1f - x)

/** Passes 1 a little before settling on it. */
private fun overshoot(x: Float) = (x - 1f).let { 1f + 2.7f * it * it * it + 1.7f * it * it }
