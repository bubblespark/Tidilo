package me.bubblespark.tidilo.ui.screens.notifications

import me.bubblespark.tidilo.data.ImportNotificationMessages
import me.bubblespark.tidilo.data.notifications.classifyFailure
import me.bubblespark.tidilo.data.rss.LOCAL_NETWORK_PERMISSION_REQUIRED
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.ZoneId
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.components.TidiloDropdownMenu
import me.bubblespark.tidilo.ui.screens.library.openBookmarkInBrowser

@Composable
internal fun NotificationSectionHeader(title: String, topPadding: Dp, modifier: Modifier = Modifier, description: String? = null) {
    Column(modifier.fillMaxWidth().padding(top = topPadding, bottom = 4.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        if (description != null) {
            Spacer(Modifier.size(4.dp))
            Text(description, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun NeedsAttentionRow(row: NotificationListItem.NeedsAttention, busy: Boolean, zone: ZoneId,
    onRetry: (NotificationListItem) -> Unit, onDelete: (NotificationListItem) -> Unit) {
    val status = stringResource(row.statusRes)
    val title = when (row) {
        is NotificationListItem.Failure -> row.task.title
        is NotificationListItem.RssXmlFailure -> row.feed.title
    }
    val url = when (row) {
        is NotificationListItem.Failure -> row.task.url
        is NotificationListItem.RssXmlFailure -> row.feed.url
    }
    val diagnostic = row.diagnostic
    val reason = remember(diagnostic) { classifyFailure(diagnostic) }
    var menuOpen by remember(row) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(stringResource(reason.explanationRes), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface)
        row.hintRes?.let { hint ->
            Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface)
        }
        // The sentinel is an internal code, not a diagnostic a user can act on.
        if (diagnostic.isNotBlank() && diagnostic != LOCAL_NETWORK_PERMISSION_REQUIRED) {
            FailureDiagnostic(row.key, title, diagnostic)
        }
        NotificationMetadata(url, row.createdAt, zone)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            RetryButton(title, busy) { onRetry(row) }
            OpenInBrowserButton(title, url)
            Box {
                IconButton(onClick = { menuOpen = true }, enabled = !busy,
                    modifier = Modifier.testTag("notification_actions:${row.key}")) {
                    Icon(ImageVector.vectorResource(R.drawable.ic_more_vert), stringResource(R.string.notification_more_actions_item, title))
                }
                TidiloDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.common_delete)) },
                        enabled = !busy, onClick = { menuOpen = false; onDelete(row) })
                }
            }
        }
    }
}

@Composable
private fun RetryButton(itemTitle: String, busy: Boolean, onClick: () -> Unit) {
    val retrying = stringResource(R.string.notification_retrying)
    val label = stringResource(R.string.notification_retry_item, itemTitle)
    FilledTonalButton(onClick = onClick, enabled = !busy,
        modifier = Modifier.semantics {
            contentDescription = label
            if (busy) stateDescription = retrying
        }) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp).clearAndSetSemantics {}, color = LocalContentColor.current,
                strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(stringResource(R.string.common_retry), maxLines = 1)
    }
}

@Composable
private fun OpenInBrowserButton(itemTitle: String, url: String) {
    val context = LocalContext.current
    val label = stringResource(R.string.notification_open_in_browser_item, itemTitle)
    TextButton(onClick = { openBookmarkInBrowser(context, url) {} },
        modifier = Modifier.semantics { contentDescription = label }) {
        Text(stringResource(R.string.bookmark_open_in_browser))
    }
}

/** Bounded preview of the original diagnostic; the full text stays available through the details toggle. */
@Composable
private fun FailureDiagnostic(key: String, itemTitle: String, text: String) {
    var expanded by rememberSaveable(key) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.error
    if (expanded) {
        SelectionContainer { Text(text, style = style, color = color) }
    } else {
        Text(text, style = style, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis,
            onTextLayout = { overflows = it.hasVisualOverflow })
    }
    // A restored expanded state has no collapsed measurement yet, so keep the toggle while expanded.
    if (expanded || overflows) {
        val state = stringResource(
            if (expanded) R.string.common_expanded else R.string.common_collapsed)
        val label = stringResource(
            if (expanded) R.string.notification_details_hide_item else R.string.notification_details_show_item, itemTitle)
        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.semantics {
            contentDescription = label
            stateDescription = state
        }) {
            Icon(ImageVector.vectorResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more), contentDescription = null,
                modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(if (expanded) R.string.notification_details_hide else R.string.notification_details_show))
        }
    }
}

@Composable
internal fun HistoryRow(row: NotificationListItem.History, zone: ZoneId,
    onOpenSavedPage: (NotificationListItem.History) -> Unit, onOpenKeywordModel: () -> Unit) {
    val notification = row.notification
    val kind = remember(notification.message) { historyKind(notification.message) }
    val failedDetails = ImportNotificationMessages.browserDetailsFailedCount(notification.message)
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            when {
                failedDetails != null -> stringResource(R.string.browser_bookmarks_section)
                kind.opensKeywordModel -> stringResource(R.string.keyword_model_title)
                else -> notification.domain
            },
            style = MaterialTheme.typography.titleSmall)
        Text(
            when {
                failedDetails != null ->
                    pluralStringResource(R.plurals.notification_history_browser_details_failed, failedDetails, failedDetails)
                else -> kind.messageRes?.let { stringResource(it) } ?: notification.message
            },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        // The summary of a fill stands for many bookmarks and the model for none, so they have no URL.
        NotificationMetadata(notification.url.takeIf { failedDetails == null && !kind.opensKeywordModel }, row.createdAt, zone)
        if (kind.opensSavedPage) {
            TextButton(onClick = { onOpenSavedPage(row) }) { Text(stringResource(R.string.import_open_saved_page)) }
        } else if (kind.opensKeywordModel) {
            TextButton(onClick = onOpenKeywordModel) { Text(stringResource(R.string.keyword_model_open)) }
        }
    }
}

@Composable
private fun NotificationMetadata(url: String?, createdAt: Long, zone: ZoneId) {
    if (url != null) Text(url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(formatNotificationTimestamp(createdAt, zone), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
