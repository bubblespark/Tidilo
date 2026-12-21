package me.bubblespark.tidilo.data.notifications

import me.bubblespark.tidilo.data.db.RssNotificationRunEntity

/** Only legacy periodic requests lack a durable scheduled boundary in their input. */
fun selectRssNotificationRun(
    unfinished: RssNotificationRunEntity?,
    matchingBoundary: RssNotificationRunEntity?,
    latest: RssNotificationRunEntity?,
    retryAttempt: Int,
    explicitBoundary: Boolean = false
): RssNotificationRunEntity? = unfinished ?: matchingBoundary ?: latest?.takeIf { retryAttempt > 0 && !explicitBoundary }

/** All automatic fetch summaries share this tag, so a newer one replaces the older one. */
const val RSS_AUTO_SUMMARY_TAG = "rss_auto"

/**
 * The tag of the RSS Scheduled Updates notice for a completed run, or null when none is posted. Only automatic runs
 * show a summary, and only when they saved something; Fetch now shows its result on screen instead.
 */
fun rssSummaryTag(run: RssNotificationRunEntity, directCount: Int): String? =
    RSS_AUTO_SUMMARY_TAG.takeIf { run.showSummary && directCount > 0 }
