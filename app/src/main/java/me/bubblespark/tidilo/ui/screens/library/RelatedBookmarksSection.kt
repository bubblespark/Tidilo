package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.RelatedBookmark
import me.bubblespark.tidilo.data.RelatedReason
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.PlateCarousel
import me.bubblespark.tidilo.ui.components.plateRowFit
import me.bubblespark.tidilo.ui.screens.discover.PlateCard
import me.bubblespark.tidilo.ui.screens.discover.rememberDomainLabel
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion

/** "Related bookmarks" in Detail: a heading and a row of plate cards, each with why it is related. Nothing when empty. */
@Composable
internal fun RelatedBookmarksSection(
    related: List<RelatedBookmark>,
    onOpen: (BookmarkItem) -> Unit,
    onPeek: (BookmarkItem) -> Unit,
    modifier: Modifier = Modifier,
    plateModifier: @Composable (BookmarkItem) -> Modifier = { Modifier },
    reducedMotion: Boolean = rememberReducedMotion()
) {
    if (related.isEmpty()) return
    // Resolved once for the row instead of in every card.
    val haptic = LocalHapticFeedback.current
    val detailSeed = LocalDetailSeed.current
    val openLabel = stringResource(R.string.discover_open)
    val peekLabel = stringResource(R.string.discover_peek)
    Column(modifier.fillMaxWidth().testTag("detail_related")) {
        Row(
            Modifier.padding(horizontal = HeaderDefaults.HorizontalPadding).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(ImageVector.vectorResource(R.drawable.ic_collections_bookmark), contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.detail_section_related), style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
        }
        Spacer(Modifier.height(10.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fit = plateRowFit(maxWidth, related.size, HeaderDefaults.HorizontalPadding)
            PlateCarousel(related, key = { it.item.id }, margin = HeaderDefaults.HorizontalPadding, fit = fit,
                reducedMotion = reducedMotion) { (item, reason), inRow, openOrPage ->
                val reasonLabel = relatedReasonText(reason)
                val description = listOf(item.title, reasonLabel, rememberDomainLabel(item)).filter { it.isNotBlank() }.joinToString(", ")
                PlateCard(
                    item = item,
                    width = fit.cardWidth,
                    modifier = inRow.testTag("related_card_${item.id}").bookmarkCardActions(
                        description, openLabel, peekLabel,
                        onOpen = {
                            detailSeed?.put(item)
                            onOpen(item)
                        },
                        openOrPage = openOrPage,
                        onPeek = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onPeek(item)
                        }
                    ),
                    plateModifier = plateModifier(item),
                    reason = reasonLabel
                )
            }
        }
    }
}

/**
 * Tap opens or pages the row ([openOrPage]), long-press peeks, and the card is announced once as [description]. A screen
 * reader picks one card by focus, so its action always opens.
 */
private fun Modifier.bookmarkCardActions(
    description: String,
    openLabel: String,
    peekLabel: String,
    onOpen: () -> Unit,
    openOrPage: (open: () -> Unit) -> Unit,
    onPeek: () -> Unit
): Modifier = semantics { onClick(openLabel) { onOpen(); true } }.combinedClickable(
    role = Role.Button,
    onClickLabel = openLabel,
    onLongClickLabel = peekLabel,
    onLongClick = onPeek,
    onClick = { openOrPage(onOpen) }
).semantics(mergeDescendants = true) { contentDescription = description }

@Composable
private fun relatedReasonText(reason: RelatedReason): String = when (reason) {
    RelatedReason.SameSite -> stringResource(R.string.related_reason_same_site)
    is RelatedReason.Keywords -> {
        val keywords = listOfNotNull(reason.first, reason.second).joinToString(" · ")
        if (reason.more == 0) keywords else pluralStringResource(R.plurals.related_reason_more, reason.more, keywords, reason.more)
    }
}
