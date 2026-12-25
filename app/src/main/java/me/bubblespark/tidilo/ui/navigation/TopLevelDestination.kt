package me.bubblespark.tidilo.ui.navigation

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import me.bubblespark.tidilo.R

enum class TopLevelDestination(
    val route: String,
    @StringRes val labelRes: Int,
    @DrawableRes val selectedIcon: Int,
    @DrawableRes val unselectedIcon: Int
) {
    DISCOVER(
        route = Screen.Discover.route,
        labelRes = R.string.nav_discover,
        selectedIcon = R.drawable.ic_explore_filled,
        unselectedIcon = R.drawable.ic_explore
    ),
    LIBRARY(
        route = Screen.Library.route,
        labelRes = R.string.nav_library,
        selectedIcon = R.drawable.ic_library_books_filled,
        unselectedIcon = R.drawable.ic_library_books
    ),
    SEARCH(
        route = Screen.Search.route,
        labelRes = R.string.nav_search,
        selectedIcon = R.drawable.ic_search,
        unselectedIcon = R.drawable.ic_search
    )
}

fun topLevelDestinationOf(route: String?): TopLevelDestination? =
    TopLevelDestination.entries.firstOrNull { it.route == route }
