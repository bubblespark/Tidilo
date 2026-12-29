# Android OS Notifications

Tidilo registers three independently configurable Android notification channels. Settings > Notification uses `ic_notifications` in the standard circular card icon container and opens a dialog ([ui_settings.md](ui_settings.md#1-settings-root-settingsscreenkt)) whose button opens the app's system notification settings. It launches from the Activity, preserving Back navigation to Tidilo; non-Activity hosts use `FLAG_ACTIVITY_NEW_TASK`. `MainActivity` does not request `POST_NOTIFICATIONS` on cold launch or during manual URL import; instead, `RssSettingsScreen` offers a one-time contextual explanation dialog when **Automatic fetch** moves from Off to an interval or after completing initial feed registration (`RssInitialFetchDialog`), requesting `POST_NOTIFICATIONS` only upon confirmation and recording completion (`tidilo_notifications.permission_requested`) on either confirmation or dismissal. Denial, dismissal, or a blocked channel never prevents RSS scheduling, fetching, or URL ingestion.

| Channel | Event | Tap destination |
| --- | --- | --- |
| Import Errors | Manual import failure, or aggregated RSS article acquisition failures | Notification |
| RSS Scheduled Updates | An automatic fetch completes having saved at least one article | Library |
| RSS Errors | Feed XML acquisition/parsing failure disables a subscription | RSS Settings |

The channel names (shown above in English) are also the titles of their notifications. Titles, texts, and channel names use the [language of the app](ui_settings.md#1-settings-root-settingsscreenkt), also when a worker starts the process without a screen. Error reasons inside a text stay as reported, mostly in English. A change of language renames the channels (`TidiloApplication.onConfigurationChanged`); notifications already shown keep their text.

Startup cancels legacy AI-waiting and AICore error notifications and removes their channels. An unpublished RSS summary waits for eligible prepared legacy AI items to leave the recovery queue. A successful recovery records its direct save in the same transaction.

## RSS logical operations

Automatic fetches, Fetch Now, and registration's initial feed acquisition use identical error aggregation. Only an automatic fetch posts a completion summary, and only when it saved at least one article; every automatic summary shares the tag `rss_auto`, so a newer one replaces the older one, and updating a notice that is still shown does not alert again (`setOnlyAlertOnce`, set for every category). Fetch Now shows its result on RSS Settings instead (see [rss.md](rss.md#settings-and-acquisition)); initial acquisition shows none. RSS workers do not invoke AICore.

Room 13 adds `rss_notification_runs` and `rss_notification_items`. Each article's notification outcome is committed atomically with its direct save or acquisition error. The run/item primary key prevents retry duplication. Staging records ownership by the original unfinished logical run, so resumed acquisition workers and explicit article retries update that original run. A recovered article replaces its earlier error outcome. Duplicate or policy-excluded articles resolve previous errors without increasing successful-save counts. XML disable events belong to the current operation and are committed with the feed state. Transient Wi-Fi waits, cancellation, time-slice yields, and stale subscription operations do not become errors.

An unfinished logical run retains its original acquisition boundary across worker retries and midnight. An automatic run starts its boundary when its period begins, and Fetch Now persists its request timestamp in WorkManager input. A later start in the same period (`runAttemptCount > 0`) reuses the run it already completed. A completed run is reused if WorkManager retries delivery before recording success, preventing a second zero-item summary. Completion counts successfully committed direct saves, without subtracting whole-library counts or including duplicates, excluded items, or rolled-back saves.

The automatic completion body is:

```text
RSS import completed.
Saved directly: N items.
```

The worker publishes one Import Errors notification for all outstanding article errors in the operation, even for hundreds of articles. It includes the failed-article count and up to three distinct reasons in the app language (`failureText`); the stored diagnostic does not change. A shared URL that could not be added is described the same way (`importErrorText`), including one without a web address, already in Library, or already being saved. Article errors retain the existing retry behavior and do not disable the subscription. XML errors produce one RSS Errors notification with:

```text
Some RSS feeds have been disabled because they failed to import.
Tap here to view details.
```

Completed unpublished runs form a local outbox, reconciled on application startup/foreground return and worker completion. If the final feed was disabled before a crashed worker could finish its run, foreground/startup reconciliation closes the now-inactive runs and recovers their notices even if scheduling cancels the workers. Stable run tags and category IDs make replay replace the same notices without another alert. Blocked notices are not saved for unexpected later delivery. Published accounting older than seven days is pruned.

## Manual imports

The common import outcome path reports invalid HTTP/HTTPS input, acquisition/HTTP failures, duplicate rejection, and other import failures with a concrete error reason. When someone waits for the import (Manual Import, or a share with the sharing animation), a page that is already saved or still being saved posts no OS notification, because the result is on screen; failures always post one. The Notification history records duplicates found in the library or the queue either way. With the sharing animation off, `ShareReceiverActivity` reports invalid share envelopes/text itself; repository failures are not reported twice. The former queued success and `Bookmark added` OS notifications and legacy Import Notifications channel are removed.

For a saved duplicate or an RSS promotion, Notification history offers **Open saved page**, which opens the active bookmark by its recorded ID. Older history without a bookmark ID resolves by URL. Either path reports when the saved page is no longer available instead of navigating. Manual Import shows its result in the dialog over Library. Both entry points open Bookmark Detail, where the existing Collection action is available.

Manual AI review reports generation errors inside the review screen.

## Keyword model

When the app wants another [keyword model](keyword_model.md) than the one on the phone, its start adds one unread row to the Notification history, once per wanted model (`announceKeywordModelUpdate`). There is no OS notification. The row is stored in `import_notifications` with `type = INFO`, empty `url` and `domain`, and the message `Keyword model update`. It shows no URL and has the button **Open Keyword model**.

When the [check of a downloaded model](keyword_model.md#check-of-a-downloaded-model) ends below its limit while the Keyword model screen is not on the display, the download job adds one unread row of the same form with the message `Keyword model decision` (`announceKeywordModelDecision`). An app in the background counts as not on the display.

## Page details of added browser bookmarks

Filling in the page details of added browser bookmarks ([backup_restore.md](backup_restore.md) §9) reports failures once, not per bookmark, and posts no OS notification. When nothing waits any more, one `import_notifications` row is written with `type = INFO`, empty `url` and `domain`, and the stored message `Browser bookmark details failed: <count>`. History shows it with the heading "Browser bookmarks", the text "Page details could not be fetched for N bookmarks" (plural, localized), and its time, without a URL line and without **Open saved page**.

Each notification uses an immutable destination-specific PendingIntent. MainActivity consumes destination intents on cold start and `onNewIntent`, opening Notification, Library, or RSS Settings as specified. Legacy import destination extras are normalized to Notification. The Library rail's bell opens the in-app Notification list; Room history and ordinary Snackbar/Toast feedback remain independent of these OS channels. See [Library Navigation](library_navigation.md) for the Needs attention and History sections, failure explanations, Retry/Delete actions and second-precision creation timestamps.
