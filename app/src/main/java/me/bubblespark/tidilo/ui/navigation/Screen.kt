package me.bubblespark.tidilo.ui.navigation

import me.bubblespark.tidilo.data.engagement.EngagementSurface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.graphics.vector.ImageVector

import androidx.annotation.StringRes
import me.bubblespark.tidilo.R

sealed class Screen(
    val route: String,
    val title: String,
    @StringRes val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    data object Discover : Screen(
        route = "discover",
        title = "Discover",
        titleRes = R.string.nav_discover,
        selectedIcon = Icons.Filled.Explore,
        unselectedIcon = Icons.Outlined.Explore
    )

    data object Library : Screen(
        route = "library",
        title = "Library",
        titleRes = R.string.nav_library,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Notifications : Screen(
        route = "notifications", title = "Notification", titleRes = R.string.settings_notification_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Trash : Screen(
        route = "trash", title = "Trash", titleRes = R.string.trash_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Search : Screen(
        route = "search",
        title = "Search",
        titleRes = R.string.nav_search,
        selectedIcon = Icons.Filled.Search,
        unselectedIcon = Icons.Outlined.Search
    )

    data object RssSettings : Screen(
        route = "settings_rss", title = "RSS", titleRes = R.string.rss_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Keywords : Screen(
        route = "settings_keywords", title = "Keywords", titleRes = R.string.settings_keywords_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Storage : Screen(
        route = "settings_storage",
        title = "Storage",
        titleRes = R.string.summary_title,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object BackupRestore : Screen(
        route = "settings_backup", title = "Backup & restore", titleRes = R.string.backup_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object SettingsDebug : Screen(
        route = "settings_debug",
        title = "Debug",
        titleRes = R.string.nav_debug,
        selectedIcon = Icons.Filled.BugReport,
        unselectedIcon = Icons.Outlined.BugReport
    )

    data object TagSelection : Screen(
        route = "tag_selection",
        title = "Tag Selection",
        titleRes = R.string.title_tag_selection,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Settings : Screen(
        route = "settings",
        title = "Settings",
        titleRes = R.string.title_settings,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object AiAnalysis : Screen(
        route = "settings_ai_analysis",
        title = "AI Analysis",
        titleRes = R.string.settings_ai_analysis_title,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object GenerateContentRequest : Screen(
        route = "generate_content_request",
        title = "GenerateContentRequest",
        titleRes = R.string.title_generate_content_request,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object PrivateContent : Screen(
        route = "settings_private",
        title = "Private Content",
        titleRes = R.string.title_private_content,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object BookmarkDetail : Screen(
        route = "bookmark_detail/{bookmarkId}?surface={surface}&from={from}",
        title = "Details",
        titleRes = R.string.title_bookmark_detail,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    ) {
        /**
         * [surface] names where Detail was opened from; Detail records its one `DETAIL` event with it. [from] is the
         * bookmark whose Detail opened this one, so it is null on the first Detail of a stack.
         */
        fun createRoute(bookmarkId: String, surface: EngagementSurface? = null, from: String? = null): String {
            val query = listOfNotNull(surface?.let { "surface=${it.code}" }, from?.let { "from=$it" })
            return "bookmark_detail/$bookmarkId" + if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
        }
    }

    data object TaggingSession : Screen(
        route = "tagging_session",
        title = "Tagging session",
        titleRes = R.string.tagging_title,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object BookmarkAiReview : Screen(
        route = "bookmark_ai_review/{bookmarkId}",
        title = "AI Review",
        titleRes = R.string.title_bookmark_ai_review,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    ) {
        fun createRoute(bookmarkId: String): String = "bookmark_ai_review/$bookmarkId"
    }


}

internal fun normalizeNotificationDestination(route: String?): String? = when (route) {
    "import", "notifications" -> Screen.Notifications.route
    "library" -> Screen.Library.route
    "settings_rss" -> Screen.RssSettings.route
    else -> null
}
