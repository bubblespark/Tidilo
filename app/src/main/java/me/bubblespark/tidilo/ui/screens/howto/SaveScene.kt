package me.bubblespark.tidilo.ui.screens.howto

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.howto.SceneShapes.rounded
import me.bubblespark.tidilo.ui.screens.howto.SceneShapes.svg
import me.bubblespark.tidilo.ui.theme.TidiloOrange

/** The step, 0..2, that the save scene shows at progress [t]. */
internal fun saveStep(t: Float): Int = if (t < 0.22f) 0 else if (t < 0.57f) 1 else 2

/** Tap Share, choose Tidilo, saved. */
@Composable
internal fun rememberSaveScene(): Scene {
    val name = stringResource(R.string.app_name)
    val measurer = rememberTextMeasurer()
    return remember(name, measurer) {
        // The scene has its own units, so the name must not grow with the font size of the device.
        val label = measurer.measure(name, TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Bold), density = Density(1f))
        Scene(Size(380f, 300f), 7000, 0.47f) { t, c -> drawSave(t, c, label) }
    }
}

/** The three steps under the save scene, at [progress]. They stand below each other when [width] is too small for their text. */
@Composable
internal fun SaveSteps(progress: SceneProgress, width: Dp, modifier: Modifier = Modifier) {
    val seen = modifier.onVisibilityChanged(minFractionVisible = 0f) { progress.stepsInSight = it }
    val step by remember(progress) { computedStateOf { saveStep(progress.value) } }
    val labels = listOf(R.string.how_to_save_step_share, R.string.how_to_save_step_choose, R.string.how_to_save_step_saved)
    val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 18.sp)
    if (width / LocalDensity.current.fontScale < 280.dp) {
        Column(seen, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEachIndexed { index, label ->
                Row(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    StepNumber(index, index == step)
                    StepLabel(stringResource(label), index == step, style)
                }
            }
        }
    } else {
        Row(seen.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            labels.forEachIndexed { index, label ->
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                    StepNumber(index, index == step)
                    StepLabel(stringResource(label), index == step, style.copy(textAlign = TextAlign.Center))
                }
            }
        }
    }
}

@Composable
private fun StepNumber(index: Int, active: Boolean) {
    val colors = MaterialTheme.colorScheme
    // The number grows with the font size, and its circle with it.
    val size = 26.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Box(Modifier.size(size).background(if (active) colors.primary else colors.surfaceContainerHighest, CircleShape), Alignment.Center) {
        Text("${index + 1}", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = if (active) colors.onPrimary else colors.onSurfaceVariant)
    }
}

/** The text of a step, bold while it is [active]. */
@Composable
internal fun StepLabel(text: String, active: Boolean, style: TextStyle) {
    val bold = style.copy(fontWeight = FontWeight.Bold)
    Box(contentAlignment = if (style.textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart) {
        // Holds the room of the bold text, so the page does not move when the step changes.
        if (!active) Text(text, Modifier.alpha(0f).clearAndSetSemantics {}, style = bold)
        Text(text, style = if (active) bold else style,
            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private object SaveShapes {
    val screen: Path = rounded(83f, 30f, 214f, 330f, 25f)
    val pagePhoto = Photo(95f, 82f, 190f, 96f, 12f)
    val sheetPhoto = Photo(99f, 24f, 44f, 30f, 6f)
    val share = svg("M4.5-5.5L-4.5 0L4.5 5.5")
    val mail = svg("M-8-6H8V6H-8ZM-8-6L0 1L8-6")
    val chat = svg("M-8-7H8V4H0L-5 8V4H-8Z")
    val note = svg("M-6-8H6V8H-6ZM-2.5-3H2.5M-2.5 1.5H2.5")
}

private fun press(t: Float) = 1 - 0.22f * bump(t, 0.14f, 0.19f) - 0.22f * bump(t, 0.48f, 0.53f)

private fun DrawScope.drawSave(t: Float, c: SceneColors, name: TextLayoutResult) {
    val fadeOut = 1 - ramp(t, 0.95f, 0.99f)
    box(c.phone, 75f, 22f, 230f, 330f, 32f)
    clipPath(SaveShapes.screen) {
        drawRect(c.screen, Offset(83f, 30f), Size(214f, 330f))
        words(c.bar, 95f, 42f, 148f, 26f)
        words(c.mute, 108f, 52f, 70f, 6f)
        part(268f, 55f, if (t < 0.2f && press(t) < 1f) 0.9f else 1f) {
            drawCircle(c.accent, 16f, Offset.Zero)
            shareGlyph(c.onAccent)
        }
        SaveShapes.pagePhoto.draw(this, c, c.blue)
        words(c.mute, 95f, 192f, 170f, 9f)
        words(c.mute, 95f, 210f, 126f, 9f)
        for (i in 0..3) words(c.line, 95f, 234f + i * 13, if (i == 3) 120f else if (i == 1) 180f else 190f, 5f)
        if (fadeOut == 1f) ribbon(255f, 78f, 1f, ease(t, 0.64f, 0.72f))
        else part(264f, 98f, alpha = fadeOut, reach = 24f) { ribbon(-9f, -20f) }

        val shade = ease(t, 0.2f, 0.28f) * (1 - ease(t, 0.56f, 0.63f))
        if (shade > 0f) drawRect(c.scrim, Offset(83f, 30f), Size(214f, 330f), alpha = 0.42f * shade)
        val open = ease(t, 0.2f, 0.29f) * (1 - ease(t, 0.56f, 0.63f))
        if (open > 0f) translate(top = lerp(312f, 148f, open)) { shareSheet(t, c, name) }
    }
    part(190f, lerp(290f, 266f, ease(t, 0.66f, 0.73f)), alpha = ease(t, 0.66f, 0.71f) * fadeOut, reach = 64f) {
        words(c.ink, -62f, -20f, 124f, 40f)
        part(-39f, 0f) { tidiloIcon(24f) }
        words(c.onInk, -18f, -3.5f, 42f, 7f, alpha = 0.75f)
        part(43f, 0f) { check(TidiloOrange) }
    }
    val toShare = ease(t, 0.04f, 0.13f)
    val toTidilo = ease(t, 0.33f, 0.45f)
    part(lerp(lerp(210f, 268f, toShare), 168f, toTidilo), lerp(lerp(210f, 58f, toShare), 250f, toTidilo), press(t),
        ramp(t, 0.02f, 0.06f) * (1 - ramp(t, 0.54f, 0.58f)), reach = 18f) { touch() }
}

private fun DrawScope.shareGlyph(color: Color) = part(0f, 0f, 1.1f) {
    drawPath(SaveShapes.share, color, style = SceneShapes.line)
    drawCircle(color, 2.5f, Offset(-5f, 0f))
    drawCircle(color, 2.5f, Offset(5f, -5.8f))
    drawCircle(color, 2.5f, Offset(5f, 5.8f))
}

/** The system's share sheet, with Tidilo between three other apps. */
private fun DrawScope.shareSheet(t: Float, c: SceneColors, name: TextLayoutResult) {
    box(c.sheet, 83f, 0f, 214f, 200f, 24f)
    words(c.mute, 176f, 9f, 28f, 4f)
    SaveShapes.sheetPhoto.draw(this, c, c.blue)
    words(c.mute, 153f, 30f, 112f, 6f)
    words(c.mute, 153f, 43f, 76f, 6f)
    drawLine(c.line, Offset(99f, 66f), Offset(281f, 66f), 1.5f)
    otherApp(116f, c.blue.deep, SaveShapes.mail, c)
    otherApp(214f, c.green.deep, SaveShapes.chat, c)
    otherApp(264f, c.violet.deep, SaveShapes.note, c)
    part(165f, 98f, alpha = ease(t, 0.38f, 0.45f) * (1 - ramp(t, 0.56f, 0.6f)), reach = 44f) {
        box(TidiloOrange, -23.5f, -24f, 47f, 65f, 14f, alpha = 0.2f)
        outline(TidiloOrange, -23.5f, -24f, 47f, 65f, 14f)
    }
    part(165f, 98f, 1 - 0.1f * bump(t, 0.48f, 0.53f)) { tidiloIcon(38f) }
    drawText(name, c.ink, Offset(165f - name.size.width / 2f, 132f - name.firstBaseline))
}

private fun DrawScope.otherApp(x: Float, color: Color, glyph: Path, c: SceneColors) {
    part(x, 98f) {
        drawCircle(color, 19f, Offset.Zero)
        drawPath(glyph, c.light, style = SceneShapes.line)
    }
    words(c.mute, x - 11, 126f, 22f, 5f)
}
