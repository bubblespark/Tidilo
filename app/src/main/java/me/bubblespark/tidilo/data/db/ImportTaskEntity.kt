package me.bubblespark.tidilo.data.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import me.bubblespark.tidilo.data.ImportTask
import me.bubblespark.tidilo.data.PublishedDate
import me.bubblespark.tidilo.data.TaskStatus

/**
 * Room entity representing an import task in SQLite.
 */
@Entity(
    tableName = "import_tasks",
    indices = [
        Index(value = ["ogImageKey"]),
        Index(value = ["rssFeedId"]),
        Index(value = ["url"]),
        Index(value = ["status"]),
        Index(value = ["createdAt"])
    ]
)
data class ImportTaskEntity(
    @PrimaryKey
    val id: String,
    val url: String,
    val title: String,
    val status: String,
    val statusText: String,
    val errorMessage: String? = null,
    val assignedTags: List<String> = emptyList(),
    val createdAt: Long,
    val isPrivate: Boolean = false,
    val siteName: String = "",
    val description: String = "",
    val bodySnippet: String = "",
    val ogImageUrl: String? = null,
    val rssFeedId: String? = null,
    @Embedded val published: PublishedDate? = null,
    val ogImageKey: String? = bookmarkOgImageKey(url, ogImageUrl),
    @androidx.room.ColumnInfo(defaultValue = "0") val articlePrepared: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "'AI'") val intendedMode: String = "DIRECT",
    val rssItemKey: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val acquisitionAttempts: Int = 0,
    @androidx.room.ColumnInfo(defaultValue = "0") val acquisitionRetryAt: Long = 0,
    val standardCategory: String? = null,
    val standardSubcategory: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val standardClassificationEvaluated: Boolean = false,
    @androidx.room.ColumnInfo(defaultValue = "'[]'") val pageTags: List<String> = emptyList()
) {
    fun toImportTask(): ImportTask {
        val taskStatus = runCatching { TaskStatus.valueOf(status) }.getOrDefault(TaskStatus.QUEUED)

        return ImportTask(
            id = id,
            url = url,
            title = title,
            status = taskStatus,
            statusText = statusText,
            errorMessage = errorMessage,
            assignedTags = assignedTags,
            createdAt = createdAt,
            isPrivate = isPrivate,
            siteName = siteName,
            description = description,
            bodySnippet = bodySnippet,
            rssFeedId = rssFeedId,
            published = published,
            ogImageUrl = ogImageUrl,
            articlePrepared = articlePrepared, intendedMode = intendedMode, rssItemKey = rssItemKey,
            acquisitionAttempts = acquisitionAttempts, acquisitionRetryAt = acquisitionRetryAt,
            standardCategory = standardCategory, standardSubcategory = standardSubcategory,
            standardClassificationEvaluated = standardClassificationEvaluated,
            pageTags = pageTags
        )
    }

    companion object {
        fun fromImportTask(task: ImportTask): ImportTaskEntity {
            return ImportTaskEntity(
                id = task.id,
                url = task.url,
                title = task.title,
                status = task.status.name,
                statusText = task.statusText,
                errorMessage = task.errorMessage,
                assignedTags = task.assignedTags,
                createdAt = task.createdAt,
                isPrivate = task.isPrivate,
                siteName = task.siteName,
                description = task.description,
                bodySnippet = task.bodySnippet,
                rssFeedId = task.rssFeedId,
                published = task.published,
                ogImageUrl = task.ogImageUrl,
                articlePrepared = task.articlePrepared, intendedMode = task.intendedMode, rssItemKey = task.rssItemKey,
                acquisitionAttempts = task.acquisitionAttempts, acquisitionRetryAt = task.acquisitionRetryAt,
                standardCategory = task.standardCategory, standardSubcategory = task.standardSubcategory,
                standardClassificationEvaluated = task.standardClassificationEvaluated,
                pageTags = task.pageTags
            )
        }
    }
}
