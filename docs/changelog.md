# Changelog

[`CHANGELOG.md`](../CHANGELOG.md) (English) and [`CHANGELOG.ja.md`](../CHANGELOG.ja.md) (Japanese) record what users notice in each version.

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
