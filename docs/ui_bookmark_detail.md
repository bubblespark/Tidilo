# Bookmark Detail & Tag Editor UI Specification

---

## 1. Detail Scaffold, Scrim & Floating Header (`BookmarkDetailScreen.kt`)

- **Fixed Chrome Placement**: Top **Floating Header Actions** (`DetailFloatingHeaderOverlay`) and the lower `64.dp` toolbar live outside the scrollable body inside `TidiloScreenScaffold` so both remain fixed during scroll.
- **Minimal Top Chrome**: Detail omits any `"Details"` text header bar across loaded, loading, error, and not-found states. A permanent top status-bar gradient scrim (`statusBars` height + `8.dp` soft feather) blends `topEdgeColor` (or theme `canvasColor` without `og:image`) to transparent without intruding into the banner body.
- **Floating Back Button**: One `48.dp` circular `TidiloSurface(..., blurBackground = true)` button (`FLOATING_BAR`) sits at top-left (**Back**). During the shared-hero morph the header (status-bar band and Back) draws above the hero in the shared-transition overlay and fades with the page, so it never pops in after the morph. Detail has no screen-wide Save action and no discard prompt: Back always leaves immediately because every edit has its own persistence boundary (see [Persistence Boundaries](#5-persistence-boundaries)).
- **Opening from a card**: Discover, Library, and Search cards hand their bookmark to the Detail they open (`DetailSeed`), so Detail shows the content from its first frame instead of fading in an empty loading page while Room loads the row. The seed is display-only: Room's first emission replaces it, the note stays read-only, the tag editor closed, and Like inactive (it flips the stored flag) until then, and the DETAIL event is recorded only for Room's row. Notifications, deep links, and recreated entries load as before.

---

## 2. Seamless Hero Banner (`og:image`), Lighting & Watermark Fallback

- **Full-Bleed `og:image` Placement**: Spans `fillMaxWidth()` directly beneath the status bar band (`min(maxWidth / calculateOgAspectRatio(w, h), 300.dp)`, no rounded corners or border rim). Resolved via `rememberOgImage` (`LocalCacheVisualSource`, unified with `DiscoverPlate`).
- **Shared Hero**: The banner (`detail_hero`) receives the opening plate through `sharedBounds` keyed by the bookmark id and the route's `surface`; its edge feathering travels with the image, while the status-bar band above and the downward gradient wash below stay outside it. Without the banner (no og:image) nothing is shared and Detail crossfades.
- **Dynamic Edge Palette (`DetailHeroPalette`, `BookmarkDetailLighting.kt`)**: `OgImageManager` samples top ~15% (`topEdgeColor`), bottom ~15% (`bottomEdgeColor`), and dominant `accentColor` on `Dispatchers.Default`, calibrating contrast via `calibrateDetailEdgeColor` with a `350ms` `EaseOutCubic` transition (caching up to 128 palettes per source/generation).
- **Minimal Feathering & Extensions**: Top `12.dp` / bottom `14.dp` edges feather softly on the image; above it extends `topEdgeColor` (`Transparent -> 0.50f -> 1.0f`), and below it a downward wash (`bottomEdgeColor -> 0.35f -> Transparent`) hosts the metadata and title.
- **Ambient Bloom**: Radial bloom (`screenWidth * 1.05`) tracks the banner's root-space center on scroll alongside `detailAmbientLight`.
- **No-Image Fallback (`DomainWatermark`)**: When `ogImageUrl == null` or resolution fails (`ogState.resolved`), top clearance (`statusBars + 72.dp`) protects text from the Back button, and `DomainWatermark` (`195.dp`, 50% saturation, `0.14f` alpha, `RoundedCornerShape(20.dp)`) renders at `Alignment.TopEnd` with domain ambient light.

---

## 3. Metadata, Entity Row, Summary, Toolbar & Footer

- **Above-Title Metadata**: Inside the downward extension (`20.dp` horizontal padding):
  1. **Source Attribution**: `Domain • Relative Time` (`DomainPolicyManager.getDisplayName(domain) ?: domain`, `TimeFormatter`) in `labelMedium` (`12.sp`, `onSurfaceVariant`), without favicon or browser-jump icon.
  2. **Classification Breadcrumb**: Plain `labelMedium` (`12.sp`, `onSurfaceVariant`, no chips, icons, or Private accent) formatted via `formatClassificationBreadcrumb` (`Category > Subcategory - Private` or subset); omitted with zero vertical gap when all are empty/false.
  3. **Title**: `titleLarge`, `FontWeight.Bold`, `onBackground`.
- **Below-Title Entity Row**: No `# Category & Tags` section title or classification chips. Left (`weight(1f)`) renders `FlowRow` of `# Entity` chips (`BookmarkEntityChipsFlow` in Modern, `AssistChip` in Default, `6.dp` H / `8.dp` V gaps) or a subtle `+ Add tags` placeholder (`R.string.detail_add_tags_placeholder`); right renders `IconButton(Icons.Outlined.Edit)` (`R.string.detail_edit_tags`). Wrap the row in `CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified)` to avoid 48dp spacing inflation.
- **Editorial Summary Callout & Notes**: Header uses `R.drawable.ic_summarize` (document/notes glyph). Body sits inside a callout with a `3.dp` start accent bar (`detailAccent` or `primary`) and a horizontal `surfaceVariant` wash (`0.42f -> 0.16f`). Vertical rhythm is `24.dp` between sections and `10.dp` between headers and containers. When the description is blank, the Summary heading and callout are omitted together, including for bookmarks saved before Direct save filled empty descriptions with a body lead.
- **Bottom Toolbar**: Rounded `64.dp` pill (`HeaderDefaults.FloatingNavigationHeight`, `8.dp` padding, `4.dp` item spacing) with four `48.dp` action buttons (**Trash**, **Summarize with AI**, **Collection star**, and **Like** in order), `8.dp` gap, and a vertically centered `56.dp` rounded-square browser button on the right (sole canonical browser launcher). The group centers horizontally and aligns vertically with `TidiloFloatingNavigation` (`HeaderDefaults.FloatingNavigationPillOffset` = `24.dp` bottom offset matching `HorizontalFloatingToolbar`'s rendered pill; `HeaderDefaults.FloatingNavigationClearance` = `96.dp` bottom reserve). Toolbar hides (and removes reserve) while the IME is visible.
- **Summarize with AI**: The action is absent while the remembered Prompt API status (the latest passive check, see [AI Analysis](aicore.md)) is unavailable. It stays when no status is stored, after a failed check, and while the model is downloadable or downloading; refreshing the status in AI Analysis settings on a now-supported device brings it back without restarting. A stop badge and accessible state indicate when AI Analysis is disabled. Tapping in that state explains the setting and links to AI Analysis. Otherwise, tapping checks the current device and model in a cancellable dialog. Only a ready result opens the existing proposal review. The dialog offers model setup in Settings when applicable, or explains how to continue with the saved description, tags, or note. The dialog closes before navigating to Settings or proposal review. Retry is available after a failed check. Dismissal or return from Settings retains the original bookmark draft and scroll position. The action is unavailable during Collection sheet transitions.
- **AI Proposal Review**: One generation attempt belongs to each review entry and survives Activity recreation. For each attempt, including Retry, the service checks the saved mode and model before fetching the page and again before inference. The review explains when AI Analysis is disabled or the model is unavailable using neutral status styling. **Back to bookmark details** returns to the same Detail entry for manual edits. The Detail dialog offers **Open AI Analysis settings** when AI Analysis is off, the model needs to be downloaded, or the download is in progress. After process death, a restored review entry with a prior attempt explains that the previous result is unavailable and offers Retry and Back to bookmark details for manual edits. For generation errors, the review body offers **Retry** without manual fallback guidance. The header still provides **Back**. Library and Search Summary Peek reads the saved description.
- **Footer**: Full `bookmark.url` above right-aligned `Created: yyyy/MM/dd HH:mm` / `Updated: yyyy/MM/dd HH:mm` in `labelSmall` (`onSurfaceVariant.copy(alpha = 0.45f)`). `combinedClickable` copies URL to clipboard with `HapticFeedbackType.LongPress` and `detail_url_copied` toast.

---

## 4. Tag Editor Dialog & Entity Picker (`BookmarkTagEditDialog.kt`, `EntityTagPickerBottomSheet.kt`)

- **Parent Dialog (`BookmarkTagEditDialog`)**:
  - Manages **Category** (7), **Subcategory** (11), **Private Content Switch**, and **Entities**. When `AppConfig.isPrivateContentVisible` is OFF and the switch is ON, renders an inline warning below the switch explaining the bookmark will be hidden after OK.
  - Entity header displays `(${selectedEntities.size}/${Tag.MAX_ENTITIES})` plus borderless `+` (`AddEntityDialog`) and `R.drawable.ic_list_alt` (bottom-sheet picker) actions; preview chips use `AssistChip` styling (`10.dp` corners) without delete icons.
  - **Tags from this page** (`detail_tag_page_tags_label`): below the entity chips, a `FlowRow` of the bookmark's remaining [entity candidates](bookmark_classification.md#page-tags-and-entity-candidates), hidden when none remain outside the draft. Chips use the `CHIP` corner, a transparent fill, a `1.dp` `outlineVariant` border, `primary` content, and a leading `Icons.Default.Add`. Tapping one adds it to the draft (at the 10-entity limit it shows the inline limit banner instead); OK adopts it and deletes its candidate row, and Cancel discards it with the rest of the draft.
- **Dropdown Menu Geometry**:
  - Category/Subcategory selectors wrap `Surface` and `DropdownMenu` in `BoxWithConstraints(Modifier.fillMaxWidth())` and apply `Modifier.width(maxWidth)` + `Modifier.heightIn(max = 250.dp)` (~5 rows).
  - Dropdown container uses `surfaceContainerHighest` (contrasting against `AlertDialog`'s `surfaceContainerHigh`), `RoundedCornerShape(16.dp)` (`12.dp` field), and `1.dp` `outlineVariant` borders matching entity chips.
  - Passes dedicated `ScrollState` (`Modifier.verticalScrollbar` shown only when `maxValue > 0`: `4.dp` `primary.copy(0.15f)` track + `primary` thumb, `paddingEnd = 6.dp, paddingVertical = 12.dp`) to prevent invisible scroll continuation ("False Floor").
  - **Leading Checkmarks**: `Icons.Default.Check` (`18.dp`, `primary`) on selected rows; `Spacer(18.dp)` on unselected rows for fixed text alignment.
- **Entity Picker Bottom Sheet (`EntityTagPickerBottomSheet`)**:
  - Anchored at root `BookmarkDetailScreen` level (sliding over the dialog's lower half); OK uses `sheetState.hide()` before `onDismiss()`.
  - While the picker is composed, the retained tag editor omits only its own background blur (`blurBackground = !showEntityBottomSheet`). Its source registration, tint, outline, native window and draft state remain intact; the picker keeps its own blur. After the closing animation removes the picker, the parent background blur fades in over 300 ms. Its foreground and outline remain sharp and opaque; reopening immediately suppresses the effect again.
  - Top shows removable selected chips (`Icons.Default.Close`); bottom lists all library entities sorted via `compareEntityNames`. `SelectedEntityChip` and active `AllEntityToggleChip` share `primary` / `onPrimary` (`FontWeight.Bold`).
- **10-Entity Ceiling Feedback**:
  - At `Tag.MAX_ENTITIES` (`10`), tapping `+` blocks `AddEntityDialog`, unselected picker chips dim (`0.38f` text/border, `0.25f` fill), and an inline banner (`errorContainer.copy(0.35f)`, error `Info` icon, `detail_tag_entity_limit_inline`) appears without a modal dialog until a tag is removed or closed.
- **Dialog Transaction & Conflict Handling**:
  - Category, subcategory, entity, Private, and staged cross-bookmark replacement choices are a draft until the parent dialog's **OK**. OK persists the whole edit atomically (`updateBookmarkTags`: replacements across active/hidden bookmarks, excluding Trash, plus this bookmark's classification and Private columns) and then closes. While saving, OK shows progress and OK, Cancel, Back, and scrim are disabled. A failure keeps the dialog and draft open with an inline `common_save_failed` message, and nothing is partially applied, so OK retries.
  - **Cancel**, Back, or scrim discard the entire draft, including selections accepted in the nested picker and staged replacements. The picker edits only the parent draft; it never writes bookmark tags itself.
  - **Alias note**: typing a spelling that is an [alias](data_models.md) source (looked up across hidden Private bookmarks, like conflicts) adds the target keyword instead and shows `detail_tag_alias_merged` ("コトリン → Kotlin (merged)") under the entity chips. The note is saved state; it clears on the next entry and when the dialog closes.
  - Library skeleton conflict lookup collects only while manual entry or picker is open (blocks confirmation while loading; offers Retry on failure). Conflicts prompt **Use existing tag** vs. **Replace across all bookmarks** and preserve pending edits cleanly across state restoration (`SaveableStateRegistry` verified) and incoming Room updates.

---

## 5. Persistence Boundaries

| Interaction | Persistence boundary |
| --- | --- |
| Note | Typing updates the field immediately; the latest value autosaves 500 ms after typing pauses (`DebouncedAutosaver`), and immediately on focus loss or when Detail leaves composition. An empty note is valid. |
| Category, subcategory, entities, Private | Parent tag dialog OK (see section 4). OK also deletes this bookmark's entity candidates whose key is now one of its entities. |
| Like | Saved on toggle. |
| Collection membership | Saved on each checkbox change (see [Collections](collections.md)). |
| AI summary/tag proposal | Saved only by Apply on the review screen; only the fields taken from the proposal are written. Apply also deletes candidates whose key the applied tags adopt and, for a non-RSS bookmark, replaces its candidates with the reviewed page's tags when it has any. |

- **Field-scoped writes**: Note autosave updates only the `note` column; tag OK updates only classification, Private, derived search columns, and entity occurrences; AI Apply updates only description and/or classification. No path rewrites the whole bookmark from a UI snapshot, so independent edits never revert each other, and cancelling the tag dialog never undoes a saved note or membership change.
- **Leaving mid-save**: Writes run under `NonCancellable` on the shared `LibraryViewModel` scope, so navigating away or rotating right after typing does not lose the last edit. The note draft also survives configuration changes and process recreation through `rememberSaveable`.
- **Edit intent, not value comparison**: The note follows the stored value until the user types; from then on it is *edited* and Room emissions never replace it until a write of the latest edit succeeds (`EditedFields` versions). A revert to an earlier value is still an edit and is written; a failed write keeps the draft visible and owed for Retry. All note writes share one FIFO lock (`LibraryViewModel.noteWriteLock`), so a disposed screen's final write never lands after its replacement's newer one.
- **Feedback**: `AutosaveStatusLine` below the note shows `common_saving`, then `common_saved` for about two seconds, using a polite live region. A failed write keeps the typed text and shows `common_save_failed` with **Retry**.
