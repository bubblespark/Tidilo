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
import me.bubblespark.tidilo.ui.screens.howto.HowToPage

sealed class Screen(
    val route: String,
    @StringRes val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    data object Discover : Screen(
        route = "discover",
        titleRes = R.string.nav_discover,
        selectedIcon = Icons.Filled.Explore,
        unselectedIcon = Icons.Outlined.Explore
    )

    data object Library : Screen(
        route = "library",
        titleRes = R.string.nav_library,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Notifications : Screen(
        route = "notifications", titleRes = R.string.settings_notification_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Trash : Screen(
        route = "trash", titleRes = R.string.trash_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Search : Screen(
        route = "search",
        titleRes = R.string.nav_search,
        selectedIcon = Icons.Filled.Search,
        unselectedIcon = Icons.Outlined.Search
    )

    data object RssSettings : Screen(
        route = "settings_rss", titleRes = R.string.rss_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object BackgroundSettings : Screen(
        route = "settings_background", titleRes = R.string.background_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Keywords : Screen(
        route = "settings_keywords", titleRes = R.string.settings_keywords_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Storage : Screen(
        route = "settings_storage",
        titleRes = R.string.summary_title,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object BackupRestore : Screen(
        route = "settings_backup", titleRes = R.string.backup_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Changelog : Screen(
        route = "settings_changelog", titleRes = R.string.changelog_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object HowTo : Screen(
        route = "how_to", titleRes = R.string.how_to_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object HowToFeature : Screen(
        route = "how_to/{page}", titleRes = R.string.how_to_title,
        selectedIcon = Icons.Filled.CollectionsBookmark, unselectedIcon = Icons.Outlined.CollectionsBookmark
    ) {
        fun createRoute(page: HowToPage): String = "how_to/${page.name}"
    }

    data object SettingsDebug : Screen(
        route = "settings_debug",
        titleRes = R.string.nav_debug,
        selectedIcon = Icons.Filled.BugReport,
        unselectedIcon = Icons.Outlined.BugReport
    )

    data object TagSelection : Screen(
        route = "tag_selection",
        titleRes = R.string.title_tag_selection,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object Settings : Screen(
        route = "settings",
        titleRes = R.string.title_settings,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object AiAnalysis : Screen(
        route = "settings_ai_analysis",
        titleRes = R.string.settings_ai_analysis_title,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object GenerateContentRequest : Screen(
        route = "generate_content_request",
        titleRes = R.string.title_generate_content_request,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object PrivateContent : Screen(
        route = "settings_private",
        titleRes = R.string.title_private_content,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object BookmarkDetail : Screen(
        route = "bookmark_detail/{bookmarkId}?surface={surface}&from={from}",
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
        titleRes = R.string.tagging_title,
        selectedIcon = Icons.Filled.CollectionsBookmark,
        unselectedIcon = Icons.Outlined.CollectionsBookmark
    )

    data object BookmarkAiReview : Screen(
        route = "bookmark_ai_review/{bookmarkId}",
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
