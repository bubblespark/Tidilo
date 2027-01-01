# Settings & Diagnostic UI Specification

> Dedicated feature settings also live in their domain specs: [Storage Dashboard](application_summary.md), [Backup and Restore](backup_restore.md), [RSS Subscriptions](rss.md) (including [OPML](rss.md#opml)), [Android OS Notifications](notifications.md), and [Library Navigation](library_navigation.md) (in-app Notification list).

---

## 1. Settings Root (`SettingsScreen.kt`)

- **Groups**:
  - **General**: Language, Theme, **Background** (§1.1), Notification (opens a dialog), AI Analysis, Private Content.
  - **Data Management**: Storage, **Backup & restore** ([backup_restore.md](backup_restore.md)), RSS, **Keywords** (§6), and **Reset rediscovery history**. Reset asks for confirmation (Cancel / Reset in the error color), then clears engagement events, hidden cards, muted topics, and Discover snapshots (`DiscoverRepository.resetHistory`) and recomputes today's shelves. Bookmarks, notes, and collections are unchanged. A toast confirms success. The clears run in one transaction, so a failure there leaves the history unchanged; if recomputing today's shelves fails after the clears committed, the history stays cleared and Discover recomputes on its next open. Either failure shows no toast.
  - **About Tidilo**: **Changelog**, with the installed version as its subtitle. Opens the list of past versions ([changelog.md](changelog.md#5-in-the-app)). **Feedback** (§1.3). **Licenses** (§1.2), without a subtitle.
  - **Debug**: Web Parser, Prompt Test, etc.
- **Layout**: The scrolling list stays full window inside the scaffold's system/cutout padding; its groups are capped at `840.dp` and centered on wider windows, keeping compact margins unchanged. Foldable hinge avoidance is not applied yet.
- **AI Analysis line**: names everything that is on (`aiAnalysisSummary`): **AICore**, **AICore, Keyword model**, **Keyword model**, or **Disable**. The keyword model counts as on while its switch is on and a model is on the phone, also while tagging is paused ([Keyword model §2](keyword_model.md#on-the-phone)). The line is empty until this is known.
- **Section Titles**: `SettingsSectionTitle` renders an emphasized `labelLarge` `primary` label exposed as a heading (`semantics { heading() }`); row titles keep `titleMedium`. AI Analysis shares the same section title.
- **Language & Theme Dialogs**: Both call sites pass the `SurfaceRole.DIALOG` shape and container color to `TidiloAlertDialog`, whose own `shape` default stays `AlertDialogDefaults.shape`. Each body scrolls vertically between the title and the fixed Close action, so every option and the Theme dialog's Blur effects switch stay reachable at large font scales and in short windows. Selecting a language or theme applies it and dismisses the dialog; Blur effects persists and keeps Theme open.
- **Language**: **System default**, English, or Japanese. Android keeps the choice as Tidilo's app language (`LocaleManager`, `AppLanguage.kt`), so Android's own settings for Tidilo show and change the same one, and choosing a language recreates the Activity. **System default** is the initial value. It follows the device: Japanese when Android picks Japanese for the app, and English otherwise. On a device in any other language, dates and the layout direction are English too (`currentAppLocale()`, `localeFilters`, `supportsRtl="false"`). `AppConfig.handOverLegacyLanguage` passes a language chosen in version 0.6.5 or earlier to Android once. If `MainActivity` started that process, it can miss the new language, so `TidiloApplication` then sets it again.
- **Notification Dialog (`NotificationSettingsDialog.kt`)**: a **Sharing animation** switch row (`AppConfig.shareAnimationEnabled`, default on, applied at once with the dialog kept open; see [Library Navigation](library_navigation.md)) and a full-width tonal button to the app's system notification settings. It has the surface and the scrolling body of the Theme dialog.
- **Card & Row Styling**: `TidiloSurface(SurfaceRole.SETTINGS_GROUP)` cards, `20.dp` row padding, `40.dp` `TidiloSurface(SurfaceRole.ICON_PLATE)` icon plates, and inset `outlineVariant` dividers (`0.25` alpha). Navigation rows expose a single `Button` target with text wrapping inside a weighted column. Manual domain icon re-fetch is omitted; Cache clearing on Storage handles automatic recovery.

### 1.1 Background (`BackgroundSettingsScreen.kt`)

- **Navigation**: `Settings -> General -> Background` (route `settings_background`). The row shows the motion, or the motion and color once a motion is selected.
- **Preview**: a `200.dp` card at the top shows the choice as Discover does, with the color Discover showed last for Card colors. A `1.dp` `outlineVariant` border keeps the plain canvas of None visible as a card. It moves after a choice or a touch and settles like the real background.
- **Motion** and **Color**: radio rows (`SettingsRadioRow`) that apply at once and persist (`AppConfig.backgroundMotion`, `backgroundPalette`; stable codes, unknown codes fall back to None and Card colors). Sunset, Deep sea, Forest, and Polar lights show their three colors; Card colors and Random shift show none, because their colors change. Color rows are disabled while the motion is None.
- **Paused note**: one line under the preview says when Battery Saver or removed animations hold the background still.
- See [UI Design §7.2](ui_design.md#72-ambient-lighting-localambientlighting-ambientlightingeffect) for the background itself.

### 1.2 Licenses (`LicensesScreen.kt`)

- **Navigation**: `Settings -> About Tidilo -> Licenses` (route `settings_licenses`). The list looks like the changelog: connected rows with name and licence. Tidilo is first, then the keyword model, which is listed whether it is on the phone or not. The libraries follow under their own heading, by name.
- **Entries**: `Licenses.kt` names every entry and its asset files. [Tech Stack §5](tech_stack.md#5-licences) says when to change it.
- **Sheet** (`LicenseSheet`): a row opens the full-screen sheet of What's New ([changelog.md](changelog.md#5-in-the-app)) with the full text. Name, licence, and **Close** stay in place while the text scrolls; lower than 480dp, name and licence scroll too. The sheet always has its full height, and the card of a text is as high as the text. The licence row of the Keyword model screen (§3.1) opens the sheet of the model over that screen.
- **Order in the sheet**: for the keyword model, one line that Tidilo's MIT licence does not cover it. For software under other terms, **Open terms** with the address of each, opened in the browser, then the heading **Included notices**. Then one card per file.
- **Texts** stay in English in every app language, and work offline. Lines that were wrapped at a fixed width are joined (`licenseParagraphs`); the words never change. Each paragraph is its own lazy item and draws its part of the card, because some texts have several hundred KB.

### 1.3 Feedback (`FeedbackScreen.kt`)

- **Navigation**: `Settings -> About Tidilo -> Feedback` (route `settings_feedback`).
- **Order**: a card says that a form opens in the browser, that a GitHub account is needed, and that what is sent is public. Then the rows **Report a bug** and **Suggest a feature**, then the values that are filled in for a bug report: app version, Android version, and device model.
- **Links** (`FeedbackLink.kt`): each row opens its issue form of the repository, in Japanese when the app is shown in Japanese and in English otherwise. A bug report holds the three values in its link, a feature request holds none. Bookmarks, tags, settings, and crash logs are never added. The app itself sends nothing.
- **Contract with the forms**: released versions depend on the file names in `.github/ISSUE_TEMPLATE/` and on the field ids `app_version`, `android_version`, and `device`. Labels are set by the forms, because a label in a link needs permission.
- **Browser**: the link always opens in a browser, never in the GitHub app, which can lose the values. Without a browser, a toast says that it could not be opened.

---

## 2. Private Content Settings (`PrivateSettingsScreen.kt`)

- **Navigation**: `Settings -> General -> Private Content` (`ic_lock`), fixed header with `ic_arrow_back`.
- **Switch Cards (`themeCorner(ThemeCorner.CARD)`, `surfaceVariant.copy(alpha = 0.5f)`)**:
  - Flattened `Row` (`Surface(40.dp Icon)` + `Spacer(12.dp)` + `Column(Modifier.weight(1f))` + `Spacer(12.dp)` + `Switch`) with `padding(horizontal = 16.dp, vertical = 14.dp)` to maximize text width and avoid mid-character wrapping before the switch.
  - Attach `Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = ...)` to the enclosing `Row` and set `Switch(..., onCheckedChange = null)` for full-row touch and TalkBack label association.
  - **Show Private Content**: `AppConfig.isPrivateContentVisible` (default ON).
  - **Bookmark Private Content**: `AppConfig.isPrivateContentBookmarkable` (default ON).
- **Domain Management List**: Lists registered domains with a leading `Checkbox`, `24.dp` circular domain icon, and domain name; tapping the row toggles Private domain status via `DomainPolicyStore.setDomainPrivateAndAwait`.

---

## 3. AI Analysis Settings (`SettingsScreen` -> `AI Analysis`)

- **Sections**: `Using AI Model`, `Gemini Nano model`, conditional `AICore parameters`, and `Keyword model` inside a fixed-header secondary page. This destination can also be opened from Bookmark Detail.
- **Model Selector**: Inline `AICore` and `Disable` radio rows (`>= 48.dp` high). New installations and cleared app data start with `Disable` without checking readiness. Changing mode requires an explicit selection. While `Disable` is selected, tapping `AICore` runs a readiness check and saves `AICore` only when `AVAILABLE`; if `UNAVAILABLE` or `Failed`, `Disable` stays saved and the status explains why (reopening the screen returns to the unchecked off state without starting ML Kit). While `AICore` is selected, it stays enabled only when the model is ready. `Disable` stops manual AI generation from Bookmark Detail and cancels any in-flight check or download on the screen.
- **Gemini Nano Model**: Status distinguishes off (unchecked), checking, ready, download required, downloading, unavailable, and a failed check. While `Disable` is selected, opening the screen does not check readiness and hides **Check again** and **Download model**. Selecting `AICore` checks readiness; if `DOWNLOADABLE`, **Download model** appears and runs with progress and a post-download recheck while preserving `Disable` until the user explicitly selects `AICore` once ready. With `AICore` selected, opening a new Settings entry or choosing **Check again** checks readiness. Activity recreation preserves the current result and any in-flight download. If AICore reports that downloading continues, the page shows the ongoing download. Returning to Bookmark Detail requires a new generation request.
- **Keyword model**: the last section, below everything about AICore. Its one row, **Manage model**, opens the Keyword model screen (§3.1), in every mode and AICore status. Hidden where the phone cannot run the model (`isKeywordModelRuntimeAvailable()`).
- **Conditional Section**: `AICore parameters` appears only when `AICore` is selected. It enters with `defaultSpatialSpec` slide and expansion and a `defaultEffectsSpec` fade. Switching to `Disable` animates it out (sliding upward 1/3 height, fading, shrinking vertically, all with `defaultEffectsSpec`) while preserving saved preferences; rows expand cleanly on large fonts above navigation clearance.

### 3.1 Keyword Model (`KeywordModelScreen.kt`)

Downloads, switches, updates, and deletes the [keyword model](keyword_model.md) (`Screen.KeywordModel`, route `settings_keyword_model`). Opened from AI Analysis, Storage, the Notification history, Discover, and How to use Tidilo. One scrolling column, capped at `SettingsContentMaxWidth`, always in this order: card, switch, card for existing bookmarks, model on the phone, licence.

- **Card** (`KeywordModelCard`, decided by `keywordModelCard`), only when there is something to do:

  | Card | Shown | Actions |
  | :--- | :--- | :--- |
  | Offer | Nothing is under way: what the model does, a new model, an update that is needed, or a model that cannot be loaded | Download, Update, or Download again, with the size |
  | Downloading, Checking | From the tap on; Checking once everything was received | Stop |
  | Waiting | The present connection does not meet the condition of the job | Continue on mobile data (only while it waits for Wi-Fi), Stop |
  | Retrying | The connection is there, but the last attempt failed | Stop |
  | Stopped | An unfinished download is on the phone | Resume, Delete partial data |
  | Failed | Too little space, a damaged file, or a model that cannot be loaded | Try again, Delete partial data if there is any |
  | Undecided | The downloaded model read its check with less than 90% ([Keyword model §2](keyword_model.md#check-of-a-downloaded-model)). It names the confidence, cut to one decimal so that it never reads as 90.0% | Use anyway, Delete without using |

- **Existing bookmarks**: right below the switch, a card offers the [run over existing bookmarks](keyword_model.md#run-over-existing-bookmarks) from 1 bookmark, and shows its progress and its result. It appears as soon as the first download is done, also while the screen is open. The offer has no Close here. While the model needs an update or a new download, only a run or a result has a card, because the first card already says what is needed.
- **Paused tagging**: while an update is needed or the model cannot be loaded, every card also says that no keywords are added, except Undecided while the model cannot be loaded, because the new download is already there. That pages saved in the meantime get theirs later is said only while the switch is on.
- **Metered network**: Download, Update, Resume, and Try again ask first and name what is still missing. **Wait for Wi-Fi** queues the job, **Download** allows a metered network for this one download, and leaving the dialog starts nothing.
- **Switch, model, and Delete model** are there whenever a model is on the phone, also when it cannot be loaded. Delete model asks first and is disabled while a download is under way. Deleting partial data and **Delete without using** do not ask, because the model can be downloaded again. Delete model also deletes a download that waits for the decision.
- **Undecided** stays until one of its buttons is tapped, also after leaving the screen or a new start of the app. **Use anyway** does not change the switch.
- **Progress** is a `LinearWavyProgressIndicator`, indeterminate while checking. Sizes are decimal (`keywordModelSize`), so the model has 49 MB here, in Storage, and in its release.
- **TalkBack**: the title of the card is the pane title of the content, so each change of the state is announced, also the end of a download. The title of the card for existing bookmarks is a polite live region. Progress is never announced.
- **Licence**: the row opens the licence and the notice of the model in a sheet over this screen (§1.2).

---

## 4. Debug Diagnostics

- **Device & SDK**: Device model and Android runtime SDK come from the device. The app minimum, target, and compile SDK come from installed application metadata. Compile SDK is marked unspecified when the package provides no value. Diagnostic labels sit above full-width, wrapping values.
- **Prompt API status**: While AI Analysis is disabled, Debug skips the entry check, shows that AI Analysis is off (without a status code row), and disables Check Status and Run Test (`DebugPromptTester` also refuses to open a client while disabled). While AI Analysis is enabled, Debug checks model readiness on entry with the same passive query used by AI Analysis, Check Status refreshes the displayed result with its SDK status code, and Run Test explicitly sends a sample prompt. Opening the screen or refreshing status does not start inference or a download.
- **Vocabulary health**: Displays live metrics computed from `bookmarks` and `bookmark_entities`, respecting `AppConfig.isPrivateContentVisible`: share of active bookmarks with 1+ and 2+ entities, count of entities on 2–5 bookmarks (the Connections pool), share of entities on 1 bookmark, and merge suggestions (`EntityMergeRepository.suggestions(showPrivate).size`, so dismissed pairs are not counted; recounted 500 ms after the other metrics settle and shown as `—` while counting).
- **Verification library (debug builds only)**: Loads the bundled ~300-bookmark relative-time JSON asset into an empty library without network calls and clears any stale Discover snapshot metadata. Refuses non-empty libraries; excluded entirely from release builds.

## 5. Debug Web Parser

- **Acquisition**: Fetches through the Direct save transport (`DirectArticleNetwork`) and its validation (`WebArticleExtractor.fetchPage`), then inspects the page with `WebPageInspector`, so the workbench shows the document Direct save sees. Non-200 and non-HTML responses show the fetch error; larger pages are inspected from their first 2 MB, as Direct save reads them. The stats bar shows the HTTP status code only.
- **Body Text Modes**: Toggleable `Readability4J` (original extraction), `Jsoup Clean`, and `Prompt` (full filtered `ParsedWebPage.promptBodyText` with ads and MediaWiki boilerplate removed prior to `800`-char snippet truncation, excluding prompt instructions/metadata).
- **Controls & Resilience**: `Copy Body` copies exactly what the active mode displays. Filter chips wrap across rows on narrow widths or large font scales; detail blocks span full width above the copy button.

## 6. Keywords (`KeywordsScreen.kt`, `KeywordsViewModel.kt`)

Settings > Data Management > Keywords merges spelling variants of one entity ([Entity Merges](data_models.md#14-entity-merges-dataentitymergesuggestionskt-dataentitymergerepositorykt)). Until keywords, aliases, dismissed pairs, and the first merge suggestions are all ready and the screen's slide-in transition finishes, the body shows only a centered Material 3 `LoadingIndicator` (announced to TalkBack via a polite live region) while the header and Back remain usable; the full content then crossfades in once using `defaultEffectsSpec`. If initial suggestions fail to compute, loading still ends once the lists arrive and the lists are shown. Subsequent edits (merge, Undo, dismissal, restore, alias deletion) and rotation keep the content in place without returning to the loading state. One `LazyColumn` (capped at `SettingsContentMaxWidth`) holds four sections in order: **Merge suggestions**, **Aliases**, **Kept separate**, and **Merge any keywords**, each with its own empty text. Everything shown follows `AppConfig.isPrivateContentVisible`; merges themselves rewrite hidden Private bookmarks too.

- **Merge suggestions**: section title shows the total count when non-empty (`Merge suggestions (N)` / `統合の候補 (N)`) and omits it at zero. One card per pair, `source → target` with both visible bookmark counts. A swap icon button ends the title row; below the counts come the AI row and then **Keep separate** (records a `USER` dismissal) and **Merge**. At most three cards (`INITIAL_SUGGESTIONS`) are shown initially; with more than three, a borderless `TextButton` below them (`Show N more` / `Show fewer`, with `ExpandMore` / `ExpandLess` icon, `>= 48.dp` height, and TalkBack `Expanded`/`Collapsed` state) expands or collapses the rest while preserving expanded state across rotation. Collapsing anchors the toggle row inside the usable viewport so collapsing a long list does not jump into the keyword list. A card past the first three that is running or has finished an AI check stays visible when collapsed so its progress and TalkBack result announcement are not hidden. Suggestions are recomputed on entry, on Private visibility change, and after every change; handling a pair updates the count, top three, and keyword marks immediately. The direction last chosen by AI or the user is remembered as the target keyword, so it survives a recompute that reverses the default.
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
- **Merge any keywords**: the title carries the hint "Check two keywords to merge them". A filter field (substring of the skeleton key; checked rows stay visible), then one row per keyword with a checkbox and count, ordered by spelling. Both keywords of any currently suggested pair carry a `bodySmall` `primary` line inside the `toggleable` row ("Merge suggestion: …" / "Merge suggestion: … and N more", using the first partner in suggestion order, without an AI icon or "recommended" wording), so TalkBack reads it as part of the row; dismissed pairs and partners absent from the visible keyword list (such as Private-only keywords while Private content is hidden) are omitted. Because initial loading waits for both lists and suggestions, marks appear with the list on first render. Focusing the filter field scrolls it to the top of the list (and scrolls again if the IME shrinks the viewport after focus) so matching keywords stay visible above the keyboard. At most two rows can be checked (`MAX_MANUAL_SELECTION`).
- **Selection bar**: while any keyword is checked, a `SELECTION_PANEL`-surface bar (`SelectionPanel`, shared with Library and Search) slides up at the bottom (above it, the Undo snackbar), and the list gains bottom padding of its height. Its first row shows "1 of 2 selected" and **Merge selected** (enabled at two), which moves to its own row when a large font leaves no room beside the count; below, one `InputChip` per checked keyword, one line with an ellipsis, whose tap unchecks it ("Remove … from selection"). When exactly one keyword is checked and it has visible suggested partners, a second `FlowRow` offers up to three (`MAX_PARTNER_OFFERS`) tonal `AssistChip`s (`secondaryContainer` / `onSecondaryContainer`, `ic_add`, "Add “…”", tapping checks the partner even when hidden by the filter). Merge selected follows the shown suggestion's current direction (including user swaps and AI choices) when the two checked keywords are a suggested pair; other pairs target the keyword with more visible bookmarks (on a tie, the first one checked).
- **Confirm and Undo**: every merge opens a confirm dialog that shows the source ("From", outlined) above the target ("Into", filled `primaryContainer`, bold), each up to two lines, with a down arrow and a swap icon button between them, and the line "“A” will be saved as “B” from now on". No bookmark count is shown, since a merge also rewrites hidden Private bookmarks. A merge shows a snackbar with **Undo** for 10 seconds (`SnackbarDuration.Long`; Discover's snackbar pattern). Any later merge, Undo, alias delete, dismissal, or restore drops the pending Undo and dismisses its snackbar; only one runs at a time. A refused Undo shows "Couldn't undo this merge because keywords changed since"; a failed or refused merge shows "Couldn't update keywords".
