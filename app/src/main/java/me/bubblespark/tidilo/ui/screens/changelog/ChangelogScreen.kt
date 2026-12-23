package me.bubblespark.tidilo.ui.screens.changelog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.changelog.ChangelogRelease
import me.bubblespark.tidilo.data.changelog.parseChangelog
import me.bubblespark.tidilo.data.changelog.readChangelog
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.screens.settings.SettingsContentMaxWidth
import me.bubblespark.tidilo.ui.screens.settings.SettingsNavigationRow

/** Released versions, each opening its changes. */
@Composable
fun ChangelogScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val language by AppConfig.currentLanguage.collectAsStateWithLifecycle()
    val releases by produceState<List<ChangelogRelease>?>(null, context, language) {
        value = withContext(Dispatchers.IO) {
            try {
                parseChangelog(readChangelog(context, language))
            } catch (_: IOException) {
                emptyList()
            }
        }
    }
    ChangelogContent(releases, onNavigateBack)
}

/** [releases] is null while loading. */
@Composable
internal fun ChangelogContent(releases: List<ChangelogRelease>?, onNavigateBack: () -> Unit) {
    var openVersion by rememberSaveable { mutableStateOf<String?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale) }

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), header = {
        TidiloPageHeader(title = stringResource(R.string.changelog_title), onNavigateBack = onNavigateBack)
    }) { contentPadding ->
        // An empty list would drop the scroll position restored after recreation, so wait for the versions.
        if (releases != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxSize(),
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    itemsIndexed(releases, key = { _, it -> it.version }, contentType = { _, _ -> "release" }) { index, release ->
                        ChangelogSurface(first = index == 0, last = index == releases.lastIndex) {
                            SettingsNavigationRow(
                                title = stringResource(R.string.whats_new_version, release.version),
                                subtitle = release.date.format(dateFormat),
                                icon = null,
                                onClick = { openVersion = release.version }
                            )
                        }
                    }
                }
            }
        }
    }

    releases?.find { it.version == openVersion }?.let { release ->
        WhatsNewSheet(release, onClosed = { openVersion = null })
    }
}
