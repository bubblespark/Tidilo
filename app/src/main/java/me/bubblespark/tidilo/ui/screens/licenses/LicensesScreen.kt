package me.bubblespark.tidilo.ui.screens.licenses

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.licenses.KEYWORD_MODEL_LICENSE
import me.bubblespark.tidilo.data.licenses.LIBRARY_LICENSES
import me.bubblespark.tidilo.data.licenses.LicenseEntry
import me.bubblespark.tidilo.data.licenses.TIDILO_LICENSE
import me.bubblespark.tidilo.data.licenses.readLicense
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.screens.changelog.ChangelogSurface
import me.bubblespark.tidilo.ui.screens.changelog.FullScreenSheet
import me.bubblespark.tidilo.ui.screens.changelog.PinnedSheetFrame
import me.bubblespark.tidilo.ui.screens.library.openBookmarkInBrowser
import me.bubblespark.tidilo.ui.screens.settings.SettingsContentMaxWidth
import me.bubblespark.tidilo.ui.screens.settings.SettingsDivider
import me.bubblespark.tidilo.ui.screens.settings.SettingsGroup
import me.bubblespark.tidilo.ui.screens.settings.SettingsNavigationRow
import me.bubblespark.tidilo.ui.screens.settings.SettingsSectionTitle
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

/** Settings > About Tidilo > Licenses. */
@Composable
fun LicensesScreen(onNavigateBack: () -> Unit) {
    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    val ownEntries = listOf(TIDILO_LICENSE, KEYWORD_MODEL_LICENSE)

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), header = {
        TidiloPageHeader(title = stringResource(R.string.licenses_title), onNavigateBack = onNavigateBack)
    }) { contentPadding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                licenseRows(ownEntries) { openName = it.name }
                item(key = "libraries", contentType = "heading") {
                    SettingsSectionTitle(stringResource(R.string.licenses_libraries), Modifier.padding(top = 21.dp))
                }
                licenseRows(LIBRARY_LICENSES) { openName = it.name }
            }
        }
    }

    (ownEntries + LIBRARY_LICENSES).find { it.name == openName }?.let { LicenseSheet(it, onClosed = { openName = null }) }
}

private fun LazyListScope.licenseRows(entries: List<LicenseEntry>, onOpen: (LicenseEntry) -> Unit) =
    itemsIndexed(entries, key = { _, it -> it.name }, contentType = { _, _ -> "entry" }) { index, entry ->
        ChangelogSurface(first = index == 0, last = index == entries.lastIndex) {
            SettingsNavigationRow(entry.title(), entry.license, icon = null, onClick = { onOpen(entry) })
        }
    }

@Composable
private fun LicenseEntry.title() = if (this === KEYWORD_MODEL_LICENSE) stringResource(R.string.keyword_model_title) else name

/** The full texts of [entry]. [onClosed] runs once the sheet is hidden. */
@Composable
internal fun LicenseSheet(entry: LicenseEntry, onClosed: () -> Unit) {
    val context = LocalContext.current
    val texts by produceState<List<List<String>>?>(null, context, entry) {
        value = withContext(Dispatchers.IO) { readLicense(context, entry) }
    }
    FullScreenSheet(onClosed) { onClose ->
        PinnedSheetFrame(entry.title(), entry.license, stringResource(R.string.common_close), onClose) { scrollingTitle ->
            // An empty list would drop the scroll position restored after recreation, so wait for the texts.
            texts?.let { LicenseTexts(entry, it, scrollingTitle) }
        }
    }
}

@Composable
private fun LicenseTexts(entry: LicenseEntry, texts: List<List<String>>, scrollingTitle: (@Composable () -> Unit)?) {
    val context = LocalContext.current
    val surfaces = currentThemeSurfaces()
    val color = surfaces.resolve(SurfaceRole.SETTINGS_GROUP).containerColor
    val radius = surfaces.preset.shapeScale.radius(ThemeCorner.CARD)

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        if (scrollingTitle != null) item(key = "title", contentType = "title") { scrollingTitle() }
        if (entry === KEYWORD_MODEL_LICENSE) item(key = "scope", contentType = "scope") {
            SettingsGroup(Modifier.padding(bottom = 12.dp)) {
                Text(stringResource(R.string.licenses_model_note), Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (entry.termsUrls.isNotEmpty()) {
            item(key = "terms", contentType = "terms") {
                SettingsGroup {
                    entry.termsUrls.forEachIndexed { index, url ->
                        if (index > 0) SettingsDivider()
                        SettingsNavigationRow(stringResource(R.string.licenses_open_terms), url.removePrefix("https://"), icon = null,
                            onClick = { openBookmarkInBrowser(context, url) {} }, endIcon = R.drawable.ic_open_in_new)
                    }
                }
            }
            item(key = "notices", contentType = "heading") {
                SettingsSectionTitle(stringResource(R.string.licenses_included_notices), Modifier.padding(top = 24.dp))
            }
        }
        // Each paragraph draws its part of the card, because one item with a whole text would be laid out at once.
        texts.forEachIndexed { file, paragraphs ->
            itemsIndexed(paragraphs, key = { index, _ -> "$file/$index" }, contentType = { _, _ -> "paragraph" }) { index, paragraph ->
                val top = if (index == 0) radius else 0.dp
                val bottom = if (index == paragraphs.lastIndex) radius else 0.dp
                Text(
                    paragraph,
                    Modifier.padding(top = if (index == 0 && file > 0) 12.dp else 0.dp).fillMaxWidth()
                        .background(color, RoundedCornerShape(top, top, bottom, bottom))
                        .padding(start = 20.dp, end = 20.dp, top = if (index == 0) 20.dp else 0.dp,
                            bottom = if (index == paragraphs.lastIndex) 20.dp else 12.dp),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
