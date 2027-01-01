# Bookmark Preview Cache

Bookmark plates (`DiscoverPlate`) in Discover and Library show the bookmark's exact OG image. Without one, they show a poster in the domain accent color that can carry the cached domain icon ([Discover UI §1](ui_discover.md#1-plates-and-posters)).

Missing domain icons now recover through a separate four-worker pipeline after an OG miss; cached icons can display while OG loading is pending. See [Domain Icon Recovery](domain_icon_cache.md).

The poster gradient falls back to the theme primary color when no domain color is available. Broken-image indicators are not used. A bookmark without an OG image URL never displays another bookmark's domain-latest OG image.

## Recovery and shared work

`OgImageStore` (owned by the `File`-rooted `MediaCacheStore` under `data/cache/`, with `OgImageManager` retained as a compatibility facade) resolves relative image URLs against the page URL via `MediaCacheLayout`, preserves query parameters, removes fragments, and derives the SHA-256 `.webp` filename. It first checks exact memory/disk caches. Missing and undecodable cache files are fetched again. A disk load never replaces a bitmap already published to the memory cache for the same key; it returns the published instance so concurrent callers share one bitmap. `processAndSaveOgImage` uses this same path during import, while `MediaColorPalette` (`DetailHeroPalette`) computes invalidation-safe accent and hero-edge colors from pure RGB pixel arrays (`IntArray`) without `android.graphics.Bitmap` dependencies.

`CoalescedFetchCoordinator<T>` shares requests by the OG store's cache generation (`ogGeneration` on `MediaCacheRevisionBus`, isolated from domain icon cache clears while `MediaCacheStore.clearCache()` advances the unified UI `generation` once) and image key, independently of the page's domain. A four-permit semaphore covers network access, image compression, and publication. A queued caller leaving composition cancels its interest; a shared request is cancelled only when its final caller leaves. Actual HTTP work disconnects on cancellation, and the permit is retained until its blocking worker exits.

The transport accepts HTTP/HTTPS, follows at most ten redirects, limits the response to 10MiB, and applies a 10-second timeout. Images retain the existing maximum dimension of 640px and WebP output strictly below 50KiB. Files are published through atomic temporary-file replacement.

## Failures and clearing

- Invalid image data, compression failures, oversized images, and HTTP 4xx responses other than 408/429 are suppressed for the process session.
- Other download/storage failures, including offline errors, timeouts, 408/429, and HTTP 5xx, suppress another attempt for 60 seconds.
- Backoff expiry permits a subsequent request; it does not start an automatic background retry timer.
- Cancellation and obsolete generations do not create failure records.
- Clearing image caches invalidates queued/active shared work and resets failure suppression. Old-generation disk writes, memory publications, and failure records are rejected.
- Cache clearing provides temporary storage relief. Preview images are downloaded again when their bookmarks are displayed; bookmarks and notes remain unchanged.
- Cache invalidation returns `null` to still-active callers; cancellation of the caller itself continues to propagate. Exact-image updates are broadcast over a single shared notification stream (`_exactImageUpdates: MutableSharedFlow<String>`) backed by a bounded fallback queue (`MAX_PENDING_FALLBACK_KEYS = 128`) and a global overflow reconciliation signal (`RECONCILE_ALL_KEY`), avoiding unbounded per-key `StateFlow` retention while guaranteeing delivery under saturation. Pending fallback keys are cleared before publishing a new cache generation, which recreates card subscriptions. Completion observers retain the displayed bitmap when their domain's memory entry is absent.

While an image loads, a plate shows an empty frame and Detail keeps a place for the banner. The UI cannot tell an image from the disk from a downloaded one, so the time the empty frame was visible decides whether the image is shown at once or comes into focus ([Discover UI §1](ui_discover.md#1-plates-and-posters), [Bookmark Detail §2](ui_bookmark_detail.md#2-seamless-hero-banner-ogimage-lighting--watermark-fallback)).

Cards recreate image state (`rememberOgImage` via `LocalCacheVisualSource.current`) only when the page/image identity or cache generation changes. When a bitmap is already present in the in-memory `LruCache`, cards take a fast path that skips launching `loadOrFetchOgImage` on `Dispatchers.IO` and only listens for exact-image invalidation/update events. Exact-image completion notifications update the bitmap without restarting the active producer. Domain-wide completion notifications remain available for compatibility but do not drive grid image producers.

The database schema and persisted `ogImageUrl` are unchanged. No page metadata is re-scraped and no AI inference or content upload is involved.

## Verification

JVM tests cover the four-worker limit, deduplication, disk-load/publication races keeping one bitmap instance, partial/all caller cancellation, queued cancellation, transient failure expiry, permanent suppression, and generation reset. Android integration tests exercise actual bitmap decoding, WebP encoding, disk recovery, import/UI sharing, strict-key isolation, invalid-data suppression, and stale-generation rejection.

## RSS acquisition context

RSS acquisition passes a request-scoped network transport through OG downloads and redirects. In-flight identity additionally includes the compatible transport scope; disk/memory keys remain shared. Normal RSS uses its Wi-Fi policy, while explicit initial-fetch permission belongs only to its durable operation. Manual imports retain their default transport. Optional image failure does not change the article import mode or trigger AICore.
