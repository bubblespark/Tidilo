package me.bubblespark.tidilo.ui.screens.tagging

import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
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
import java.util.concurrent.TimeUnit
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.db.SessionBookmarkRow
import me.bubblespark.tidilo.ui.components.AxisRow
import me.bubblespark.tidilo.ui.components.KeywordChips
import me.bubblespark.tidilo.ui.components.TidiloDisplayChip
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.screens.discover.DiscoverPlate
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import me.bubblespark.tidilo.ui.screens.library.openBookmarkInBrowser
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.util.TimeFormatter
import me.bubblespark.tidilo.ui.util.currentAppLocale

internal const val TAGGING_PAGE_TAG = "tagging_page"
internal const val TAGGING_SKIP_TAG = "tagging_skip"
internal const val TAGGING_ACCEPT_TAG = "tagging_accept"
internal const val TAGGING_DONE_TAG = "tagging_done"
internal const val TAGGING_CONTINUE_TAG = "tagging_continue"

internal class TaggingSessionActions(
    val onBack: () -> Unit,
    val onToggleChip: (String) -> Unit,
    val onToggleCategory: () -> Unit,
    val onToggleSubcategory: () -> Unit,
    val onAccept: () -> Unit,
    val onSkip: () -> Unit,
    val onNext: () -> Unit,
    val onResume: () -> Unit,
    val onContinue: () -> Unit,
    val onOpenPage: (String) -> Unit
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
    val actions = remember(viewModel, onNavigateBack, context) {
        TaggingSessionActions(
            onBack = { viewModel.onLeave(); onNavigateBack() },
            onToggleChip = viewModel::toggleChip,
            onToggleCategory = viewModel::toggleCategory,
            onToggleSubcategory = viewModel::toggleSubcategory,
            onAccept = viewModel::accept,
            onSkip = viewModel::skip,
            onNext = viewModel::next,
            onResume = viewModel::resume,
            onContinue = viewModel::continueSession,
            onOpenPage = { url -> openBookmarkInBrowser(context, url) {} }
        )
    }
    TaggingSessionContent(state, actions, rememberReducedMotion(), modifier)
}

/** Stateless session body: one bookmark's review page over a fixed action bar. Every selection is read from [state]. */
@Composable
internal fun TaggingSessionContent(
    state: TaggingSessionUiState,
    actions: TaggingSessionActions,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    TidiloScreenScaffold(
        modifier = modifier,
        header = { TidiloPageHeader(title = stringResource(R.string.tagging_title), onNavigateBack = actions.onBack) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            AnimatedContent(
                targetState = state,
                contentKey = { it.finished?.let { "end" } ?: it.card?.bookmark?.id ?: "starting" },
                transitionSpec = {
                    if (reducedMotion) fadeIn() togetherWith fadeOut()
                    else (slideInHorizontally { it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { -it / 4 } + fadeOut())
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "tagging_page"
            ) { shown ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp).testTag(TAGGING_PAGE_TAG),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val card = shown.card
                    when {
                        shown.finished != null -> EndBody(shown.finished, shown.summary, shown.reviewed)
                        card == null -> Progress(stringResource(R.string.tagging_starting))
                        else -> {
                            ArticleSection(card.bookmark, (card as? SessionCard.Ready)?.excerpt, actions)
                            when (card) {
                                is SessionCard.Loading -> Progress(stringResource(R.string.tagging_loading))
                                is SessionCard.Ready -> Suggestions(card, actions, enabled = !shown.committing)
                                is SessionCard.Failed -> FailedBody(card.reason)
                                is SessionCard.Paused -> Message(stringResource(R.string.tagging_paused))
                            }
                        }
                    }
                }
            }
            ActionBar(state, actions)
        }
    }
}

/** The bookmark under review: plate, title, when it was saved, the page itself, and an excerpt to judge by. */
@Composable
private fun ArticleSection(bookmark: SessionBookmarkRow, excerpt: String?, actions: TaggingSessionActions) {
    val item = remember(bookmark) {
        BookmarkItem(
            id = bookmark.id, title = bookmark.title, url = bookmark.url, description = "",
            tag = Tag(bookmark.category, bookmark.subcategory), createdAt = bookmark.createdAt,
            lastInteractedAt = bookmark.lastInteractedAt, ogImageUrl = bookmark.ogImageUrl, domain = bookmark.domain
        )
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // compact: the title is set right below, so a poster without og:image shows only the domain mark.
        DiscoverPlate(item, MaterialTheme.shapes.large, Modifier.fillMaxWidth(), compact = true)
        Text(
            bookmark.title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            listOfNotNull(bookmark.domain, savedLabel(bookmark)).joinToString(" · "),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!excerpt.isNullOrBlank()) {
            Text(excerpt, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 5, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = { actions.onOpenPage(bookmark.url) }) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
            Text(stringResource(R.string.bookmark_open_in_browser), Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun savedLabel(bookmark: SessionBookmarkRow): String {
    val context = LocalContext.current
    return if (bookmark.lastInteractedAt == null) {
        val days = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - bookmark.createdAt).toInt().coerceAtLeast(0)
        if (days == 0) stringResource(R.string.tagging_saved_today_never_opened)
        else pluralStringResource(R.plurals.discover_reason_dormant, days, days)
    } else {
        TimeFormatter.formatRelativeTime(bookmark.createdAt, context)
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
    Text(text, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.semantics { heading() })
}

@Composable
private fun Suggestions(card: SessionCard.Ready, actions: TaggingSessionActions, enabled: Boolean) {
    if (card.chips.isEmpty() && card.category == null && card.subcategory == null) {
        Message(stringResource(R.string.tagging_no_suggestions))
        return
    }
    if (card.chips.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(R.string.tagging_keywords_label))
            KeywordChips(card.chips, enabled, actions.onToggleChip)
            if (card.chips.any { it.fromPage }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.Public, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.tagging_from_page_legend), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (card.category != null || card.subcategory != null) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SectionLabel(stringResource(R.string.tagging_classification_label))
            card.category?.let { axis ->
                AxisRow(stringResource(R.string.tagging_category_label), card.bookmark.category, axis,
                    { Category.fromId(it)?.labelRes }, enabled, actions.onToggleCategory)
            }
            card.subcategory?.let { axis ->
                AxisRow(stringResource(R.string.tagging_subcategory_label), card.bookmark.subcategory, axis,
                    { Subcategory.fromId(it)?.labelRes }, enabled, actions.onToggleSubcategory)
            }
        }
    }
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
private fun EndBody(end: SessionEnd, summary: SessionSummary, sessionReviewed: Int) {
    Text(stringResource(R.string.tagging_end_title), style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
    val reviewed = when (end) {
        is SessionEnd.Completed -> end.reviewed
        is SessionEnd.NothingLeft -> end.reviewed
        is SessionEnd.TooManyFailures -> end.reviewed
        is SessionEnd.Quota -> end.reviewed
        SessionEnd.Unavailable -> sessionReviewed.takeIf { it > 0 }
    }
    val hasKeywords = summary.keywords.isNotEmpty()
    val announceSummary = hasKeywords || reviewed != null
    if (hasKeywords) {
        val keywordsPart = pluralStringResource(R.plurals.tagging_end_added_keywords, summary.keywords.size, summary.keywords.size)
        Text(
            pluralStringResource(R.plurals.tagging_end_added_summary, summary.bookmarksTagged, keywordsPart, summary.bookmarksTagged),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    } else if (announceSummary) {
        Text(
            stringResource(R.string.tagging_end_no_keywords),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
    reviewed?.let {
        Text(
            pluralStringResource(R.plurals.tagging_end_reviewed, it, it),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    val reason = when (end) {
        is SessionEnd.NothingLeft -> stringResource(
            if (end.hadFailures) R.string.tagging_end_queue_done else R.string.tagging_end_nothing_left
        )
        is SessionEnd.TooManyFailures -> stringResource(R.string.tagging_end_failures)
        is SessionEnd.Quota -> {
            val context = LocalContext.current
            val locale = currentAppLocale()
            val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
            val resume = remember(end.resumeAt, pattern, locale) {
                val format = DateTimeFormatter.ofPattern(pattern, locale)
                TimeFormatter.formatResumeTime(end.resumeAt, Instant.now(), ZoneId.systemDefault(), format)
            }
            stringResource(if (resume.tomorrow) R.string.tagging_end_quota_tomorrow else R.string.tagging_end_quota, resume.time)
        }
        SessionEnd.Unavailable -> stringResource(R.string.tagging_end_unavailable)
        is SessionEnd.Completed -> null
    }
    reason?.let {
        Text(
            it,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = if (announceSummary) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
    if (hasKeywords) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel(stringResource(R.string.tagging_end_keywords_label))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                summary.keywords.forEach { keyword ->
                    TidiloDisplayChip(SurfaceRole.ENTITY_CHIP) {
                        Text(
                            keyword,
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }
    }
}

/** Fixed bar: session progress and the actions of the bookmark shown above. */
@Composable
private fun ActionBar(state: TaggingSessionUiState, actions: TaggingSessionActions) {
    val card = state.card
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (card != null && state.finished == null && state.total > 0) {
            LinearProgressIndicator(progress = { state.reviewed.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
        }
        val finished = state.finished
        if (finished != null) {
            val nextBatch = (finished as? SessionEnd.Completed)?.nextBatch ?: 0
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                if (nextBatch > 0) {
                    OutlinedButton(onClick = actions.onBack, modifier = Modifier.testTag(TAGGING_DONE_TAG)) {
                        Text(stringResource(R.string.tagging_done))
                    }
                    Button(onClick = actions.onContinue, modifier = Modifier.testTag(TAGGING_CONTINUE_TAG)) {
                        Text(stringResource(R.string.tagging_review_more, nextBatch))
                    }
                } else {
                    Button(onClick = actions.onBack, modifier = Modifier.testTag(TAGGING_DONE_TAG)) {
                        Text(stringResource(R.string.tagging_done))
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f)) {
                    if (card != null) {
                        Text(
                            stringResource(R.string.tagging_progress, state.reviewed + 1, state.total),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }
                }
                when (card) {
                    is SessionCard.Failed -> Button(onClick = actions.onNext) { Text(stringResource(R.string.tagging_next)) }
                    is SessionCard.Paused -> Button(onClick = actions.onResume) { Text(stringResource(R.string.tagging_resume)) }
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
    }
}
