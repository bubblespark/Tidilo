# Storage Dashboard

Settings > Data Management > Storage (`Screen.Storage`, route `settings_storage`) displays statistics stored and calculated on the device. Its Settings entry uses the Material Symbols Outlined Summarize vector (24dp, weight400, FILL0, GRAD0, ROND50), displayed through the shared 20dp icon helper inside the standard 40dp primary-container circle with 16dp text spacing. The screen never invokes AICore, downloads model assets, or sends telemetry.

## Inference usage tracking

`AiCoreUsageRepository` serializes updates on IO through a mutex and durably commits version-1 JSON in the dedicated `tidilo_ai_usage` SharedPreferences file. It stores daily counters, a recording start date, pending attempt identifiers and start dates, and the latest quota detection. No prompts, URLs, responses, or bookmark identifiers are stored.

All four Prompt API `generateContent` call sites are wrapped: Detail AI review (`GeminiTaggingService`), Tagging Sessions (`GeminiSessionModel`), and Merge closed choice (`GeminiMergeChoiceModel`) as `NORMAL`, and `DebugPromptTester` as `DEBUG`. Every actual SDK attempt, including retries, counts once. Model setup, availability checks, downloads, page fetching, output parsing, and bookmark saving do not count. A successful SDK return counts as success even if subsequent parsing or saving fails. Debug calls are included in totals and tracked separately in `DailyAiUsage.debug`. `StorageScreen` currently renders only Collection counts and Cache storage; `AiCoreUsageRepository.state` retains the persisted aggregates and error states (`Ready(persistenceFailed = true)` / `Error`) in the data layer.

Each attempt belongs to its local **start date**, including completions after midnight or a timezone change. Total equals success + failed + cancelled + interrupted + pending. Caller cancellation propagates after bookkeeping; cancellation before SDK entry rolls back the reservation. Reservations that were pending at process death become interrupted on the next load, because their SDK outcome cannot be reconstructed. A process death in the narrow reservation-to-SDK interval is also treated as interrupted. Bookkeeping failures do not suppress inference results. Failed durable writes expose `persistenceFailed = true` for retry on re-initialization; unreadable history emits `AiUsageState.Error` rather than an invented zero and is not overwritten.

The first `PER_APP_BATTERY_USE_QUOTA_EXCEEDED` (27) detected for each start date preserves the calls started on that date at detection and the detection timestamp. Further detections for that date retain that first benchmark. The latest detection is historical information, **not remaining quota**: limits can vary and need not reset at local midnight. Concurrent pending calls are included in the benchmark; an unstarted reservation cancelled afterward is removed from that benchmark.

## Collection counts

`BookmarkDao.observeCollectionCounts()` obtains active and trashed counts in one SQL statement and observes both tables. `BookmarkRepository` gates observation on initialization and supports retry after failures. Counts include manual and RSS sources, Private bookmarks, and other filtered items; active bookmarks exclude trash. The trash denominator is the existing `MAX_TRASH_CAPACITY` (100). No complete collection is loaded for these totals. Storage dashboard itself adds no Room tables.

## Cache storage

`CacheStorageRepository` walks `cacheDir` on IO without following symbolic links or creating directories. Missing/disappearing files are tolerated; other access failures become a retryable section error. This is a best-effort filesystem snapshot: concurrent downloads or deletions may change disk contents immediately afterward.

- Domain icons: PNG file count and all physical bytes under `domain_icons`, including markers and temporary files.
- Page images: WebP file count and all physical bytes under `og_images`, including each physical `latest_domain.webp` copy and temporary files.
- Other cache: physical regular-file bytes elsewhere under `cacheDir`.
- Total cache size: the sum of those three byte categories. SharedPreferences/database storage outside `cacheDir` is excluded.

Each byte category is formatted as comma-grouped KB plus MB with one decimal digit, using binary units (1 KB = 1,024 bytes; 1 MB = 1,048,576 bytes). Positive sub-KB sizes round up to 1 KB; MB uses the underlying byte count. Display rounding can make the sum of displayed rounded KB differ from the rounded total; underlying bytes reconcile exactly.

Storage is scanned on entry and on every resume (including resume without stop), with an in-place retry affordance after an error. It is not polled in the background. Loading and errors are distinct from a successful zero-size result. Collection counts and storage errors remain independent. The Storage dashboard consolidates cache clearance: users can clear image and icon caches (`OgImageManager` and `DomainIconManager`) directly from the Cache Storage card via a confirmation dialog, automatically rescanning storage upon completion.

## Keyword model

A row of its own below the cache card shows the size of the [keyword model](keyword_model.md) and of a download that is unfinished or waits for the user's decision, and opens the screen where both can be deleted ([Settings](ui_settings.md#31-keyword-model-keywordmodelscreenkt)). It is not part of the cache: clearing the cache keeps it. The size is read each time the screen becomes visible, is decimal (49 MB, as in the release), and the row is hidden when nothing is on the phone.

## Validation

JVM coverage exercises concurrent attempts, quota snapshots, cancellation, midnight/timezone attribution, pending recovery, write failures/corruption, physical cache totals, and byte formatting. Android tests exercise actual SharedPreferences recovery, Room invalidation/counts, symlink exclusion, Settings navigation/back, clear-cache confirmation dialog with cancellation, and resume without stop. Emulator tests do not invoke AICore.
