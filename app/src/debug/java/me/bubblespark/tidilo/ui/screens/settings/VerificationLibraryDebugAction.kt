package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.DomainPolicyStore
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.debug.VerificationLibraryLoadResult
import me.bubblespark.tidilo.data.debug.VerificationLibraryLoader
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.themeCorner

@Composable
internal fun VerificationLibraryDebugSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val coroutineScope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(false) }
    var lastResult by remember { mutableStateOf<VerificationLibraryLoadResult?>(null) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 16.dp),
        shape = themeCorner(ThemeCorner.PROMINENT_CARD),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.ic_dataset),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.debug_verification_library_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.debug_verification_library_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            Button(
                onClick = {
                    if (isLoading) return@Button
                    isLoading = true
                    coroutineScope.launch {
                        try {
                            val result = VerificationLibraryLoader.loadFromAssets(
                                context = appContext,
                                database = AppDatabase.getInstance(appContext)
                            )
                            if (result is VerificationLibraryLoadResult.Loaded) {
                                try {
                                    DomainPolicyStore.getInstance(appContext).syncFromDatabase()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    // Site names are already persisted in Room; next launch loads them.
                                }
                                try {
                                    DiscoverRepository.getInstance(appContext).recomputeToday()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    // Stale meta is already cleared; Discover recomputes on next open.
                                }
                            }
                            lastResult = result
                        } finally {
                            isLoading = false
                        }
                    }
                },
                enabled = !isLoading,
                shape = themeCorner(ThemeCorner.FIELD)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.debug_verification_library_loading))
                } else {
                    Text(stringResource(R.string.debug_verification_library_load))
                }
            }

            lastResult?.let { result ->
                Spacer(modifier = Modifier.height(12.dp))
                val isError = result !is VerificationLibraryLoadResult.Loaded
                Surface(
                    shape = themeCorner(ThemeCorner.FIELD),
                    color = if (isError) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                    } else {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = when (result) {
                            is VerificationLibraryLoadResult.Loaded -> stringResource(
                                R.string.debug_verification_library_loaded,
                                result.bookmarkCount,
                                result.collectionCount,
                                result.eventCount
                            )
                            VerificationLibraryLoadResult.LibraryNotEmpty ->
                                stringResource(R.string.debug_verification_library_not_empty)
                            is VerificationLibraryLoadResult.Failed ->
                                stringResource(R.string.debug_verification_library_failed, result.message)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        },
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }
    }
}
