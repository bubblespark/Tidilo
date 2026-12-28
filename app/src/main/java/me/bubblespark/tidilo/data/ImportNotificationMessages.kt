package me.bubblespark.tidilo.data

/**
 * Message values persisted in `import_notifications.message`.
 *
 * Existing rows store these exact strings, so the values must never change. The Notification screen maps
 * them to localized text at display time.
 */
object ImportNotificationMessages {
    const val DUPLICATE_IN_LIBRARY = "Duplicate URL (Already in Library)"
    const val DUPLICATE_IN_QUEUE = "Duplicate URL (Already in Queue)"
    const val PROMOTED_TO_LIBRARY = "Promoted from RSS to Library"

    /** The app wants another keyword model than the one on the phone. A row without URL. */
    const val KEYWORD_MODEL_UPDATE = "Keyword model update"

    /** A downloaded keyword model failed its check, and the user decides whether to use it. A row without URL. */
    const val KEYWORD_MODEL_DECISION = "Keyword model decision"

    /** Followed by the number of added browser bookmarks whose page details could not be fetched. */
    const val BROWSER_DETAILS_FAILED_PREFIX = "Browser bookmark details failed: "

    fun browserDetailsFailed(count: Int) = "$BROWSER_DETAILS_FAILED_PREFIX$count"

    /** The count of a [browserDetailsFailed] message; null for any other message. */
    fun browserDetailsFailedCount(message: String): Int? =
        message.takeIf { it.startsWith(BROWSER_DETAILS_FAILED_PREFIX) }?.removePrefix(BROWSER_DETAILS_FAILED_PREFIX)?.toIntOrNull()
}
