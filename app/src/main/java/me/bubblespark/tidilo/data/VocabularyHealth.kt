package me.bubblespark.tidilo.data

import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.transformLatest
import me.bubblespark.tidilo.data.db.DiscoverDao
import me.bubblespark.tidilo.data.db.VocabularyHealthRow

/**
 * Snapshot of active-library entity vocabulary health metrics, filtered by Private visibility.
 *
 * [mergeSuggestions] is the number of merge suggestions (dismissed pairs excluded); `null` (rendered as `"—"`)
 * while it is being counted or when no counter is given.
 */
data class VocabularyHealth(
    val totalBookmarks: Int,
    val bookmarksWithAtLeast1Entity: Int,
    val bookmarksWithAtLeast2Entities: Int,
    val totalEntities: Int,
    val connectionsPoolEntities: Int,
    val singletonEntities: Int,
    val mergeSuggestions: Int? = null
)

/** Formats [VocabularyHealth] values consistently across UI and tests. */
object VocabularyHealthFormatter {
    fun formatShare(count: Int, total: Int, locale: Locale = Locale.US): String {
        if (total <= 0 || count <= 0) return "0% (0/${total.coerceAtLeast(0)})"
        val percent = count * 100.0 / total
        return String.format(locale, "%.1f%% (%d/%d)", percent, count, total)
    }

    fun formatMergeSuggestions(count: Int?): String = count?.toString() ?: "—"
}

/**
 * Observes [VocabularyHealth] from [dao], switching SQL filtering whenever [privateVisible] changes.
 * [countMergeSuggestions] runs [MERGE_COUNT_DEBOUNCE_MS] after the rows settle, since it reads the whole library.
 */
fun observeVocabularyHealth(
    dao: DiscoverDao,
    privateVisible: Flow<Boolean>,
    countMergeSuggestions: (suspend (Boolean) -> Int)? = null
): Flow<VocabularyHealth> =
    observeVocabularyHealth(privateVisible, countMergeSuggestions, dao::observeVocabularyHealth)

internal const val MERGE_COUNT_DEBOUNCE_MS = 500L

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeVocabularyHealth(
    privateVisible: Flow<Boolean>,
    countMergeSuggestions: (suspend (Boolean) -> Int)? = null,
    observeRows: (Boolean) -> Flow<VocabularyHealthRow>
): Flow<VocabularyHealth> =
    privateVisible
        .distinctUntilChanged()
        .flatMapLatest { showPrivate ->
            observeRows(showPrivate).transformLatest { row ->
                val health = row.toHealth()
                emit(health)
                if (countMergeSuggestions != null) {
                    delay(MERGE_COUNT_DEBOUNCE_MS)
                    emit(health.copy(mergeSuggestions = countMergeSuggestions(showPrivate)))
                }
            }
        }
        .distinctUntilChanged()

private fun VocabularyHealthRow.toHealth(): VocabularyHealth = VocabularyHealth(
    totalBookmarks = totalBookmarks,
    bookmarksWithAtLeast1Entity = bookmarksWithAtLeast1Entity,
    bookmarksWithAtLeast2Entities = bookmarksWithAtLeast2Entities,
    totalEntities = totalEntities,
    connectionsPoolEntities = connectionsPoolEntities,
    singletonEntities = singletonEntities
)
