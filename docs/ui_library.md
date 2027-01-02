# Library & Search UI Specification

> Library navigation rail structure, search focus restoration, and notification list behavior are specified in [Library Navigation](library_navigation.md). Collection cards and editors are specified in [Manual Collections](collections.md).

---

## 1. Library Shell & Chrome Actions

- **Root Header**: Library displays its title, subtitle, the top-left modal navigation rail trigger (`ModalWideNavigationRail(hideOnCollapse = true)`), the tab button group, and top-right actions (Select + Grid/List toggle on Newest and drill-downs; Sort on the Collection tab, §9) inside a background-free `TidiloHeaderRow` that scrolls away 1:1 with the body.
- **Domain, RSS & Collection Headers**: Overview modes expose the rail menu icon; drill-downs crossfade its glyph to `Up` (`defaultEffectsSpec`) inside the same persistent `48.dp` slot (`8.dp` optical start padding, `4.dp` trailing padding) while keeping button geometry, title position (`60.dp` start), and the view toggle fixed. Click handling and accessible descriptions switch immediately with the active hierarchy.
- **Newest First Source Scope (`NewestFirstScopeRow.kt`)**: One Material 3 `FilterChip` labeled **Include RSS** / **RSSを含む** is the first scrolling item of Newest first, before bookmark cards, in List and Grid; it scrolls away with the content and is not a pinned toolbar. In Grid it occupies a full-width span. Its row height is the larger of the `48.dp` touch target and the single-line `labelLarge` height, and the Grid height budget includes it. Colors resolve from `SurfaceRole.FILTER_CHIP` (`SurfaceVariant.COMPACT`); the selected chip shows a leading check icon and exposes the checkbox role and selected state. The same row stays at the top of the Newest first empty, initial-loading, and refresh-error states. Unselected (default) shows manual bookmarks only (`rssFeedId IS NULL`, including browser-share imports and promoted RSS articles); selected adds RSS articles in the same `createdAt DESC, id DESC` result. The choice persists as `library_newest_include_rss` in `tidilo_library_prefs`, is shared by List and Grid, and survives restart, filter-mode changes, and Detail return. A scope change resets both Newest first scroll states to the top; Detail return keeps the position. The subtitle reads **Bookmarks (n)** / **ブックマーク (n)** or, while selected, **Bookmarks & RSS (n)** / **ブックマークとRSS (n)**. While selected, RSS articles show a leading `14.dp` `RssFeed` icon before `"domain · time"` in List (`LibraryPlateRow`) and before the time in Grid (`LibraryPlateCard`), and append `"RSS"` to the merged card description (§9). Domain, RSS, Collection, and Search keep their own source scopes.

---

## 2. `BookmarkItemCard` (`BookmarkCard.kt`)

- **Shape & Container**: `RoundedCornerShape(24.dp)`. Light mode uses pure white with zero tonal elevation as an intentional lighting exception; dark mode preserves `surfaceContainerHigh`.
- **Shared Bookmark Lighting (`ThemeSurfaces.kt`, `TidiloSurface.kt`, `BookmarkCardStyle.kt`)**: `ThemeSurfaces.kt` (`SurfaceRole.BOOKMARK_CARD`) and `TidiloSurface.kt` (`rememberAccentBrush`) implement the 1dp accent rim and 4dp shadow of Search result cards, sweeping top-right (`Offset(Float.POSITIVE_INFINITY, 0f)`) to bottom-left (`Offset(0f, Float.POSITIVE_INFINITY)`) without neutral outline blending:
  - **Light (`Default`, non-decorated)**: rim alpha `0.38` → `0.04`, inner wash `0.045` → `0`, ambient shadow `0.25` (brand), spot shadow `0.10` (black).
  - **Dark (`Default`, non-decorated)**: rim alpha `0.65` → `0.05`, no inner wash, ambient shadow `0.25` (brand), spot shadow `0.50` (brand).
  - **`Modern` (`SurfaceTreatment.DECORATED`, `showAccentRim = false`)**: omits the rim, inner wash, and 4dp accent ambient shadow on unspecified cards; when a scoped `accent` is supplied (Domain/RSS drill-downs), draws the tactile rim (`0.45` → `0.04` Light / `0.70` → `0.08` Dark) without inner wash.
- **Drawing Order & Scoped Accent**: Shadows draw outside rounded clipping, wash behind content, and rim over content so images never obscure the illuminated edge. Domain/RSS drill-downs pass their `domainColor` via `LocalCardAccentColor` (`BookmarkCardStyle.kt`) scoped inside each animated destination; unspecified destinations default to `MaterialTheme.colorScheme.primary`.
- **Interactions**: `800ms` click debounce + `Lifecycle.State.RESUMED` navigation gate in `TidiloNavGraph` prevents duplicate Detail entries. Each card exposes a `20.dp` Like toggle inside a `48.dp` touch target without navigating to Detail. A pressed card lifts, and Like scatters hearts ([UI design §4](ui_design.md#4-motion--animation-physics)).
- **Selected (Search, §9)**: while bookmarks are being selected, the heart leaves its space empty, so the title keeps its width. A selected card has the §9 outline and tint over it, covering the rim; the match caption stays outside.
- **Hierarchy**:
  1. Title (up to 3 lines, ellipsis on overflow, keyword-highlighted in Search) + Like button.
  2. URL (1 line, ellipsis, keyword-highlighted in Search).
  3. Saved summary (`MaterialTheme.typography.bodyMedium`, up to 3 lines with ellipsis on overflow, keyword-highlighted in Search). Blank summaries leave no space.
  4. Tag row: `FlowRow` of `[Category] > [Subcategory]` (+ `ic_lock` `Private` badge when `bookmark.isPrivate == true`, `SurfaceTone.NORMAL`, in the colors of an unmatched subcategory). `tagChipColors` gives every chip an opaque container, and a chip that matches the search is bold with a border (see [UI design §7.3](ui_design.md#73-resolved-theme-and-shared-surface-contract)). The row wraps cleanly on narrow cards and `2f` font scales.
  5. Entity tags wrap in saved order into at most 3 rows. The localized remaining count fits inside those rows and counts omitted chips. Long labels can ellipsize within a visible chip. Open the card to see the full text and all tags in Detail.

Search places one localized caption above the card inside the same keyed paging item. It shows only the matching field names in the order Title, Summary, URL, Classification, Entity tags, and Alias. A `#` term is compared with entity tags by key (§4). Alias appears when a `#` term matched an [entity alias](data_models.md#14-entity-merges-dataentitymergesuggestionskt-dataentitymergerepositorykt) source by substring (its skeleton key) and the card holds the alias target; matched terms are never listed. While Private content is hidden, aliases whose source was Private-only are ignored. Plain terms never consult aliases. It reflects the query that loaded the row, including matches outside the preview. The caption wraps at narrow widths or large font sizes. A query with no effective terms leaves no caption.

---

## 3. `CompactTagBadge`

- **Geometry**: Vertically centered, `RoundedCornerShape(12.dp)`, with a standard `26.dp` height. List entity badges use `26.dp` as a minimum so enlarged text can fit.
- **Layout**: `14.dp` vector icon + `6.dp` spacer + single-line label with `10.dp` horizontal padding.
- **Search Match Highlight**: A chip that matches a `#` term is bold; an entity chip matches when its whole skeleton key is equal. In Gallery it keeps its opaque colors and gets a `2.dp` border in the content color. In Modern its neutral container changes to the tonal color of its kind.

---

## 4. Search Results (`SearchScreen.kt`)

- **Query text**: The query splits at half- and full-width spaces, and every term must match. A `#` term is one tag. Tag Selection and Discover write a tag with `_` for each space of any kind (`#Android_Studio`, `LibraryViewModel.tagToken`), and people can type it the same way. `#Android Studio` is the tag "Android" and the word "Studio".
- **Tag comparison**: A `#` term matches an entity whose [skeleton key](data_models.md#12-entitytagpolicy-canonical-identity--suggestions-dataentitytagpolicykt) contains the key of the term, so `#wi-fi`, `#WiFi`, and `#wi_fi` find the same bookmarks and `#android` finds "Android Studio". A term with an empty key (`#-`) matches no entity. Categories and subcategories match by their ID or either localized name.
- **Tag Selection** (`TagSelectionScreen.kt`): Selects the tags of the query by key and shows them as the library spells them. Its search field compares by key too. Leaving it without a change keeps the query as it is.
- **List Only**: Search always renders results as `BookmarkItemCard` (§2) with the match caption, in one column with `16.dp` spacing. It ignores `LibraryViewModel.viewMode` (§5), so the caption stays visible when Library is set to Grid.
- **Long-press**: Opens the Peek sheet like Library cards (§9): `LongPress` haptic, `onLongClickLabel` **Peek**, available whether or not the bookmark has a summary. Opening records `PEEK` with `EngagementSurface.SEARCH`, clears Search focus, and hides the IME.
- **Select**: a `48.dp` icon button (`search_select`, `ic_select`) at the end of the header while results show and nothing is being selected; it clears Search focus and hides the IME. It waits for the results of the current query, because just after typing the cards are still those of the last one. Selection works as in Library (§9); changing the query or Private visibility ends it, spaces around the query do not, and header Back is disabled.

---

## 5. `LibraryViewMode` (`LibraryViewMode.kt`)

- `LIST` (`R.drawable.ic_list`) and `GRID` (`R.drawable.ic_grid_view`), persisted via `LibraryViewModel.viewMode` (`tidilo_library_prefs`) and used by Library only (Newest and drill-downs, switched by the §9 view toggle); Search always lists (§4). Library crossfades between them (`defaultEffectsSpec`).

---

## 6. `LibraryDeckCard` (`DomainCard`, `RssFeedCard`) & Drill-Down

- **Deck Grid**: Library renders its Domain and RSS decks with `LibraryDeckCard` (§9); RSS Settings uses flat `Card`s (`RssSettingsScreen.kt`). `LazyVerticalGrid(GridCells.Fixed(2))` with `12.dp` horizontal/vertical spacing and `20.dp` screen horizontal padding. Shared by Domain and RSS modes (`RssFeedCard` supplies feed title, publisher domain, saved count, and artwork/color).
- **Pressed deck**: the sheets fan out ([UI design §4](ui_design.md#4-motion--animation-physics)), so only the sheets are clipped, not the deck. The whole deck is the touch target, and the front sheet shows the ripple.
- **Dark-Mode Calibration (`DomainIconManager.ensureDarkThemeLegibility`)**: Boosts blue/violet hues (`190°–275°`) to min value `0.92f` / saturation `0.58f`, and enforces min value `0.72f` across all hues for legible borders/glows on dark cards.
- **Newest list, Domain / RSS / Collection overviews, and Search**: with a moving background in card colors they publish the color of the card nearest the viewport center once scrolling stops: the domain, feed, or collection color that the card itself shows (`CenteredCardLight`; [ui_design.md §7.2](ui_design.md#72-ambient-lighting-localambientlighting-ambientlightingeffect)).
- **Drill-Down Color & Header**:
  - Publishes `selectedDomainColor` to `LocalAmbientLighting` (`AmbientLightingEffect`, `ownerId = "library_drilldown"`) for a moving background in card colors. Without a moving background the drill-down stays plain.
  - Drill-down titles keep fixed `headlineMedium` Bold (`maxLines = 1`, `TextOverflow.Clip`) with `basicMarquee(initialDelayMillis = 2000)` on overflow rather than shrinking by character count. Subtitle count uses immutable destination presentation and seeds from known collection counts without an intermediate `Loading` label. The subtitle uses `onSurfaceVariant`, as in the tab roots and Search, so it keeps at least 4.5:1 over every background.
- **Transitions & Back Stack**: Domain/RSS/filter switches crossfade symmetrically (`defaultEffectsSpec`); `BackHandler` returns to the overview grid (preserving `domainGridState`), while entering a drill-down resets its list to index `0`.

---

## 7. `DomainWatermark`

- **Default Appearance**: `195.dp`, `ColorMatrix` 50% saturation (`0.50f`), `0.14f` alpha, `RoundedCornerShape(20.dp)`.
- **Resolution**: Shared across cards, deck grids, and Detail via `rememberDomainVisual` (`CacheVisualSource`); handles non-blocking cache hits and bounded on-demand recovery without restarting sibling icon producers (see [Domain Icon Cache](domain_icon_cache.md)).

---

## 8. Paged Bookmark Results

- **Keys & State Separation**: Timeline, domain/RSS drill-downs, and Search render `LazyPagingItems` with stable bookmark-ID keys. Initial loading, refresh error, and empty results are distinct states; initial loading never renders an empty-library message, and same-key Room invalidations remain mounted when items exist.
- **Loading state** (`LibraryLoading.kt`): each tab loads in the shape of what follows: plates in columns or rows by the view mode, decks for Domain and RSS, and wide decks for Collection. The placeholders use the lazy layout, columns, and gaps of the content (`LibraryGrid`) and the sheet places of the real cards (`librarySheet`, `collectionSheet`), so nothing moves when the content fades in; change both together. Titles count as two lines, so what follows a shorter or longer one shifts when it arrives: the lines below it in the grid, and the rows below it in the list, where only a shorter title is possible and the shift grows with the font size. The placeholders stand still, do not scroll, and have no semantics of their own. The source scope of Newest first stays usable above them; the row of the content replaces it in the frame in which the fade starts, so the translucent chip is never drawn twice. Search shows a `LoadingIndicator` under the field, which scrolls with the list when the keyboard leaves no room for it.
- **Directional Append/Prepend Feedback**: Supports retry after earlier or later pages evict; errors take precedence over another direction's spinner. Domain-card grids use domain aggregation state exclusively, keeping bookmark load/error feedback strictly on bookmark lists/grids.
- **Scope Leases & Scroll Retention**:
  - Library collects destination-owned domain/feed/mode Pagers; outgoing flows stay leased until exit transitions dispose, `SideEffect` reactivates returning A→B→A transitions, and Private Content visibility changes discard visible destinations immediately. List and grid remember separate scroll states; domain positions reset only when the selected filter changes. Library Pagers (timeline, domain, RSS, collection) enable placeholders, so positions stay absolute across Room invalidations such as Detail's view record and a Detail return lands on the same rows; unloaded positions show blank plate-sized placeholders, which never fade or move. Search keeps placeholders off.
  - Search retains its ViewModel-owned `PagingGeneration` flow, shares the Peek sheet (§9; closed by Back, a query change, or a search-focus request), and resets its feedback and result positions non-suspendingly on query changes while preserving them when returning from Detail.
- **Detail & Tag Aggregates**: Detail and AI Review observe a single ID per ID/retry and navigate only after DB writes commit (preserving screen + retry on failure). Tag selection counts and Settings domain lists query all matching SQL rows independently of loaded pages.

---

## 9. Library Layer

Design spec §9.

- **Header**: background-free `TidiloHeaderRow` scrolling away 1:1 with the active body (`headerScrollState` on `TidiloScreenScaffold`, top clearance via `HeaderDefaults.inlineBodyTopPadding(LibraryTabsHeight)` without `FadeHeight`) and showing `StatusBarScrim` once scrolled past `8.dp`. Shows title **Library** on the four tab roots, the per-tab count subtitle (§1), and the rail trigger (`8.dp` optical edge padding). Under the title row, `LibraryTabs` (`LibraryTabs.kt`): a connected button group of four `ToggleButton`s (Newest / Domain / RSS / Collection; **新着 / ドメイン / RSS / コレクション**) with `ButtonGroupDefaults.connected*ButtonShapes()` (the checked segment becomes a full pill), `surfaceContainerHigh` / `secondaryContainer` colors, `48.dp` height, `selectableGroup`, tags `library_tabs` and `library_tab_<MODE>`. The group lives inside `TidiloHeaderRow`, so it scrolls away and returns with it; switching `filterMode` resets deck tabs (`domainGridState`, `rssFeedGridState`, `collectionListState`) and `newestFirst*` to the top so the header and tabs always return, while drill-down and Detail returns preserve their scroll positions. Drill-downs hide the group and keep the Up glyph and the item's title (`headlineMedium` + `basicMarquee(initialDelayMillis = 2000)`). During loading, error, or `LibraryEmptyState` branches where the active lazy layout is detached, `headerScrollActive` stays `false` so stale scroll state never hides the header.
- **Select**: a `48.dp` icon button (`library_select`, `ic_select`) left of the view toggle on Newest and drill-downs, while bookmarks are shown and nothing is being selected.
- **View toggle**: one `48.dp` icon button (`library_view_toggle`, **Show as list** / **Show as grid**) on Newest and drill-downs; deck tabs have none. The choice is the same persisted `LibraryViewMode`.
- **Sort**: one `48.dp` icon button (`collection_sort`, `ic_sort`) on the Collection tab once a collection exists. Its menu marks the current choice ([Order and pins](collections.md#order-and-pins)).
- **Grid** (`LibraryPlateCard`, `LibraryPlateCards.kt`): `LazyVerticalGrid(GridCells.Adaptive(160.dp))`, `16.dp` × `20.dp` gaps, content type `library_plate_card`. Each card is a 1.91:1 plate (`DiscoverPlate`, `shapes.medium`; a poster without og:image) with the domain (`labelMedium`), the title (`titleSmall`, 3 lines), and the relative time below it, never on the art. With Include RSS on, RSS articles add an `RssFeed` glyph before the time and "RSS" to the description. Scroll position comes from the saveable grid state.
- **List** (`LibraryPlateRow`): XS plate (`112.dp`, poster with only the domain icon or initial), title (2 lines), and "domain · time"; content type `library_plate_row`.
- **Cards**: tap opens Detail, and the plate grows into the Detail hero (shared bounds keyed with the `DETAIL` surface; `docs/ui_design.md` §4); long-press opens the Peek sheet (`onLongClickLabel` **Peek**). Each card merges one description (title, domain, time, RSS). Tags `library_card_<id>` / `library_row_<id>`. A pressed grid card lifts; in a row only the plate does. Drill-downs use the same cards. Cards have no heart button; Like is in the Peek sheet and Detail.
- **Peek sheet** (`LibraryPeek.kt`): the Discover Peek sheet with **Like** and **Add to collection**, plus **Select** in Library and Search, which starts a selection with that bookmark (no Not now / Don't show again), shared by Library, Search, and Detail's related bookmarks. The bookmark is observed from Room, so Like shows the stored state and a deleted bookmark closes the sheet. Opening and Like record `EngagementSurface.LIBRARY`, `SEARCH`, or `DETAIL_RELATED`. The peeked id and its collection sheets survive rotation (`rememberSaveable`).
- **Coming and going**: a plate, row, or collection card that leaves fades out and the rest closes up; a new one pushes the others down ([UI design §4](ui_design.md#4-motion--animation-physics)). The motion stays outside `sharedPlate`, so the transition to and from Detail is unaffected. The Search history moves in the same way, the Search results do not.
- **Selection** (`BookmarkSelectionModel.kt`, `BookmarkSelectionOverlay.kt`):
  - **State**: the Library ViewModel owns one selection for Library and one for Search, each with the list's `BookmarkListFilter`, the selected ids, and the open dialog or sheet. It survives rotation and not process death. It ends with Cancel, Back, a delete, a route change, or when the filter changes; bookmarks that leave the list leave it silently.
  - **Cards**: tap and long-press (with the `LongPress` haptic) toggle; `Role.Checkbox` with a Selected / Not selected state. A selected card has a `2.dp` `primary` outline and a 12% `primary` tint drawn behind it, `6.dp` outside (left and right only in List; Search cards are opaque, so it is drawn over them at their edge), animated with `defaultEffectsSpec` or switched at once under reduced motion. A card reads only its own id, so a toggle recomposes one card.
  - **Around it**: tabs, menu / Up and the Include RSS chip are disabled (the current tab keeps a faded `secondaryContainer`), the floating toolbar hides, and the list's bottom padding follows the panel height.
  - **Panel** (`SelectionPanel`, shared with Keywords; the toolbar surface with a 1dp outline, so it stands apart from the cards behind it): the count (polite live region), Select all / Deselect all in drill-downs and Search, and Cancel; below them Delete, Collection, Like, Private, and in a collection Remove, in equal columns that become fewer when the widest label does not fit; the labels share one baseline in every language. The panel slides in and out with the specs of `motionScheme`. Like scatters hearts and springs its icon ([UI design §4](ui_design.md#4-motion--animation-physics)); Like and Private undo themselves when every selected bookmark already has them. Select all takes the ids of the whole list at that moment, loaded or not.
  - **Delete**: up to 100 bookmarks move to Trash after a confirmation; more are deleted permanently after a stronger one ([Trash](trash.md)). There is no Undo.
  - **Undo**: Like, Collection and Private show a snackbar with Undo right above the panel until it times out, another action runs, or the route changes. It restores only what that action changed. Making bookmarks Private while Private content is hidden says so.
  - **Focus**: moves to the count when a selection starts, and back to the card it started from or the Select button when it ends. A selection that ends because its list changed, such as by typing in Search, leaves focus where it is.
- **Decks** (`LibraryDeckCard`): three tonal layers (`surfaceContainerLow` / `surfaceContainer` / `surfaceContainerHigh`), `1.dp` accent hairlines (α 0.32 back, 0.5 front), an accent wash on the front, `shapes.largeIncreased`, the favicon watermark (offset `16.dp` right and `26.dp` down, which keeps it below the subtitle of a 2-line title), a 2-line title, the domain or publisher as a subtitle (hidden when blank or equal to the title ignoring case and surrounding space, `deckSubtitle`), and the plural count pill. The subtitle uses `onSurface` instead of `onSurfaceVariant`, and the pill is opaque (accent α 0.2 composited over `surfaceContainerHigh`) with an `onSurface` count, so both keep at least 4.5:1 over the wash. The accent colors only the wash, hairlines, watermark, and pill icon. The deck is `166.dp` tall at 1× font and grows `100.dp` per extra 1× of font scale so the pill never collapses. Plate cards, decks, and collection cards expose `Role.Button`. Collection keeps its 1-column card with the same tonal layers and hairlines (`CollectionCard`).
- **Empty states** (`LibraryEmptyState`, tag `library_empty_<MODE>`, button `library_empty_action`): icon, `titleLarge` heading, body, and a filled button.

| Tab | Title | Action |
| :--- | :--- | :--- |
| Newest | **No bookmarks yet** (below the Include RSS chip) | **Save URL** → Manual Import |
| Domain | **No sites yet** (Domain lists manual saves only) | **Save URL** |
| RSS, no subscriptions | **Get updates from sites you read** | **Add feed** → RSS Settings |
| RSS, subscribed but nothing visible (not fetched yet, all Private while hidden, or expired) | **No articles to show right now** | **RSS settings** → RSS Settings |
| Collection, none | **Group bookmarks by theme** | **New collection** → editor sheet; the dashed add card appears only once a collection exists |

The RSS branch reads `LibraryViewModel.rssSubscriptionCount` (non-deleted rows of `rss_feeds`). While that count is unknown, the RSS tab keeps its [loading state](#8-paged-bookmark-results) instead of guessing an empty state. An empty drill-down uses the Newest state.

