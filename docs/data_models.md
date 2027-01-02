# Data Models, State Flows, & Persistence Interfaces

This document specifies Tidilo's core domain models, entity-tag normalization, import state machine, taxonomy, domain policies, reactive streams, and Room (`AppDatabase` v33) persistence contracts.

## Related Specifications
| Domain / Feature | Specification |
| :--- | :--- |
| **Trash & Duplicate Detection** | [trash.md](trash.md) |
| **Manual Collections** | [collections.md](collections.md) |
| **RSS/Atom Subscriptions & Maintenance** | [rss.md](rss.md), [library_maintenance.md](library_maintenance.md) |
| **Notifications & In-App History** | [notifications.md](notifications.md), [library_navigation.md](library_navigation.md) |
| **Standard Classification & Storage Stats** | [bookmark_classification.md](bookmark_classification.md), [application_summary.md](application_summary.md) |
| **Preview & Domain Icon Caches** | [og_image_cache.md](og_image_cache.md), [domain_icon_cache.md](domain_icon_cache.md) |

---

## 1. Domain Data Models

### 1.1 `BookmarkItem` & `Tag` (`ui/screens/library/BookmarkItem.kt`)

```kotlin
@Immutable
data class BookmarkItem(
    val id: String,
    val title: String,
    val url: String,
    val description: String,
    val tag: Tag,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val note: String = "",
    val isPrivate: Boolean = false,
    val isLiked: Boolean = false,
    val lastInteractedAt: Long? = null,
    val ogImageUrl: String? = null,
    val rssFeedId: String? = null,
    val published: PublishedDate? = null,
    val domain: String? = DomainIconManager.extractDomain(url),
    val ogImageFilename: String? = ogImageUrl?.takeIf { it.isNotBlank() }?.let { ogUrl ->
        val resolved = OgImageManager.resolveImageUrl(url, ogUrl)
        OgImageManager.computeImageKey(resolved)
    }
)

@Immutable
data class Tag(
    val category: String? = DEFAULT_TAG,       // 1 of 7 Categories, "None", or null
    val subcategory: String? = DEFAULT_TAG,    // 1 of 11 Subcategories, "None", or null
    val entities: List<String> = emptyList()
) {
    companion object {
        const val DEFAULT_TAG = "None"
        const val MAX_ENTITIES = EntityTagPolicy.MAX_ENTITIES // 10
        fun create(category: String?, subcategory: String?, entities: List<String> = emptyList()): Tag
        fun fromDisplayValues(category: String?, subcategory: String?, entities: List<String> = emptyList()): Tag
        fun createEmpty(): Tag = Tag(category = null, subcategory = null, entities = emptyList())
    }
}
```
- **Engagement Contract**: Interest is stored as append-only rows in `engagement_events` (`bookmarkId, type, surface, at`), written in the same transaction as the bookmark update. `type` and `surface` hold the persisted, append-only codes of `EngagementType` and `EngagementSurface` (`data/engagement/EngagementCodes.kt`).
  - Detail view, browser open, and Peek record `DETAIL`, `BROWSER_OPEN`, and `PEEK` and refresh `lastInteractedAt`.
  - Liking records `LIKE` and refreshes `lastInteractedAt`; unliking records `UNLIKE` and preserves it.
  - Each transition of the stored note from blank to non-blank records `NOTE_WRITTEN` (clearing a note and writing again records it again; editing a non-blank note does not); adding a bookmark to a collection it was not in records `COLLECTION_ADD`. Neither changes `lastInteractedAt`.
  - Each caller passes the surface it runs on (`LIBRARY`, `SEARCH`, `DETAIL`, `DETAIL_RELATED` for the related bookmarks of a Detail, and `LIBRARY_SELECTION` for an action on several bookmarks at once). An id with no active bookmark records nothing.
  - Bulk writes (`BookmarkSelectionDao`) run in one transaction, change and record only the rows that differ, and return them so the action can be undone. Undoing a Like records `UNLIKE` and restores the `lastInteractedAt` it replaced, so an unread RSS article is unread again; undoing an unlike records `LIKE` without refreshing it; undoing a collection add deletes the `COLLECTION_ADD` events it recorded.
  - Discover signals (`IMPRESSION`, `DECK_FLICK`, `SNOOZE`, `NEVER_AGAIN`) are written by `DiscoverRepository` and never change `lastInteractedAt`, so they do not extend RSS retention (see [rediscovery.md](rediscovery.md)).
  - Edits, URL replacement, and RSS promotion keep `isLiked`, `lastInteractedAt`, and the bookmark's events. Moving to or restoring from Trash sets `isLiked = false` and keeps `lastInteractedAt` and events. Events have no foreign key; maintenance prunes them (see [library_maintenance.md](library_maintenance.md)).

### 1.2 `EntityTagPolicy`, Canonical Identity & Suggestions (`data/EntityTagPolicy.kt`)
- **Cleaning & Skeleton Key**: `clean` trims whitespace and removes a single leading `#` (so raw `##C` becomes display `#C`, distinct from `C`, without double-stripping via `Tag.fromDisplayValues` or `toggleDisplayEntity`); blanks are dropped. `entitySkeletonKey` applies NFKC normalization and Unicode case folding, then removes whitespace, `.`, `_`, and `-` while keeping meaningful symbols (`+`, `#`). Caps at `MAX_ENTITIES = 10`.
- **Canonical Write Contract (`BookmarkDao`)**: All active bookmarks (including hidden Private rows) share one canonical display spelling per `skeletonKey`. `BookmarkDao` canonicalizes single writes, URL replacements (resolved before deleting the previous owner), 500-row bulk chunks (transaction-local key map), AI review, RSS ingestion, initial import, and Trash restoration, refreshing JSON and ordered `bookmark_entities` rows in one transaction. Note-only, Private-only, and RSS-ownership writes keep existing entities intact.
- **Entity Aliases (`entity_aliases`)**: A user-approved merge makes one skeleton key resolve to another. `resolveEntities` (every write above) and `findCanonicalEntitySpellings` (title matching) look a key up once (no kana folding, one hop): an aliased key becomes its target, spelled as the target's live canonical value, or the stored `toValue` when no active bookmark holds the target. `EntityCandidateStore.collect` resolves page tags the same way before storing them, so promotion counts target-key evidence. `replaceEntitySpellings` also updates `toValue` on rows whose `toKey` it respells. Merges, Undo, and merge suggestions live in `EntityMergeRepository` (see §1.4).
- **Tag Dialog Commit & Conflict Lookup**: The tag dialog's OK (`updateBookmarkTags`) applies staged skeleton replacements across all matching active bookmarks (bounded batches updating only entity JSON and `updatedAt`), overlays explicit draft choices (even if the last occurrence vanished), and commits this bookmark's tags and Private state atomically with full rollback on failure. It writes only classification, Private, derived search, and occurrence data; the note autosaves separately through a note-only update, and AI Apply updates only the description and/or classification it takes from the proposal. `#` search terms match `skeletonKey` by substring and the selected tags of Tag Selection by equality, so a respelling changes neither; conflict lookup queries all active entities regardless of Library source, query, or Private visibility.
- **Non-AI Auto-Matching (`EntityCandidateExtractor` + `TextSegmenter`)**: Extracts word tokens via ICU `BreakIterator` (`ULocale.ROOT`, Java fallback in JVM tests), slides `1..6` token windows (`MAX_DESCRIPTION_CHARS = 1000`, `MAX_TOKENS_PER_SECTION = 300`, `MAX_CANDIDATE_KEYS = 500`), queries `BookmarkDao.findCanonicalEntitySpellings` in 500-key chunks (`title` before `description`, longer windows first, earliest `bookmarkId, position` wins), and falls back to `Tag.createEmpty()` on error. Symbol-bearing tags (`C++`, `C#`, `.NET`) cannot match in full because `BreakIterator` discards non-alphanumeric tokens.
- **Entity Candidates (`data/EntityCandidateStore.kt`)**: Filtered publisher page tags and names of the keyword model, stored per bookmark in `entity_candidates` until the library corroborates them; `promotionTargets` decides which holders become entities (Private evidence and the 10-entity limit), and `saveModelNames` is the one write of the [keyword model](keyword_model.md#6-stored-state). See [Page tags and entity candidates](bookmark_classification.md#page-tags-and-entity-candidates).
- **Detail Entity Suggestions (`extractSuggestionTokens`)**: Uses the same `TextSegmenter` bounds to emit deduplicated 1-token chips (`title` first). `appendEntitySuggestion` inserts a space only between two ASCII alphanumeric characters (`code < 128 && isLetterOrDigit()`).

### 1.3 `TrashedBookmarkItem` & Trash Lifecycle
```kotlin
@Immutable
data class TrashedBookmarkItem(
    val bookmark: BookmarkItem,
    val trashedAt: Long = System.currentTimeMillis()
)
```
- Persisted in `trashed_bookmarks` (`TrashDao`); physically excluded from normal lists, search, and counts (no `domain` column). Purged after 30 days (`TRASH_RETENTION_MS`) and capped at `MAX_TRASH_CAPACITY = 100` (oldest evicted). See [Trash](trash.md) for restore duplicate checks and snapshot behavior.
- For legacy JSON cache ingestion, `BookmarkRepository.parseBookmarks` retains fallback category/subcategory repair. For `cacheDir` image/icon lifecycles, see [og_image_cache.md](og_image_cache.md) and [domain_icon_cache.md](domain_icon_cache.md).

### 1.4 Entity Merges (`data/EntityMergeSuggestions.kt`, `data/EntityMergeRepository.kt`)
- **Suggestions**: Pure and on demand. Rule pairs (precedence `MIDDLE_DOT > KANA > PLURAL > CORPORATE_SUFFIX > SUBSET`) bucket per-token skeleton keys of every spelling; a pair needs a shorter key of at least 3 code points and a shared co-tag or domain, and `SUBSET` pairs are dropped when any visible bookmark holds both keys. Text pairs (`TEXT`) must cross scripts (one key uses Latin letters without kana/kanji and the other uses kana or kanji without Latin, ignoring `COMMON` characters such as digits and `ー`), and need at least 2 bookmarks tagged X that mention Y but not X, more than half of X's bookmarks, a key Y of at least 3 code points, and no bookmark tagged with both. Mentions come from `EntityCandidateExtractor.matchVocabulary` over three sections (title, description, and the URL split on symbols): it normalizes each token once and grows a 1–6-token window only while the joined key is a prefix of a vocabulary key (`VocabularyIndex`), within the candidate extractor's section limits but without its 500-key cap (Detail AI review matches without the section limits, see [AICore](aicore.md#page-matching)). Pairs and counts use visible bookmarks; the default direction uses every active bookmark (more mentions when the larger count is at least 2 and they differ, otherwise more holders, then the earlier first save, then binary key order). Pairs touching an alias source or recorded in `entity_merge_dismissals` are dropped. Mention keys are cached per `bookmarkId` and `updatedAt` while the vocabulary only shrinks; `EntityMergeRepository.getInstance` is process-wide, so the cache outlives a screen visit.
- **Merge (A → B)**: One transaction under `DiscoverRepository.withSnapshotLock`: rewrite every bookmark holding A (hidden Private included, `BookmarkDao.rewriteEntityKey`); delete the alias row whose source is B (a reverse merge, whose `fromValue` then spells B); re-point rows targeting A to B (keeping `fromValue` / `fromPrivateOnly`); upsert `A → B` with `fromValue` (A's canonical spelling) and `fromPrivateOnly` (every holder of A is Private), both captured now (when A has no holder left, the values of A's existing alias are kept); rewrite A's entity candidates to B, dropping them where the bookmark already holds B, and keeping the higher percentage where names of the keyword model exist for both; move an ENTITY topic mute; delete dismissals mentioning A; mark all Discover meta `stale`. After commit, `recomputeToday()` runs; its failure keeps the merge and the stale mark retries it. A merge is refused (null) when B has no live holder and is not an alias source.
- **Undo**: `MergeUndo` keeps, in memory, the whole alias, topic mute, and dismissal tables before and right after the merge. Under the same lock and in one transaction, Undo compares the current tables with the post-merge ones (every column); if any differs (a later merge, alias delete, mute, or dismissal), it returns false and changes nothing. Otherwise it restores the three tables to their pre-merge state (which keeps aliases one hop), restores candidates of bookmarks whose candidates still equal the post-merge list and entities of bookmarks that still hold exactly the merged result (`restoreEntities`), then marks meta stale and recomputes. No merge history is persisted.
- **AI closed choice** (`service/EntityMergeChoice.kt`): see [AICore](aicore.md#merge-closed-choice).

### 1.5 Related Bookmarks (`data/RelatedScoring.kt`, `data/db/RelatedBookmarkDao.kt`)
- **Score**: a candidate's score is the sum of `ln(1 + N / df)` over the skeleton keys it shares with the open bookmark, where `N` is the number of active bookmarks and `df` the number holding the key. Both count hidden Private and RSS bookmarks. Keys with `df = 1` or above `RELATED_MAX_DF` (500) do not score, and a score below `RELATED_MIN_SCORE` (`ln(6)`, one key shared by a fifth of the library) is dropped. Weights are computed in Kotlin and bound into the query, because SQLite's `ln()` is not guaranteed on Android.
- **Order and caps**: score, then number of shared keys, then newest, then id. At most 6 cards and 2 per domain are kept; the domain cap applies inside the query, before the limit, so one site never crowds out the others (a bookmark without a domain is not capped). Then 2 of the newest other bookmarks from the open bookmark's domain follow, or 3 when there are fewer than 3 keyword cards.
- **Reason**: the two rarest shared keywords in the open bookmark's spelling plus how many more scoring keys are shared, or the same site.
- **Candidates**: active bookmarks including RSS, without the open one, and without Private ones while Private content is hidden. Discover's suppressions and topic mutes do not apply.
- **Updates**: `BookmarkRepository.observeRelated` loads at once, then reloads 300 ms after the last change to bookmarks or their entities; a failed load gives an empty list until the next change. `LibraryViewModel.relatedBookmarks` follows the Private visibility and runs the work on the compute dispatcher.

### 1.6 Publication Date (`data/PublishedDate.kt`)

```kotlin
enum class PublishedSource { PAGE, FEED, TEXT }
data class PublishedDate(val at: Long, val dateOnly: Boolean, val source: PublishedSource)
```
- **Meaning**: when the page was published, or `null` when nothing says so. No screen shows it yet. `at` is in epoch milliseconds. With `dateOnly`, it is 00:00 UTC of a day that came without a time zone: read it in UTC, so it is the same day on every device. `TEXT` marks an estimate. The names of `PublishedSource` are stored.
- **Order**: the first source with a valid date wins, for every way of saving. Dates are never compared.

  | | Source | `PublishedSource` |
  | ---: | :--- | :--- |
  | 1 | Meta tags: `article:published_time`, then its relatives (`META_KEYS`) | `PAGE` |
  | 2 | JSON-LD `datePublished`: articles, then other objects except `Comment` and `Review`, then a single `review` or `mainEntity` inside an object, then the page's only `Review` | `PAGE` |
  | 3 | Microdata `itemprop="datePublished"` | `PAGE` |
  | 4 | `<time>` next to the title | `PAGE` |
  | 5 | A full date in the path of the URL, such as `/2026/12/31/` | `PAGE` |
  | 6 | The date in the feed (RSS only) | `FEED` |
  | 7 | A date that stands alone as text next to the title | `TEXT` |

- **Reading** (`parser/PagePublishedDate.kt`, `parser/PublishedDates.kt`): `WebArticleExtractor` reads sources 1 to 5 and 7 from the parsed document before it is cleaned, without a further request, and returns one date in `PreparedArticle.published`. `preferredPublished` puts the feed's date between them.
- **Next to the title**: at most 200 characters of other text between the title heading and the date. Lists, links, sidebars, footers, and comments are skipped, because their dates belong to other articles. Microdata in a list or footer counts unless it belongs to an item of its own there.
- **Updates**: a date that the page calls updated or modified, in its markup or in the words beside it, is never taken. A page that shows only its update has no date.
- **Valid dates**: `parsePublishedDate` reads ISO 8601, RFC 1123, and the written forms `2026/12/31`, `2026.12.31`, `2026年12月31日`, `31 December 2026`, and `December 31, 2026`. A date in the future, before 1800, or on 1970-01-01 is ignored, and the next source is tried.
- **Keeping it**: the import queue carries the date through failures and retries. Trash, restore, promotion of an RSS article, and Library Backup keep it. Saving again replaces it only with a date that the page states.

---

## 2. Taxonomy System (`data/Taxonomy.kt`)
- **7 Categories**: `Article`, `Media`, `Tool`, `Commerce`, `Community`, `Official`, `Reference`.
- **11 Subcategories**: `Tech`, `Business`, `Society`, `Life`, `Food`, `Travel`, `Game`, `Entertainment`, `Hobby`, `Adult`, `Education`.
- Constant-time $O(1)$ case-insensitive lookup via `fromId(query)` (`LOOKUP_MAP` matching canonical IDs and localized labels).

---

## 3. Import Task State Machine, Web Analysis & AI Config

- **Import Tasks (`import_tasks`)**: Manual URL entry, Share intent, and RSS ingestion save bookmarks directly. Tasks transition across `QUEUED`, `PROCESSING`, and `ERROR`. Successful saves delete the task; retryable failures retain URL, `pageTags` (selected page tags of a prepared Direct save; `assignedTags` holds only RSS categories, and legacy values on manual tasks are never page tags), `articlePrepared`, `intendedMode`, `rssItemKey`, `acquisitionAttempts`, `acquisitionRetryAt`, and standard classification (`standardCategory`, `standardSubcategory`, `standardClassificationEvaluated`). Startup resumes prepared and interrupted direct saves; manual AI review runs from Bookmark Detail.
- **Article Extraction (`parser/WebArticleExtractor.kt`)**: `WebArticle` (transient result for Direct save and RSS: `PreparedArticle` with the resolved URL and the page-only Private signal, `StandardClassification`, `pageTagSources` — raw, unsplit `PageTagSource` values of `article:tag`, `parsely-tags`, `news_keywords`, `keywords`, then JSON-LD `keywords` strings and array items, each marked `delimited` unless it is an `article:tag` value or a JSON-LD array item — and icon fields).
- **Web Page Inspection (`parser/WebPageInspector.kt`)**: internal, Debug Web Parser only. `ParsedWebPage` (transient snapshot holding `finalUrl`, `statusCode`, `htmlLang`, `title`, `canonicalUrl`, meta/OGP/Twitter/JSON-LD lists, `h1List`/`h2List`, unfiltered `readabilityArticle`, `jsoupBodyText`, full filtered `promptBodyText` with ads and MediaWiki boilerplate removed, and fetch/parse latency and HTML size) and `JsonLdItem`. Ingestion never reads it.
- **Shared Page Types (`parser/WebPageData.kt`)**: `WebMetaTag`, `ExtractedArticle` (Readability result).
- **Gemini Configuration (`ui/screens/settings/GenerateContentRequestViewModel.kt`)**: Runtime overrides for `generateContentRequest`—`cachedContextName` (`""`), `candidateCount` (`1`), `enableThinking` (`false`), `maxOutputTokens` (`4096`, overridden to `256` in tagging), `seed` (`0`), `temperature` (`0.0f` in `0.0f..1.0f`), `topK` (`3`).

---

## 4. Domain Policy, Private Content & Library Grouping

- **`DomainPolicyStore` & `DomainPolicyManager`**: Room-backed `domain_policies` table storing `DomainPolicy(domain, isPrivate, displayName)` populated automatically on enqueue/bookmark using `og:site_name`. `DomainPolicyManager` delegates to `DomainPolicyStore` on Android and falls back to an in-memory map in JVM tests. `setDomainPrivateAndAwait` updates `domain_policies` and `bookmarks.isPrivate` atomically in one transaction on `storeScope` (no circular `BookmarkRepository` call).
- **Private Content Detection (`WebPageParser.kt`)**: Requests send the Desktop Chrome UA and headers (`WebPageParser.USER_AGENT`, `REQUEST_HEADERS`) (`Windows NT 10.0; Win64; x64`, `sec-ch-ua-mobile: ?0`) and classifies the page itself as Private on: title `"R-18"`/`"R18"`/localized adult keywords, `<meta name="rating">` (`R-18`, `R18`, `18+`, `RTA-5042-1996-1400-1577-RTA`, `adult`, `mature`), or Schema.org `isFamilyFriendly: false` / `contentRating` / `typicalAgeRange: "18+"`. The parser never reads domain policy; Direct save and RSS combine the page signal with Domain Private Policy before saving or fetching optional media.
- **Visibility & Indicators**: `AppConfig.isPrivateContentVisible` filters SQLite queries prior to paging/counting (including tag candidates). See [ui_library.md](ui_library.md) and [ui_bookmark_detail.md](ui_bookmark_detail.md) for Private indicators.
- **Library Grouping (`LibraryViewModel.kt`, `DomainCard.kt`)**: `LibraryFilterMode` (`DOMAIN`, `NEWEST_FIRST`, `COLLECTION`, `RSS`, persisted in `tidilo_library_prefs`). `DomainGroupItem(domain, displayName, count)` sorts ASCII alphanumeric first, then Japanese kana/kanji via `Collator.getInstance(Locale.JAPANESE)`.

---

## 5. Reactive StateFlow & Paging Flow

```mermaid
sequenceDiagram
    participant UI as Compose Screen
    participant VM as LibraryViewModel
    participant Repo as BookmarkRepository
    participant DB as Room Database
    UI->>VM: Collect PagingData and lifecycle-aware aggregates
    VM->>Repo: Switch query/domain/visibility generation
    Repo->>DB: PagingSource or targeted Flow
    DB-->>UI: Bounded pages, counts, or one bookmark
    UI->>VM: Await edit or trash action by ID
    VM->>DB: Repository transaction
    DB-->>VM: Committed write or exception
    DB-->>UI: Invalidation refreshes affected queries
```
- **Paging & Read Guarantees**: `BookmarkRepository` exposes no eager full-library collection; Paging uses `pageSize = 30`, `initialLoadSize = 60`, `prefetchDistance = 10`, `maxSize = 150`, placeholders disabled, ordered `createdAt DESC, id DESC`, switching generations via `flatMapLatest` before `cachedIn`. Aggregate/trash reads await initialization and surface explicit retry on failure.
- **`AppTheme` (`config/AppTheme.kt`)**: `DEFAULT("default", R.string.settings_theme_default)` (shown as Gallery) and `MODERN("modern", R.string.settings_theme_modern)`, persisted under key `"app_theme"` in `AppConfig`, parsed case-insensitively with `DEFAULT` fallback, exposed as `AppConfig.currentTheme: StateFlow<AppTheme>`.

---

## 6. Persistence & Room Schema (`AppDatabase` v33)

- **Room Tables (26 entities in `AppDatabase` v33)**:
  - Core & derived: `bookmarks`, `bookmark_entities` (`bookmarkId, position, value, searchValue, skeletonKey`), `entity_candidates` (`bookmarkId, source, position` key; `source` `PAGE` or `MODEL`, `value`, `skeletonKey`, `percentage` from 0 to 1 for `MODEL` only; foreign key to `bookmarks(id)` `ON DELETE CASCADE`, so Trash, purge, and RSS expiry remove candidates and restore does not recreate them), `trashed_bookmarks`, `domain_policies` (`domain, isPrivate, displayName`), `import_tasks` (including `pageTags`, default `[]`), `entity_aliases` (`fromKey` key; `fromValue`, `fromPrivateOnly`, `toKey` (indexed), `toValue`, `createdAt`; every row points at a final target), `entity_merge_dismissals` (`firstKey, secondKey` key, sorted so either direction is one pair; `reason` `USER`, or `AI` in rows from versions that dismissed on AI's answer, `createdAt`; skeleton keys only).
  - Keyword model: `keyword_tagging` (`bookmarkId` key; `state` `WAITING`, `LEFT_OVER`, or `CHECKED`, `inRun`, `attempts` (how often the model began to read it without a result), `emptyAtStart` (had no keyword when the run started); no row means no state), `keyword_run_additions` (`bookmarkId, skeletonKey` key; the keywords that the open [run over existing bookmarks](keyword_model.md#run-over-existing-bookmarks) added), and `keyword_run_result` (at most one row; `added`, `emptyBefore`, `emptyAfter` of the last finished run, until the user closes it). None has a foreign key, so Trash and every write that builds a bookmark row again keep the state; daily maintenance deletes the rows of bookmarks that are gone.
  - Page details queue: `bookmark_enrichment_queue` (`bookmarkId` key with a foreign key to `bookmarks(id)` `ON DELETE CASCADE`; `attempts`, `retryAt` (epoch ms, `0` = now), `state` `WAITING` or `FAILED`). Adding browser bookmarks writes one `WAITING` row per added bookmark in its transaction, so a kill loses nothing. A fill deletes the row; a transient failure keeps it `WAITING` with `attempts` and a later `retryAt`; the third transient or any permanent failure makes it `FAILED`; once none is `WAITING`, the `FAILED` rows are replaced by one Notification history row ([backup_restore.md](backup_restore.md) §9). Not `import_tasks`, whose rows are URLs that are not bookmarks yet and whose failures appear in Needs attention.
  - Collections & RSS: `collections` (including nullable `pinnedAt`), `bookmark_collection_cross_ref`, `rss_feeds` (including `iconUrl`, `siteUrl`, and `acquisitionXmlFailures`, the transient XML failure count of the current acquisition), `rss_seen_items`, `rss_image_cleanup`.
  - Engagement: `engagement_events` (autoincrement `id`, `bookmarkId`, `type`, `surface`, `at`; indexed by `bookmarkId` and `at`).
  - Discover: `discover_snapshot` (`day, shelf, position` key; `bookmarkId`, `reasonCode`, `reasonArg`, `topicKey`), `discover_map` (`week, position` key; `skeletonKey`, `value`, `weight`), `discover_snapshot_meta` (`scope, day` key; `dealCount`, `privateVisible`, `computedAt`, `stale`), `rediscovery_suppressions` (`bookmarkId` key; `until`, `permanent`), `rediscovery_topic_mutes` (`axis, key`). None has a foreign key; see [rediscovery.md](rediscovery.md).
  - Notifications: `import_notifications` (`50`-row history limit, indexed `createdAt DESC`), `rss_notification_runs`, `rss_notification_items`. The Notification screen projects `import_notifications` + `ERROR` `import_tasks` + errored `rss_feeds` with prefixed stable UI keys (`createdAt` / `lastAttemptAt`).
- **Transaction & Query Scope**: `ImportRepository` commits direct saves (bookmark, entity occurrences, RSS receipts/notifications, task deletion) in one flat `TransactionRunner` transaction without nested transactions. `BookmarkEntity` (`bookmarks`) persists derived `domain` and `BookmarkSearchKey` columns (`searchTitle`, `searchDescription`, `searchUrl`, `searchCategory`, `searchSubcategory`), while `BookmarkEntityOccurrence` (`bookmark_entities`) stores `searchValue` and `skeletonKey`, all maintained by DAO transactions. Library source filters use `BookmarkSource` (`MANUAL` / `RSS`); Newest first uses `MANUAL`, or `ALL` when Include RSS is selected. Search, tag selection, and storage counts use `ALL`.
- **SharedPreferences**: `tidilo_library_prefs` (`search_history` up to 10 queries, `library_filter_mode`, `library_view_mode`, `library_newest_include_rss`, `discover_entrance_day`, `discover_seen_shelves`), `tidilo_app_config_prefs` (Private flags with one-way legacy key fallback, theme, blur, background motion/palette, collection sort, AI config, `WhatsNewNotice` seen version), `tidilo_ai_usage` (see [application_summary.md](application_summary.md)), `tidilo_rss` (see [rss.md](rss.md)), `tidilo_backup`, `tidilo_generate_content_request_prefs`, `tidilo_ai_core_status_prefs`, `tidilo_notifications` (RSS notification permission state), plus legacy migration stores (`tidilo_bookmark_prefs`, `tidilo_queue_prefs`, `domain_policy_store_prefs`).
- **Non-Obvious Migration & Repair Invariants (`AppDatabase.kt`)**:
  - `DERIVED_DATA_CALLBACK` (`onOpen`): Checks `PRAGMA application_id` (`BOOKMARK_DERIVED_FORMAT`) to rebuild derived search/entity columns once for prerelease v7 databases before publishing queries.
  - `MIGRATION_9_10`: Leaves legacy RSS XML snippets as `articlePrepared = 0` and routes RSS `ERROR` rows to `acquisitionRetryAt = Long.MAX_VALUE`.
  - `MIGRATION_11_12`: Invokes `MIGRATION_10_11` and checks `PRAGMA table_info(rss_feeds)` defensively to upgrade prerelease RSS-only v11 builds without losing existing columns.
  - `MIGRATION_13_14` & `MIGRATION_14_15`: `13→14` elects one canonical display spelling per `skeletonKey` once (distinct bookmark frequency → earliest `createdAt` → SQLite binary order, aggregated in bounded batches via temp SQLite vote table; never re-elected on open). `14→15` backfills `13→14` if `skeletonKey` is absent before adding engagement defaults (`0` / `null`).
  - `MIGRATION_22_23`: Converts the former `summaryPeekCount`, `detailViewCount`, and `browserOpenCount` of active and trashed rows into at most 5 `PEEK` / `DETAIL` / `BROWSER_OPEN` events each, plus one `LIKE` per liked row, all with `surface = MIGRATED` and `at = COALESCE(lastInteractedAt, createdAt)`, then drops the three counter columns (SQLite `DROP COLUMN`, available from minSdk 34).
  - `MIGRATION_23_24`: Creates the five empty Discover tables. It reads and changes no existing row.
  - `MIGRATION_24_25`: Creates the empty `entity_candidates` table and adds `import_tasks.pageTags` (`'[]'`). It changes no stored entity.
  - `MIGRATION_25_26`: Creates the empty `entity_aliases` and `entity_merge_dismissals` tables and adds `discover_snapshot_meta.stale` (`0`). It changes no stored entity.
  - `MIGRATION_26_27`: Creates the empty `bookmark_enrichment_queue` table. It changes no stored entity.
  - `MIGRATION_27_28`: Adds `rss_feeds.acquisitionXmlFailures` (`0`). It changes no stored row.
  - `MIGRATION_28_29`: Adds nullable `collections.pinnedAt`. Every existing collection stays unpinned.
  - `MIGRATION_29_30`: Creates the empty `keyword_tagging` and `keyword_run_additions` tables and builds `entity_candidates` anew, because `source` joins its primary key. Every existing candidate becomes a `PAGE` row.
  - `MIGRATION_30_31`: Adds `keyword_tagging.attempts` (`0`). It changes no stored state.
  - `MIGRATION_31_32`: Adds `keyword_tagging.emptyAtStart` (`0`) and creates the empty `keyword_run_result` table. It changes no stored state.
  - `MIGRATION_32_33`: Renames `rssPublishedAt` to `publishedAt` in `bookmarks`, `trashed_bookmarks`, and `import_tasks` and adds `publishedDateOnly` and `publishedSource`. An existing date becomes an exact `FEED` date. All three columns are `NULL` without a date.
  - `MIGRATION_17_18`: Maps legacy `READY`, `WAITING_AI`, `PROCESSING_AI`, and awaiting-acquisition `ERROR` tasks to `QUEUED` and resets modes to `DIRECT`.
