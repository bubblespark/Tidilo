package me.bubblespark.tidilo.ui.screens.discover

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import me.bubblespark.tidilo.data.discover.MapBubble
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.navigation.PlateKey
import me.bubblespark.tidilo.ui.navigation.PlateTransition
import me.bubblespark.tidilo.ui.navigation.sharedPlate
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.ImportTask
import me.bubblespark.tidilo.data.discover.DiscoverReason
import me.bubblespark.tidilo.data.discover.DiscoverShelf
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.LocalDetailSeed
import me.bubblespark.tidilo.ui.util.TimeFormatter

/** Callbacks shared by every Discover card. Stable so shelves skip recomposition when only data changes. */
@Stable
internal class DiscoverActions(
    val onOpen: (id: String, shelf: DiscoverShelf) -> Unit,
    val onImpression: (id: String, shelf: DiscoverShelf) -> Unit,
    val onEntity: (value: String) -> Unit,
    val onSaveUrl: () -> Unit,
    val onRetryImport: (taskId: String) -> Unit,
    val onToggleDeckLike: (item: BookmarkItem) -> Unit,
    val onNextCard: (id: String) -> Unit,
    val onDealAnother: () -> Unit,
    val onPeek: (item: BookmarkItem, reason: String?) -> Unit,
    val onMute: (bubble: MapBubble) -> Unit,
    val onOpenKeywordModel: () -> Unit = {},
    val onStartKeywords: () -> Unit = {},
    val onStopKeywords: () -> Unit = {},
    val onCloseKeywords: (KeywordRunCard) -> Unit = {},
    val onOpenHowTo: () -> Unit = {},
    val onMoveFromBrowser: () -> Unit = {},
    val plateTransition: PlateTransition? = null
)

/** The plate's half of the card → Detail hero morph (§7.2), keyed by the surface Detail is opened with. */
@Composable
internal fun Modifier.discoverPlate(item: BookmarkItem, shelf: DiscoverShelf, actions: DiscoverActions): Modifier =
    sharedPlate(actions.plateTransition, PlateKey(item.id, surfaceOf(shelf).code))

/** The card that opened the Peek sheet gets focus back when the sheet closes (§10). */
internal class PeekFocus(val id: String, val requester: FocusRequester)

internal val LocalPeekFocus = compositionLocalOf<PeekFocus?> { null }

/** Impression after ≥1 s at ≥50% visibility (§5.1). The repository keeps one per item per day. */
internal fun Modifier.discoverImpression(id: String, shelf: DiscoverShelf, actions: DiscoverActions): Modifier =
    onVisibilityChanged(minDurationMs = 1_000L, minFractionVisible = 0.5f) { visible ->
        if (visible) actions.onImpression(id, shelf)
    }

/**
 * Tap target, long-press Peek (§6), impression tracking, and one merged announcement (title, reason,
 * domain) for a card. The card lifts (scale 1.03) while pressed. [openOrPage] comes from the card's row, if any.
 */
@Composable
internal fun Modifier.discoverCard(
    item: BookmarkItem,
    shelf: DiscoverShelf,
    reason: String?,
    actions: DiscoverActions,
    onDoubleClick: (() -> Unit)? = null,
    openOrPage: (open: () -> Unit) -> Unit = { it() }
): Modifier {
    val domain = rememberDomainLabel(item)
    val description = listOf(item.title, reason, domain).filterNot { it.isNullOrBlank() }.joinToString(", ")
    val haptic = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val lift = animateFloatAsState(if (pressed) 1.03f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "cardLift")
    val peekFocus = LocalPeekFocus.current
    val detailSeed = LocalDetailSeed.current
    val openLabel = stringResource(R.string.discover_open)
    val open = {
        detailSeed?.put(item)
        actions.onOpen(item.id, shelf)
    }
    return this
        .testTag("discover_card_${item.id}")
        .then(if (peekFocus?.id == item.id) Modifier.focusRequester(peekFocus.requester) else Modifier)
        .discoverImpression(item.id, shelf, actions)
        .dealFlip()
        .graphicsLayer {
            // Read in the draw phase so a press does not recompose the card every frame.
            scaleX = lift.value
            scaleY = lift.value
        }
        // A screen reader picks one card by focus, so its action opens a cut-off card too. Outer semantics win.
        .semantics { onClick(openLabel) { open(); true } }
        .combinedClickable(
            interactionSource = interaction,
            indication = LocalIndication.current,
            onLongClickLabel = stringResource(R.string.discover_peek),
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                actions.onPeek(item, reason)
            },
            onDoubleClick = onDoubleClick,
            onClickLabel = openLabel,
            onClick = { openOrPage(open) }
        )
        .semantics(mergeDescendants = true) { contentDescription = description }
}

/** "domain · 3 days ago" byline. */
@Composable
internal fun Byline(item: BookmarkItem, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val domain = rememberDomainLabel(item)
    val time = androidx.compose.runtime.remember(item.createdAt, context) { TimeFormatter.formatRelativeTime(item.createdAt, context) }
    Text(
        text = listOf(domain, time).filter { it.isNotBlank() }.joinToString(" · "),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/** Reason overline above a plate: `labelMedium`, `onSurfaceVariant`, filled `primary` icon (§8.2). */
@Composable
internal fun ReasonOverline(text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(ImageVector.vectorResource(R.drawable.ic_auto_awesome), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Reason chip on a mat: `secondaryContainer`, `shape.small`. */
@Composable
internal fun ReasonChip(text: String, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small, modifier = modifier) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

/** [PlateCard] on a Discover shelf. [reason] is announced, not drawn: the shelf title already gives it. */
@Composable
internal fun DiscoverPlateCard(
    item: BookmarkItem,
    reason: DiscoverReason?,
    shelf: DiscoverShelf,
    width: Dp,
    actions: DiscoverActions,
    modifier: Modifier = Modifier,
    overline: String? = null,
    openOrPage: (open: () -> Unit) -> Unit = { it() }
) {
    PlateCard(
        item = item,
        width = width,
        modifier = modifier.discoverCard(item, shelf, reasonText(reason), actions, openOrPage = openOrPage),
        plateModifier = Modifier.discoverPlate(item, shelf, actions),
        overline = overline
    )
}

/**
 * A carousel card: optional overline, the plate, then the caption below it (never on the art), with an optional
 * one-line [reason] under the title. [modifier] carries the card's actions and semantics, [plateModifier] the plate's
 * shared transition.
 */
@Composable
internal fun PlateCard(
    item: BookmarkItem,
    width: Dp,
    modifier: Modifier = Modifier,
    plateModifier: Modifier = Modifier,
    overline: String? = null,
    reason: String? = null
) {
    Column(Modifier.width(width).then(modifier), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        overline?.let {
            // One line of fixed height, shrunk to fit at large font scales, so the plates of a row stay aligned.
            val style = MaterialTheme.typography.titleLarge
            val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
            Text(it, style = style, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize),
                modifier = Modifier.height(lineHeight).wrapContentHeight(Alignment.Bottom))
        }
        DiscoverPlate(item, plateShape(width), Modifier.fillMaxWidth().then(plateModifier))
        Text(item.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        reason?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Byline(item)
    }
}

/** Plates under 190dp use `medium`, larger ones `large` (§8.2). */
@Composable
internal fun plateShape(width: Dp) = if (width < 190.dp) MaterialTheme.shapes.medium else MaterialTheme.shapes.large

/** A list row: XS plate, title, and a trailing reason (Sleeping gems, Unread from RSS). */
@Composable
internal fun PlateRow(
    item: BookmarkItem,
    reason: DiscoverReason?,
    shelf: DiscoverShelf,
    actions: DiscoverActions,
    modifier: Modifier = Modifier,
    reasonAsChip: Boolean = false
) {
    val reasonLabel = reasonText(reason)
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).discoverCard(item, shelf, reasonLabel, actions).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DiscoverPlate(item, MaterialTheme.shapes.medium, Modifier.width(PlateSize.XS.width).discoverPlate(item, shelf, actions), compact = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (reasonLabel != null && reasonAsChip) ReasonChip(reasonLabel)
            else if (reasonLabel != null) Text(reasonLabel, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            else Byline(item)
        }
    }
}

/** An import still running (§4.5): a skeleton plate with an expressive loading indicator. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SavingCard(task: ImportTask, width: Dp, modifier: Modifier = Modifier) {
    val saving = stringResource(R.string.discover_saving)
    Column(modifier.width(width).semantics(mergeDescendants = true) {
        contentDescription = "$saving ${taskLabel(task)}"
    }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(PLATE_RATIO).clip(plateShape(width))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
            ContainedLoadingIndicator(Modifier.size(48.dp))
        }
        Text(taskLabel(task), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(saving, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A failed import with an inline Retry (§4.5). */
@Composable
internal fun FailedSaveCard(task: ImportTask, width: Dp, actions: DiscoverActions, modifier: Modifier = Modifier) {
    Column(modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(PLATE_RATIO).clip(plateShape(width))
            .background(MaterialTheme.colorScheme.errorContainer), contentAlignment = Alignment.Center) {
            Icon(ImageVector.vectorResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
        }
        Text(taskLabel(task), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(stringResource(R.string.discover_save_failed), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { actions.onRetryImport(task.id) }, modifier = Modifier.widthIn(min = 48.dp)) {
            Text(stringResource(R.string.discover_retry), color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

private fun taskLabel(task: ImportTask): String =
    task.title.takeIf { it.isNotBlank() } ?: DomainIconManager.extractDomain(task.url).orEmpty()
