package me.bubblespark.tidilo.ui.screens.tagging

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.screens.discover.DECK_SECOND_CARD_REST_ROTATION
import me.bubblespark.tidilo.ui.screens.discover.DECK_SECOND_CARD_REST_SCALE
import me.bubblespark.tidilo.ui.screens.discover.DragRotationPerPx
import me.bubblespark.tidilo.ui.screens.discover.PostcardBack
import me.bubblespark.tidilo.ui.screens.discover.PostcardWidth
import me.bubblespark.tidilo.ui.screens.discover.postcardColor
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion
import me.bubblespark.tidilo.ui.util.TimeFormatter

internal const val TAGGING_CARD_TAG = "tagging_card"
internal const val TAGGING_SKIP_TAG = "tagging_skip"
internal const val TAGGING_ACCEPT_TAG = "tagging_accept"
private const val THROW_DURATION_MS = 220

internal class TaggingSessionActions(
    val onBack: () -> Unit,
    val onToggleChip: (String) -> Unit,
    val onToggleCategory: () -> Unit,
    val onToggleSubcategory: () -> Unit,
    val onAccept: () -> Unit,
    val onSkip: () -> Unit,
    val onNext: () -> Unit,
    val onResume: () -> Unit
)

/** Full-screen foreground Tagging Session; inference runs only while this screen is started. */
@Composable
fun TaggingSessionScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TaggingSessionViewModel = viewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleStartEffect(viewModel) {
        viewModel.setForeground(true)
        onStopOrDispose { viewModel.setForeground(false) }
    }
    LaunchedEffect(viewModel) {
        viewModel.saveFailures.collect { Toast.makeText(context, R.string.common_save_failed, Toast.LENGTH_SHORT).show() }
    }
    val actions = remember(viewModel, onNavigateBack) {
        TaggingSessionActions(
            onBack = onNavigateBack,
            onToggleChip = viewModel::toggleChip,
            onToggleCategory = viewModel::toggleCategory,
            onToggleSubcategory = viewModel::toggleSubcategory,
            onAccept = viewModel::accept,
            onSkip = viewModel::skip,
            onNext = viewModel::next,
            onResume = viewModel::resume
        )
    }
    TaggingSessionContent(state, actions, rememberReducedMotion(), modifier)
}

/** Stateless session body; every selection is read from [state]. */
@Composable
internal fun TaggingSessionContent(
    state: TaggingSessionUiState,
    actions: TaggingSessionActions,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val card = state.card
    TidiloScreenScaffold(
        modifier = modifier,
        header = {
            TidiloPageHeader(
                title = stringResource(R.string.tagging_title),
                onNavigateBack = actions.onBack,
                subtitle = if (card != null && state.finished == null) {
                    {
                        Text(
                            stringResource(R.string.tagging_progress, state.reviewed + 1, state.total),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }
                } else null
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.TopCenter) {
                SessionDeck(state, actions, reducedMotion)
            }
            SessionButtons(state, actions)
        }
    }
}

@Composable
private fun SessionDeck(state: TaggingSessionUiState, actions: TaggingSessionActions, reducedMotion: Boolean) {
    val card = state.card
    val swipeEnabled = card is SessionCard.Ready && !state.committing
    val offset = remember(card?.bookmark?.id) { Animatable(0f) }
    var widthPx by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val dragState = rememberDraggableState { delta -> scope.launch { offset.snapTo(offset.value + delta) } }

    Box(Modifier.widthIn(max = PostcardWidth).fillMaxWidth().onSizeChanged { widthPx = it.width.toFloat() }) {
        PostcardBack(
            modifier = Modifier.matchParentSize().graphicsLayer {
                rotationZ = DECK_SECOND_CARD_REST_ROTATION
                scaleX = DECK_SECOND_CARD_REST_SCALE
                scaleY = DECK_SECOND_CARD_REST_SCALE
            }
        )
        Surface(
            color = postcardColor(),
            shape = MaterialTheme.shapes.large,
            shadowElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(TAGGING_CARD_TAG)
                .graphicsLayer {
                    translationX = offset.value
                    rotationZ = offset.value * DragRotationPerPx
                }
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    enabled = swipeEnabled,
                    onDragStopped = {
                        if (widthPx > 0f && abs(offset.value) > widthPx / 2) {
                            if (!reducedMotion) {
                                offset.animateTo(
                                    if (offset.value < 0) -widthPx * 1.4f else widthPx * 1.4f,
                                    tween(THROW_DURATION_MS, easing = FastOutLinearInEasing)
                                )
                            }
                            actions.onSkip()
                        } else {
                            offset.animateTo(0f)
                        }
                    }
                )
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    state.finished != null -> EndBody(state.finished)
                    card == null -> Progress(stringResource(R.string.tagging_starting))
                    else -> {
                        CardHeading(card)
                        when (card) {
                            is SessionCard.Loading -> Progress(stringResource(R.string.tagging_loading))
                            is SessionCard.Ready -> ReadyBody(card, actions)
                            is SessionCard.Failed -> FailedBody(card.reason)
                            is SessionCard.Paused -> Message(stringResource(R.string.tagging_paused))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardHeading(card: SessionCard) {
    Text(
        card.bookmark.title,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { heading() }
    )
    card.bookmark.domain?.let {
        Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun Progress(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
        Message(text)
    }
}

@Composable
private fun Message(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { heading() })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReadyBody(card: SessionCard.Ready, actions: TaggingSessionActions) {
    if (card.chips.isEmpty() && card.category == null && card.subcategory == null) {
        Message(stringResource(R.string.tagging_no_suggestions))
        return
    }
    val fromPage = stringResource(R.string.tagging_from_page)
    if (card.chips.isNotEmpty()) {
        SectionLabel(stringResource(R.string.tagging_keywords_label))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            card.chips.forEach { chip ->
                FilterChip(
                    selected = chip.selected,
                    onClick = { actions.onToggleChip(chip.value) },
                    label = { Text(chip.value) },
                    leadingIcon = when {
                        chip.selected -> { { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } }
                        chip.fromPage -> { { Icon(Icons.Outlined.Public, null, Modifier.size(FilterChipDefaults.IconSize)) } }
                        else -> null
                    },
                    modifier = if (chip.fromPage) Modifier.semantics { contentDescription = "${chip.value}, $fromPage" } else Modifier
                )
            }
        }
        if (card.chips.any { it.fromPage }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Public, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.tagging_from_page_legend), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (card.category != null || card.subcategory != null) {
        SectionLabel(stringResource(R.string.tagging_classification_label))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            card.category?.let { axis ->
                AxisChip(axis, Category.fromId(axis.value)?.labelRes, actions.onToggleCategory)
            }
            card.subcategory?.let { axis ->
                AxisChip(axis, Subcategory.fromId(axis.value)?.labelRes, actions.onToggleSubcategory)
            }
        }
    }
}

@Composable
private fun AxisChip(axis: AxisChoice, labelRes: Int?, onClick: () -> Unit) {
    FilterChip(
        selected = axis.selected,
        onClick = onClick,
        label = { Text(labelRes?.let { stringResource(it) } ?: axis.value) },
        leadingIcon = if (axis.selected) { { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } } else null
    )
}

@Composable
private fun FailedBody(reason: CardFailure) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Outlined.ErrorOutline, null, tint = MaterialTheme.colorScheme.error)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(
                    when (reason) {
                        CardFailure.HTTP -> R.string.tagging_failure_http
                        CardFailure.OFFLINE -> R.string.tagging_failure_offline
                        CardFailure.BLOCKED -> R.string.tagging_failure_blocked
                        CardFailure.EXTRACTION -> R.string.tagging_failure_extraction
                        CardFailure.AI_BUSY -> R.string.tagging_failure_ai_busy
                        CardFailure.AI_FAILED -> R.string.tagging_failure_ai_failed
                    }
                ),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            Message(stringResource(R.string.tagging_failure_not_counted))
        }
    }
}

@Composable
private fun EndBody(end: SessionEnd) {
    Text(stringResource(R.string.tagging_end_title), style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
    val reviewed = when (end) {
        is SessionEnd.Completed -> end.reviewed
        is SessionEnd.NothingLeft -> end.reviewed
        is SessionEnd.TooManyFailures -> end.reviewed
        is SessionEnd.Quota -> end.reviewed
        SessionEnd.Unavailable -> null
    }
    reviewed?.let { Text(pluralStringResource(R.plurals.tagging_end_reviewed, it, it), style = MaterialTheme.typography.bodyLarge) }
    when (end) {
        is SessionEnd.NothingLeft -> Message(stringResource(R.string.tagging_end_nothing_left))
        is SessionEnd.TooManyFailures -> Message(stringResource(R.string.tagging_end_failures))
        is SessionEnd.Quota -> {
            val context = LocalContext.current
            val resume = remember(end.resumeAt) {
                val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
                TimeFormatter.formatResumeTime(end.resumeAt, Instant.now(), ZoneId.systemDefault(), DateTimeFormatter.ofPattern(pattern))
            }
            Message(stringResource(if (resume.tomorrow) R.string.tagging_end_quota_tomorrow else R.string.tagging_end_quota, resume.time))
        }
        SessionEnd.Unavailable -> Message(stringResource(R.string.tagging_end_unavailable))
        is SessionEnd.Completed -> Unit
    }
}

@Composable
private fun SessionButtons(state: TaggingSessionUiState, actions: TaggingSessionActions) {
    val card = state.card
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
    ) {
        when {
            state.finished != null -> Button(onClick = actions.onBack) { Text(stringResource(R.string.tagging_done)) }
            card is SessionCard.Failed -> Button(onClick = actions.onNext) { Text(stringResource(R.string.tagging_next)) }
            card is SessionCard.Paused -> Button(onClick = actions.onResume) { Text(stringResource(R.string.tagging_resume)) }
            else -> {
                val ready = card as? SessionCard.Ready
                OutlinedButton(
                    onClick = actions.onSkip,
                    enabled = ready != null && !state.committing,
                    modifier = Modifier.testTag(TAGGING_SKIP_TAG)
                ) { Text(stringResource(R.string.tagging_skip)) }
                Button(
                    onClick = actions.onAccept,
                    enabled = ready?.hasSelection == true && !state.committing,
                    modifier = Modifier.testTag(TAGGING_ACCEPT_TAG)
                ) { Text(stringResource(R.string.tagging_accept)) }
            }
        }
    }
}
