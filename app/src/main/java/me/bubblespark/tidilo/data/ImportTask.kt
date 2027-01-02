package me.bubblespark.tidilo.data

import androidx.compose.runtime.Immutable
import java.util.UUID

/**
 * Lifecycle status of an import task.
 */
enum class TaskStatus {
    QUEUED,
    PROCESSING,
    ERROR
}

/**
 * Transient representation of a task actively importing and parsing a URL.
 */
@Immutable
data class ImportingTask(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Immutable domain representation of an import task.
 */
@Immutable
data class ImportTask(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String,
    val status: TaskStatus,
    val statusText: String,
    val errorMessage: String? = null,
    val assignedTags: List<String> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val isPrivate: Boolean = false,
    val siteName: String = "",
    val description: String = "",
    val bodySnippet: String = "",
    val ogImageUrl: String? = null,
    val rssFeedId: String? = null,
    val published: PublishedDate? = null,
    val articlePrepared: Boolean = false,
    val intendedMode: String = "DIRECT",
    val rssItemKey: String? = null,
    val acquisitionAttempts: Int = 0,
    val acquisitionRetryAt: Long = 0,
    val standardCategory: String? = null,
    val standardSubcategory: String? = null,
    val standardClassificationEvaluated: Boolean = false,
    /** Selected publisher page tags a Direct save stores as entity candidates; never RSS categories. */
    val pageTags: List<String> = emptyList()
)
