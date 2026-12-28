package me.bubblespark.tidilo.ui.screens.notifications

import androidx.annotation.StringRes
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.ImportNotificationMessages

/** Known kinds of persisted notification history, resolved from the stored message value. */
enum class HistoryKind(@StringRes val messageRes: Int?, val opensSavedPage: Boolean) {
    DUPLICATE_IN_LIBRARY(R.string.notification_history_duplicate_library, true),
    PROMOTED_TO_LIBRARY(R.string.notification_history_promoted, true),
    DUPLICATE_IN_QUEUE(R.string.notification_history_duplicate_queue, false),
    /** Opens the Keyword model screen; one row without URL. */
    KEYWORD_MODEL_UPDATE(R.string.keyword_model_notice, false),
    /** Added browser bookmarks whose page details could not be fetched; one row without URL, its count in the message. */
    DETAILS_NOT_FETCHED(null, false),
    /** Legacy or unrecognized history; its stored message is displayed as is. */
    UNKNOWN(null, false)
}

fun historyKind(message: String): HistoryKind = when (message) {
    ImportNotificationMessages.DUPLICATE_IN_LIBRARY -> HistoryKind.DUPLICATE_IN_LIBRARY
    ImportNotificationMessages.PROMOTED_TO_LIBRARY -> HistoryKind.PROMOTED_TO_LIBRARY
    ImportNotificationMessages.DUPLICATE_IN_QUEUE -> HistoryKind.DUPLICATE_IN_QUEUE
    ImportNotificationMessages.KEYWORD_MODEL_UPDATE -> HistoryKind.KEYWORD_MODEL_UPDATE
    else -> if (ImportNotificationMessages.browserDetailsFailedCount(message) != null) HistoryKind.DETAILS_NOT_FETCHED
        else HistoryKind.UNKNOWN
}
