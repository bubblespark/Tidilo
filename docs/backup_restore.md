# Library Backup and Restore

Settings > Data Management > **Backup & restore** (`Screen.BackupRestore`, route `settings_backup`) saves the whole library to one file that the user places through the system file picker, and restores such a file into an empty or used library. The same screen adds the bookmarks of a browser's bookmark export file (§9). Nothing else leaves the device. A restore or an add only adds: it never changes the text, keywords, note, Like, or dates of a bookmark already in the library.

The UI never calls this Import or Export: Import means saving a URL.

| Part | File |
| :--- | :--- |
| Screen, progress, results | `ui/screens/settings/BackupRestoreScreen.kt`, `RestoreDialogs.kt` |
| Run handling, state, cleanup | `data/backup/BackupRepository.kt` |
| File content | `data/backup/BackupSnapshotWriter.kt`, `data/db/BackupDao.kt` |
| Reading and checking a file | `data/backup/BackupFileReader.kt` |
| Comparing with the library and writing it | `data/backup/BackupRestorer.kt` |
| Storage app and marker access | `data/backup/AndroidBackupStorage.kt` |
| Browser bookmark files: reading, naming, writing, enrichment | `data/backup/BrowserBookmarkTransfer.kt`, `data/browserimport/BrowserBookmarkParser.kt`, `BrowserBookmarkRules.kt`, `BrowserBookmarkAdder.kt`, `BookmarkEnricher.kt`, `BookmarkEnrichmentScheduler.kt`, `BookmarkEnrichmentWorker.kt` |

---

## 1. File Format (Version 1)

One UTF-8 JSON object, uncompressed. The suggested name is `tidilo-backup-YYYYMMDD-HHmm.json` in local time. `version` belongs to this format and does not follow the Room schema version.

```json
{
  "format": "tidilo-backup",
  "version": 1,
  "exportedAt": 1797206400000,
  "appVersion": "0.6.3",
  "includesPrivate": true,
  "bookmarks": [
    {
      "id": "…", "url": "…", "title": "…", "description": "…", "note": "…",
      "category": "Article", "subcategory": "Tech", "entities": ["Android"],
      "isPrivate": false, "isLiked": true,
      "createdAt": 0, "updatedAt": 0, "lastInteractedAt": null,
      "ogImageUrl": null, "rssFeedId": null,
      "published": { "at": 0, "dateOnly": false, "source": "PAGE" },
      "collectionIds": ["…"],
      "pageTags": ["…"],
      "taggingState": "CHECKED",
      "modelCandidates": [{ "value": "…", "percentage": 0.8 }],
      "events": [{ "type": 2, "surface": 1, "at": 0 }],
      "suppression": { "until": null, "permanent": true }
    }
  ],
  "collections": [{ "id": "…", "title": "…", "description": "…", "presetIconId": "folder", "customSymbol": null, "colorIndex": 0, "createdAt": 0, "updatedAt": 0, "pinnedAt": null }],
  "feeds": [{ "id": "…", "url": "…", "title": "…", "enabled": true, "subscribed": true, "iconUrl": null, "siteUrl": null }],
  "domains": [{ "domain": "…", "isPrivate": false, "displayName": "…" }],
  "aliases": [{ "fromKey": "…", "fromValue": "…", "fromPrivateOnly": false, "toKey": "…", "toValue": "…", "createdAt": 0 }],
  "dismissals": [{ "firstKey": "…", "secondKey": "…", "reason": "USER", "createdAt": 0 }],
  "topicMutes": [{ "axis": 1, "key": "…" }]
}
```

- Every key is always written. A missing value is `null`, and an empty list is `[]`. `suppression` is `null` for a bookmark that is not hidden from Discover. A missing or non-boolean `includesPrivate` is read as `true`.
- Times are epoch milliseconds. Bookmarks are ordered by ID, and `events` by time.
- `type`, `surface`, and `axis` are the persisted append-only codes `EngagementType`, `EngagementSurface`, and `TopicAxis`.
- `pageTags` holds only the bookmark's entity candidates from page tags; no name of the keyword model appears there. `entities` keeps the stored order.
- `taggingState` is `"CHECKED"`, `"LEFT_OVER"`, or `null` (no state). A bookmark that was waiting is written as `"LEFT_OVER"`.
- `modelCandidates` holds the bookmark's candidates and suggestions from the keyword model, each with `value` and `percentage` (from `0` to `1`).
- `published` is the [publication date](data_models.md#16-publication-date-datapublisheddatekt), or `null`. `source` is `"PAGE"`, `"FEED"`, or `"TEXT"`. Files from before it hold `rssPublishedAt` instead, which is read as a `FEED` date. Older app versions ignore `published`.
- Derived values (domain, search fields, image key) are not written.
- `subscribed: false` marks an unsubscribed feed, written only because a saved bookmark still belongs to it. `enabled` is the fetch switch and is independent of it.
- `rssFeedId` can name a feed that is not in `feeds`, because the feed was left out (§2).

**Left out:** image and icon caches, Trash, search history, notifications, unfinished URL imports, AI usage statistics, keyword-tagging run records (`inRun` and run additions), Discover snapshots and map, RSS receipts, and all app settings.

---

## 2. Without Private Content

**Include Private content** is on by default. While it is on, Private items are saved and counted even when Private content is hidden in the app. While it is off, nothing known only from Private content may appear in the file, including what a deleted Private bookmark left behind. A "saved bookmark" below is one that is not Private.

| Item | Saved when |
| :--- | :--- |
| Bookmark, with everything nested in it | It is not Private. A bookmark that the user made public on a Private domain is saved |
| Domain setting | The domain is not Private and a saved bookmark uses it |
| Feed | Neither its feed URL nor its site URL is on a Private domain. Blanking them is not enough, since the title names the site too. When only the icon URL is on one, `iconUrl` becomes `null` |
| Alias | The source was not Private-only, and a saved bookmark holds the target |
| Dismissed pair | Saved bookmarks hold both keywords |
| Muted topic | A saved bookmark holds the keyword, subcategory, or domain, and a muted domain is not Private |
| Collection | Always, because the Library shows collection names even while Private content is hidden |

As a result, display names, mutes, and aliases that nothing uses are not saved while the switch is off. Feed domains match Private domains by `DomainIconManager.extractDomain`, like bookmark domains, but ignore the letter case of the URL, which a feed's XML can write in any way.

---

## 3. Writing the File

1. The library is read in one transaction, 100 bookmarks at a time, and streamed into a temporary file in `noBackupFilesDir/backup`. The cache directory is not used, because the system or Storage > Clear cache could empty it during a run. On the first start after an update from a version with file-based storage, the backup waits until that data is in Room.
2. Only when the temporary file is complete and the transaction has ended, the destination is opened with mode `wt`, which empties it, and the file is copied. A slow storage app therefore holds up no database write, and nothing before this point changes an existing file.
3. The run succeeds only after the destination was closed without an error.

**Temporary file.** It can hold Private content. It is deleted after success, failure, and Cancel. One left behind by a kill is deleted at the next app start.

**Destination after a failure or Cancel.** The picker can also return an existing file, such as an older backup:

| Situation | Destination |
| :--- | :--- |
| This run opened it | Deleted |
| Not opened, size reported as 0 (a new file) | Deleted |
| Not opened, any other size or an unknown one | Kept |

Deleting is best effort, since the storage app can refuse.

**Counts.** The result names the file and shows bookmarks, collections, and subscriptions. Subscriptions include feeds whose fetching is off; only unsubscribed feeds are not counted.

**Errors.** No space for the temporary file has its own message. Any other error, including one from the storage app, reports that the file could not be written.

---

## 4. Runs and States

`BackupRepository` is process-wide and allows one run at a time, whatever its kind (`RunKind`: backup, restore, browser bookmarks). `state` is the only source of truth, and the screen draws it: leaving and reopening the screen, or losing the Activity, shows the current progress or result again.

| State | Screen | Next |
| :--- | :--- | :--- |
| `Idle` | Backup and Restore sections | `Running` |
| `Running` (`COLLECTING`, `SAVING`; `READING`, `RESTORING`, `ADDING`) | Progress | `Finished`, `Failed`; `Confirming`, `Restored`, `RestoreFailed`; or `Idle` after Cancel |
| `Confirming` | Restore or browser bookmarks confirmation | `Running` (`RESTORING`, `ADDING`), or `Idle` on Cancel or Back |
| `Finished`, `Failed`, `Restored`, `RestoreFailed` | Result | `Idle` on Close |
| `Interrupted` | Startup notice dialog on Discover, Library, or Backup & restore | `Idle` on Close or Open Backup & restore |

- `launchRun` starts a run and hands it to a function with the steps. A restore or a browser bookmarks run is one run from the copy to the result (`transfer`, with a `FileTransfer` for the library side); it waits for the user's choice in between. `confirmRestore` and `confirmBrowserBookmarks` each complete only a run of their own kind.
- A run changes the state, marker, and temporary file only while it is the current one (`ifCurrent`). A cancelled run that a storage app still blocks can return at any time without touching the next run.
- **Cancel** returns to `Idle` at once, even when the storage app does not respond, and shows a short snackbar ("Restore cancelled. Nothing was changed." for a restore; "Backup cancelled." for a backup, without claiming the file was deleted). If the run had already ended, its restore was already committing, or an interrupted-run message takes over, no cancel message is shown and the result stays.
- A new run on the same destination first waits for cancelled runs on it. When they return, they leave the file to the new backup instead of deleting it, and the new backup deletes it if it fails. A restore waits too, but never takes over or causes a deletion. This wait can be cancelled. Other destinations do not wait.
- The screen opens one file picker at a time. If the chosen file cannot start a run, a message says so, and the file is deleted when its size is reported as 0 and no run uses it.
- **Cancel during a restore** rolls the transaction back. Its last step closes Cancel off: from then on Cancel does nothing and the result follows, so it can never report "nothing changed" for a restore that was committed.
- `cancel` is called on the UI thread, so it neither touches files nor waits for a run that does.

Limit: when a storage app never responds again, a cancelled run cannot delete its file. An incomplete file can then remain without a message.

### Interruptions

| Event | Behavior |
| :--- | :--- |
| Rotation, resizing, theme change | The run goes on |
| Home, switching apps, screen off | The run goes on while Android keeps the process. There is no foreground service |
| Process ends | The run stops and does not resume |

A marker (`kind`, the `RunKind` name, and the file name) is stored before the work starts and cleared once the result is on a resumed screen, or on Cancel. It is also cleared while a restore waits for the confirmation, since nothing is at risk then. A marker found at process start becomes `Interrupted`. At the next app start, once the app is resumed on a settled Discover or Library screen (waiting until any pending notification navigation, foreground share navigation, manual URL dialog, or expanded navigation rail clears), a dialog names the file once with **Open Backup & restore** and **Close**. Opening an error notification (`Notifications` or `RSS` settings) reaches its destination without interrupting it; the marker stays until the user reaches Discover, Library, or Backup & restore. If the user is already on Backup & restore when `Interrupted` arrives, the dialog shows **Close** only. Closing or opening Backup & restore returns the state to `Idle`, and seeing the dialog on a resumed screen clears the marker so neither the next start nor the next visit to Backup & restore repeats it. The run may have finished just before the kill, so the text does not claim a failure. For a restore, it says that restoring the same file again is safe; for browser bookmarks, that adding the same file again completes it without duplicates. A kind this version does not know reads as a backup.

A run requested before the old marker was read gives way to this message, so it cannot replace the marker unseen. When a marker cannot be saved, the run fails before the destination is opened.

---

## 5. Progress Screen

- A full-window edge-to-edge dialog with a Material 3 circular indicator, the current step, and the bookmarks processed out of the total. The indicator is determinate while the library is read or written, and indeterminate before the total is known and while a file is copied or checked.
- **Cancel** is the only control. The dialog window keeps touch, keyboard, and TalkBack away from what is behind it, and Back does nothing. The display stays on.
- TalkBack announces each step through a polite live region, but not the running count.
- While this screen shows a run, the restore confirmation, or a result, a tapped notification is deferred by the rule of manual URL entry (`notificationDeferred` in `TidiloApp`): it opens when the user is back on Discover or Library. A run that is not on screen defers nothing.

---

## 6. Restoring

1. The picker accepts any file type, because storage apps report JSON files in many ways.
2. The chosen file is copied to a temporary file (§3) and checked. Nothing is written yet. All later steps read the copy, so it does not matter when the original changes or a storage app is slow. The chosen file is never changed or deleted.
3. The confirmation shows the file name under the title, the backup time, whether the backup was made without Private content (`includesPrivate` is `false`), the number of bookmarks, collections, and subscriptions, how many bookmarks are new or already here, the number of unreadable items when there are any, and the options.
4. Everything is written in one Room transaction under `DiscoverRepository.withSnapshotLock`, 500 bookmarks at a time. Every comparison with the library is repeated inside it, since an RSS fetch can run while the confirmation is open. Other writers wait and then go on.
5. After the commit, the in-memory Private domains take over the committed rows without reading the table again, the result is shown, and Discover and the RSS schedule are refreshed. A kill in between loses nothing: the Discover stale mark is part of the transaction, and startup reloads the rest.

### Options

| Option | Effect |
| :--- | :--- |
| **Restore reading history** (on) | Added bookmarks keep their last interaction and events. Off: they have neither, and events the device still has for them from a copy in Trash are deleted |
| **Restore collections only** (default) | Bookmarks already here keep their memberships. A deleted collection can come back empty |
| **Restore collections and reassign bookmarks** | Bookmarks already here are also added to the collections they were in. No membership is removed |

**Restore reading history** appears only when at least one bookmark is new. The collection choice appears only when at least one bookmark already here would gain a membership. Like, hidden cards, and muted topics are restored with either setting. No `COLLECTION_ADD` event is recorded.

### What Is Added

| Item | Already here when | Then |
| :--- | :--- | :--- |
| Bookmark | Same URL in the Library | Skipped. A second entry with the same URL in the file counts as already here |
| Collection | Same ID | Skipped, its pin included. An added one is pinned as in the file while fewer than 3 collections are pinned, the file's earliest pins first |
| Feed | Same URL | Articles attach to it. An unsubscribed one is subscribed again when the file has it as subscribed, without its old validators, which would hide articles behind a 304 reply |
| Domain setting | Same domain | Private if either side is. An empty display name is filled |
| Alias | Its source is a keyword, alias source, or alias target here, or its target is an alias source | Skipped, so no chain can form |
| Dismissed pair, muted topic, hidden card | Same key or bookmark | Skipped |

- **IDs.** An ID does not identify a bookmark: early builds used the sample's ID `b1` for another page. When another URL uses the ID in the Library or in Trash, the bookmark gets a new ID, and everything nested in it follows.
- **Untouched sample.** The sample bookmark that versions up to 0.6.5 added to an empty library counts as missing while it was never edited (`updatedAt` equals `createdAt`, no Like, no collection). It is removed first, so its keywords block no alias, and comes back when the file has it. A sample with the same `createdAt` as the file's copy came from this file and stays, so a second restore adds nothing.
- **Private.** Bookmarks already here become Private only when this restore turns their domain Private. An added bookmark keeps the flag of the file when the file lists its domain as Private, and becomes Private when only the device does. A bookmark the user made public therefore stays public.
- **Keywords.** Aliases are added before bookmarks. Page tags and `modelCandidates` become entity candidates directly, without promotion, so keywords of other bookmarks do not change. Every added bookmark gets the exact `taggingState` of the backup (`WAITING` becomes `LEFT_OVER`; `null` clears any older state left on the device for the same ID), with its run record cleared; a restore never starts tagging by itself.
- **Events** of one bookmark are inserted by time, because maintenance takes the highest row ID for the latest one. Events left from a copy in Trash are merged by count, since former counters were migrated to several identical rows.
- **RSS dates.** Every added article starts over on the day of the restore, or most would expire in the next maintenance run. A read one gets the restore time as `lastInteractedAt`; an unread one as `createdAt`, 1 ms apart in the old order. The publication date and all other bookmarks keep their dates.
- A bookmark whose feed is not in the file is restored as a manual bookmark.

### Result

Bookmarks added and already here, collections that were created or gained bookmarks (labeling created collections as created, and showing both created and added count when a created collection also gained bookmarks), subscriptions added, and the items that could not be read. When nothing was added or changed (no bookmark, collection, subscription, keyword alias, merge dismissal, muted topic, or Private domain policy), the title is "Nothing new to restore" instead of "Library restored". If a subscription was added while automatic fetch is off, a note says so with an **Open RSS settings** button that closes the result and opens RSS settings. The result is not stored.

### Files That Cannot Be Used

| Case | Message (`RestoreFailure`) |
| :--- | :--- |
| Not JSON, cut off, another format, no `bookmarks` | `DAMAGED` |
| The storage app does not deliver the file | `UNREADABLE` |
| Newer `version` | `NEWER`. Format and version are read before any item, wherever they are in the file; reports that nothing was changed |
| No space for the temporary file | `NO_SPACE` |
| Error while writing | `WRITE`. Everything is rolled back |

---

## 7. Items in the File

Sections can come in any order. An item without a required value is skipped and listed with its name, its URL underneath when present and distinct from the name, and the reason; a bad optional value costs only itself.

| Item | Required | Defaults of other values |
| :--- | :--- | :--- |
| Bookmark | `url` (HTTP or HTTPS), `title`, `isPrivate` | `id`: new. `createdAt`: `exportedAt`, else the restore time. `updatedAt`: `createdAt`. Unknown category: none. Unknown `taggingState`: none (`WAITING` becomes `LEFT_OVER`). `modelCandidates`: empty; entries without a non-blank `value` or a `percentage` in `0..1` are dropped. Unknown event type: event dropped. Unknown surface: `UNKNOWN` |
| Collection | `id`, `title` | Unknown icon: `folder`. Unknown color: 0. `pinnedAt`: not pinned (files from before pins do not have it) |
| Feed | `id`, `url` | `title`: the URL. `enabled`, `subscribed`: `true` |
| Domain | `domain`, `isPrivate` | |
| Alias | `fromKey`, `fromValue`, `fromPrivateOnly`, `toKey`, `toValue`; `toKey` is the key of `toValue` | |
| Dismissed pair | `firstKey`, `secondKey` | `reason`: `USER` |
| Muted topic | `axis`, `key` | Unknown axis: dropped |

- A Private flag is required because restoring the item as public could expose it.
- URLs are checked only for the scheme and a host; a user name or a port alone is no host. `java.net.URI` rejects some that the app could save.
- **Masking.** While Private content is hidden, the name of an unreadable item is replaced by "Private item – tap to show" with a decorative lock icon (TalkBack reads only the masked text and reason), and its URL is hidden too when the item is Private, its domain is Private in the file or on the device, or its Private state is unknown, as for every dismissed pair and muted topic. The reason stays visible. A tap reveals one row (both name and URL), and leaving the screen masks it again. Collection names are never masked, since the Library always shows them.

---

## 8. Compatibility

A backup made with 0.6.3 must stay restorable in every later version.

- **Keep reading.** Every version reads format version 1 and all later ones up to its own. Unknown keys are ignored and missing optional values get their default, so adding an optional value does not raise `version`.
- **Raise `version` when a meaning changes.** An app update converts the database but not backup files. A change to the meaning of a saved value, such as renaming a category, reusing a code, or building keyword keys differently, raises `version` and converts older files on reading, in the same pull request.
- **Sample file.** `app/src/androidTest/assets/backup-v1.json` uses every original key, category, code, and icon of version 1; it does not include optional values added later (such as `pinnedAt`, `taggingState`, `modelCandidates`, and `published`). An Android test restores it completely. The JVM test `BackupSampleCompatibilityTest` checks that its values still mean the same, because pull requests run only JVM tests. Never edit the file to make a later change pass.

---

## 9. Adding Browser Bookmarks

**Add browser bookmarks** reads the HTML file that every desktop and mobile browser exports (Netscape Bookmark File format) and adds its bookmarks. The UI never calls this Import: Import means saving a URL. Page details are fetched afterwards in the background from `bookmark_enrichment_queue` ([data_models.md](data_models.md)).

### Flow

1. The picker asks for `text/html` but accepts any type, since some storage apps report the wrong one.
2. The file is copied to a temporary file and read as in §6. Copying stops at 20 MB (`TOO_LARGE`). Nothing is written yet.
3. The confirmation shows the file name, the number of bookmarks and of collections the folders would make, how many bookmarks are new or already here, how many items cannot be read, and the options.
4. **Add** writes the bookmarks, collections, memberships, and queue rows in one Room transaction under `DiscoverRepository.withSnapshotLock`, 500 bookmarks at a time. Every comparison with the library is repeated inside it. The Discover stale mark is part of the transaction; Discover is recomputed after the commit.

### Options

| Option | Effect |
| :--- | :--- |
| **Folders** (shown when the file has folders): **Turn folders into collections** (default) or **Don't create collections** | Without collections, no membership is written |
| **Bookmarks already in the Library** (shown when collections are on and at least one bookmark already here would gain a membership): **New bookmarks only** (default) or **Also add existing bookmarks to the collections** | Like the collection choice of §6. No membership is removed |
| **Fetch page details** (on; shown when at least one bookmark is new) | One queue row per added bookmark. Off: bookmarks keep only what the file holds |

### File

`BrowserBookmarkParser` reads the file with jsoup's `StreamParser` and drops each link once read, so a large file never becomes a full DOM.

| Source | Result |
| :--- | :--- |
| Charset | BOM, else `charset=` in the first 4 KB, else UTF-8 |
| `<A HREF>` | Only when the raw `HREF` starts with `http://` or `https://`; then `WebPageParser.normalizeUrl`. Other schemes (`chrome://`, `javascript:`, `place:`, `file:`) and broken URLs are unreadable items |
| Text of `<A>` | Title; the URL when empty |
| `ADD_DATE` | `createdAt` and `updatedAt`. Missing, zero or less, or in the future: the time of adding minus the position in the file in ms, so the file's first bookmark is the newest. Repeated dates step back 1 ms the same way |
| `<DD>` after a link | Note. A `<DD>` after a folder heading describes the folder and is ignored |
| `TAGS` (Firefox) | Entity candidates, like page tags, without promotion |
| Everything else (`ICON`, `LAST_VISIT`, …) | Ignored |

The same URL in several places is one bookmark, with the first occurrence's title, date, note, and tags, in each folder's collection. A file without the `NETSCAPE-Bookmark-file-1` doctype or without any `<A HREF>` is rejected (`NOT_BOOKMARKS`).

### Folders

Only folders that directly hold bookmarks become collections. Nested folders are flattened. Browser folders, and the bookmarks directly in them or in the root list, make no collection. A browser folder is a root-level `<H3>` marked `PERSONAL_TOOLBAR_FOLDER` (the bookmarks bar) or `UNFILED_BOOKMARKS_FOLDER` (Firefox's Other Bookmarks), recognized by the marker and not by its name, which changes with the UI language. Chrome and Edge write the contents of Other bookmarks and Mobile bookmarks directly into the root list, and Firefox writes the Bookmarks Menu as the root list, so the user's own folders there sit at the root and do become collections. Naming and reuse follow [collections.md](collections.md).

### What Is Added

| Case | Behavior |
| :--- | :--- |
| Same URL in the Library | Skipped; it keeps its title, description, note, keywords, Like, and dates. Only memberships are added, by the option |
| Same URL only as an RSS article | Moved into the Library as a manual save of the URL does ([rss.md](rss.md)), so RSS retention no longer deletes it; otherwise as above, and counted as already here |
| Only in Trash | Added as new. The Trash row stays |
| Saved by a manual save or share at the same time | No special handling: that save's own duplicate check finds the bookmark |

Added bookmarks have an empty description, no image or classification, no Like, no `lastInteractedAt`, and no engagement events. They are Private when their domain is Private here. While the [keyword model](keyword_model.md#the-job) is on, they wait for it: it reads them once their page details have arrived or failed, or at once when fetching details is switched off.

### Result

Bookmarks added and already here, collections created or extended with their counts, a line saying that descriptions and images arrive in the background when the queue got rows, and the unreadable items with the masking of §7: an item is masked when its domain is Private here, also for a broken URL. The title is "Nothing new to add" when no bookmark or membership was added.

### Filling In Page Details

The unique WorkManager work `browser-bookmark-details` (`BookmarkEnrichmentWorker`, logic in `BookmarkEnricher`) drains `bookmark_enrichment_queue`. It is scheduled after an add, at app start, and when the RSS settings are saved, and the finishing worker schedules the next run itself. A run already going gets one more run appended, since it may have passed its last look at the queue. Each of these calls also writes the summary below when nothing waits any more, so failed rows left by a kill are reported at the next start. A run whose [job was lost](keyword_model.md#a-lost-job) appends one more run and ends before its first request.

- **Fetch.** `WebArticleExtractor`, as a Direct save, newest bookmark first, at most 4 at a time, 30 s per bookmark. It uses its own `DirectArticleNetwork` transports, apart from the shared one of manual saves, shares, and AI review, so those never wait behind it.
- **Wi-Fi only.** The RSS **Fetch only over Wi-Fi** setting applies. The work has `RssScheduler.constraints(wifiOnly)`, and each request picks a network as RSS does (validated Wi-Fi first; none on mobile data while the setting is on), binds a transport to it (`HttpEngine.bindToNetwork`), and checks the setting and the transport again right before it starts. Without an allowed network the run stops, counts no attempt, and tries again after a minute at the earliest. Saving the settings with another Wi-Fi value replaces the work, which cancels a running request without counting an attempt.
- **What is filled.** Only fields that are still empty when the page arrives, re-read in the write transaction: the description (the page description, else the lead of its body), `ogImageUrl`, the publication date, and the standard category and subcategory when both are empty. Page tags become entity candidates after the file's `TAGS`, and corroborated ones are promoted as for a Direct save; a promotion leaves `updatedAt` alone. Title, URL, note, Like, dates (`updatedAt` too), memberships, and `isPrivate` never change. A bookmark deleted meanwhile is skipped. Images and icons are left to on-demand recovery. Discover is marked stale once at the end of a run that filled any bookmark.
- **Retries.** A transient failure (timeout, connection error, HTTP 408, 429, 5xx) increments `attempts` and sets `retryAt` 15 min after the first failure and 1 h after the second; the third makes the row `FAILED`. A permanent failure (any other HTTP status, a host that does not resolve, not HTML, a challenge page, or no readable content) makes it `FAILED` at once. A larger page is read up to its first 2 MiB, as a Direct save. A request that fails because its network went away, or is no longer allowed, counts no attempt and waits like a run without a network. When only later `retryAt` rows remain, the next run is delayed until the earliest.
- **Summary.** When no row is `WAITING` and at least one is `FAILED`, one transaction writes a single Notification history row and deletes the `FAILED` rows ([notifications.md](notifications.md)). The bookmarks stay. Nothing is written to `import_tasks`, so Needs attention shows nothing, and there is no OS notification.

### Failures

| Case | Message |
| :--- | :--- |
| Not a browser bookmark file, empty, or no link | Not a browser bookmark file |
| Larger than 20 MB | Too large |
| The storage app does not deliver the file | As §6 (`UNREADABLE`) |
| No space for the temporary file | Not enough space to read the file |
| Error, Cancel, or kill while writing | Everything is rolled back |

