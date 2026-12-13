# Settings & Diagnostic UI Specification

> Dedicated feature settings also live in their domain specs: [Storage Dashboard](application_summary.md), [RSS Subscriptions](rss.md), [Android OS Notifications](notifications.md), and [Library Navigation](library_navigation.md) (in-app Notification list).

---

## 1. Settings Root (`SettingsScreen.kt`)

- **Groups**:
  - **General**: Language, Theme, Notification (opens OS system notification settings directly), AI Analysis, Private Content.
  - **Data Management**: Storage, RSS, **Keywords** (§6), and **Reset rediscovery history**. Reset asks for confirmation (Cancel / Reset in the error color), then clears engagement events, hidden cards, muted topics, and Discover snapshots (`DiscoverRepository.resetHistory`) and recomputes today's shelves. Bookmarks, notes, and collections are unchanged. A toast confirms success. The clears run in one transaction, so a failure there leaves the history unchanged; if recomputing today's shelves fails after the clears committed, the history stays cleared and Discover recomputes on its next open. Either failure shows no toast.
  - **Debug**: Web Parser, Prompt Test, etc.
- **Layout**: The scrolling list stays full window inside the scaffold's system/cutout padding; its groups are capped at `840.dp` and centered on wider windows, keeping compact margins unchanged. Foldable hinge avoidance is not applied yet.
- **Section Titles**: `SettingsSectionTitle` renders an emphasized `labelLarge` `primary` label exposed as a heading (`semantics { heading() }`); row titles keep `titleMedium`. AI Analysis shares the same section title.
- **Language & Theme Dialogs**: Both call sites pass the `SurfaceRole.DIALOG` shape and container color to `TidiloAlertDialog`, whose own `shape` default stays `AlertDialogDefaults.shape`. Each body scrolls vertically between the title and the fixed Close action, so every option and the Theme dialog's Blur effects switch stay reachable at large font scales and in short windows. Selecting a language or theme applies it and dismisses the dialog; Blur effects persists and keeps Theme open.
- **Card & Row Styling**: `20.dp` rounded `surfaceContainerHigh` cards, `20.dp` row padding, `40.dp` circular `primaryContainer` / `onPrimaryContainer` icons, and inset `outlineVariant` dividers (`0.25` alpha). Navigation rows expose a single `Button` target with text wrapping inside a weighted column. Manual domain icon re-fetch is omitted; Cache clearing on Storage handles automatic recovery.

---

## 2. Private Content Settings (`PrivateSettingsScreen.kt`)

- **Navigation**: `Settings -> General -> Private Content` (`Icons.Default.Lock`), fixed header with `Icons.AutoMirrored.Filled.ArrowBack`.
- **Switch Cards (`20.dp` `surfaceContainerHigh`)**:
  - Flattened `Row` (`Surface(40.dp Icon)` + `Spacer(12.dp)` + `Column(Modifier.weight(1f))` + `Spacer(12.dp)` + `Switch`) with `padding(horizontal = 16.dp, vertical = 14.dp)` to maximize text width and avoid mid-character wrapping before the switch.
  - Attach `Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = ...)` to the enclosing `Row` and set `Switch(..., onCheckedChange = null)` for full-row touch and TalkBack label association.
  - **Show Private Content**: `AppConfig.isPrivateContentVisible` (default ON).
  - **Bookmark Private Content**: `AppConfig.isPrivateContentBookmarkable` (default ON).
- **Domain Management List**: Lists registered domains with a leading `Checkbox` and domain name (+ cached icon/watermark); tapping the row toggles Private domain status via `DomainPolicyManager`.

---

## 3. AI Analysis Settings (`SettingsScreen` -> `AI Analysis`)

- **Sections**: `Using AI Model`, `Gemini Nano model`, and conditional `AICore parameters` inside a fixed-header secondary page. This destination can also be opened from Bookmark Detail.
- **Model Selector**: Inline `AICore` and `Disable` radio rows (`>= 48.dp` high). Fresh installs default to `AICore` only when initial readiness returns `AVAILABLE` (else `Disable`). Changing mode requires an explicit selection. `AICore` can be selected only when the model is ready. `Disable` stops manual AI generation from Bookmark Detail.
- **Gemini Nano Model**: Status distinguishes checking, ready, download required, downloading, unavailable, and a failed check. Opening a new Settings entry or choosing **Check again** checks readiness. Activity recreation preserves the current result and any in-flight download. A downloadable model offers an explicit download, including while the saved mode is `Disable`. The page reports progress and rechecks after a download attempt. If AICore reports that downloading continues, the page shows the ongoing download. Setup preserves the selected mode. Returning to Bookmark Detail requires a new generation request.
- **Tagging session**: Shown only while AI is ready (mode `AICORE` and the remembered status `AVAILABLE`). "Start a tagging session" opens the full-screen Tagging Session ([AICore](aicore.md#tagging-session)); with no eligible bookmarks the row is disabled and reads "No bookmarks need keywords".
- **Conditional Section**: `AICore parameters` appears only when `AICore` is selected. It enters with `defaultSpatialSpec` slide and expansion and a `defaultEffectsSpec` fade. Switching to `Disable` animates it out (sliding upward 1/3 height, fading, shrinking vertically, all with `defaultEffectsSpec`) while preserving saved preferences; rows expand cleanly on large fonts above navigation clearance.

---

## 4. Debug Diagnostics

- **Device & SDK**: Device model and Android runtime SDK come from the device. The app minimum, target, and compile SDK come from installed application metadata. Compile SDK is marked unspecified when the package provides no value. Diagnostic labels sit above full-width, wrapping values.
- **Prompt API status**: Debug checks model readiness on entry with the same passive query used by AI Analysis. Check Status refreshes the displayed result. Debug includes the returned SDK status code and distinguishes a required download from one in progress. Run Test explicitly sends a sample prompt. Opening the screen or refreshing status does not start inference or a download.
- **Vocabulary health**: Displays live metrics computed from `bookmarks` and `bookmark_entities`, respecting `AppConfig.isPrivateContentVisible`: share of active bookmarks with 1+ and 2+ entities, count of entities on 2–5 bookmarks (the Connections pool), share of entities on 1 bookmark, and merge suggestions (`EntityMergeRepository.suggestions(showPrivate).size`, so dismissed pairs are not counted; recounted 500 ms after the other metrics settle and shown as `—` while counting).
- **Tagging session prefix caching**: A switch (default on) read when a Tagging Session starts; off sends the full prompt without `promptPrefix`, for latency comparison on supported devices.
- **Verification library (debug builds only)**: Loads the bundled ~300-bookmark relative-time JSON asset into an empty library without network calls and clears any stale Discover snapshot metadata. Refuses non-empty libraries; excluded entirely from release builds.

## 5. Debug Web Parser

- **Acquisition**: Fetches through the Direct save transport (`DirectArticleNetwork`) and its validation (`WebArticleExtractor.fetchPage`), then inspects the page with `WebPageInspector`, so the workbench shows the document Direct save sees. Non-200 and non-HTML responses show the fetch error; larger pages are inspected from their first 2 MB, as Direct save reads them. The stats bar shows the HTTP status code only.
- **Body Text Modes**: Toggleable `Readability4J` (original extraction), `Jsoup Clean`, and `Prompt` (full filtered `ParsedWebPage.promptBodyText` with ads and MediaWiki boilerplate removed prior to `800`-char snippet truncation, excluding prompt instructions/metadata).
- **Controls & Resilience**: `Copy Body` copies exactly what the active mode displays. Filter chips wrap across rows on narrow widths or large font scales; detail blocks span full width above the copy button.

## 6. Keywords (`KeywordsScreen.kt`, `KeywordsViewModel.kt`)

Settings > Data Management > Keywords merges spelling variants of one entity ([Entity Merges](data_models.md#14-entity-merges-dataentitymergesuggestionskt-dataentitymergerepositorykt)). Until keywords, aliases, dismissed pairs, and the first merge suggestions are all ready and the screen's slide-in transition finishes, the body shows only a centered Material 3 `LoadingIndicator` (announced to TalkBack via a polite live region) while the header and Back remain usable; the full content then crossfades in once using `defaultEffectsSpec`. If initial suggestions fail to compute, loading still ends once the lists arrive and the lists are shown. Subsequent edits (merge, Undo, dismissal, restore, alias deletion) and rotation keep the content in place without returning to the loading state. One `LazyColumn` (capped at `SettingsContentMaxWidth`) holds four sections in order: **Merge suggestions**, **Aliases**, **Kept separate**, and **Merge any keywords**, each with its own empty text. Everything shown follows `AppConfig.isPrivateContentVisible`; merges themselves rewrite hidden Private bookmarks too.

- **Merge suggestions**: one card per pair, `source → target` with both visible bookmark counts. A swap icon button ends the title row; below the counts come the AI row and then **Keep separate** (records a `USER` dismissal) and **Merge**. Suggestions are recomputed on entry, on Private visibility change, and after every change. The direction last chosen by AI or the user is remembered as the target keyword, so it survives a recompute that reverses the default.
- **AI row**: one place for the **Check with AI** tonal button (`AutoAwesome`), its progress (`LoadingIndicator`), and the result of the [closed choice](aicore.md#merge-closed-choice), crossfading with `defaultEffectsSpec` and resizing with `defaultSpatialSpec`. AI only recommends; nothing is recorded until the user taps an action.

  | Result | Panel | Filled action |
  | :--- | :--- | :--- |
  | Same | `primaryContainer`, merge arrow, names the spelling AI chose; the direction follows it, and a later swap leaves the text as it is | Merge |
  | Different | `tertiaryContainer`, split arrow | Keep separate |
  | Undecided | `surfaceContainerHighest`, question mark | Merge |
  | Failed | No panel: the failure text and **Retry** | Merge |

  The other action is outlined, and both keep their place and size. Every state is at least 48dp high, which fits two lines of text at the default font size, so only a long keyword or a larger font makes that one card grow. One check runs at a time: meanwhile the other cards' **Check with AI** buttons stay in place, disabled, and the asked card cannot be swapped. Progress and results are polite live regions. A result stays until the screen is left or the pair is gone. The row is absent while AI is off or not ready; once AI was ready, a check that finds it unavailable keeps the row for as long as the screen is open, so its failure and Retry stay visible.
- **Aliases**: starts collapsed as a `SettingsGroup` row showing the alias count (expanding on tap, preserving expanded state across rotation, and announcing Collapsed/Expanded to TalkBack). When expanded, shows `fromValue → toValue` rows (never skeleton keys) with a delete button, or the empty text. Deleting stops future resolution and leaves stored entities as they are.
- **Kept separate**: starts collapsed as a `SettingsGroup` row showing the count of dismissed pairs (same tap-to-expand, rotation preservation, and TalkBack state announcement as Aliases). When expanded, shows both live spellings, the reason (chosen by you, or AI: different for pairs that earlier versions dismissed on AI's answer), and **Restore**, which lets the pair be suggested again.
- **Merge any keywords**: the title carries the hint "Check two keywords to merge them". A filter field (substring of the skeleton key; checked rows stay visible), then one row per keyword with a checkbox and count, ordered by spelling. Focusing the filter field scrolls it to the top of the list (and scrolls again if the IME shrinks the viewport after focus) so matching keywords stay visible above the keyboard. At most two rows can be checked (`MAX_MANUAL_SELECTION`).
- **Selection bar**: while any keyword is checked, a `TOOLBAR`-surface bar slides up at the bottom (above it, the Undo snackbar), and the list gains bottom padding of its height. Its first row shows "1 of 2 selected" and **Merge selected** (enabled at two); below, one `InputChip` per checked keyword, one line with an ellipsis, whose tap unchecks it ("Remove … from selection"). Merge selected targets the keyword with more bookmarks (on a tie, the first one checked).
- **Confirm and Undo**: every merge opens a confirm dialog that shows the source ("From", outlined) above the target ("Into", filled `primaryContainer`, bold), each up to two lines, with a down arrow and a swap icon button between them, and the line "“A” will be saved as “B” from now on". No bookmark count is shown, since a merge also rewrites hidden Private bookmarks. A merge shows a snackbar with **Undo** for 10 seconds (`SnackbarDuration.Long`; Discover's snackbar pattern). Any later merge, Undo, alias delete, dismissal, or restore drops the pending Undo and dismisses its snackbar; only one runs at a time. A refused Undo shows "Couldn't undo this merge because keywords changed since"; a failed or refused merge shows "Couldn't update keywords".
