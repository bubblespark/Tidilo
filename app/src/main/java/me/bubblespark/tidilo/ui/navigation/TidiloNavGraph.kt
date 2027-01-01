package me.bubblespark.tidilo.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.screens.changelog.ChangelogScreen
import me.bubblespark.tidilo.ui.screens.licenses.LicensesScreen
import me.bubblespark.tidilo.ui.screens.howto.HowToPage
import me.bubblespark.tidilo.ui.screens.howto.HowToPageScreen
import me.bubblespark.tidilo.ui.screens.howto.HowToScreen
import me.bubblespark.tidilo.ui.screens.howto.HowToTarget
import me.bubblespark.tidilo.ui.screens.discover.DiscoverScreen
import me.bubblespark.tidilo.ui.screens.discover.surfaceOf
import me.bubblespark.tidilo.ui.components.BackgroundPage
import me.bubblespark.tidilo.ui.components.BackgroundPlace
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.screens.importscreen.ImportViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.library.LocalDetailSeed
import me.bubblespark.tidilo.ui.screens.library.SearchScreen
import me.bubblespark.tidilo.ui.screens.library.TagSelectionScreen
import androidx.navigation.NavType
import androidx.navigation.navArgument
import me.bubblespark.tidilo.ui.screens.library.BookmarkAiReviewScreen
import me.bubblespark.tidilo.ui.screens.library.BookmarkDetailScreen
import me.bubblespark.tidilo.ui.screens.settings.SettingsScreen
import me.bubblespark.tidilo.data.backup.BackupRepository
import me.bubblespark.tidilo.data.keywordmodel.isKeywordModelRuntimeAvailable
import me.bubblespark.tidilo.ui.screens.settings.AiAnalysisScreen
import me.bubblespark.tidilo.ui.screens.settings.FeedbackScreen
import me.bubblespark.tidilo.ui.screens.settings.KeywordModelScreen
import me.bubblespark.tidilo.ui.screens.settings.BackupRestoreScreen
import androidx.lifecycle.compose.dropUnlessResumed
import me.bubblespark.tidilo.ui.screens.settings.SettingsDebugScreen
import me.bubblespark.tidilo.ui.screens.settings.GenerateContentRequestScreen

internal fun NavHostController.navigateTopLevel(destination: TopLevelDestination) =
    navigate(destination.route) {
        popUpTo(Screen.Discover.route) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }

private fun NavHostController.navigateIfCurrent(entry: NavBackStackEntry, route: String) {
    if (currentBackStackEntry == entry) {
        navigate(route) { launchSingleTop = true }
    }
}

private fun NavHostController.popBackStackIfCurrent(entry: NavBackStackEntry) {
    if (currentBackStackEntry == entry) {
        popBackStack()
    }
}

/**
 * Closes the guide and its page [entry] first. Otherwise they would come back with the saved Discover stack.
 * [prepare] runs only when the guide is really left, not on a second tap.
 */
private fun NavHostController.leaveGuide(entry: NavBackStackEntry, destination: TopLevelDestination, prepare: () -> Unit = {}) {
    if (currentBackStackEntry == entry) {
        prepare()
        popBackStack(Screen.HowTo.route, inclusive = true)
        navigateTopLevel(destination)
    }
}

@Composable
fun TidiloNavGraph(
    navController: NavHostController,
    importViewModel: ImportViewModel,
    modifier: Modifier = Modifier,
    libraryViewModel: LibraryViewModel = viewModel(),
    discoverScrollToTopTrigger: Int = 0,
    libraryScrollToTopTrigger: Int = 0,
    onOpenNavigation: () -> Unit = {},
    onOpenManualImport: () -> Unit = {},
    backupRepository: BackupRepository = BackupRepository.getInstance(LocalContext.current)
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val topLevelSlideOffsetPx = with(density) { 14.dp.roundToPx() }
    // Transition lambdas are not composable, so the specs are resolved here.
    val motion = MaterialTheme.motionScheme
    val screenSlideSpec = motion.defaultSpatialSpec<androidx.compose.ui.unit.IntOffset>()
    val screenFadeSpec = motion.defaultEffectsSpec<Float>()
    fun AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.isTopLevelSwitch(): Boolean =
        topLevelDestinationOf(initialState.destination.route) != null &&
            topLevelDestinationOf(targetState.destination.route) != null
    val reducedMotion = rememberReducedMotion()
    val plate = PlateNavTransitions(motion.defaultEffectsSpec(), reducedMotion)
    fun AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.isPlateSwitch(): Boolean =
        isPlateOpen() || isPlateReturn()
    // Back looks the same from the button and the gesture.
    fun AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.popEnter(): EnterTransition =
        if (isPlateSwitch()) {
            plate.enter
        } else if (isTopLevelSwitch()) {
            fadeIn(animationSpec = screenFadeSpec) + slideInVertically(animationSpec = screenSlideSpec) { topLevelSlideOffsetPx }
        } else {
            slideIntoContainer(
                towards = AnimatedContentTransitionScope.SlideDirection.End,
                animationSpec = screenSlideSpec
            )
        }
    fun AnimatedContentTransitionScope<androidx.navigation.NavBackStackEntry>.popExit(): ExitTransition =
        if (isPlateSwitch()) {
            plate.popExit
        } else if (isTopLevelSwitch()) {
            fadeOut(animationSpec = screenFadeSpec)
        } else {
            slideOutOfContainer(
                towards = AnimatedContentTransitionScope.SlideDirection.End,
                animationSpec = screenSlideSpec
            )
        }

    // The only collector, so a failure shows one Toast even while two screens share a transition.
    LaunchedEffect(libraryViewModel) {
        libraryViewModel.events.collect {
            Toast.makeText(context, R.string.common_save_failed, Toast.LENGTH_SHORT).show()
        }
    }
    val host: @Composable (Modifier) -> Unit = { hostModifier ->
        NavHost(
            navController = navController,
            startDestination = Screen.Discover.route,
            modifier = hostModifier,
            enterTransition = {
                if (isPlateSwitch()) {
                    plate.enter
                } else if (isTopLevelSwitch()) {
                    fadeIn(animationSpec = screenFadeSpec) + slideInVertically(animationSpec = screenSlideSpec) { topLevelSlideOffsetPx }
                } else {
                    val direction = if (targetState.id == navController.previousBackStackEntry?.id) {
                        AnimatedContentTransitionScope.SlideDirection.End
                    } else {
                        AnimatedContentTransitionScope.SlideDirection.Start
                    }
                    slideIntoContainer(
                        towards = direction,
                        animationSpec = screenSlideSpec
                    )
                }
            },
            exitTransition = {
                if (isPlateSwitch()) {
                    plate.exit
                } else if (isTopLevelSwitch()) {
                    fadeOut(animationSpec = screenFadeSpec)
                } else {
                    val direction = if (targetState.id == navController.previousBackStackEntry?.id) {
                        AnimatedContentTransitionScope.SlideDirection.End
                    } else {
                        AnimatedContentTransitionScope.SlideDirection.Start
                    }
                    slideOutOfContainer(
                        towards = direction,
                        animationSpec = screenSlideSpec
                    )
                }
            },
            popEnterTransition = { popEnter() },
            popExitTransition = { popExit() },
            predictivePopEnterTransition = { _ -> popEnter() },
            predictivePopExitTransition = { _ -> popExit() }
        ) {
            composable(Screen.Discover.route) { backStackEntry ->
                BackgroundPage(BackgroundPlace.DISCOVER)
                CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                    DiscoverScreen(
                        onOpenNavigation = onOpenNavigation,
                        onOpenBookmark = { bookmarkId, shelf ->
                            // Detail records the single DETAIL event with this surface.
                            navController.navigate(Screen.BookmarkDetail.createRoute(bookmarkId, surfaceOf(shelf))) { launchSingleTop = true }
                        },
                        onOpenEntity = { value ->
                            libraryViewModel.searchEntity(value)
                            navController.navigateTopLevel(TopLevelDestination.SEARCH)
                        },
                        onSaveUrl = onOpenManualImport,
                        onRetryImport = importViewModel::retryError,
                        scrollToTopTrigger = discoverScrollToTopTrigger,
                        onOpenKeywordModel = { navController.navigateIfCurrent(backStackEntry, Screen.KeywordModel.route) },
                        onOpenHowTo = { navController.navigateIfCurrent(backStackEntry, Screen.HowTo.route) },
                        onMoveFromBrowser = { navController.navigateIfCurrent(backStackEntry, Screen.BackupRestore.route) }
                    )
                }
            }
            composable(Screen.Library.route) {
                BackgroundPage(BackgroundPlace.LIBRARY)
                CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                    LibraryScreen(
                        viewModel = libraryViewModel,
                        onOpenNavigation = onOpenNavigation,
                        onOpenManualImport = onOpenManualImport,
                        onNavigateToDetail = { bookmarkId ->
                            navController.navigate(Screen.BookmarkDetail.createRoute(bookmarkId)) {
                                launchSingleTop = true
                            }
                        },
                        scrollToTopTrigger = libraryScrollToTopTrigger,
                        // Straight to RSS Settings; Back returns to Library (docs/library_navigation.md).
                        onOpenRssSettings = { navController.navigate(Screen.RssSettings.route) { launchSingleTop = true } }
                    )
                }
            }
            composable(Screen.Search.route) { backStackEntry ->
                BackgroundPage(BackgroundPlace.SEARCH)
                SearchScreen(
                    viewModel = libraryViewModel,
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                    onNavigateToTagSelection = {
                        navController.navigate(Screen.TagSelection.route)
                    },
                    onNavigateToDetail = { bookmarkId ->
                        navController.navigate(Screen.BookmarkDetail.createRoute(bookmarkId)) {
                            launchSingleTop = true
                        }
                    },
                    bottomContentPadding = HeaderDefaults.FloatingNavigationClearance
                )
            }
            composable(
                route = Screen.BookmarkDetail.route,
                arguments = listOf(
                    navArgument("bookmarkId") { type = NavType.StringType },
                    navArgument("surface") { type = NavType.IntType; defaultValue = EngagementSurface.DETAIL.code },
                    navArgument("from") { type = NavType.StringType; nullable = true }
                )
            ) { backStackEntry ->
                val bookmarkId = backStackEntry.arguments?.getString("bookmarkId").orEmpty()
                val openSurface = EngagementSurface.fromCode(backStackEntry.arguments?.getInt("surface") ?: EngagementSurface.DETAIL.code)
                    ?: EngagementSurface.DETAIL
                CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                    BookmarkDetailScreen(
                        bookmarkId = bookmarkId,
                        openSurface = openSurface,
                        openedFrom = backStackEntry.arguments?.getString("from"),
                        viewModel = libraryViewModel,
                        onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                        onNavigateToAiReview = { id ->
                            if (navController.currentBackStackEntry == backStackEntry) {
                                navController.navigate(Screen.BookmarkAiReview.createRoute(id)) { launchSingleTop = true }
                            }
                        },
                        onNavigateToAiSettings = dropUnlessResumed {
                            navController.navigate(Screen.AiAnalysis.route) { launchSingleTop = true }
                        },
                        onNavigateToRelated = { id ->
                            if (navController.currentBackStackEntry == backStackEntry) {
                                // A bookmark already in the stack returns to its Detail: two would hold two note drafts.
                                // The bare route matches it whatever surface it was opened with.
                                val returned = navController.popBackStack(Screen.BookmarkDetail.createRoute(id), inclusive = false)
                                // Not launchSingleTop: it would replace this Detail, and Back could not return to it.
                                if (!returned) {
                                    navController.navigate(Screen.BookmarkDetail.createRoute(id, EngagementSurface.DETAIL_RELATED, from = bookmarkId))
                                }
                            }
                        },
                        onCloseAll = {
                            if (navController.currentBackStackEntry == backStackEntry) {
                                while (navController.currentDestination?.route == Screen.BookmarkDetail.route && navController.popBackStack()) {}
                            }
                        }
                    )
                }
            }
            composable(
                route = Screen.BookmarkAiReview.route,
                arguments = listOf(
                    navArgument("bookmarkId") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val bookmarkId = backStackEntry.arguments?.getString("bookmarkId").orEmpty()
                BookmarkAiReviewScreen(
                    bookmarkId = bookmarkId,
                    viewModel = libraryViewModel,
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) }
                )
            }
            composable(Screen.Settings.route) { backStackEntry ->
                SettingsScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                    onNavigateToAiAnalysis = { navController.navigateIfCurrent(backStackEntry, Screen.AiAnalysis.route) },
                    onNavigateToPrivateContent = { navController.navigateIfCurrent(backStackEntry, Screen.PrivateContent.route) },
                    onNavigateToRss = { navController.navigateIfCurrent(backStackEntry, Screen.RssSettings.route) },
                    onNavigateToKeywords = { navController.navigateIfCurrent(backStackEntry, Screen.Keywords.route) },
                    onNavigateToBackground = { navController.navigateIfCurrent(backStackEntry, Screen.BackgroundSettings.route) },
                    onNavigateToStorage = { navController.navigateIfCurrent(backStackEntry, Screen.Storage.route) },
                    onNavigateToBackup = { navController.navigateIfCurrent(backStackEntry, Screen.BackupRestore.route) },
                    onNavigateToChangelog = { navController.navigateIfCurrent(backStackEntry, Screen.Changelog.route) },
                    onNavigateToFeedback = { navController.navigateIfCurrent(backStackEntry, Screen.Feedback.route) },
                    onNavigateToLicenses = { navController.navigateIfCurrent(backStackEntry, Screen.Licenses.route) },
                    onNavigateToDebug = { navController.navigateIfCurrent(backStackEntry, Screen.SettingsDebug.route) }
                )
            }
            composable(Screen.AiAnalysis.route) { backStackEntry ->
                AiAnalysisScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                    onNavigateToGenerateContentRequest = dropUnlessResumed {
                        navController.navigate(Screen.GenerateContentRequest.route) { launchSingleTop = true }
                    },
                    onNavigateToKeywordModel = if (isKeywordModelRuntimeAvailable()) {
                        { navController.navigateIfCurrent(backStackEntry, Screen.KeywordModel.route) }
                    } else null
                )
            }
            composable(Screen.KeywordModel.route) { backStackEntry ->
                KeywordModelScreen(onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) })
            }
            composable(Screen.RssSettings.route) { backStackEntry ->
                me.bubblespark.tidilo.ui.screens.settings.RssSettingsScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) }
                )
            }
            composable(Screen.BackgroundSettings.route) { backStackEntry ->
                me.bubblespark.tidilo.ui.screens.settings.BackgroundSettingsScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) }
                )
            }
            composable(Screen.Keywords.route) { backStackEntry ->
                CompositionLocalProvider(LocalNavAnimatedScope provides this) {
                    me.bubblespark.tidilo.ui.screens.settings.KeywordsScreen(
                        onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) }
                    )
                }
            }
            composable(Screen.Storage.route) { backStackEntry ->
                me.bubblespark.tidilo.ui.screens.settings.StorageScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                    onNavigateToKeywordModel = { navController.navigateIfCurrent(backStackEntry, Screen.KeywordModel.route) }
                )
            }
            composable(Screen.BackupRestore.route) { backStackEntry ->
                BackupRestoreScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                    onOpenRssSettings = { navController.navigateIfCurrent(backStackEntry, Screen.RssSettings.route) },
                    repository = backupRepository
                )
            }
            composable(Screen.Changelog.route) { backStackEntry ->
                ChangelogScreen(onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) })
            }
            composable(Screen.Feedback.route) { backStackEntry ->
                FeedbackScreen(onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) })
            }
            composable(Screen.Licenses.route) { backStackEntry ->
                LicensesScreen(onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) })
            }
            composable(Screen.HowTo.route) { backStackEntry ->
                HowToScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                    onOpen = { page -> navController.navigateIfCurrent(backStackEntry, Screen.HowToFeature.createRoute(page)) }
                )
            }
            composable(
                Screen.HowToFeature.route,
                arguments = listOf(navArgument("page") { type = NavType.StringType })
            ) { backStackEntry ->
                val name = backStackEntry.arguments?.getString("page")
                val page = HowToPage.entries.firstOrNull { it.name == name }
                if (page == null) {
                    // A restored stack can name a page that this version no longer has.
                    LaunchedEffect(backStackEntry) { navController.popBackStackIfCurrent(backStackEntry) }
                    return@composable
                }
                HowToPageScreen(
                    page = page,
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                    onOpen = { target ->
                        when (target) {
                            HowToTarget.DISCOVER -> navController.leaveGuide(backStackEntry, TopLevelDestination.DISCOVER)
                            HowToTarget.SEARCH ->
                                navController.leaveGuide(backStackEntry, TopLevelDestination.SEARCH, libraryViewModel::triggerSearchFocus)
                            HowToTarget.LIBRARY -> navController.leaveGuide(backStackEntry, TopLevelDestination.LIBRARY)
                            HowToTarget.RSS -> navController.navigateIfCurrent(backStackEntry, Screen.RssSettings.route)
                            HowToTarget.PRIVATE -> navController.navigateIfCurrent(backStackEntry, Screen.PrivateContent.route)
                            HowToTarget.BACKUP -> navController.navigateIfCurrent(backStackEntry, Screen.BackupRestore.route)
                            HowToTarget.KEYWORD_MODEL -> navController.navigateIfCurrent(backStackEntry, Screen.KeywordModel.route)
                            HowToTarget.AI -> navController.navigateIfCurrent(backStackEntry, Screen.AiAnalysis.route)
                        }
                    }
                )
            }
            composable(Screen.PrivateContent.route) { backStackEntry ->
                me.bubblespark.tidilo.ui.screens.settings.PrivateSettingsScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) }
                )
            }
            composable(Screen.SettingsDebug.route) { backStackEntry ->
                SettingsDebugScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) }
                )
            }
            composable(Screen.GenerateContentRequest.route) { backStackEntry ->
                GenerateContentRequestScreen(
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) }
                )
            }
            composable(Screen.TagSelection.route) { backStackEntry ->
                TagSelectionScreen(
                    viewModel = libraryViewModel,
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) }
                )
            }
            composable(Screen.Notifications.route) { backStackEntry ->
                me.bubblespark.tidilo.ui.screens.notifications.NotificationScreen(
                    viewModel = importViewModel,
                    onNavigateBack = { navController.popBackStackIfCurrent(backStackEntry) },
                    onNavigateToDetail = { bookmarkId ->
                        navController.navigate(Screen.BookmarkDetail.createRoute(bookmarkId)) {
                            launchSingleTop = true
                        }
                    },
                    onOpenKeywordModel = { navController.navigateIfCurrent(backStackEntry, Screen.KeywordModel.route) }
                )
            }
            composable(Screen.Trash.route) {
                me.bubblespark.tidilo.ui.screens.trash.TrashScreen(
                    onNavigateBack = dropUnlessResumed { navController.popBackStack() }
                )
            }
        }
    }
    // Cards hand their bookmark to the Detail they open (DetailSeed).
    CompositionLocalProvider(LocalDetailSeed provides libraryViewModel.detailSeed) {
        PlateTransitionLayout(modifier, reducedMotion, content = host)
    }
}
