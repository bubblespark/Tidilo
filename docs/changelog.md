# Changelog

[`CHANGELOG.md`](../CHANGELOG.md) (English) and [`CHANGELOG.ja.md`](../CHANGELOG.ja.md) (Japanese) record what users notice in each version. The app bundles both files and [shows them after an update](#5-in-the-app), so entries appear in the app exactly as written.

---

## 1. When to Add an Entry

Add the entry under `Unreleased` in the same PR as the change.

- **Add**: new features, changes to appearance or behavior, and fixes for bugs in a released version.
- **Leave out**: refactoring, tests, CI, documentation, debug-only screens, and dependency updates users cannot notice.
- **Update the existing entry** when changing or fixing something that is still unreleased.

## 2. Format

```markdown
## [Unreleased]

### New features

- **Pinned collections**: Pin up to three collections to the top of the Collection tab.

## [0.6.4] - 2026-12-20
```

- List versions from newest to oldest, with `Unreleased` first.
- Use these headings in this order, and omit empty ones:

  | English | Japanese |
  | :--- | :--- |
  | New features | 新機能 |
  | Bug fixes | 修正 |
  | Other changes | その他の変更 |

- Write each entry on one line as `- **Title**: description`. One or two sentences are usually enough.
- Describe what users can do or what now works, with the names shown on screen. When an update resets or replaces a setting, say what users need to do.
- Use plain text after the title, without links, images, nested lists, or PR numbers.

## 3. Languages

Keep the same versions, headings, entries, and order in both files. Write natural Japanese, and take screen names from the Japanese string resources ([Localization](coding_conventions.md#26-localization)).

## 4. Release

1. Compare `Unreleased` with every PR merged since the last release tag, and add missing entries.
2. In both files, move the entries under `## [x.y.z] - YYYY-MM-DD` and leave an empty `## [Unreleased]` above it.
3. Update `versionCode` and `versionName` in the same PR.

`ChangelogFilesTest` checks the format, that both languages match, and that the current `versionName` has a section.

## 5. In the App

After an update, the What's New sheet (`WhatsNewSheet`) shows the section of the installed version once, in the app language. The build copies both files into the assets, so this works offline.

**Which launch shows it** (`WhatsNewNotice`, `whatsNewGate` in `MainActivity.kt`)

- Closing the sheet in any way marks the version as seen. Sections of skipped versions are not shown.
- A new installation, or a version without a section, counts as seen.
- The sheet appears on a settled Discover or Library screen. It waits while a shared URL, notification navigation, the manual URL dialog, the navigation rail, or a backup is in progress. An RSS update notification therefore opens Library first and the sheet next.
- An error notification (`Notifications` or RSS settings) or the [interrupted run notice](backup_restore.md) ends it for that launch. The version stays unseen, and a later app process shows it.

**Layout**

- A full-screen bottom sheet with the `SHEET` surface. The title, version, and full-width **Close** button stay in place while the entries scroll. When the sheet's content is lower than 480dp, the title and version scroll too.
- Each section is a heading over a group of connected entries: `SETTINGS_GROUP` color, 3dp apart, with `ThemeCorner.SHEET` outer and `ThemeCorner.SMALL` inner corners. Descriptions are never shortened.
