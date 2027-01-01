package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion

private const val SAVED_VISIBLE_MILLIS = 2_000L
private val StatusTravel = 16.dp

private data class ShownStatus(val status: AutosaveStatus, val text: String)

/**
 * Unobtrusive autosave feedback below a directly edited field. A status slides up in place of the last one; "Saved"
 * leaves downward after a short pause, and a failure stays visible with Retry. Changes are announced politely to
 * accessibility services, which never see a status that is leaving.
 */
@Composable
internal fun AutosaveStatusLine(
    status: AutosaveStatus,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    invalidText: String? = null
) {
    // True in the first frame already, or "Saving" would leave to nothing before "Saved" comes.
    var savedVisible by remember(status) { mutableStateOf(status == AutosaveStatus.Saved) }
    if (status == AutosaveStatus.Saved) LaunchedEffect(Unit) {
        delay(SAVED_VISIBLE_MILLIS)
        savedVisible = false
    }
    val text = when (status) {
        AutosaveStatus.Saving -> stringResource(R.string.common_saving)
        AutosaveStatus.Saved -> if (savedVisible) stringResource(R.string.common_saved) else null
        AutosaveStatus.Failed -> stringResource(R.string.common_save_failed)
        AutosaveStatus.Invalid -> invalidText
        AutosaveStatus.Idle, AutosaveStatus.Pending -> null
    }
    val move = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val reducedMotion = rememberReducedMotion()
    val travel = with(LocalDensity.current) { StatusTravel.roundToPx() }
    Box(
        modifier = modifier.heightIn(min = 20.dp).semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.CenterEnd
    ) {
        AnimatedContent(
            targetState = text?.let { ShownStatus(status, it) },
            transitionSpec = {
                val leavesDown = targetState == null
                val change = if (reducedMotion) EnterTransition.None togetherWith ExitTransition.None
                    else slideInVertically(move) { travel } + fadeIn(fade) togetherWith
                        slideOutVertically(move) { if (leavesDown) travel else -travel } + fadeOut(fade)
                // The line has its new height at once, and the travel reaches past it.
                change using SizeTransform(clip = false) { _, _ -> snap() }
            },
            contentAlignment = Alignment.CenterEnd,
            contentKey = { it?.status },
            label = "autosave_status"
        ) { shown ->
            if (shown != null) {
                StatusRow(shown, onRetry, plays = !reducedMotion,
                    if (transition.targetState == EnterExitState.PostExit) Modifier.clearAndSetSemantics {} else Modifier)
            }
        }
    }
}

@Composable
private fun StatusRow(shown: ShownStatus, onRetry: () -> Unit, plays: Boolean, modifier: Modifier) {
    val isError = shown.status == AutosaveStatus.Failed || shown.status == AutosaveStatus.Invalid
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // The error color is too faint for small text on Detail, so an icon carries it.
        if (isError) {
            Icon(ImageVector.vectorResource(R.drawable.ic_error), contentDescription = null,
                tint = MaterialTheme.colorScheme.error, modifier = Modifier.padding(end = 4.dp).size(16.dp))
        }
        if (shown.status == AutosaveStatus.Saved) SavedCheck(plays, Modifier.padding(end = 4.dp))
        // Weighted without filling, so wrapped text at large font scales never pushes Retry off-screen.
        Text(
            text = shown.text,
            style = MaterialTheme.typography.labelSmall,
            color = if (isError) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (shown.status == AutosaveStatus.Failed) {
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.common_retry), color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** A filled check as high as the line, which springs in while its mark is drawn. */
@Composable
private fun SavedCheck(plays: Boolean, modifier: Modifier = Modifier) {
    val size = remember { Animatable(if (plays) 0.28f else 1f) }
    val mark = remember { Animatable(if (plays) 0f else 1f) }
    val spring = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val draw = MaterialTheme.motionScheme.slowEffectsSpec<Float>()
    if (plays) LaunchedEffect(Unit) {
        launch { size.animateTo(1f, spring) }
        mark.animateTo(1f, draw)
    }
    val circle = MaterialTheme.colorScheme.primary
    val check = MaterialTheme.colorScheme.onPrimary
    Spacer(modifier.size(20.dp).drawWithCache {
        val path = Path().apply {
            moveTo(5.8.dp.toPx(), 10.4.dp.toPx())
            lineTo(8.8.dp.toPx(), 13.4.dp.toPx())
            lineTo(14.4.dp.toPx(), 7.2.dp.toPx())
        }
        val measure = PathMeasure().apply { setPath(path, forceClosed = false) }
        val drawn = Path()
        val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawBehind {
            scale(size.value) {
                drawCircle(circle)
                drawn.rewind()
                measure.getSegment(0f, measure.length * mark.value, drawn)
                drawPath(drawn, check, style = stroke)
            }
        }
    })
}
