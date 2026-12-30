# Directory Structure & Module Responsibilities

This document defines the physical directory layout of the Tidilo codebase, package responsibilities, and component placement rules.

## 1. Directory Layout

```
app/src/main/java/me/bubblespark/tidilo/
├── MainActivity.kt                      # Main host Activity, Edge-to-Edge setup, TidiloBackground & scrim
├── ShareReceiverActivity.kt             # Saves pages shared from other apps (ACTION_SEND) and shows the result over them
├── TidiloApplication.kt                 # Application singleton instance provider
│
├── config/                              # Global preferences, theme & AI mode settings
│   ├── AiAnalysisMode.kt / AiAnalysisPreference.kt
│   └── AppConfig.kt / AppTheme.kt / BackgroundStyle.kt
│
├── data/                                # Data layer, repositories & local persistence
│   ├── AiCoreAvailability.kt / AiCoreStatusStore.kt / AiCoreUsageRepository.kt
│   ├── BodyLead.kt / BookmarkListFilter.kt / BookmarkRepository.kt  # Bookmark CRUD, query recovery, detail persistence, Trash lifecycle
│   ├── BookmarkSource.kt / CollectionCounts.kt / CollectionPolicy.kt / CollectionRepository.kt / CollectionSort.kt
│   ├── CacheStorageRepository.kt        # Physical cache measurement and binary-unit formatting
│   ├── DomainIconManager.kt / DomainIconResolver.kt / OgImageManager.kt / OgImageFetchCoordinator.kt
│   ├── DomainPolicyManager.kt / DomainPolicyStore.kt
│   ├── ImportOutcome.kt / ImportRepository.kt / ImportTask.kt / ImportNotificationMessages.kt / ImportTaskErrorMessages.kt
│   ├── EntityCandidateExtractor.kt / EntityCandidateStore.kt / EntityMergeRepository.kt / EntityMergeSuggestions.kt / EntitySkeletonKey.kt / EntityTagPolicy.kt / PageTags.kt / VocabularyHealth.kt
│   ├── RelatedScoring.kt                # Keyword weights and card selection for related bookmarks
│   ├── TaggingSessionRepository.kt / SessionVocabulary.kt / TaggingSkipStore.kt  # Tagging Session eligibility, page-matched vocabulary, skips, and Accept
│   ├── Taxonomy.kt / TextSegmenter.kt
│   ├── backup/                          # BackupRepository (run states), BackupSnapshotWriter (file content), BackupFileReader (file checks), BackupRestorer (restore), AndroidBackupStorage, BrowserBookmarkTransfer
│   ├── browserimport/                   # BrowserBookmarkParser (browser export files), BrowserBookmarkRules (collection names, dates), BrowserBookmarkAdder (adding to the library), BookmarkEnricher/Worker/Scheduler (filling in page details)
│   ├── cache/                           # MediaCacheStore, OgImageStore, DomainIconStore, MediaColorPalette
│   ├── changelog/                       # Changelog (bundled changelog parsing), WhatsNewNotice (whether an update still has to be shown)
│   ├── db/                              # AppDatabase, DAOs (Backup/Bookmark/BookmarkSelection/Collection/Discover/DomainPolicy/Engagement/EntityCandidate/EntityMerge/Import*/KeywordTagging/RelatedBookmark/Rss*/TaggingSession/Trash), Entities, BookmarkQueries, Migrations
│   ├── debug/                           # CrashLogManager
│   ├── discover/                        # DiscoverCodes, DiscoverRepository, engine/ (DiscoverEngine, DiscoverInput, InterestScoring, ShelfRules)
│   ├── engagement/                      # EngagementCodes
│   ├── keywordmodel/                    # KeywordModelRuntime (whether this process can use ONNX Runtime, opening it), KeywordModel (the list of models), KeywordModelStore (models on the phone, their state, the switch), KeywordModelDownload (the download job), KeywordModelNotice (the notices of a new model and of a decision), KeywordTagger (runs the model), KeywordTaggingJob (tags waiting bookmarks in the background), KeywordRuns (the run over existing bookmarks and its card), KeywordTitle (title without the site's ending), KeywordTokenizer (text to pieces), KeywordMarks (output to marks), KeywordNames (marks to names)
│   ├── licenses/                        # Licenses (the entries of the Licenses page, their texts in the assets)
│   ├── maintenance/                     # RetentionPolicy, LibraryMaintenanceRepository, Scheduler, Worker
│   ├── notifications/                   # NotificationCoordinator, NotificationErrorDetail, NotificationPermissionPolicy, RssNotificationRunPolicy
│   └── rss/                             # RssRepository, RssIngestionStore, RssFeedFetcher, RssFetchWorker, RssHttpClient, RssPolicy, RssPreferences, RssScheduler, OpmlRepository, OpmlWriter
│
├── parser/                              # HTML/RSS extraction & standard metadata classification
│   ├── ArticleNetwork.kt / DirectArticleNetwork.kt  # Request-scoped HTML transport port & Android HttpEngine client
│   ├── RssFeedParser.kt / OpmlParser.kt # RSS2/Atom/RDF & OPML XML parsing
│   ├── StandardBookmarkClassifier.kt    # Schema.org JSON-LD / Open Graph taxonomy classification
│   ├── PageMetadata.kt                  # Shared non-destructive page reads and parsed JSON-LD blocks
│   ├── WebArticleExtractor.kt           # Single-pass acquisition, preparation, classification, page tags
│   ├── WebPageInspector.kt              # Debug Web Parser inspection over the extractor's fetch
│   └── WebPageData.kt / WebPageParser.kt
│
├── service/                             # Foundation model integration & AI pipelines
│   ├── EntityMergeChoice.kt             # Closed-choice AI prompt for entity merge suggestions
│   ├── GeminiTaggingService.kt          # Detail AI review: page, inference, proposal
│   ├── TaggingSessionModel.kt           # Tagging Session client, retries, error outcomes
│   └── TaggingSessionPrompt.kt          # Prompt and response parsing shared by both
│
└── ui/                                  # Presentation layer (100% Jetpack Compose)
    ├── components/                      # Shared scaffolds, surfaces, headers, chips, watermarks, blur & image state
    │   ├── TidiloScreenScaffold.kt / TidiloFrostedHeader.kt / FrostedHeaderContainer.kt / HeaderDefaults.kt / StatusBarScrim.kt
    │   ├── TidiloSurface.kt / TidiloBackground.kt / AnimatedBackground.kt / BackgroundShaders.kt / BackgroundMotionClock.kt / BackgroundPresence.kt / CenteredCardLight.kt / ScreenBackdrop.kt / AmbientLighting.kt
    │   ├── TidiloChip.kt / TidiloIconButton.kt / TidiloAlertDialog.kt / TidiloDropdownMenu.kt / TidiloModalBottomSheet.kt / ClosingSheetController.kt / SelectionPanel.kt
    │   ├── AiCoreStatusText.kt / TagProposal.kt  # AICore status text; keyword chips and classification rows of Tagging Sessions and Detail AI review
    │   ├── KeywordRunCard.kt               # Card for existing bookmarks, on Discover and the Keyword model screen
    │   ├── ChromeBlurBackground.kt / OverlayBlurBackground.kt / OverlayBlurHost.kt / NativeOverlayModifier.kt / ScreenInsets.kt
    │   ├── PlateCarousel.kt                # Plate card row with width fit, end-edge depth, and page dots
    │   └── CacheVisualSource.kt / DomainWatermark.kt / DomainIconState.kt / FeedIconState.kt / OgImageState.kt
    │
    ├── navigation/                      # Root navigation graph, floating toolbar, hero transitions & Library rail shell
    │   ├── LibraryNavigationRail.kt / PlateTransition.kt / Screen.kt / TidiloFloatingNavigation.kt / TidiloNavGraph.kt / TopLevelDestination.kt
    │
    ├── screens/                         # Feature screens and ViewModels
    │   ├── changelog/                   # WhatsNewSheet.kt, ChangelogScreen.kt (past versions), ChangelogSections.kt
    │   ├── debug/                       # DebugPromptTester.kt, WebParserTestSection.kt
    │   ├── discover/                    # DiscoverScreen, DiscoverViewModel, DiscoverShelves, DiscoverCards, DiscoverPlate, DiscoverPeekSheet, DiscoverMotion, DiscoverText, PlateGeometry
    │   ├── howto/                       # HowToScreen.kt (guide), HowToPage.kt and HowToPageScreen.kt (explanation pages), HowToScene.kt (scene host), SaveScene.kt, HowToScenes.kt, HowToPageScenes.kt
    │   ├── importscreen/                # ImportUrlDialog.kt, ImportViewModel.kt
    │   ├── library/                     # LibraryScreen, LibraryViewModel, SearchScreen, BookmarkDetailScreen, RelatedBookmarksSection, BookmarkAiReviewScreen, BookmarkCard, BookmarkItem, BookmarkTagEditDialog, EntityTagPickerBottomSheet, CollectionCard, CollectionEditorBottomSheet, CollectionMembershipBottomSheet, DomainCard, LibraryPlateCards, RssFeedCard, TagSelectionScreen, PagingFeedback
    │   ├── licenses/                    # LicensesScreen.kt (list and sheet)
    │   ├── notifications/               # NotificationListItem.kt, NotificationScreen.kt
    │   ├── settings/                    # SettingsScreen, AiAnalysisScreen, KeywordModelScreen, KeywordModelViewModel, BackgroundSettingsScreen, PrivateSettingsScreen, RssSettingsScreen, RssOpmlCard, StorageScreen, BackupRestoreScreen, RestoreDialogs, KeywordsScreen, GenerateContentRequestScreen, SettingsDebugScreen, SettingsComponents, NotificationSettingsDialog, ThemeBlurSetting
    │   ├── share/                       # SavedCard.kt, ShareSaveViewModel.kt (window over the app a page is shared from)
    │   ├── tagging/                     # TaggingSessionScreen.kt, TaggingSessionViewModel.kt (foreground Tagging Session)
    │   └── trash/                       # TrashScreen.kt, TrashUiState.kt, TrashViewModel.kt
    │
    ├── theme/                           # M3 Expressive tokens, surface roles, shapes & blur policy
    │   ├── AppThemeStyle.kt / BackgroundColors.kt / CollectionColors.kt / Color.kt / ColorContrast.kt / ModernColors.kt / OverlayBlurPolicy.kt
    │   └── Shape.kt / Theme.kt / ThemeModifiers.kt / ThemeShapeScale.kt / ThemeSurfaces.kt / ThemeTextDepth.kt / Type.kt
    │
    └── util/                            # AppLocale.kt, TimeFormatter.kt
```

## 2. Package Responsibilities

### `me.bubblespark.tidilo.config`
- Manages application-wide settings (`AppConfig`, `AppTheme`, `AiAnalysisMode`, `AiAnalysisPreference`) backed by `SharedPreferences`.

### `me.bubblespark.tidilo.data`
- Owns persistent domain state (`BookmarkItem`, `ImportTask`, collections, feeds, trash), reactive flows, synchronization, and Room schema migrations.
- `BookmarkRepository` owns active library queries, detail persistence, and Trash lifecycle; live row projections and DAO queries live in `data/db/Trash*`. See [Trash](trash.md).
- `ImportRepository` owns direct URL import, duplicate resolution, and Room-backed task persistence/error recovery.
- `CollectionPolicy` and `CollectionRepository` (with `data/db/Collection*` & `BookmarkCollectionCrossRef`) own manual collection validation and transactions. See [Manual Collections](collections.md).
- `discover/` and `engagement/` own the Discover rediscovery engine, daily snapshot, suppressions/mutes, and append-only engagement event codes. See [Rediscovery](rediscovery.md).
- `rss/` handles feed fetching (`RssFeedFetcher`, `RssFetchWorker`), OPML import/export (`OpmlRepository`, `OpmlWriter`), transactional staging/completion receipts (`RssIngestionStore`), and bounded acquisition/retention (`RssRepository`). See [RSS](rss.md).
- `maintenance/` (`RetentionPolicy`, `LibraryMaintenanceRepository`, `LibraryMaintenanceScheduler`, `LibraryMaintenanceWorker`) schedules and executes network-independent daily RSS expiration and orphan file cleanup via `MediaCacheStore` / `MediaCacheLayout`. See [Daily Library Maintenance](library_maintenance.md).
- `cache/` (`MediaCacheStore`, `OgImageStore`, `DomainIconStore`, `MediaColorPalette`) owns unified file-rooted media caching, color extraction, and domain/feed artwork surfaced through `OgImageManager` / `DomainIconManager`.
- `TextSegmenter.kt` and `EntityCandidateExtractor.kt` extract candidate skeleton keys and 1-token word suggestions.
- **Rule**: Repositories must never reference Compose APIs or Android Activities.

### `me.bubblespark.tidilo.parser`
- Pure I/O and text processing isolated from UI and AI inference: `WebArticleExtractor` (single-pass acquisition and extraction over `ArticleNetwork`), `StandardBookmarkClassifier` (Schema.org/OG classification), `WebPageParser` (shared HTML helpers), `WebPageInspector` (debug-only page inspection), and `RssFeedParser`.

### `me.bubblespark.tidilo.service`
- Encapsulates ML Kit GenAI Prompt API / AICore calls in `GeminiTaggingService` (Detail AI review), `TaggingSessionModel` (Tagging Sessions), and `EntityMergeChoice` (closed-choice entity merge suggestions); Detail review and Tagging Sessions share the prompt and response parsing in `TaggingSessionPrompt.kt`.

### `me.bubblespark.tidilo.ui`
- Responsible for all user-facing UI and interaction:
  - `components/` & `navigation/`: Shared scaffolds (`TidiloScreenScaffold`), headers (`TidiloFrostedHeader`), surfaces (`TidiloSurface`, `TidiloChip`, `TidiloIconButton`), backdrop blur layers, feed/domain artwork observers (`FeedIconState`, `DomainIconState`), `TidiloNavGraph`, the floating toolbar (`TidiloFloatingNavigation`), the plate shared-element transition, and the modal navigation rail.
  - `screens/`: Feature modules (`discover/` owns the Discover home shelves, deck, peek sheet, and ViewModel; `library/` owns bookmark/domain/collection/RSS views, selection, detail/AI review, and collection sheets; `tagging/` owns foreground Tagging Sessions; `changelog/` owns What's New & Changelog; `howto/` owns the illustrated guide; `trash/` owns the Trash list with no Trash Detail route; `importscreen/`, `notifications/`, `settings/`, `debug/`).
  - `theme/`: `ThemeSurfaces`, `ThemeShapeScale`, `AppThemeStyle`, and `Theme` coordinate Material and extended surface tokens (`BookmarkCardStyle.kt` holds only scoped accent input). Resolved theme values are checked in JVM tests, and rendering is checked by eye; see [UI design](ui_design.md#73-resolved-theme-and-shared-surface-contract) and [Developing app themes](theme_development.md).

## 3. Component Creation Rules

1. **Adding a New Screen**:
   - Create a subpackage under `ui/screens/<feature_name>/`, define its route in `ui/navigation/Screen.kt`, and register it in `ui/navigation/TidiloNavGraph.kt`.
   - Expose lambda callbacks (e.g., `onNavigateBack`) instead of passing `NavController` into child composables.
2. **Adding a New Repository or Data Source**:
   - Place in `data/`, expose immutable `StateFlow` / `Flow` streams, run I/O on `Dispatchers.IO`, and use double-checked locking (`@Volatile INSTANCE`) for singletons.
3. **Adding a New UI Component / Widget**:
   - Place screen-specific widgets under `ui/screens/<feature>/` and cross-screen reusable components under `ui/components/`.
   - Annotate with `@Composable` and accept `modifier: Modifier = Modifier`.
