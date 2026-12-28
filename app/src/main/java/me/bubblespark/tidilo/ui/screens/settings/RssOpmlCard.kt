package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.notifications.failureText
import me.bubblespark.tidilo.data.rss.LOCAL_NETWORK_PERMISSION_REQUIRED
import me.bubblespark.tidilo.data.rss.OpmlPreview
import me.bubblespark.tidilo.data.rss.OpmlState
import me.bubblespark.tidilo.parser.OpmlFeed
import me.bubblespark.tidilo.parser.OpmlFormatException
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import me.bubblespark.tidilo.ui.components.TidiloModalBottomSheet
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

/** The OPML card of RSS Settings: the two actions, or the progress or result of an add run. */
@Composable
internal fun RssOpmlCard(
    state: OpmlState,
    notice: OpmlNotice?,
    hasFeeds: Boolean,
    busy: Boolean,
    onAdd: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    onDismissNotice: () -> Unit
) {
    RssCard {
        Text(stringResource(R.string.rss_opml_description), style = MaterialTheme.typography.bodyMedium)
        when (state) {
            is OpmlState.Running -> {
                LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // Only the step is announced, as backup progress does; the count would interrupt TalkBack on every feed.
                    Text(
                        stringResource(if (state.stopping) R.string.rss_opml_stopping else R.string.rss_opml_adding),
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(stringResource(R.string.rss_opml_progress, state.done, state.total), style = MaterialTheme.typography.titleSmall)
                }
                Text(state.current.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!state.stopping) TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.rss_cancel))
                }
            }
            is OpmlState.Finished -> {
                val result = state.result
                Text(
                    stringResource(R.string.rss_opml_result_title),
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite; heading() },
                    style = MaterialTheme.typography.titleMedium
                )
                Text(pluralStringResource(R.plurals.rss_opml_result_added, result.added, result.added))
                if (result.alreadySubscribed > 0) {
                    Text(pluralStringResource(R.plurals.rss_opml_result_subscribed, result.alreadySubscribed, result.alreadySubscribed))
                }
                if (result.failed.isNotEmpty()) {
                    OpmlHeading(pluralStringResource(R.plurals.rss_opml_result_failed, result.failed.size, result.failed.size))
                    result.failed.forEach { failure ->
                        OpmlFeedRow(failure.feed, failureReason(failure.reason))
                    }
                }
                if (result.notAttempted.isNotEmpty()) {
                    OpmlHeading(pluralStringResource(R.plurals.rss_opml_result_not_attempted, result.notAttempted.size, result.notAttempted.size))
                    result.notAttempted.forEach { OpmlFeedRow(it) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (result.failed.isNotEmpty() || result.notAttempted.isNotEmpty()) {
                        TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.rss_opml_retry))
                        }
                    }
                    TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.common_close))
                    }
                }
            }
            else -> {
                Button(onClick = onAdd, enabled = !busy && state == OpmlState.Idle, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.rss_opml_add))
                }
                OutlinedButton(onClick = onSave, enabled = !busy && hasFeeds && state == OpmlState.Idle, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.rss_opml_save))
                }
            }
        }
        if (notice != null) {
            OpmlNoticeText(notice)
            TextButton(onClick = onDismissNotice, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.rss_dismiss))
            }
        }
    }
}

@Composable
private fun OpmlNoticeText(notice: OpmlNotice, modifier: Modifier = Modifier) {
    Text(noticeText(notice), modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (notice is OpmlNotice.Saved) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
}

@Composable
private fun noticeText(notice: OpmlNotice): String = when (notice) {
    is OpmlNotice.FormatError -> stringResource(when (notice.reason) {
        OpmlFormatException.Reason.NOT_OPML -> R.string.rss_opml_not_opml
        OpmlFormatException.Reason.NO_FEEDS -> R.string.rss_opml_no_feeds
        OpmlFormatException.Reason.TOO_LARGE -> R.string.rss_opml_too_large
        OpmlFormatException.Reason.TOO_MANY -> R.string.rss_opml_too_many
    })
    OpmlNotice.Unreadable -> stringResource(R.string.rss_opml_unreadable)
    OpmlNotice.Offline -> stringResource(R.string.rss_opml_offline)
    OpmlNotice.BackupRunning -> stringResource(R.string.rss_opml_backup_running)
    is OpmlNotice.Saved -> if (notice.fileName.isNullOrBlank()) {
        pluralStringResource(R.plurals.rss_opml_saved_unnamed, notice.count, notice.count)
    } else {
        pluralStringResource(R.plurals.rss_opml_saved, notice.count, notice.count, notice.fileName)
    }
    OpmlNotice.NothingToSave -> stringResource(R.string.rss_opml_nothing_to_save)
    OpmlNotice.SaveFailed -> stringResource(R.string.rss_opml_save_failed)
}

@Composable
private fun failureReason(reason: String): String =
    if (reason == LOCAL_NETWORK_PERMISSION_REQUIRED) stringResource(R.string.rss_local_network_permission_required)
    else failureText(reason).resolve(LocalResources.current)

@Composable
private fun OpmlHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun OpmlFeedRow(feed: OpmlFeed, detail: String? = null, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(feed.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (feed.rawUrl != feed.title) {
            Text(feed.rawUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

/** Lists the feeds of a file before anything is added. Only New feeds can be chosen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RssOpmlPreviewSheet(
    preview: OpmlPreview,
    notice: OpmlNotice?,
    onToggle: (String) -> Unit,
    onFetching: (Boolean) -> Unit,
    onAdd: () -> Unit,
    onDismiss: () -> Unit
) {
    val surface = currentThemeSurfaces().resolve(SurfaceRole.SHEET)
    TidiloModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = surface.containerColor,
        shape = surface.shape,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    ) {
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "title", contentType = "title") {
                Column {
                    Text(stringResource(R.string.rss_opml_add), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    preview.fileName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            item(key = "fetching", contentType = "fetching") {
                Row(Modifier.fillMaxWidth().toggleable(preview.fetching, role = Role.Switch, onValueChange = onFetching)
                    .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.rss_opml_fetching), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.rss_opml_fetching_subtitle), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(checked = preview.fetching, onCheckedChange = null)
                }
            }
            group("new", R.plurals.rss_opml_group_new, preview.newFeeds) { feed ->
                val url = feed.url!!
                val checked = url in preview.selected
                Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = { onToggle(url) })
                    .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = checked, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    OpmlFeedRow(feed, modifier = Modifier.weight(1f))
                }
            }
            group("subscribed", R.plurals.rss_opml_group_subscribed, preview.subscribed) { OpmlFeedRow(it) }
            group("invalid", R.plurals.rss_opml_group_invalid, preview.invalid) { OpmlFeedRow(it) }
        }
        // A refused Add (offline, Backup & restore running) is explained here, not behind the sheet.
        if (notice != null) OpmlNoticeText(notice, Modifier.fillMaxWidth().padding(horizontal = 24.dp))
        Button(onClick = onAdd, enabled = preview.selected.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text(pluralStringResource(R.plurals.rss_opml_add_count, preview.selected.size, preview.selected.size))
        }
    }
}

private fun LazyListScope.group(name: String, heading: Int, feeds: List<OpmlFeed>, row: @Composable (OpmlFeed) -> Unit) {
    if (feeds.isEmpty()) return
    item(key = "heading:$name", contentType = "heading") {
        OpmlHeading(pluralStringResource(heading, feeds.size, feeds.size))
    }
    items(feeds, key = { "$name:${it.url ?: it.rawUrl}" }, contentType = { name }) { row(it) }
}

/** Shown before the save picker, as backup shows its switch before saving. */
@Composable
internal fun RssOpmlSaveDialog(includePrivate: Boolean, onIncludePrivate: (Boolean) -> Unit, onSave: () -> Unit, onDismiss: () -> Unit) {
    val surface = currentThemeSurfaces().resolve(SurfaceRole.DIALOG)
    TidiloAlertDialog(
        containerColor = surface.containerColor,
        shape = surface.shape,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rss_opml_save)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PrivateOptionCard(
                    icon = ImageVector.vectorResource(R.drawable.ic_lock),
                    title = stringResource(R.string.backup_include_private_title),
                    subtitle = stringResource(R.string.rss_opml_include_private_subtitle),
                    checked = includePrivate,
                    onCheckedChange = onIncludePrivate
                )
            }
        },
        confirmButton = { TextButton(onClick = onSave, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.rss_save)) } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.rss_cancel)) } }
    )
}

/**
 * Asked once after a run added feeds with fetching on. Later is the emphasized choice. Fetch now is offered only when
 * the ordinary Fetch now can start; [fetchStatus] explains why it cannot.
 */
@Composable
internal fun RssOpmlFirstFetchDialog(
    dailyOff: Boolean,
    fetchEnabled: Boolean,
    fetchStatus: String?,
    onLater: () -> Unit,
    onFetchNow: () -> Unit
) {
    val surface = currentThemeSurfaces().resolve(SurfaceRole.DIALOG)
    TidiloAlertDialog(
        containerColor = surface.containerColor,
        shape = surface.shape,
        onDismissRequest = onLater,
        title = { Text(stringResource(R.string.rss_opml_first_fetch_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.rss_opml_first_fetch_message))
                if (dailyOff) Text(stringResource(R.string.rss_opml_first_fetch_daily_off), color = MaterialTheme.colorScheme.error)
                if (fetchStatus != null) Text(fetchStatus, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = onLater) { Text(stringResource(R.string.rss_later)) } },
        dismissButton = {
            TextButton(onClick = onFetchNow, enabled = fetchEnabled, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.rss_fetch_now))
            }
        }
    )
}
