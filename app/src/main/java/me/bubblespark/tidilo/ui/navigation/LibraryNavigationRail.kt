package me.bubblespark.tidilo.ui.navigation

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.SavedPageRow
import me.bubblespark.tidilo.ui.components.rememberOverlayBlurLayer
import me.bubblespark.tidilo.ui.components.overlayBlurBackground
import me.bubblespark.tidilo.ui.components.withNativeOverlayBackground

internal fun libraryNavigationRailShape(baseShape: Shape): Shape =
    if (baseShape is CornerBasedShape) {
        baseShape.copy(topStart = CornerSize(0.dp), bottomStart = CornerSize(0.dp))
    } else {
        baseShape
    }

@Composable
fun LibraryNavigationRail(state: WideNavigationRailState, onNotifications: () -> Unit, onSettings: () -> Unit,
    modifier: Modifier = Modifier, onTrash: () -> Unit = {}, onHowTo: () -> Unit = {},
    savedPages: suspend () -> List<SavedPageRow> = { emptyList() }) {
    var contentPresent by remember { mutableStateOf(false) }
    val layer = rememberOverlayBlurLayer(state.targetValue == WideNavigationRailValue.Expanded || contentPresent)
    val shape = libraryNavigationRailShape(WideNavigationRailDefaults.modalExpandedShape)
    val colors = WideNavigationRailDefaults.colors()
    val surfaceModifier = if (layer == null) modifier else modifier
        .withNativeOverlayBackground(Modifier.overlayBlurBackground(layer, shape, colors.modalContainerColor, showOutline = false))
    ModalWideNavigationRail(state = state, hideOnCollapse = true,
        expandedShape = shape,
        colors = if (layer == null) colors else colors.copy(modalContainerColor = Color.Transparent),
        modifier = surfaceModifier) {
        DisposableEffect(Unit) {
            contentPresent = true
            onDispose { contentPresent = false }
        }
        // Read on every opening, because this content leaves with the rail. Null until then, and after a failure.
        val books by produceState<List<PileBook>?>(null) {
            try {
                val pages = savedPages()
                value = withContext(Dispatchers.Default) { pileBooks(pages, ZoneId.systemDefault(), LocalDate.now().year) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("LibraryNavigationRail", "Could not read the saved pages", e)
            }
        }
        Column(Modifier.fillMaxHeight().widthIn(min = 260.dp, max = 320.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                IconButton(onClick = onNotifications) {
                    Icon(ImageVector.vectorResource(R.drawable.ic_notifications), stringResource(R.string.settings_notification_title))
                }
            }
            HorizontalDivider()
            BoxWithConstraints(Modifier.weight(1f)) {
                Column(Modifier.fillMaxWidth().heightIn(min = maxHeight).verticalScroll(rememberScrollState()).padding(12.dp)) {
                    // The height that the links leave free, which is none on a short screen.
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)) {
                        books?.let { BookPile(it, Modifier.fillMaxSize()) }
                    }
                    Spacer(Modifier.height(12.dp))
                    NavigationDrawerItem(label = { Text(stringResource(R.string.trash_title)) }, selected = false,
                        onClick = onTrash, icon = { Icon(ImageVector.vectorResource(R.drawable.ic_delete), null) })
                    NavigationDrawerItem(label = { Text(stringResource(R.string.how_to_title)) }, selected = false,
                        onClick = onHowTo, icon = { Icon(ImageVector.vectorResource(R.drawable.ic_help), null) })
                    NavigationDrawerItem(label = { Text(stringResource(R.string.title_settings)) }, selected = false,
                        onClick = onSettings, icon = { Icon(ImageVector.vectorResource(R.drawable.ic_settings), null) })
                }
            }
        }
    }
}
