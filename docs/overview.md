# Architecture Overview & Application Specification

## 1. Application Overview

**Tidilo** is a local-first Android bookmark and RSS manager with optional on-device AI.  
When a user shares a URL from a web browser, imports a link within the app, or receives an article from an RSS/Atom subscription, Tidilo fetches the page, parses semantic metadata (OGP, meta tags, Mozilla Readability article body), resolves wrappers or shortened links, and saves the bookmark directly to the local library. Direct save and RSS acquire every page through `WebArticleExtractor`, which parses the DOM and each JSON-LD block once and also exposes the publisher's raw page-tag sources. The page's own description serves as the initial summary, while supported Schema.org JSON-LD and Open Graph types can supply category and subcategory independently ([Standards-based bookmark classification](bookmark_classification.md)).

When AI Analysis is enabled on a supported device, users can optionally trigger **Gemini Nano** on-device inference (via Android **AICore**) from Bookmark Detail (`BookmarkAiReviewScreen`) to propose:
1. An objective, one- or two-sentence summary.
2. One of **7 Top-Level Categories** and one of **11 Subcategories** (canonical IDs in [Data Models §2](data_models.md#2-taxonomy-system-datataxonomykt)).
3. 2 to 10 canonical **Entity Keywords** (tools, brand names, technologies, creative works), strictly filtering noise like years, buzzwords, or generic modifiers.

Applying a proposal updates the saved bookmark; dismissing review preserves the stored record.

Apart from AICore, users can download the [keyword model](keyword_model.md). It finds names in the title and the description of a page and adds them as entity keywords in the background, to new pages and, on request, to existing bookmarks.

---

## 2. Core Architectural Patterns

RSS/Atom scheduling and XML bookkeeping use WorkManager, while manual and RSS imports share article HTML acquisition, preparation, and unconditional Direct saving. XML-only registration precedes an initial-fetch choice. Fatal feed XML failures disable the affected subscription with a persistent card explanation; transient ones keep it enabled and are tried again on the next run (see [Acquisition reliability](rss.md#acquisition-reliability-and-http-policy)). Library source filters separate manual and RSS articles while Search and Storage include both. See [RSS and Atom Subscriptions](rss.md) for scheduling, Wi-Fi policy, receipts, retention, and lifecycle behavior.

Tidilo is built with modern **Android Clean Architecture** and **Unidirectional Data Flow (UDF)** principles using 100% Jetpack Compose and Kotlin Coroutines/Flow.

```mermaid
flowchart TD
    subgraph UI_Layer ["Presentation Layer (Jetpack Compose)"]
        Activity["MainActivity / ShareReceiverActivity"]
        NavGraph["TidiloNavGraph (Navigation Compose)"]
        Screens["Screens: DiscoverScreen, LibraryScreen, SearchScreen, BookmarkDetailScreen, SettingsScreen, etc."]
        ViewModels["ViewModels: DiscoverViewModel, LibraryViewModel, ImportViewModel, etc."]
    end

    subgraph Service_Layer ["Domain / Processing Pipeline"]
        Scraper["WebArticleExtractor over ArticleNetwork (Jsoup + Readability4J)"]
        Classifier["StandardBookmarkClassifier (JSON-LD / Open Graph)"]
        AICoreService["GeminiTaggingService / EntityMergeChoice (ML Kit GenAI Prompt SDK)"]
        TaxonomyEngine["Taxonomy Validation & Normalization"]
        KeywordJob["KeywordTaggingJob (keyword model, ONNX Runtime)"]
    end

    subgraph Data_Layer ["Data & Persistence Layer"]
        BRepo["BookmarkRepository (Room Paging + targeted queries)"]
        IRepo["ImportRepository & RssRepository (Direct save & RSS ingestion)"]
        Config["AppConfig (Theme, AI Preference)"]
    end

    Activity --> NavGraph
    NavGraph --> Screens
    Screens <--> ViewModels
    ViewModels <--> BRepo
    ViewModels <--> IRepo
    IRepo --> Scraper
    IRepo --> Classifier
    IRepo --> BRepo
    Screens <--> AICoreService
    AICoreService --> Scraper
    AICoreService --> TaxonomyEngine
    IRepo --> KeywordJob
    KeywordJob -->|through Room| BRepo
```

### 2.1 Unidirectional Data Flow (UDF)
- **State flows down**: Bookmark results use Room-backed Paging with finite page retention. Details observe a single ID; SQL aggregates supply domain/tag counts. ViewModels switch query generations before caching them. Compose collects pages with `collectAsLazyPagingItems()` and other state with `collectAsStateWithLifecycle()`.
- **Events flow up**: User interactions (taps, text input, chip selections) trigger ViewModel functions (`enqueueUrl`, `onSearchQueryChanged`, `updateBookmarkNote`), which delegate mutations to repositories or background services.

### 2.2 Local-First Storage (Room SQLite)
- Saved data lives on the device and is readable without a connection. Network access is needed only to fetch pages, images, and feeds that the user adds, and to download the keyword model when the user asks for it.
- Bookmark and trash records are persisted in a robust local SQLite database via AndroidX Room (`AppDatabase`, `BookmarkEntity`, `TrashedBookmarkEntity`).
- Indexed queries on URL, creation timestamp, category, subcategory, Private status, and domain support targeted reads; transactions preserve durable write integrity.
- Direct imports stage standard category and subcategory classification from Schema.org JSON-LD and Open Graph metadata via [`StandardBookmarkClassifier`](bookmark_classification.md); detail-owned manual AI review remains optional.
- Room is the source of truth. Writes are awaited by ID/domain; Room invalidation refreshes Paging and aggregate observers. Active bookmarks are never cached as an unbounded application-wide list.
- An automatic migration bridge on startup safely ingests legacy `SharedPreferences` JSON caches into Room on first launch with an empty database.
- Disposable OG previews remain in `cacheDir/og_images`. Imports and bookmark plates share exact-image recovery with four concurrent workers, reference-counted cancellation, generation-safe clearing, and failure backoff. See [Bookmark Preview Cache](og_image_cache.md).
- Domain icons recover on display through an independent four-worker pipeline shared with imports. Startup retains policy synchronization and disk preload without network backfill. Candidate resolution short-circuits by priority; permanent absence markers expire after 14 days and transient failures back off for 60 seconds. See [Domain Icon Recovery](domain_icon_cache.md).

### 2.3 Optional On-Device GenAI (AICore & Gemini Nano)
- Optional: all other features work with AI Analysis disabled. A future cloud AI option, if added, must be opt-in with a user-provided API key.
- Powered by `com.google.mlkit:genai-prompt:1.0.0-beta5`.
- The analysis runs on the device through the Android OS AICore system service, without cloud round-trips. ML Kit itself reports technical data to Google; according to Google, this does not include the pages or the results ([Tech stack §3](tech_stack.md#3-on-device-ai--web-scraping-libraries)).
- Strict token budgeting: tagging requests configure `maxOutputTokens = 256` (Detail review) and `16` for merge closed-choice disambiguation (`EntityMergeChoice`).

### 2.4 Optional Keyword Model
- Independent of AICore: a model of 49 MB that the app runs itself with ONNX Runtime, on phones with a 64-bit ARM processor.
- Off until the user downloads it. It only adds keywords, never a category or a summary, and nothing about the library leaves the device.
- Files, limits, stored state, and the background job: [Keyword model](keyword_model.md).

---

## 3. Target Environment & Runtime Constraints

| Specification | Target / Requirement | Rationale |
| :--- | :--- | :--- |
| **Minimum SDK** | `minSdk 34` (Android 14) | Required for hardware-accelerated AICore and Gemini Nano system service availability. |
| **Compile & Target SDK** | `compileSdk 37.1` (Android 17), `targetSdk 37` (Android 17) | Full support for modern edge-to-edge system insets and Predictive Back gestures. |
| **JVM Target** | Java 21 | Modern language features, pattern matching, optimized runtime compilation. |
| **Target Hardware** | Any device on Android 14+. AI Analysis additionally requires support for the **Prompt API** of the ML Kit GenAI API. | Hardware NPU capability is required only for on-device LLM inference (AI Analysis). |
| **Form Factor** | Modern Android smartphones & foldable devices | Edge-to-edge layout, dismissible modal navigation rail, adaptive container width, dynamic system bars. |
