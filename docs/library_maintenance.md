# Daily Library Maintenance

Tidilo schedules one unique, network-independent WorkManager request for local midnight. Android may delay execution. The RSS fetch interval, Wi-Fi-only policy, disabled subscriptions, and automatic fetch Off do not disable maintenance. Startup ensures the request exists without deleting content. Clock/timezone changes realign future idle requests; overdue, running, and retrying work stays pending. Successful execution targets the next local midnight. All age thresholds use elapsed 24-hour days, not calendar date changes.

## RSS article retention

Only active bookmarks with a non-null `rssFeedId` are eligible for automatic article deletion:

- Without `lastInteractedAt`, delete after **10 days from ingestion** (`createdAt`), regardless of publication date.
- With `lastInteractedAt`, delete after **30 days from that timestamp**. Opening Detail, opening the browser, or previewing the summary renews this interval, also from Detail's related bookmarks. Adding a Like also records interest; removing it does not renew the timestamp.
- **Liked bookmarks and bookmarks assigned to any Collection are exempt.** Protection lasts while either condition holds. Removing the last protection resumes the normal age rule without restarting its clock.
- Card display alone does not record interest. Manual bookmarks and RSS bookmarks promoted to manual ownership are not automatically deleted.

Articles added by [restoring a backup](backup_restore.md#6-restoring) start over on the day of the restore: 10 days for unread ones and 30 days for read ones.

Expired articles are permanently deleted without entering Trash, including articles of disabled or deleted subscriptions. Consumed RSS receipts remain, preventing re-import of expired articles. Import tasks and notification history are not deleted by this policy. Existing old articles become eligible on the first maintenance pass after upgrade; there is no additional grace period.

The former per-feed count/unlimited setting is no longer available. Its persisted legacy column remains unused for Room schema compatibility and is never interpreted as a day count.

## Engagement history retention

Each run deletes `engagement_events` rows older than **90 days** (`ENGAGEMENT_RETENTION_MS`), except each bookmark's latest `DETAIL` or `BROWSER_OPEN` event, which is kept at any age so Discover can tell "never opened" apart from "opened long ago". It also deletes rows whose bookmark is neither active nor in Trash, such as purged, permanently deleted, or expired RSS articles. Events of trashed bookmarks are kept so restoring a bookmark keeps its history. The keyword model's tagging states and run record (`keyword_tagging`, `keyword_run_additions`) lose the rows of such bookmarks the same way. Pruning runs after RSS expiration in one transaction and does not change `lastInteractedAt`.

## Entity candidate promotion

Right after RSS expiration, each run promotes [entity candidates](bookmark_classification.md#page-tags-and-entity-candidates) whose skeleton key has since become an entity on an active bookmark (manual tags, AI review, RSS categories). It applies the same Private evidence and 10-entity limit rules as promotion at write time, in one transaction, and deletes each promoted row. The bookmark's updated time stays. Names of the [keyword model](keyword_model.md) take part only while tagging is on.

## Discover history retention

Each run then deletes Discover snapshots older than **30 Discover days** (the history the "not a recent hero" and "pair not shown recently" rules read), "Your map" weeks before the previous week, their meta rows, expired snoozes, and suppressions whose bookmark is neither active nor in Trash. Permanent suppressions of trashed bookmarks are kept so a restored bookmark stays hidden from rediscovery. See [rediscovery.md](rediscovery.md).

## OG image cache retention

Images are disposable cache for both manual and RSS bookmarks. The worker deletes a cached image only when **both** conditions hold:

1. At least **7 days** have elapsed since the file was saved, using its last-modified timestamp.
2. Every active bookmark referencing that canonical image has been inactive for at least **7 days**. The reference timestamp is `lastInteractedAt`, falling back to `createdAt` for unread bookmarks.

A recent reference protects a shared image even when the references use different URL spellings or article domains. Files referenced by Trash or unfinished imports remain protected. An orphan found by scanning still requires 7-day file age. Unknown/zero and future file timestamps are retained. Domain fallback copies use the most recent reference across the corresponding domain, including articles without an exact image. Domain icons and temporary files are outside this scan.

Re-downloading an image creates a new file timestamp and a new 7-day protection interval. Displaying a card does not write an image-use timestamp or extend article retention. Liked/collected articles remain stored, but their old images may still be reclaimed and recovered on demand. There is no cache byte-cap policy in this change.

## Article deletion and failure recovery

Room 20 changes the image-cleanup outbox key to `(imageUrl, articleUrl)`. The non-destructive 19-to-20 migration preserves pending jobs. Relative URLs on different domains and shared images on multiple domains retain all cleanup targets. Jobs are grouped by canonical image identity, and matching unreferenced domain copies are removed before the exact file so retries retain their comparison source.

Article deletion and its image-cleanup outbox entry commit together. After commit, maintenance immediately removes the associated image if no active bookmark, Trash record, or unfinished task references it; this removal does not wait seven days. Shared images remain subject to the normal image-age rule. Matching domain fallback copies are removed only when no domain references remain.

RSS expiration runs in bounded transactions of at most 100 rows. Cache scanning takes narrow reference projections in batches of at most 64 candidate files. Each reference check and removal shares a Room write transaction with engagement, promotion, and Collection edits. `OgImageStore` (`MediaCacheStore.ogImages`) serializes file removal with downloads/cache clearing, checks the selected file timestamp again, invalidates memory/color caches, and prevents old in-flight work from republishing removed images.

Cancellation propagates. File removal failures remain recoverable through the durable outbox or a later age scan, and the worker retries without postponing its pending daily boundary. Attempts are idempotent; a retry is not a second scheduled daily cycle. Cleanup itself does not make network requests.

A run whose [job was lost](keyword_model.md#a-lost-job) at the start of the process ends before its first step and retries after WorkManager's default backoff, at its first three attempts: after 30, 60, and 120 seconds. Android would otherwise freeze it after about 10 seconds. A run that deletes 2,500 of 5,000 RSS articles with their images took 4 to 6 seconds on an emulator and 15 seconds on an LG V30. On the emulator, one that deletes 7,000 of 14,000 froze.

## Implementation and verification

`data/maintenance/RetentionPolicy.kt` defines age predicates. `LibraryMaintenanceRepository` runs article expiration, entity candidate promotion, engagement, tagging state, and Discover pruning, image outbox draining, and image aging in order. `LibraryMaintenanceScheduler` and `LibraryMaintenanceWorker` own scheduling and retries. The worker class is retained for WorkManager's persisted class-name lookup.

JVM policy tests cover exact boundaries, repeated interest, and future timestamps. Android tests exercise real Room/files, Like/Collection protection, deletion rollback, shared references, Trash/task protection, failed removal retry, stale-file snapshots, in-flight download rejection/recovery, unique work, timezone changes, overdue work, and cancellation. Live AICore inference is not required.
