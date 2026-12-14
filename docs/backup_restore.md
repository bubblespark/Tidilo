# Library Backup and Restore

Settings > Data Management > **Backup & restore** (`Screen.BackupRestore`, route `settings_backup`) saves the whole library to one file that the user places through the system file picker. Nothing else leaves the device. Restoring is not implemented yet; the parts of this document that restore builds on are marked **Shared with restore**.

The UI never calls this Import or Export: Import means saving a URL.

| Part | File |
| :--- | :--- |
| Screen, progress, results | `ui/screens/settings/BackupRestoreScreen.kt` |
| Run handling, state, cleanup | `data/backup/BackupRepository.kt` |
| File content | `data/backup/BackupSnapshotWriter.kt`, `data/db/BackupDao.kt` |
| Storage app and marker access | `data/backup/AndroidBackupStorage.kt` |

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
      "ogImageUrl": null, "rssFeedId": null, "rssPublishedAt": null,
      "collectionIds": ["…"],
      "pageTags": ["…"],
      "events": [{ "type": 2, "surface": 1, "at": 0 }],
      "suppression": { "until": null, "permanent": true }
    }
  ],
  "collections": [{ "id": "…", "title": "…", "description": "…", "presetIconId": "folder", "customSymbol": null, "colorIndex": 0, "createdAt": 0, "updatedAt": 0 }],
  "feeds": [{ "id": "…", "url": "…", "title": "…", "enabled": true, "subscribed": true, "iconUrl": null, "siteUrl": null }],
  "domains": [{ "domain": "…", "isPrivate": false, "displayName": "…" }],
  "aliases": [{ "fromKey": "…", "fromValue": "…", "fromPrivateOnly": false, "toKey": "…", "toValue": "…", "createdAt": 0 }],
  "dismissals": [{ "firstKey": "…", "secondKey": "…", "reason": "USER", "createdAt": 0 }],
  "topicMutes": [{ "axis": 1, "key": "…" }]
}
```

- Every key is always written. A missing value is `null`, and an empty list is `[]`. `suppression` is `null` for a bookmark that is not hidden from Discover.
- Times are epoch milliseconds. Bookmarks are ordered by ID, and `events` by time.
- `type`, `surface`, and `axis` are the persisted append-only codes `EngagementType`, `EngagementSurface`, and `TopicAxis`.
- `pageTags` are the bookmark's entity candidates. `entities` keeps the stored order.
- Derived values (domain, search fields, image key) are not written.
- `subscribed: false` marks an unsubscribed feed, written only because a saved bookmark still belongs to it. `enabled` is the fetch switch and is independent of it.
- `rssFeedId` can name a feed that is not in `feeds`, because the feed was left out (§2).

**Left out:** image and icon caches, Trash, search history, notifications, unfinished URL imports, AI usage statistics, tagging skips, Discover snapshots and map, RSS receipts, and all app settings.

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

**Counts.** The result shows bookmarks, collections, and subscriptions. Subscriptions include feeds whose fetching is off; only unsubscribed feeds are not counted.

**Errors.** No space for the temporary file has its own message. Any other error, including one from the storage app, reports that the file could not be written.

---

## 4. Runs and States

**Shared with restore.** `BackupRepository` is process-wide and allows one run at a time, whatever its kind. `state` is the only source of truth, and the screen draws it: leaving and reopening the screen, or losing the Activity, shows the current progress or result again.

| State | Screen | Next |
| :--- | :--- | :--- |
| `Idle` | Backup section | `Running` |
| `Running` (`COLLECTING`, `SAVING`) | Progress | `Finished`, `Failed`, or `Idle` after Cancel |
| `Finished`, `Failed` | Result dialog | `Idle` on Close |
| `Interrupted` | Message about the last run | `Idle` on Close |

- `launchRun` starts a run and hands it to a function with the steps. A new kind of run adds its own steps and states and keeps the rest.
- A run changes the state, marker, and temporary file only while it is the current one (`ifCurrent`). A cancelled run that a storage app still blocks can return at any time without touching the next run.
- **Cancel** returns to `Idle` at once, even when the storage app does not respond. If the run had already ended, its result stays.
- A new run on the same destination first waits for cancelled runs on it. When they return, they leave the file to the new run instead of deleting it, and the new run deletes it if it fails. This wait can be cancelled too. Other destinations do not wait.
- The screen opens one file picker at a time. If the chosen file cannot start a run, a message says so, and the file is deleted when its size is reported as 0 and no run uses it.
- `cancel` is called on the UI thread, so it neither touches files nor waits for a run that does.

Limit: when a storage app never responds again, a cancelled run cannot delete its file. An incomplete file can then remain without a message.

### Interruptions

| Event | Behavior |
| :--- | :--- |
| Rotation, resizing, theme change | The run goes on |
| Home, switching apps, screen off | The run goes on while Android keeps the process. There is no foreground service |
| Process ends | The run stops and does not resume |

A marker (`kind`, file name) is stored before the work starts and cleared once the result is on a resumed screen, or on Cancel. A marker found at process start becomes `Interrupted`. The next visit to the screen then names the file once. The run may have finished just before the kill, so the text does not claim a failure.

A run requested before the old marker was read gives way to this message, so it cannot replace the marker unseen. When a marker cannot be saved, the run fails before the destination is opened.

---

## 5. Progress Screen

**Shared with restore.**

- A full-window edge-to-edge dialog with a Material 3 circular indicator, the current step, and the bookmarks processed out of the total. The indicator is determinate while the library is read, and indeterminate before the total is known and while the file is copied.
- **Cancel** is the only control. The dialog window keeps touch, keyboard, and TalkBack away from what is behind it, and Back does nothing. The display stays on.
- TalkBack announces each step through a polite live region, but not the running count.
- While this screen shows a run or its result, a tapped notification is deferred by the rule of manual URL entry (`notificationDeferred` in `TidiloApp`): it opens when the user is back on Discover or Library. A run that is not on screen defers nothing.
