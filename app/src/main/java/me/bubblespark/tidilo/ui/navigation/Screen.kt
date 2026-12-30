package me.bubblespark.tidilo.ui.navigation

import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.ui.screens.howto.HowToPage

sealed class Screen(val route: String) {
    data object Discover : Screen("discover")
    data object Library : Screen("library")
    data object Notifications : Screen("notifications")
    data object Trash : Screen("trash")
    data object Search : Screen("search")
    data object RssSettings : Screen("settings_rss")
    data object BackgroundSettings : Screen("settings_background")
    data object Keywords : Screen("settings_keywords")
    data object Storage : Screen("settings_storage")
    data object BackupRestore : Screen("settings_backup")
    data object Changelog : Screen("settings_changelog")
    data object Licenses : Screen("settings_licenses")
    data object HowTo : Screen("how_to")
    data object HowToFeature : Screen("how_to/{page}") {
        fun createRoute(page: HowToPage): String = "how_to/${page.name}"
    }

    data object SettingsDebug : Screen("settings_debug")
    data object TagSelection : Screen("tag_selection")
    data object Settings : Screen("settings")
    data object AiAnalysis : Screen("settings_ai_analysis")
    data object KeywordModel : Screen("settings_keyword_model")
    data object GenerateContentRequest : Screen("generate_content_request")
    data object PrivateContent : Screen("settings_private")
    data object BookmarkDetail : Screen("bookmark_detail/{bookmarkId}?surface={surface}&from={from}") {
        /**
         * [surface] names where Detail was opened from; Detail records its one `DETAIL` event with it. [from] is the
         * bookmark whose Detail opened this one, so it is null on the first Detail of a stack.
         */
        fun createRoute(bookmarkId: String, surface: EngagementSurface? = null, from: String? = null): String {
            val query = listOfNotNull(surface?.let { "surface=${it.code}" }, from?.let { "from=$it" })
            return "bookmark_detail/$bookmarkId" + if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
        }
    }

    data object TaggingSession : Screen("tagging_session")
    data object BookmarkAiReview : Screen("bookmark_ai_review/{bookmarkId}") {
        fun createRoute(bookmarkId: String): String = "bookmark_ai_review/$bookmarkId"
    }
}

internal fun normalizeNotificationDestination(route: String?): String? = when (route) {
    "import", "notifications" -> Screen.Notifications.route
    "library" -> Screen.Library.route
    "settings_rss" -> Screen.RssSettings.route
    else -> null
}
