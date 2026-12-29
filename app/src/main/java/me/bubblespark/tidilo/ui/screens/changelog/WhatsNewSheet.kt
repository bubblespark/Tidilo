package me.bubblespark.tidilo.ui.screens.changelog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.changelog.ChangelogRelease
import me.bubblespark.tidilo.ui.components.TidiloModalBottomSheet
import me.bubblespark.tidilo.ui.components.rememberClosingSheetController
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.modernRaisedTextStyle

/** Below this height a fixed title would leave too little room to read, so it scrolls with the content. */
private val MIN_FIXED_TITLE_HEIGHT = 480.dp

/**
 * What changed in [release]. [onClosed] runs once the sheet is hidden.
 *
 * With [onOpenHistory], the entries end in a button that closes the sheet and then runs it, after [onClosed].
 */
@Composable
internal fun WhatsNewSheet(
    release: ChangelogRelease,
    onClosed: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenHistory: (() -> Unit)? = null
) {
    var historyRequested by rememberSaveable { mutableStateOf(false) }
    FullScreenSheet(
        onClosed = {
            onClosed()
            if (historyRequested) onOpenHistory?.invoke()
        },
        modifier = modifier
    ) { onClose ->
        PinnedSheetContent(
            title = stringResource(R.string.whats_new_title),
            subtitle = stringResource(R.string.whats_new_version, release.version),
            closeLabel = stringResource(R.string.common_close),
            onClose = onClose
        ) {
            ChangelogSections(release.sections, Modifier.padding(bottom = 16.dp))
            if (onOpenHistory != null) {
                TextButton({ historyRequested = true; onClose() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(ImageVector.vectorResource(R.drawable.ic_history), contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
                    Text(stringResource(R.string.whats_new_history), Modifier.padding(start = ButtonDefaults.IconSpacing))
                }
            }
        }
    }
}

/** A sheet over the whole screen. The content's close action, Back, a swipe and the scrim all end in [onClosed]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FullScreenSheet(
    onClosed: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (onClose: () -> Unit) -> Unit
) {
    var closing by rememberSaveable { mutableStateOf(false) }
    val controller = rememberClosingSheetController(
        closing = closing,
        onRequestClose = { closing = true },
        onClosed = onClosed
    )
    val surface = currentThemeSurfaces().resolve(SurfaceRole.SHEET)
    TidiloModalBottomSheet(
        onDismissRequest = controller.onDismissRequest,
        modifier = modifier,
        sheetState = controller.sheetState,
        sheetGesturesEnabled = !closing,
        shape = surface.shape,
        containerColor = surface.containerColor
    ) {
        content { closing = true }
    }
}

/** Scrolls [content] between a title and a close button that stay in place. */
@Composable
internal fun PinnedSheetContent(
    title: String,
    subtitle: String,
    closeLabel: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) = PinnedSheetFrame(title, subtitle, closeLabel, onClose, modifier) { scrollingTitle ->
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        scrollingTitle?.invoke()
        content()
    }
}

/**
 * Keeps a title and a close button in place around [body], which scrolls by itself. In a low window the title is not in
 * place but passed to [body], to scroll as its first part.
 */
@Composable
internal fun PinnedSheetFrame(
    title: String,
    subtitle: String,
    closeLabel: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    body: @Composable (scrollingTitle: (@Composable () -> Unit)?) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val fixedTitle = maxHeight >= MIN_FIXED_TITLE_HEIGHT
        Column(Modifier.fillMaxSize()) {
            if (fixedTitle) SheetTitle(title, subtitle, Modifier.padding(horizontal = 20.dp))
            Box(Modifier.weight(1f).fillMaxWidth()) {
                body(if (fixedTitle) null else ({ SheetTitle(title, subtitle, Modifier.padding(horizontal = 4.dp)) }))
            }
            Button(onClose, Modifier.fillMaxWidth().padding(16.dp).heightIn(min = 56.dp)) {
                Text(closeLabel, style = modernRaisedTextStyle(LocalTextStyle.current))
            }
        }
    }
}

@Composable
private fun SheetTitle(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        Text(title, Modifier.semantics { heading() }, fontWeight = FontWeight.Bold,
            style = modernRaisedTextStyle(MaterialTheme.typography.headlineMedium))
        Text(subtitle, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
