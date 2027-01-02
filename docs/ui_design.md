# UI Design & Material 3 Expressive Specification

Tidilo adheres to Google's **Material 3 Expressive** specification—organic spring physics, rounded shapes, tonal surface hierarchy, dynamic color, optional surface-local frost, and full Edge-to-Edge layouts.

## Screen Specifications Index
| Area | Specification |
| :--- | :--- |
| **Library, Search, Cards & Paging** | [ui_library.md](ui_library.md) |
| **Discover Home UI** | [ui_discover.md](ui_discover.md), [rediscovery.md](rediscovery.md) |
| **Detail & Tag Editor** | [ui_bookmark_detail.md](ui_bookmark_detail.md) |
| **Settings, Private & Debug UI** | [ui_settings.md](ui_settings.md) |
| **Feature-Specific UI** | [library_navigation.md](library_navigation.md), [collections.md](collections.md), [trash.md](trash.md), [rss.md](rss.md), [application_summary.md](application_summary.md), [notifications.md](notifications.md), [backup_restore.md](backup_restore.md), [changelog.md](changelog.md), [how_to_guide.md](how_to_guide.md) |
| **Theme Authoring & Blur Mechanics** | [theme_development.md](theme_development.md), [chrome_blur_performance.md](chrome_blur_performance.md) |

---

## 1. Color System & Semantic Tokens

Supports **Material You Dynamic Color** (Android 12+) with fallback M3 Expressive palettes:
- **Primary (`0xFF006874` Light / `0xFF4FD8EB` Dark)**: Key actions, brand identity, active states, primary counters.
- **Secondary (`0xFF4A6267` Light / `0xFFB1CBD0` Dark)**: Supporting controls, subtle chips.
- **Tertiary (`0xFF525E7D` Light / `0xFFBAC6EA` Dark)**: Entity tags, metadata pills, completed states.
- **Background / Surface (`0xFFF8FAF9` Light / `0xFF0E1415` Dark)**: Base canvas.
- **Surface Containers**: `surfaceContainerHighest` (floating pills), `surfaceContainerHigh` (cards), `surfaceVariant` (unfocused inputs, subtle washes).
- **Accent Tag Tokens**: Derived dynamically from `MaterialTheme.colorScheme` via `tagChipColors` (`ThemeModifiers.kt`, `ThemeSurfaces.kt`).

**Readability requirement**: Every screen is readable in both the light and the dark theme, as the [Android core app quality guidelines](https://developer.android.com/docs/quality-guidelines/core-app-quality) ask of all apps.
- Text has a contrast of at least 4.5:1 against its background. Large text (from 18sp, or from 14sp in bold) and graphics that are needed to understand or operate the screen have at least 3:1. Disabled controls and decoration, such as watermarks, washes, and hairlines, are exempt.
- This covers Gallery and Modern, light and dark, every Dynamic Color palette, and every background motion and color, with blur on or off.
- Pick text and necessary icons from this table. These combinations keep 4.5:1, so a screen needs no contrast check of its own:

  | Behind the text | Text and necessary icons |
  | :--- | :--- |
  | `background`, `surface`, `surfaceContainerLowest` to `surfaceContainerHigh` | `onSurface`, `onSurfaceVariant`, `primary`, `secondary`, `tertiary`, `error` |
  | `surfaceContainerHighest`, `surfaceVariant` | `onSurface`, `onSurfaceVariant` |
  | An accent or container color `X` | `onX` |
  | The page itself on Discover, Library, Search, and Detail, where a moving background or light can show | `onSurface`, `onSurfaceVariant`; `primary` (3:1) only for large text and icons; `error` (3:1) only for icons |
  | An image, or a color taken from one | A color calibrated for it: `posterInk`, `calibrateDetailEdgeColor` |

- A translucent container is safe for a text color that is safe both on the container color and on what is behind it.
- `onBackground` can stand in for `onSurface`; the tests hold it to the same minimum.
- `outline` and `outlineVariant` are for borders and dividers, not for text.
- An error on the page of Detail is `onSurface` text after an `ic_error` icon in `error`, because `error` text falls below 4.5:1 over the light there. The icon needs only 3:1.
- When nothing fits, use `onSurface`, or put the text in a container with its own content color, such as `ReasonChip`.
- `TextContrastTest`, `ThemeModifiersTest`, `BackgroundColorsTest`, `BookmarkDetailTest`, and `DeckTextContrastTest` guarantee these combinations for every case in `themeCases`. A new preset joins it through `AppTheme.entries`. A test cannot reach every Dynamic Color palette, so the list holds the Material baseline, which has the tones of Android 14, and palettes captured from Android 17, where `onSurfaceVariant` is fainter. When a new Android version changes the tones, add its palettes. A new background lowers its strength with `legibleStrength` and joins `BackgroundColorsTest`.

---

## 2. Typography Scale (`ui/theme/Type.kt`)

| Style | Size / Line Height | Weight | Usage |
| :--- | :--- | :--- | :--- |
| **displayLarge** | 44sp / 52sp | Bold | Hero banners |
| **headlineMedium** | 28sp / 36sp | SemiBold | Top screen titles (Library, Settings, Tag Selection) |
| **headlineSmall** | 24sp / 32sp | SemiBold | Section titles, prominent modals |
| **titleLarge** | 20sp / 26sp | SemiBold | Bookmark detail titles, dialog titles |
| **titleMedium** | 16sp / 24sp | Medium / SemiBold | Card titles, group headers, card labels |
| **bodyLarge** | 16sp / 24sp | Normal | Long descriptions, web article snippets |
| **bodyMedium** | 14sp / 20sp | Normal | Card descriptions, note body, history rows |
| **bodySmall** *(M3 default)* | 12sp / 16sp | Normal | URLs, secondary captions, timestamps |
| **labelLarge** | 14sp / 20sp | SemiBold | Pill buttons (Save, OK, Import, Clear) |
| **labelMedium** *(M3 default)* | 12sp / 16sp | Medium | Counters, status pills, Detail breadcrumbs |
| **labelSmall** | 11sp / 16sp | Medium | Badges, tag chips, metadata footers |

**Font scale requirement**: Every control can be reached and operated at a font scale of 200%, the [maximum since Android 14](https://developer.android.com/about/versions/14/features#non-linear-font-scaling). Specify text sizes and line heights in `sp`.

---

## 3. Shape Hierarchy (`ui/theme/Shape.kt`)

- **ExtraSmall (`8dp`)**: Tooltips, micro badges.
- **Small (`12dp`)**: `CompactTagBadge`, text fields, icon boxes.
- **Medium (`20dp`)**: Primary buttons, settings cards, deck cards.
- **Large (`28dp` in `Shape.kt`; `24dp` via `ThemeCorner.PROMINENT_CARD`)**: `BookmarkItemCard`, sheets, dialogs, parameter cards.
- **ExtraLarge / Pill (`CircleShape` / `36dp`)**: FAB-style pills and primary action buttons.

### Icons

- **Source**: Icons are [Material Symbols](https://fonts.google.com/icons) in the Outlined style at the default weight (400) and 24dp, stored as `res/drawable/ic_<name>.xml` with the name from Material Symbols. Do not add an icon library; `material-icons-extended` is no longer maintained.
- **Fill**: Use the unfilled version. The filled one (`ic_<name>_filled.xml`) shows that something is on, such as a like, a pin, or the selected tab. `ic_play_arrow_filled` is the exception, because the thin outline is hard to see.
- **Adding one**: Download the Android vector and remove its `android:tint`, which refers to an AppCompat attribute. `Icon` sets the color.
- **In code**: Load with `ImageVector.vectorResource(R.drawable.ic_<name>)`. Enums and other static lists hold the `@DrawableRes` ID. Each call reads the file again, so when the items of a loop repeat an icon, load it once above the loop and pass it to the composable that draws the item. The items of a lazy list may load their own icons, because only the visible ones are composed.

---

## 4. Motion & Animation Physics

- **Motion Scheme**: `TidiloTheme` provides `MotionScheme.expressive()` to `MaterialTheme`, so Material components and app code share one spring token set. Read specs from `MaterialTheme.motionScheme` instead of writing `spring(...)` or `tween(...)` values:
  - **Spatial specs** (`fast` / `default` / `slowSpatialSpec`) animate position, size, scale, and shape. They may overshoot slightly.
  - **Effects specs** (`fast` / `default` / `slowEffectsSpec`) animate alpha, color, and elevation without overshoot. Use `fastEffectsSpec` for small component color changes such as chip selection and `defaultEffectsSpec` for fades and crossfades.
  - **Collapse exits**: An in-page `AnimatedVisibility` exit that shrinks or slides a section away uses effects specs, so the collapse cannot overshoot past zero height.
  - **Retained tweens**: Color changes of the moving background (`350ms`, or `900ms` on Library and Search, §7.2), the parent blur fade (`300ms`, [ui_bookmark_detail.md](ui_bookmark_detail.md)), Discover flip, flick, and heart-burst choreography ([ui_discover.md](ui_discover.md)), the looping pictures of the guide ([how_to_guide.md](how_to_guide.md)), the hearts of a Like (`750ms`, below), the share window ([library_navigation.md](library_navigation.md)), and the falling books of the navigation rail (`340ms` each, at most `1.1s` for the pile; [library_navigation.md](library_navigation.md#book-pile)) keep fixed durations. With system animations removed, the books lie in place at once.
  - Non-composable lambdas such as `NavHost` transitions and `AnimatedContent.transitionSpec` use specs resolved in the enclosing composable.
- **Answers to a touch** (`ui/components`): with system animations removed (`ValueAnimator.areAnimatorsEnabled()` is false) none of these move, and the new state shows at once. Haptics stay.
  - **Like** (`LikeBurst.kt`): turning it on scatters nine small hearts (9 to 20dp, `error` and a lighter tint) 40 to 92dp from the icon, up and toward the roomier side, so the finger does not hide them. They stay inside the screen, fall `16dp`, and fade within `750ms`. The tap starts them, not a change of the stored flag, together with the `ToggleOn` / `ToggleOff` haptic. `LikeBurstLayer` draws them above everything that clips; `MainActivity` has one for the screens, and the Peek sheet has its own because it is a separate window. Every Like button uses this—Search cards, Detail, Peek, the Shuffle deck, and the selection panel—and every active heart icon is tinted `error` (while double-tapping a Shuffle deck postcard keeps its own center heart burst).
  - **Icons that change state** (`IconPop.kt`): after a tap the new icon springs from 0.44 to 1 when it turns on and from 0.78 when it turns off (`fastSpatialSpec`). One tap plays one spring; a change from elsewhere, such as another selection, plays none. Used by Like, the Collection star in Detail, which waits until its sheet has closed, and the selected tab of the floating toolbar (from 0.6, on only).
  - **Pressed cards** (`PressLift.kt`): Discover cards, the grid cards of Library, and Search cards grow to 1.054 while pressed (`fastSpatialSpec`). In list rows, which clip and lie close together, only the image grows, from its left edge. Cards pass `CardPress.indication` and no `interactionSource`, so the ripple and the lift are created at the first touch; creating them for every row more than doubled the missed frames of the Library list on a 2017 phone.
  - **Pressed decks** (`DeckFan.kt`): on the Domain, RSS, and Collection decks the front sheet grows to 1.036 while the two behind it move out to the upper right and turn, the back one by at most 4.7°. A larger deck turns less, so its sheets stay within the `12dp` between decks.
- **Late images** (`ImageFocus.kt`): an og:image that arrives more than 100 ms (`LATE_IMAGE_MS`) after its empty frame was first drawn settles from 1.25 to 1 inside the frame (`slowSpatialSpec`, never below 1) while it fades in (`slowEffectsSpec`). Plates and the banner of Detail do this; a poster only fades. The wait belongs to one bookmark, so another one in the same slot starts over, and it counts from the first draw, because lists compose cards before they scroll in. The image is shown at once while a plate morphs to or from Detail, while the cards of Discover flip, and with system animations removed. An image that is on time gets no layer and no animation, so scrolling pays nothing for it.
- **Loading** (`LoadingFade.kt`):
  - **Which indicator**: a tab of Library stands in the shape of its cards (see [Paged Bookmark Results](ui_library.md#8-paged-bookmark-results)). Any other page or sheet, the next page of a list, and the proposal of AI Review show `LoadingIndicator`; `PageLoading` centers it. Small circles remain inside buttons, rows, and dialogs, and wherever the circle or bar shows real progress.
  - **When it ends**: the loading state crossfades into the content, the empty text, or the error (`defaultEffectsSpec`), if it was on screen for more than 100 ms (`LATE_IMAGE_MS`). A shorter load changes at once, since a fade would outlast it. A new load always shows the loading state at once, and with system animations removed nothing fades.
  - **Use**: call `rememberLoadingFade(loading)` once, draw the loading state with `loadingLayer` while `showsLoading`, then what follows over it with `contentLayer`. The leaving state has no semantics, so a screen reader meets one of them. Controls that exist in both, such as the source scope of Newest first, get no layer and keep their strength.
- **Coming and going**: with system animations removed every change below lands at once.
  - **Lists** (`ItemMotion.kt`): in the plates and rows of Library, Collections, the Search history, Trash, Notification, and Keywords, what leaves fades out (`defaultEffectsSpec`) and the rest closes up (`defaultSpatialSpec`). Resolve `rememberItemMotion` once per list and put `itemMotion` first on the root of each item, headers included; a row and its divider are one item. The paged lists of Library pass `fadesIn = false`, or their pages would fade in while scrolling, so a newly saved bookmark is simply there and pushes the others down. Search results do not move, because they change with each letter; for the same reason Keywords does not while its filter has focus. Domain and RSS decks do not move either.
  - **Last row**: Trash and Notification crossfade to their empty text. Notification fades only in that direction, since its sections are empty until they load.
  - **Keywords of a bookmark** (`AnimatedChipGroup.kt`): a new chip springs in from 0.44 (`fastSpatialSpec`), a removed one fades out while its place closes (`defaultEffectsSpec`), and the height of the group follows with `fastEffectsSpec`, so that what is below settles before the next tap. Used by **Selected** in the entity picker and by the entity row of Detail.
  - **Save status** (`AutosaveStatusLine.kt`, the note and the collection editor): the old text leaves `16dp` upward and the new one enters from as far below (`defaultSpatialSpec`, fades with `defaultEffectsSpec`). "Saved" has a filled `20dp` `primary` check that springs from 0.28 (`fastSpatialSpec`) while its mark is drawn (`slowEffectsSpec`), and leaves downward after two seconds. A status that is leaving has no semantics, so a screen reader meets one at a time.
  - **Bars at the bottom**: the toolbar of Detail, the selection panel of Library and Search, and the selection bar of Keywords slide in with `defaultSpatialSpec` and out with `defaultEffectsSpec`.
- **Top-Level Header Scroll-Away**: Discover, Library (including `LibraryTabs`), and Search render a background-free `TidiloHeaderRow` that translates 1:1 upward with scroll (no mid-scroll re-entry), protecting system icons with `StatusBarScrim` once scrolled past `8.dp`. Secondary screens keep pinned `TidiloFrostedHeader` / `TidiloPageHeader` inside `FrostedHeaderContainer`.
- **Screen Navigation (`TidiloNavGraph.kt`)**:
  - Symmetric lateral slides (`defaultSpatialSpec` for both screens of a pair, so they stay adjacent): `SlideDirection.Start` on forward, `SlideDirection.End` on pop/predictive-back (overriding default `scaleOut(0.7f)`). Screens draw no background over the stationary `TidiloBackground`, so the slight overshoot exposes no seam.
  - Evaluates direction dynamically via `targetState.id == navController.previousBackStackEntry?.id` so interrupted forward entrances reverse cleanly without depth mismatches.
  - **Plate ↔ Detail hero**: `PlateTransitionLayout` wraps `NavHost` in `SharedTransitionLayout`; Discover, Library, and Detail read the scope through `LocalSharedTransitionScope` / `LocalNavAnimatedScope` (`PlateTransition.kt`). A plate and the Detail og:image banner share `sharedBounds` keyed by `PlateKey(id, surface code, from)` (`motionScheme.defaultSpatialSpec` bounds, `defaultEffectsSpec` fades). `from` is the bookmark whose Detail shows the plate (`null` in Discover and Library): related bookmarks list each other, so without it a Detail's hero could match its own card on the next Detail. Between Discover/Library and Detail, and between a Detail and the one opened from it, the pages only fade; Detail pops and predictive-pops with `scaleOut(0.9f) + fadeOut`, and the shared hero follows the back gesture to its card. Without a match (poster, missing image, card no longer composed) Detail just crossfades. Reduced motion (animator scale `0`) provides no scope, so only the crossfade remains. Other origins (Search, Notifications, Settings), returns over several Details, and Close all details keep the lateral slides. Keywords also reads `LocalNavAnimatedScope` (without the shared transition scope) to keep its initial loading indicator on screen until the slide-in transition settles.
  - `MainActivity` hosts one stationary `TidiloBackground` under a transparent root `Scaffold`; individual screens omit `.background()` to avoid GPU overdraw and seams.
- **In-Page Filter & Mode Transitions (`LibraryScreen.kt`)**: Crossfade (`fadeIn` togetherWith `fadeOut`, both `defaultEffectsSpec`).

---

## 5. Edge-to-Edge, Adaptive Insets & FAB Placement

- **Window & Scaffold Ownership**: `MainActivity` enables `enableEdgeToEdge()` and `adjustResize`, setting `contentWindowInsets = WindowInsets(0, 0, 0, 0)` on the root `Scaffold`. `TidiloScreenScaffold` defaults to `screenSystemInsets()` (system bars + cutout), and an explicit `contentWindowInsets` replaces that source. The scaffold subtracts ancestor consumption, applies horizontal margins and header clearance, and adds the remaining bottom inset to app-owned `bottomContentPadding` (passed as `contentPadding` to lazy layouts, or after `verticalScroll` on columns).
- **Root Foreground** — The transparent root `Scaffold` sets `contentColor` to `MaterialTheme.colorScheme.onBackground`. The canvas is configured independently and uses the Material `background` color in the current presets. A transparent Material surface inherits its parent foreground by default. Tidilo surfaces provide their resolved foreground roles, and components can set semantic foreground colors explicitly.
- **Keyboard (IME) Protection**: Input bodies use `avoidIme = true` on `TidiloScreenScaffold`, owning one `imePadding` wrapper before scrolling body content (instead of an IME ruler or `safeGesturesPadding` alone) so lateral transitions preserve width. Backgrounds and headers never shrink for IME. Search clears focus/IME when entering Detail; Detail slides out its `64.dp` lower toolbar (`24.dp` pill bottom offset matching `TidiloFloatingNavigation`'s rendered pill) and removes the `96.dp` bottom reserve (`HeaderDefaults.FloatingNavigationClearance`) while IME is shown. Native sheets/dialogs keep Material3 inset and IME handling.
- **Form Error Feedback.** Associate validation errors with their fields. Show submission errors and any Retry action where users can find them immediately after submitting, including with the keyboard open. For dynamic announcements, update an already mounted polite live region and give each error one announcement source. When the same error can follow itself at once, such as after Retry, hide it for a moment first; otherwise neither the screen nor the live region changes. Verify the transition into the error state and preserve the existing field spacing when the error is absent.
- **Floating Toolbar Hiding (`onPostScroll`)**: Hides `TidiloFloatingNavigation` only on actual scroll consumption (`consumed.y < -30f`); shows on upward scroll (`consumed.y > +20f`) or top overscroll (`available.y > +20f`). Status-bar legibility behind scrolled content is protected by `StatusBarScrim` (4-stop gradient: `0.85f, 0.50f, 0.15f, Transparent`), owned by `DiscoverScreen` and scroll-away `TidiloScreenScaffold` (`> 8.dp` scroll).
- **Floating Action Clearances (`screenActionInsets`)**: Discover, Library, Search, and Detail reserve `HeaderDefaults.FloatingNavigationClearance` (`64dp + 16dp + 16dp`, floating toolbar); AI Review Success reserves `86dp + 16dp + 16dp`; RSS reserves `56dp + 16dp + 16dp`. Loading/error views without FABs reserve zero action space.
- **Primary Apply FAB (`HeaderDefaults.AiReviewActionSize = 86.dp`)**: `BookmarkAiReviewScreen` uses a single `86.dp` `CircleShape` primary-container Apply button (`40.dp` Check icon).

---

## 6. Shared Chrome & Header Geometry

- **`FrostedHeaderContainer` & Neutral Dissolve**: Uses stationary canvas + screen body source masked once via a remembered `ShaderBrush` (14-stop quintic smootherstep, `contentAlpha = 0.85f`, neutral tint only—no colored overlay) over `HeaderDefaults` (`80.dp` standard row height or baseline + `8.dp` at large fonts, `decayOverlap = 6.dp`, `fadeHeight = 18.dp`). Resting body content starts `6.dp` below (`statusBarTop + 104.dp` normally).
- **Hit Handling & Scroll Forwarding**: The non-interactive dissolve spacer passes pointer events through; the header body consumes taps (`detectTapGestures`) so obscured cards cannot trigger and forwards vertical drags/flings to the active `ScrollableState`.
- **Title Bar Standardization (`TidiloHeaderRow`, `TidiloFrostedHeader`, `TidiloPageHeader`)**:
  - `TidiloHeaderRow` is the single geometry source of truth: `48.dp` interactive navigation/action slots sit at `8.dp` optical edge padding (`HeaderDefaults.ActionEdgePadding`) so 24dp glyphs align with the `20.dp` body margin (`4.dp` trailing spacing -> `60.dp` title start when leading button exists, `20.dp` when absent; `8.dp` end padding with trailing actions, `20.dp` when absent); `headlineMedium` Bold (`onBackground`); `ic_arrow_back`.
  - Optional `onTitleClick` (`TextHandleMove` haptic, no ripple) on the weighted title column; Library scrolls the active list/grid to `0` and cancels pending scrolls on state changes.
  - Secondary screens (`Notification`, `BookmarkDetailScreen`, `TagSelectionScreen`, `TrashScreen`, `SettingsScreen`, `AiAnalysisScreen`, `PrivateSettingsScreen`, `SettingsDebugScreen`, `GenerateContentRequestScreen`, `StorageScreen`, `BackupRestoreScreen`, `RssSettingsScreen`, `BackgroundSettingsScreen`, `KeywordsScreen`, `ChangelogScreen`, `LicensesScreen`, `HowToScreen`, `HowToPageScreen`, `BookmarkAiReviewScreen`) keep pinned `TidiloFrostedHeader` / `TidiloPageHeader` inside `FrostedHeaderContainer` (`headerScrollState = null`, reserving `FadeHeight` in top clearance).
- **Visibility & Draw Order**: Draw content first, header second, overlays last. Top-level Library and Search pass `headerScrollState` to `TidiloScreenScaffold` so `TidiloHeaderRow` translates 1:1 upward in the layout phase without `FadeHeight` clearance and draws `StatusBarScrim` above the header; header scroll-away never collapses body top clearance.

---

## 7. Multi-Theme Infrastructure & Shared Surface Contract

### 7.1 Centralized Stationary Background (`TidiloBackground.kt`)
Anchored beneath `TidiloNavGraph` in `MainActivity.kt` so route transitions slide only foreground chrome/content.

### 7.2 Ambient Lighting (`LocalAmbientLighting`, `AmbientLightingEffect`)
The canvas is plain until a moving background is selected. In Card colors, that background takes its color from here.

- **Owners**: Discover (`discover`) and the Library drill-downs (`library_drilldown`) publish a color through `AmbientLightingEffect`. `MainActivity` maps each page to the owner it may show (`TidiloBackground(lightOwners)`), so a request kept for a page on the back stack never colors another one.
- **Fade with the page**: Discover, Library, and Search report how far their own navigation transition has shown them (`BackgroundPage` in `TidiloNavGraph`, `BackgroundPresence`), and the background is as strong as that. It follows a held back swipe, which changes no route until it is released, and crossfades with the light Detail paints inside its page. Color changes on a shown page crossfade in 350 ms, or 900 ms on Library and Search (`EaseInOutCubic`).

#### Moving Background (`AnimatedBackground.kt`)
Settings > Background offers None (default, a plain canvas) and five motions: Aurora, Liquid, Water, Stardust, and Light rays. A motion shows on Discover, Library, and Search. Detail and all other screens stay as they are.

- **Colors**: Card colors (default) uses the color the page publishes and the hues 45 degrees to each side. Library's newest list, its Domain, RSS, and Collection overviews, and Search publish the color that the card nearest the viewport center shows (`CenteredCardLight`, owners `library_root` and `search`), only while a motion in card colors is selected. Neighboring cards rarely share a color, so these views publish 300 ms after scrolling stops and the change fades over 900 ms. An empty view and Search's history publish no color, and removed animations clear it. Without a card color, `primary` is used. Random shift turns three random hues into three new ones every 7 seconds (`RandomBackgroundColors`), on the background's own clock, so the colors rest when the motion does. Sunset, Deep sea, Forest, and Polar lights are fixed sets of three.
- **Strength**: strongest on Discover, calmest on Search. `legibleStrength` lowers it until `onSurfaceVariant` keeps 4.5:1 and `primary` keeps 3:1 on every color the background can reach. 3:1 is enough for large text and icons only, so small text there never uses `primary` (§1).
- **Time**: `BackgroundMotionClock` runs for 27 seconds after a touch, a page change, or a return to the app, then eases to a stop by 30 seconds and asks for no more frames. It updates at most 30 times a second. Battery Saver and removed animations hold a still picture.
- **Drawing**: one AGSL program per motion (`BackgroundShaders.kt`), drawn into an offscreen layer at a quarter of the screen size (half for Stardust) and scaled up. At full size a phone misses frames. Time, colors, and strength are read in the draw phase only. The noise uses whole-number arithmetic that a float holds exactly; a hash that rounds shows hard edges on some GPUs.

### 7.3 Resolved Theme and Shared Surface Contract
> For authoring presets, blur adapters, and verification harnesses, see [Developing App Themes](theme_development.md).

`TidiloTheme` resolves Material colors, Material shapes, and `LocalThemeSurfaces` together per `AppTheme` (`default` / `modern`) without recreating navigation, scroll, or editor state:
- `AppThemeStyle` defines optional light/dark palettes (preserving Dynamic Color when unspecified), `ThemeShapeScale` (`6/8/10/12/14/16/20/22/24/28/32/36dp`), and per-role `SurfaceStyleOverride` values.
- `ResolvedThemeSurfaces.resolve` enforces full foreground/container/edge/shadow tokens; semantic error, matched chip, and selected filter pairs supersede neutral overrides. A matched chip also gets a `2.dp` border in its content color, because in Gallery its container is the same as without a match. Modern keeps its bevel and changes the container instead.
- `SurfaceTreatment` selects native vs. decorated drawing independently of elevation (`TidiloSurface` places shadows outside content/ripple clips; individual screens do not force containers transparent).
- Clickable `TidiloSurface` exposes `Role.Button` on its click node with or without a long-press action. A role set through the caller's `Modifier.semantics` takes precedence.

### 7.4 Component Coverage and Supported Parameters

| Consumer family | Theme connection | Behavior retained |
| :--- | :--- | :--- |
| Bookmark list/grid | `BOOKMARK_CARD`, compact grid variant | Scoped accent rim/wash/shadow, image crop, click/long press, paging keys |
| Classification/entity badges | Shared badge resolution and Surface | Category hierarchy, Private badge tones, search-match colors |
| Entity editor/toggle chips | `ENTITY_CHIP` / `FILTER_CHIP` compact native | Flat styling, selection/removal, animated colors, limit state |
| Navigation, toolbar & actions | `FLOATING_BAR`, `TOOLBAR`, `PRIMARY_ACTION` | Visibility animations, ripple, input semantics |
| Selection panel (Library, Search, Keywords) | `SELECTION_PANEL`: the `TOOLBAR` surface with the 1dp outline of frosted dialogs (`floatingOutline`) instead of a bevel, blur on or off | Panel content keeps the normal scheme colors |
| Like & toolbar icon plates | `LIKE_ACTION` / `TOOLBAR_ACTION` wrappers | Semantic foreground tints, native icon/toggle interaction |
| Grouped settings/RSS/params | `SETTINGS_GROUP` and variants | Flat Modern appearance, padding, disabled parameter styling |
| Notification history & errors | Material typography, `primary` section headings, dividers, error tone, tonal Retry | Needs attention/History sections, timestamps, inline Retry, overflow Delete, details toggle, Open saved page |
| Header | Resolved header attributes | Header fade & drag forwarding |
| Dialogs & bottom sheets | Resolved native container/default shape | Material focus, keyboard, scrim, dismissal |
| Sort menu, inputs, status, plates | `MENU`, `INPUT`, `STATUS_BADGE`, `ICON_PLATE` | Native behavior and semantic content |
| Remaining controls & diagnostics | Preset palette and shared `ThemeShapeScale` | Native defaults, error/disabled/focus styling |

Native Material consumers inherit palette and shape defaults without supporting custom decorations; layout, spacing, typography, and asymmetric crops remain component-owned.

### 7.5 Gallery & Modern Presets, Haze Backdrop Blur & Verification
- **Gallery (`default`)**: Dynamic Color with near-neutral walls: the wall roles keep 20% of their Oklab chroma (`wallChroma = 0.2`) at unchanged lightness, while `primary` and the other accents stay wallpaper-derived for the FAB, selection, and focus.
- **Modern Fixed Palettes**: Dark (`#1D1F20` canvas, `#2B2C2D` containers, `#D4B06B` accent); Light (`#F5F1E9` canvas, `#FFFAF2` containers, `#886225` accent). Retains `3.dp` tactile depth, `26.dp` card / `12.dp` badge corners, and optional `1.dp` downward shadow on selected nav/screen/primary labels. Card colors of the moving background are blended 30% toward `primary` (gold) for warm lighting (`ambientAccentBlend = 0.3`).
- **Backdrop Blur (Haze 2.3.0)**: Defaults ON with theme-policy override without mutating saved preference. Two isolated graphs avoid feedback: an app-wide modal source (`TidiloAlertDialog`, `TidiloModalBottomSheet`, `TidiloDropdownMenu`, `LibraryNavigationRail`) and per-screen chrome sources (`FrostedHeaderContainer`, Detail toolbar/browser jump/floating buttons). Each consumer uses its ordinary background when blur is OFF or unsupported, except the Detail floating buttons, which use an 85% tint ([Detail](ui_bookmark_detail.md)).

