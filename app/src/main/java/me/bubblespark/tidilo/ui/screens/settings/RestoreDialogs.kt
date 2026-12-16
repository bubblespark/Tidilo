package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.backup.BackupCounts
import me.bubblespark.tidilo.data.backup.BrowserBookmarkOptions
import me.bubblespark.tidilo.data.backup.BrowserBookmarkPreview
import me.bubblespark.tidilo.data.backup.BrowserBookmarkResult
import me.bubblespark.tidilo.data.backup.RestoreItemKind
import me.bubblespark.tidilo.data.backup.RestoreOptions
import me.bubblespark.tidilo.data.backup.RestorePreview
import me.bubblespark.tidilo.data.backup.RestoreProblem
import me.bubblespark.tidilo.data.backup.RestoreProblemReason
import me.bubblespark.tidilo.data.backup.RestoreResult
import me.bubblespark.tidilo.data.backup.RestoredCollection
import me.bubblespark.tidilo.data.backup.TransferResult

/** Lines text up with the section titles. */
private val textPadding = Modifier.padding(horizontal = 4.dp)

private val exportTime = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.ROOT)

/** Covers the window. Being a dialog, it keeps touch, keyboard, and TalkBack away from everything behind it. */
@Composable
internal fun FullWindowDialog(onDismissRequest: () -> Unit, dismissOnBack: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(dismissOnBackPress = dismissOnBack, dismissOnClickOutside = false,
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.safeDrawingPadding().fillMaxSize(), contentAlignment = Alignment.Center) { content() }
        }
    }
}

/** A title, content that scrolls by itself, and actions that stay in view. */
@Composable
private fun RestorePage(
    title: String,
    onBack: () -> Unit,
    actions: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    FullWindowDialog(onBack, dismissOnBack = true, modifier = Modifier.semantics { paneTitle = title }) {
        Column(Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxSize().padding(horizontal = 20.dp)) {
            Text(
                title,
                Modifier.padding(start = 4.dp, top = 24.dp, end = 4.dp, bottom = 16.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineSmall
            )
            content()
            FlowRow(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) { actions() }
        }
    }
}

/**
 * A checked file before anything is written: the file name, [summary] rows, how many items cannot be read, and the
 * [options], above Cancel and [confirmLabel].
 */
@Composable
internal fun ConfirmationPage(
    title: String,
    fileName: String,
    confirmLabel: String,
    problems: Int,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    summary: @Composable ColumnScope.() -> Unit,
    options: @Composable ColumnScope.() -> Unit
) {
    RestorePage(
        title = title,
        onBack = onCancel,
        actions = {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_cancel)) }
            Button(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) { Text(confirmLabel) }
        }
    ) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                fileName,
                textPadding,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            summary()
            if (problems > 0) {
                Text(
                    pluralStringResource(R.plurals.restore_preview_problems, problems, problems),
                    textPadding,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            options()
        }
    }
}

/** A large summary line of a confirmation. */
@Composable
private fun SummaryText(text: String) = Text(text, textPadding, style = MaterialTheme.typography.bodyLarge)

/** Whether bookmarks already in the library join collections too. Shown only when that changes at least one. */
@Composable
internal fun ReassignChoice(
    title: String,
    keepLabel: String,
    keepDescription: String,
    reassignLabel: String,
    reassignDescription: String,
    reassign: Boolean,
    onChange: (Boolean) -> Unit
) {
    Column {
        SettingsSectionTitle(title)
        SettingsGroup(Modifier.selectableGroup()) {
            SettingsRadioRow(keepLabel, !reassign, onClick = { onChange(false) }, subtitle = keepDescription)
            SettingsDivider()
            SettingsRadioRow(reassignLabel, reassign, onClick = { onChange(true) }, subtitle = reassignDescription)
        }
    }
}

@Composable
internal fun RestoreConfirmation(
    fileName: String,
    preview: RestorePreview,
    onConfirm: (RestoreOptions) -> Unit,
    onCancel: () -> Unit
) {
    var readingHistory by rememberSaveable { mutableStateOf(true) }
    var reassign by rememberSaveable { mutableStateOf(false) }
    ConfirmationPage(
        title = stringResource(R.string.restore_confirm_title),
        fileName = fileName,
        confirmLabel = stringResource(R.string.restore_action),
        problems = preview.problems,
        onConfirm = { onConfirm(RestoreOptions(readingHistory, reassign)) },
        onCancel = onCancel,
        summary = {
            if (preview.exportedAt != null) {
                val time = remember(preview.exportedAt) {
                    Instant.ofEpochMilli(preview.exportedAt).atZone(ZoneId.systemDefault()).format(exportTime)
                }
                Text(stringResource(R.string.restore_made_on, time), textPadding, style = MaterialTheme.typography.titleMedium)
            }
            if (!preview.includesPrivate) {
                Text(
                    stringResource(R.string.restore_without_private),
                    textPadding,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            SummaryText(savedCounts(BackupCounts(preview.bookmarks, preview.collections, preview.subscriptions)))
            SummaryText(stringResource(R.string.restore_new_and_existing, preview.newBookmarks, preview.existingBookmarks))
        }
    ) {
        if (preview.newBookmarks > 0) {
            PrivateOptionCard(
                icon = Icons.Default.History,
                title = stringResource(R.string.restore_history_title),
                subtitle = stringResource(R.string.restore_history_subtitle),
                checked = readingHistory,
                onCheckedChange = { readingHistory = it }
            )
        }
        if (preview.reassignable > 0) {
            ReassignChoice(
                title = stringResource(R.string.restore_collections_section),
                keepLabel = stringResource(R.string.restore_collections_only),
                keepDescription = stringResource(R.string.restore_collections_only_desc),
                reassignLabel = stringResource(R.string.restore_collections_reassign),
                reassignDescription = pluralStringResource(R.plurals.restore_collections_reassign_desc, preview.reassignable, preview.reassignable),
                reassign = reassign,
                onChange = { reassign = it }
            )
        }
    }
}

@Composable
internal fun BrowserBookmarkConfirmation(
    fileName: String,
    preview: BrowserBookmarkPreview,
    onConfirm: (BrowserBookmarkOptions) -> Unit,
    onCancel: () -> Unit
) {
    var collections by rememberSaveable { mutableStateOf(true) }
    var reassign by rememberSaveable { mutableStateOf(false) }
    var fetchDetails by rememberSaveable { mutableStateOf(true) }
    ConfirmationPage(
        title = stringResource(R.string.browser_bookmarks_confirm_title),
        fileName = fileName,
        confirmLabel = stringResource(R.string.browser_bookmarks_confirm_action),
        problems = preview.problems,
        // A hidden choice adds nothing.
        onConfirm = {
            val folders = collections && preview.folders > 0
            onConfirm(BrowserBookmarkOptions(folders, folders && reassign && preview.reassignable > 0, fetchDetails))
        },
        onCancel = onCancel,
        summary = {
            SummaryText(
                listOf(
                    pluralStringResource(R.plurals.browser_bookmarks_count, preview.bookmarks, preview.bookmarks),
                    pluralStringResource(R.plurals.browser_bookmarks_folder_count, preview.folders, preview.folders)
                ).joinToString("\n")
            )
            SummaryText(stringResource(R.string.restore_new_and_existing, preview.newBookmarks, preview.existingBookmarks))
        }
    ) {
        if (preview.folders > 0) {
            Column {
                SettingsSectionTitle(stringResource(R.string.browser_bookmarks_folders_section))
                SettingsGroup(Modifier.selectableGroup()) {
                    SettingsRadioRow(stringResource(R.string.browser_bookmarks_folders_collections), collections,
                        onClick = { collections = true }, subtitle = stringResource(R.string.browser_bookmarks_folders_collections_desc))
                    SettingsDivider()
                    SettingsRadioRow(stringResource(R.string.browser_bookmarks_folders_none), !collections, onClick = { collections = false })
                }
            }
            if (collections && preview.reassignable > 0) {
                ReassignChoice(
                    title = stringResource(R.string.browser_bookmarks_existing_section),
                    keepLabel = stringResource(R.string.browser_bookmarks_existing_new_only),
                    keepDescription = stringResource(R.string.browser_bookmarks_existing_new_only_desc),
                    reassignLabel = stringResource(R.string.browser_bookmarks_existing_reassign),
                    reassignDescription = pluralStringResource(R.plurals.browser_bookmarks_existing_reassign_desc,
                        preview.reassignable, preview.reassignable),
                    reassign = reassign,
                    onChange = { reassign = it }
                )
            }
        }
        if (preview.newBookmarks > 0) {
            PrivateOptionCard(
                icon = Icons.Default.Language,
                title = stringResource(R.string.browser_bookmarks_fetch_title),
                subtitle = stringResource(R.string.browser_bookmarks_fetch_subtitle),
                checked = fetchDetails,
                onCheckedChange = { fetchDetails = it }
            )
        }
    }
}

/**
 * What a run wrote: [summary] rows, the collections that were created or gained bookmarks, and the items that could
 * not be read. [showPrivate] false masks the names and URLs of Private items until each is tapped.
 */
@Composable
internal fun ResultPage(
    result: TransferResult,
    title: String,
    collections: List<RestoredCollection>,
    problems: List<RestoreProblem>,
    showPrivate: Boolean,
    onShown: () -> Unit,
    onClose: () -> Unit,
    summary: LazyListScope.() -> Unit
) {
    // A result that arrives in the background has not been seen yet, so wait for RESUMED.
    LifecycleResumeEffect(result) {
        onShown()
        onPauseOrDispose {}
    }
    // Not saved, and cleared on stop: leaving the screen masks the names again.
    var revealed by remember { mutableStateOf(emptySet<String>()) }
    LifecycleStartEffect(Unit) {
        onStopOrDispose { revealed = emptySet() }
    }
    RestorePage(
        title = title,
        onBack = onClose,
        actions = {
            Button(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_close)) }
        }
    ) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            summary()
            if (collections.isNotEmpty()) {
                item(key = "collections", contentType = "title") { ResultSection(stringResource(R.string.restore_collections_section)) }
                items(collections, key = { "collection-${it.id}" }, contentType = { "text" }) { collection ->
                    ResultText(
                        when {
                            collection.created && collection.added > 0 ->
                                stringResource(R.string.restore_done_collection_created_added, collection.title, collection.added)
                            collection.created ->
                                stringResource(R.string.restore_done_collection_created, collection.title)
                            else ->
                                stringResource(R.string.restore_done_collection, collection.title, collection.added)
                        }
                    )
                }
            }
            if (problems.isNotEmpty()) {
                item(key = "problems", contentType = "title") { ResultSection(stringResource(R.string.restore_problems_section)) }
                items(problems, key = RestoreProblem::key, contentType = { "problem" }) { problem ->
                    ProblemRow(
                        problem = problem,
                        isMasked = { problem.isPrivate && !showPrivate && problem.key !in revealed },
                        onReveal = { revealed = revealed + problem.key }
                    )
                }
            }
        }
    }
}

@Composable
internal fun RestoreResultPage(
    result: RestoreResult,
    showPrivate: Boolean,
    onShown: () -> Unit,
    onClose: () -> Unit,
    onOpenRssSettings: () -> Unit
) {
    ResultPage(
        result = result,
        title = stringResource(if (result.hasChanges) R.string.restore_done_title else R.string.restore_done_nothing_new_title),
        collections = result.collections,
        problems = result.problems,
        showPrivate = showPrivate,
        onShown = onShown,
        onClose = onClose
    ) {
        item(key = "counts", contentType = "text") {
            ResultText(stringResource(R.string.restore_done_counts, result.added, result.existing))
        }
        if (result.subscriptions > 0) item(key = "subscriptions", contentType = "text") {
            ResultText(pluralStringResource(R.plurals.restore_done_subscriptions, result.subscriptions, result.subscriptions))
        }
        if (result.dailyFetchOff) item(key = "daily-fetch", contentType = "daily-fetch") {
            Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.restore_daily_fetch_off), style = MaterialTheme.typography.bodyLarge)
                OutlinedButton(onClick = onOpenRssSettings, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.restore_open_rss_settings))
                }
            }
        }
    }
}

@Composable
internal fun BrowserBookmarkResultPage(result: BrowserBookmarkResult, showPrivate: Boolean, onShown: () -> Unit, onClose: () -> Unit) {
    ResultPage(
        result = result,
        title = stringResource(if (result.hasChanges) R.string.browser_bookmarks_done_title else R.string.browser_bookmarks_done_nothing_new_title),
        collections = result.collections,
        problems = result.problems,
        showPrivate = showPrivate,
        onShown = onShown,
        onClose = onClose
    ) {
        item(key = "counts", contentType = "text") {
            ResultText(stringResource(R.string.restore_done_counts, result.added, result.existing))
        }
        if (result.fetchingDetails) item(key = "fetching", contentType = "text") {
            ResultText(stringResource(R.string.browser_bookmarks_done_fetching))
        }
    }
}

private val RestoreProblem.key: String get() = "$kind-$position"

@Composable
private fun ResultText(text: String) =
    Text(text, Modifier.padding(horizontal = 4.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyLarge)

@Composable
private fun ResultSection(title: String) = SettingsSectionTitle(title, Modifier.padding(top = 20.dp))

@Composable
private fun ProblemRow(problem: RestoreProblem, isMasked: () -> Boolean, onReveal: () -> Unit) {
    val masked = isMasked()
    val reveal = if (masked) Modifier.clickable(role = Role.Button, onClick = onReveal) else Modifier
    Row(
        Modifier
            .testTag("restore_problem_${problem.key}")
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(reveal)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (masked) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp).testTag("restore_problem_lock_${problem.key}")
            )
        }
        Column(verticalArrangement = Arrangement.Center) {
            Text(
                when {
                    masked -> stringResource(R.string.restore_problem_masked)
                    problem.name != null -> problem.name
                    else -> stringResource(problem.kind.label, problem.position)
                },
                style = MaterialTheme.typography.bodyLarge
            )
            if (!masked && problem.url != null && problem.url != problem.name) {
                Text(
                    problem.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                stringResource(problem.reason.label),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private val RestoreItemKind.label: Int
    get() = when (this) {
        RestoreItemKind.BOOKMARK -> R.string.restore_item_bookmark
        RestoreItemKind.COLLECTION -> R.string.restore_item_collection
        RestoreItemKind.FEED -> R.string.restore_item_feed
        RestoreItemKind.DOMAIN -> R.string.restore_item_domain
        RestoreItemKind.ALIAS -> R.string.restore_item_alias
        RestoreItemKind.DISMISSAL -> R.string.restore_item_dismissal
        RestoreItemKind.MUTE -> R.string.restore_item_mute
    }

private val RestoreProblemReason.label: Int
    get() = when (this) {
        RestoreProblemReason.NO_URL -> R.string.restore_reason_no_url
        RestoreProblemReason.INVALID_URL -> R.string.restore_reason_invalid_url
        RestoreProblemReason.NO_TITLE -> R.string.restore_reason_no_title
        RestoreProblemReason.NO_PRIVATE_STATE -> R.string.restore_reason_no_private_state
        RestoreProblemReason.INCOMPLETE -> R.string.restore_reason_incomplete
        RestoreProblemReason.NOT_WEB -> R.string.restore_reason_not_web
    }
