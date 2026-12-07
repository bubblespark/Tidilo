package me.bubblespark.tidilo.data

import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import me.bubblespark.tidilo.data.db.DiscoverDao
import me.bubblespark.tidilo.data.db.VocabularyHealthRow

/**
 * Snapshot of active-library entity vocabulary health metrics, filtered by Private visibility.
 *
 * [mergeSuggestions] stays `null` (rendered as `"—"`) until P3 merge suggestions exist.
 */
data class VocabularyHealth(
    val totalBookmarks: Int,
    val bookmarksWithAtLeast1Entity: Int,
    val bookmarksWithAtLeast2Entities: Int,
    val totalEntities: Int,
    val connectionsPoolEntities: Int,
    val singletonEntities: Int,
    val mergeSuggestions: Int? = null
) {
    val shareWithAtLeast1Entity: Double
        get() = if (totalBookmarks == 0) 0.0 else bookmarksWithAtLeast1Entity.toDouble() / totalBookmarks

    val shareWithAtLeast2Entities: Double
        get() = if (totalBookmarks == 0) 0.0 else bookmarksWithAtLeast2Entities.toDouble() / totalBookmarks

    val singletonEntityShare: Double
        get() = if (totalEntities == 0) 0.0 else singletonEntities.toDouble() / totalEntities
}

/** Formats [VocabularyHealth] values consistently across UI and tests. */
object VocabularyHealthFormatter {
    fun formatShare(count: Int, total: Int, locale: Locale = Locale.US): String {
        if (total <= 0 || count <= 0) return "0% (0/${total.coerceAtLeast(0)})"
        val percent = count * 100.0 / total
        return String.format(locale, "%.1f%% (%d/%d)", percent, count, total)
    }

    fun formatMergeSuggestions(count: Int?): String = count?.toString() ?: "—"
}

/** Observes [VocabularyHealth] from [dao], switching SQL filtering whenever [privateVisible] changes. */
fun observeVocabularyHealth(dao: DiscoverDao, privateVisible: Flow<Boolean>): Flow<VocabularyHealth> =
    observeVocabularyHealth(privateVisible, dao::observeVocabularyHealth)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeVocabularyHealth(
    privateVisible: Flow<Boolean>,
    observeRows: (Boolean) -> Flow<VocabularyHealthRow>
): Flow<VocabularyHealth> =
    privateVisible
        .distinctUntilChanged()
        .flatMapLatest { showPrivate -> observeRows(showPrivate) }
        .map { row ->
            VocabularyHealth(
                totalBookmarks = row.totalBookmarks,
                bookmarksWithAtLeast1Entity = row.bookmarksWithAtLeast1Entity,
                bookmarksWithAtLeast2Entities = row.bookmarksWithAtLeast2Entities,
                totalEntities = row.totalEntities,
                connectionsPoolEntities = row.connectionsPoolEntities,
                singletonEntities = row.singletonEntities
            )
        }
        .distinctUntilChanged()
