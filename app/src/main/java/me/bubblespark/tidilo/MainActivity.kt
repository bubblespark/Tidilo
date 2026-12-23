package me.bubblespark.tidilo

import android.content.Intent
import androidx.compose.runtime.computedStateOf
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.data.ImportOutcome
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.BackgroundMotionClock
import me.bubblespark.tidilo.ui.components.BackgroundMotionEffect
import me.bubblespark.tidilo.ui.components.BackgroundPlace
import me.bubblespark.tidilo.ui.components.BackgroundPresence
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.LocalBackgroundPresence
import me.bubblespark.tidilo.ui.components.TidiloBackground
import me.bubblespark.tidilo.ui.components.rememberPowerSaveMode
import me.bubblespark.tidilo.ui.components.wakesBackground
import me.bubblespark.tidilo.ui.navigation.Screen
import me.bubblespark.tidilo.ui.navigation.LibraryNavigationRail
import me.bubblespark.tidilo.ui.navigation.TidiloFloatingNavigation
import me.bubblespark.tidilo.ui.navigation.TopLevelDestination
import me.bubblespark.tidilo.ui.navigation.navigateTopLevel
import me.bubblespark.tidilo.ui.navigation.normalizeNotificationDestination
import me.bubblespark.tidilo.ui.navigation.topLevelDestinationOf
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion
import me.bubblespark.tidilo.ui.screens.importscreen.ImportUrlDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.WideNavigationRailValue
import androidx.compose.material3.rememberWideNavigationRailState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import me.bubblespark.tidilo.data.backup.BackupRepository
import me.bubblespark.tidilo.data.backup.BackupState
import me.bubblespark.tidilo.data.changelog.WhatsNewNotice
import me.bubblespark.tidilo.ui.navigation.TidiloNavGraph
import me.bubblespark.tidilo.ui.screens.changelog.WhatsNewSheet
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.importscreen.ImportViewModel
import me.bubblespark.tidilo.ui.screens.settings.InterruptedBackupDialog
import me.bubblespark.tidilo.ui.theme.TidiloTheme

import android.content.res.Configuration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import me.bubblespark.tidilo.config.AppLanguage

class MainActivity : ComponentActivity() {
    private val notificationDestination = mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val destination = notificationRoute(intent) ?: return
        setIntent(intent)
        notificationDestination.value = destination
    }

    private fun notificationRoute(intent: Intent?): String? =
        normalizeNotificationDestination(intent?.getStringExtra(NotificationCoordinator.EXTRA_DESTINATION))

    override fun attachBaseContext(newBase: android.content.Context) {
        val prefs = newBase.getSharedPreferences("tidilo_app_config_prefs", android.content.Context.MODE_PRIVATE)
        val langCode = prefs.getString("app_language", AppLanguage.ENGLISH.code) ?: AppLanguage.ENGLISH.code
        val locale = Locale.forLanguageTag(langCode)
        val config = Configuration(newBase.resources.configuration).apply {
            setLocale(locale)
            setLayoutDirection(locale)
        }
        val localizedContext = newBase.createConfigurationContext(config)
        super.attachBaseContext(localizedContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Enable Edge-to-Edge display recommended for Android 15+
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        notificationDestination.value = notificationRoute(intent)

        // Ensure Activity resources are initialized with the configured language
        val initialLang = AppConfig.currentLanguage.value
        val initialLocale = Locale.forLanguageTag(initialLang.code)
        val initialConfig = Configuration(resources.configuration).apply {
            setLocale(initialLocale)
            setLayoutDirection(initialLocale)
        }
        @Suppress("DEPRECATION")
        resources.updateConfiguration(initialConfig, resources.displayMetrics)

        setContent {
            val currentLanguage by AppConfig.currentLanguage.collectAsStateWithLifecycle()
            val locale = remember(currentLanguage) { Locale.forLanguageTag(currentLanguage.code) }
            val configuration = LocalConfiguration.current
            val updatedConfig = remember(currentLanguage, configuration) {
                Configuration(configuration).apply {
                    setLocale(locale)
                    setLayoutDirection(locale)
                }
            }
            val context = LocalContext.current
            val localizedContext = remember(currentLanguage, context, updatedConfig) {
                context.createConfigurationContext(updatedConfig)
            }

            // Keep Activity resources and Application resources synchronized so that
            // Dialogs and Popups (which create new Windows) load the correct localized strings
            SideEffect {
                @Suppress("DEPRECATION")
                resources.updateConfiguration(updatedConfig, resources.displayMetrics)
                @Suppress("DEPRECATION")
                applicationContext.resources.updateConfiguration(updatedConfig, applicationContext.resources.displayMetrics)
            }

            CompositionLocalProvider(
                LocalConfiguration provides updatedConfig,
                LocalContext provides localizedContext,
                LocalActivityResultRegistryOwner provides this@MainActivity
            ) {
                val selectedTheme by AppConfig.currentTheme.collectAsStateWithLifecycle()
                val blurEnabled by AppConfig.overlayBlurEnabled.collectAsStateWithLifecycle()
                TidiloTheme(theme = selectedTheme, blurEnabled = blurEnabled) {
                    TidiloApp(notificationRoute = notificationDestination.value, onNotificationConsumed = {
                        notificationDestination.value = null
                        intent.removeExtra(NotificationCoordinator.EXTRA_DESTINATION)
                    })
                }
            }
        }
    }
}

private val INTERRUPTED_NOTICE_ROUTES = setOf(Screen.Discover.route, Screen.Library.route, Screen.BackupRestore.route)

/** Shows the startup notice only on a settled home or Backup & restore route without competing startup UI. */
internal fun shouldShowInterruptedBackupNotice(
    state: BackupState,
    currentRoute: String?,
    settledRoute: String?,
    notificationRoute: String?,
    pendingSharedUrl: Boolean,
    manualImportOpen: Boolean,
    navigationRailOpen: Boolean
): Boolean =
    state is BackupState.Interrupted && isStartupNoticeAllowed(
        INTERRUPTED_NOTICE_ROUTES, currentRoute, settledRoute, notificationRoute,
        pendingSharedUrl, manualImportOpen, navigationRailOpen
    )

/** The app rests on one of [routes] and no other startup UI competes for the screen. */
private fun isStartupNoticeAllowed(
    routes: Set<String>,
    currentRoute: String?,
    settledRoute: String?,
    notificationRoute: String?,
    pendingSharedUrl: Boolean,
    manualImportOpen: Boolean,
    navigationRailOpen: Boolean
): Boolean =
    currentRoute != null &&
        currentRoute == settledRoute &&
        currentRoute in routes &&
        notificationRoute == null &&
        !pendingSharedUrl &&
        !manualImportOpen &&
        !navigationRailOpen

private val WHATS_NEW_ROUTES = setOf(Screen.Discover.route, Screen.Library.route)
private val ERROR_NOTIFICATION_ROUTES = setOf(Screen.Notifications.route, Screen.RssSettings.route)

/** [SKIP] leaves What's New for a later launch, so it never interrupts a user who is dealing with an error. */
internal enum class WhatsNewGate { WAIT, SHOW, SKIP }

internal fun whatsNewGate(
    backupState: BackupState,
    currentRoute: String?,
    settledRoute: String?,
    notificationRoute: String?,
    pendingSharedUrl: Boolean,
    manualImportOpen: Boolean,
    navigationRailOpen: Boolean
): WhatsNewGate = when {
    backupState is BackupState.Interrupted ||
        normalizeNotificationDestination(notificationRoute) in ERROR_NOTIFICATION_ROUTES -> WhatsNewGate.SKIP
    backupState == BackupState.Idle && isStartupNoticeAllowed(
        WHATS_NEW_ROUTES, currentRoute, settledRoute, notificationRoute,
        pendingSharedUrl, manualImportOpen, navigationRailOpen
    ) -> WhatsNewGate.SHOW
    else -> WhatsNewGate.WAIT
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TidiloApp(
    modifier: Modifier = Modifier,
    sharedUrl: String? = null,
    importViewModel: ImportViewModel = viewModel(),
    libraryViewModel: LibraryViewModel = viewModel(),
    notificationRoute: String? = null,
    onNotificationConsumed: () -> Unit = {},
    backupRepository: BackupRepository = BackupRepository.getInstance(LocalContext.current),
    whatsNew: WhatsNewNotice = WhatsNewNotice.getInstance(LocalContext.current)
) {
    val navController = rememberNavController()
    val railState = rememberWideNavigationRailState()
    val navigationScope = rememberCoroutineScope()
    var showManualImport by rememberSaveable { mutableStateOf(false) }
    var discoverScrollToTopTrigger by rememberSaveable { mutableIntStateOf(0) }
    var libraryScrollToTopTrigger by rememberSaveable { mutableIntStateOf(0) }
    val manualImportState by importViewModel.manualImportState.collectAsStateWithLifecycle()
    val backupState by backupRepository.state.collectAsStateWithLifecycle()
    var notificationDeferred by rememberSaveable { mutableStateOf(false) }
    var consumedSharedUrl by rememberSaveable { mutableStateOf<String?>(null) }
    fun openDestination(route: String) {
        navigationScope.launch {
            railState.collapse()
            val current = navController.currentDestination?.route
            if (topLevelDestinationOf(current) != null) {
                navController.navigate(route) { launchSingleTop = true }
            }
        }
    }
    val currentLanguage by AppConfig.currentLanguage.collectAsStateWithLifecycle()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val topLevel = topLevelDestinationOf(currentRoute)
    val isTopLevelChromeRoute = topLevel != null
    val isRailRoute = currentRoute == null || topLevel == TopLevelDestination.DISCOVER || topLevel == TopLevelDestination.LIBRARY
    val imeVisible = WindowInsets.isImeVisible
    val backupHoldsScreen = currentRoute == Screen.BackupRestore.route && backupState.holdsScreen

    LaunchedEffect(notificationRoute, manualImportState, backupHoldsScreen, notificationDeferred, currentRoute) {
        if (notificationRoute != null) {
            // The graph is set by the subcomposed NavHost; wait for its first entry before navigating.
            if (currentRoute == null) return@LaunchedEffect
            if (manualImportState != null || backupHoldsScreen) {
                notificationDeferred = true
                return@LaunchedEffect
            }
            val current = navController.currentDestination?.route
            val readyForNotification = topLevelDestinationOf(current) != null
            if (notificationDeferred && !readyForNotification) {
                return@LaunchedEffect
            }
            showManualImport = false
            normalizeNotificationDestination(notificationRoute)?.let { destination -> navController.navigate(destination) {
                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
            } }
            notificationDeferred = false
            onNotificationConsumed()
        }
    }

    // Consume the optional foreground share once across recreation; the share receiver remains independent.
    LaunchedEffect(sharedUrl, manualImportState) {
        if (manualImportState == null && !sharedUrl.isNullOrBlank() && sharedUrl != consumedSharedUrl) {
            consumedSharedUrl = sharedUrl
            importViewModel.importUrl(sharedUrl)
            navController.navigateTopLevel(TopLevelDestination.LIBRARY)
        }
    }

    val filterMode by libraryViewModel.filterMode.collectAsStateWithLifecycle()
    val selectedDomainFilter by libraryViewModel.selectedDomainFilter.collectAsStateWithLifecycle()
    val selectedRssFeedFilter by libraryViewModel.selectedRssFeedFilter.collectAsStateWithLifecycle()
    val selectedCollectionId by libraryViewModel.selectedCollectionId.collectAsStateWithLifecycle()

    val librarySelection = libraryViewModel.selection.state.collectAsStateWithLifecycle()
    val searchSelection = libraryViewModel.searchSelection.state.collectAsStateWithLifecycle()
    val selecting by remember(librarySelection, searchSelection) {
        computedStateOf { librarySelection.value != null || searchSelection.value != null }
    }
    // The route is null while the activity is recreated, which must not end a selection.
    SideEffect(currentRoute) {
        if (currentRoute != null && currentRoute != Screen.Library.route) libraryViewModel.selection.leave()
        if (currentRoute != null && currentRoute != Screen.Search.route) libraryViewModel.searchSelection.leave()
    }

    // Scroll visibility drives the floating navigation only.
    var isBarsVisible by remember { mutableStateOf(true) }
    // Restore chrome on navigation and filter changes.
    LaunchedEffect(currentRoute, filterMode, selectedDomainFilter, selectedRssFeedFilter?.id) {
        isBarsVisible = true
        if (currentRoute != null && !isRailRoute) railState.collapse()
    }

    // Scroll linking: Trigger only when content is actually scrolled (prevents false triggers on short screens)
    val nestedScrollConnection = remember(isTopLevelChromeRoute, currentRoute, filterMode, selectedDomainFilter, selectedRssFeedFilter?.id) {
        object : NestedScrollConnection {
            private var accumulatedScroll = 0f
            private val hideThreshold = 30f // Threshold for downward scroll to hide
            private val showThreshold = 20f // Threshold for upward scroll to show

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!isTopLevelChromeRoute) return Offset.Zero

                val delta = consumed.y
                if (delta < 0f) {
                    // Content scrolled down (finger swiped up)
                    if (accumulatedScroll > 0f) accumulatedScroll = 0f
                    accumulatedScroll += delta
                    if (accumulatedScroll < -hideThreshold) {
                        isBarsVisible = false
                        accumulatedScroll = 0f
                    }
                } else if (delta > 0f) {
                    // Content scrolled up (finger swiped down)
                    if (accumulatedScroll < 0f) accumulatedScroll = 0f
                    accumulatedScroll += delta
                    if (accumulatedScroll > showThreshold) {
                        isBarsVisible = true
                        accumulatedScroll = 0f
                    }
                } else if (available.y > showThreshold) {
                    // Restore visibility reliably upon overscroll pull-down at top
                    isBarsVisible = true
                    accumulatedScroll = 0f
                }
                return Offset.Zero
            }
        }
    }

    val ambientLightingState = remember { AmbientLightingState() }
    val isLibraryDrillDown = when (filterMode) {
        me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode.COLLECTION -> selectedCollectionId != null
        me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode.RSS -> selectedRssFeedFilter != null
        me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode.DOMAIN -> selectedDomainFilter != null
        me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode.NEWEST_FIRST -> false
    }
    val backgroundMotion by AppConfig.backgroundMotion.collectAsStateWithLifecycle()
    val backgroundPalette by AppConfig.backgroundPalette.collectAsStateWithLifecycle()
    val backgroundPlace = when (topLevel) {
        TopLevelDestination.DISCOVER -> BackgroundPlace.DISCOVER
        TopLevelDestination.LIBRARY -> BackgroundPlace.LIBRARY
        TopLevelDestination.SEARCH -> BackgroundPlace.SEARCH
        null -> null
    }
    // The light each page may show: Discover's centered shelf, a Library drill-down, and, for a moving
    // background, the centered card of the views that have no light otherwise.
    val lightOwners = remember(isLibraryDrillDown, backgroundMotion) {
        buildMap {
            put(BackgroundPlace.DISCOVER, AmbientLightingState.DISCOVER_OWNER)
            if (isLibraryDrillDown) put(BackgroundPlace.LIBRARY, AmbientLightingState.LIBRARY_DRILLDOWN_OWNER)
            if (backgroundMotion != BackgroundMotion.NONE) {
                if (!isLibraryDrillDown) put(BackgroundPlace.LIBRARY, AmbientLightingState.LIBRARY_ROOT_OWNER)
                put(BackgroundPlace.SEARCH, AmbientLightingState.SEARCH_OWNER)
            }
        }
    }
    val backgroundClock = remember { BackgroundMotionClock() }
    val backgroundPresence = remember { BackgroundPresence() }
    if (backgroundMotion != BackgroundMotion.NONE) {
        val powerSaving = rememberPowerSaveMode()
        val reducedMotion = rememberReducedMotion()
        BackgroundMotionEffect(
            clock = backgroundClock,
            enabled = backgroundPlace != null && !powerSaving && !reducedMotion,
            wakeKey = backgroundPlace
        )
    }

    CompositionLocalProvider(
        LocalAmbientLighting provides ambientLightingState,
        LocalBackgroundPresence provides backgroundPresence
    ) {
        Scaffold(
            modifier = modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            contentWindowInsets = WindowInsets(0, 0, 0, 0)
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .nestedScroll(nestedScrollConnection)
                    .then(if (backgroundMotion == BackgroundMotion.NONE) Modifier else Modifier.wakesBackground(backgroundClock))
            ) {
                // Stationary centralized background layer
                TidiloBackground(
                    modifier = Modifier.fillMaxSize(),
                    lightOwners = lightOwners,
                    motion = backgroundMotion,
                    palette = backgroundPalette,
                    place = backgroundPlace,
                    clock = backgroundClock
                )

                // Full-screen content layer extending edge-to-edge
                TidiloNavGraph(
                    navController = navController,
                    importViewModel = importViewModel,
                    libraryViewModel = libraryViewModel,
                    modifier = Modifier.fillMaxSize(),
                    discoverScrollToTopTrigger = discoverScrollToTopTrigger,
                    libraryScrollToTopTrigger = libraryScrollToTopTrigger,
                    onOpenNavigation = { navigationScope.launch {
                        androidx.compose.runtime.withFrameNanos { }
                        railState.expand()
                    } },
                    onOpenManualImport = { showManualImport = true },
                    backupRepository = backupRepository
                )

                if (topLevel != null) {
                    TidiloFloatingNavigation(
                        selected = topLevel,
                        visible = isBarsVisible && !selecting && !imeVisible && railState.targetValue != WideNavigationRailValue.Expanded,
                        onSelect = { destination ->
                            if (destination == TopLevelDestination.SEARCH) {
                                libraryViewModel.triggerSearchFocus()
                            }
                            if (destination == topLevel) {
                                when (destination) {
                                    TopLevelDestination.DISCOVER -> discoverScrollToTopTrigger++
                                    TopLevelDestination.LIBRARY -> libraryScrollToTopTrigger++
                                    TopLevelDestination.SEARCH -> Unit
                                }
                            } else {
                                navController.navigateTopLevel(destination)
                            }
                        },
                        onSave = { showManualImport = true },
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }

                if (isRailRoute) {
                    LibraryNavigationRail(railState,
                        onNotifications = { openDestination(Screen.Notifications.route) },
                        onSettings = { openDestination(Screen.Settings.route) },
                        onTrash = { openDestination(Screen.Trash.route) },
                        onHowTo = { openDestination(Screen.HowTo.route) })
                }

            }
        }

        val manualImportOpen = isTopLevelChromeRoute && (showManualImport || manualImportState != null)
        if (manualImportOpen) ImportUrlDialog(
            state = manualImportState,
            onDismiss = { if (importViewModel.dismissManualImport()) showManualImport = false },
            onConfirm = importViewModel::submitManualImport,
            onRetry = importViewModel::retryManualImport,
            onOpenSaved = {
                val bookmarkId = when (val result = importViewModel.consumeManualImportResult()) {
                    is ImportOutcome.BookmarkSaved -> result.bookmarkId
                    is ImportOutcome.SavedDuplicate -> result.bookmarkId
                    else -> null
                }
                if (bookmarkId != null) {
                    if (notificationRoute != null) notificationDeferred = true
                    showManualImport = false
                    navController.navigate(Screen.BookmarkDetail.createRoute(bookmarkId)) { launchSingleTop = true }
                }
            }
        )

        val pendingSharedUrl = !sharedUrl.isNullOrBlank() && sharedUrl != consumedSharedUrl
        val navigationRailOpen = isRailRoute &&
            (railState.currentValue == WideNavigationRailValue.Expanded || railState.targetValue == WideNavigationRailValue.Expanded)
        val interruptedBackup = (backupState as? BackupState.Interrupted)?.takeIf {
            shouldShowInterruptedBackupNotice(
                state = it,
                currentRoute = currentRoute,
                settledRoute = navController.currentDestination?.route,
                notificationRoute = notificationRoute,
                pendingSharedUrl = pendingSharedUrl,
                manualImportOpen = manualImportOpen,
                navigationRailOpen = navigationRailOpen
            )
        }
        var seenInterruptedBackup by remember { mutableStateOf<BackupState.Interrupted?>(null) }
        LaunchedEffect(interruptedBackup, backupState) {
            if (interruptedBackup == null && seenInterruptedBackup != null) {
                if (backupState == seenInterruptedBackup) backupRepository.close()
                seenInterruptedBackup = null
            }
        }
        if (interruptedBackup != null) {
            val dismissInterrupted = {
                backupRepository.onResultShown()
                backupRepository.close()
            }
            InterruptedBackupDialog(
                state = interruptedBackup,
                onShown = {
                    seenInterruptedBackup = interruptedBackup
                    backupRepository.onResultShown()
                },
                onClose = dismissInterrupted,
                onOpenBackupRestore = if (currentRoute == Screen.BackupRestore.route) {
                    null
                } else {
                    {
                        dismissInterrupted()
                        navController.navigate(Screen.BackupRestore.route) { launchSingleTop = true }
                    }
                }
            )
        }

        val whatsNewRelease by whatsNew.release.collectAsStateWithLifecycle()
        val gate = whatsNewGate(
            backupState = backupState,
            currentRoute = currentRoute,
            settledRoute = navController.currentDestination?.route,
            notificationRoute = notificationRoute,
            pendingSharedUrl = pendingSharedUrl,
            manualImportOpen = manualImportOpen,
            navigationRailOpen = navigationRailOpen
        )
        LaunchedEffect(whatsNew, gate) {
            if (gate == WhatsNewGate.SKIP) whatsNew.skipThisLaunch()
        }
        LaunchedEffect(whatsNew, backupRepository, currentLanguage) {
            // The interrupted notice comes first, and its marker is read in the background.
            backupRepository.awaitStartupCheck()
            if (backupRepository.state.value is BackupState.Interrupted) whatsNew.skipThisLaunch()
            else whatsNew.load(currentLanguage)
        }
        whatsNewRelease?.takeIf { gate == WhatsNewGate.SHOW }?.let {
            WhatsNewSheet(
                release = it,
                onClosed = whatsNew::markSeen,
                onOpenHistory = { navController.navigate(Screen.Changelog.route) { launchSingleTop = true } }
            )
        }

    }
}
