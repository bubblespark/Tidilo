# Discover Home UI

The Discover home is the rediscovery-first start layer. The app starts here (see [library_navigation.md](library_navigation.md#top-level-layers-and-floating-toolbar)). Its picks come from the rediscovery engine ([rediscovery.md](rediscovery.md)).

Code: `ui/screens/discover/` — `DiscoverScreen.kt` (screen and header), `DiscoverShelves.kt` (one composable per shelf), `DiscoverCards.kt` (cards, captions, import cards), `DiscoverPlate.kt` (plates and posters), `PlateGeometry.kt` and `DiscoverText.kt` (pure helpers), `DiscoverPeekSheet.kt`, `DiscoverMotion.kt` (reduced motion, ambient, flip, entrance), and `DiscoverViewModel.kt`.

## 1. Plates and posters

- Every image surface is a **1.91:1 plate** (og:image design ratio). An og:image of any ratio is scaled to fill the plate and center-cropped (`ContentScale.Crop`), so no plate shows side or top margins. The plate keeps 1.91:1 because grid rows, shelf rows, the deck, and the shared hero bounds rely on it; Detail's hero shows the whole image at its own ratio.
- Sizes (`PlateSize`, dp): XL full width (Today's pick), L 380 (Sleeping gems feature), L′ 324 inside a 340 postcard (deck), M 280 (On this day), S 200 / S′ 182 two-up (Just saved, Rising, Connections), XS 112 (list rows). Plates under 190dp use `shapes.medium`, larger ones `shapes.large`.
- **Posters** stand in for missing og:images. The background is a gradient from the domain's calibrated color. The text is white or ink, whichever keeps more contrast against both gradient stops, and the text region is darkened until every stop reaches 4.5:1 (`posterInk`). The layout variant comes from the bookmark id (`posterVariant`): title with a watermark initial, a colored spine, or a masthead rule. When the domain icon is cached and its short side is at least half the tile size in pixels (`posterIconSharp`, at most 2× upscaling), it replaces the initial on a white rounded tile, so a transparent icon stays visible on a gradient made from its own color: compact posters 32dp centered, the title layout 36dp at the bottom end (10dp inset) in place of the watermark with the title kept clear of it, the spine 24dp, and the masthead 16dp before the domain name. Otherwise the initial remains (the masthead shows no mark). Compact posters (list rows) show only that mark. Poster text is drawn at font scale 1 like an image (the caption under every plate repeats the title at the user's scale), and the title (up to 3 lines, line height in em) auto-sizes down to 8sp to fit the space its layout leaves, so a small plate never cuts a line mid-glyph.
- Captions, reasons, and labels sit outside the art. Domains are shown as display names, never as raw URLs.

## 2. Layout

A `LazyColumn` with one keyed item per non-empty shelf. Spacing is 40dp between shelves, 12dp from a shelf header to its content, and 16dp margins. The bottom padding clears the floating toolbar (`HeaderDefaults.FloatingNavigationClearance` plus the system inset). Shelf titles are `titleLarge` accessibility headings, and empty shelves take no space.

| Shelf | Layout |
| :--- | :--- |
| Today's pick | Matted cover. The masthead (`TidiloHeaderRow` with menu, date, greeting) sits on the top mat; the full-bleed plate dissolves into mats from its own top and bottom edge colors (`rememberDetailHeroPalette`); the caption on the bottom mat has a reason chip, byline, `headlineMedium` title, and a two-line pull quote. The cover runs under the status bar. |
| On this day | Snapping row of M cards with a `titleLarge` period overline ("A year ago") |
| Just saved | Snapping row of S cards. Running imports (manual only) come first as a skeleton plate with `ContainedLoadingIndicator`, then failed imports with Retry, then saved bookmarks |
| Shuffle deck | A postcard (paper surface, uniform 2-line title height, postmark with the save month beside the byline, off the art) over the preloaded upcoming bookmark card and a third blank back card tilted ±3° by card index parity (progressively scaled `0.98` and `0.95`), capped at 340dp and narrower windows, with `Next card` and `Like` buttons. After the last card, an identical-height end-of-deck card (`That’s the whole deck`) appears and the bottom row switches in place to `Deal another`. The deck announces "Card N of M". Interactions in §5 |
| Sleeping gems | One feature (reason overline, plate, `titleLarge` title, pull quote) and up to four XS rows |
| Rising | A tonal topic card per entity (tap opens Search with the entity), then its row of S cards |
| Fresh from RSS | XS rows with an expiry chip |
| Connections | The shared entity pill, two dashed connectors, and the pair two-up |
| Your map | Entity bubbles sized and tinted by affinity; a tap opens Search with the entity, a long-press mutes it (§5) |

The snapping rows are `LazyRow`s with a fixed item width instead of `HorizontalUncontainedCarousel`. The carousel needs a fixed height, which clips captions at large font scales, while the row keeps the same 1.91:1 plates.

Header (`TidiloHeaderRow`, aligned optically with Library and Search): the date (`labelLarge`, local format, refreshed at midnight and on resume) and a one-line greeting (`headlineSmall`): "Start with this one" when there is a Today's pick, "Your shelves fill in as you save" otherwise, and none for an empty library. Both date and greeting stay single-line with `basicMarquee(initialDelayMillis = 2000)` so header row height remains fixed at `HeaderDefaults.rowHeight()`.

## 3. Cold start

- **0 items**: an empty wall under a soft spotlight, with an explanation and Save URL (opens Manual Import).
- **1–49 items**: Just saved, the deck, and a "How to save" card, plus any shelf whose rule already matched. Today's pick needs 50 items and Your map needs 30 (engine thresholds).
- **First appearance**: the first time a shelf (other than Just saved and the deck) appears after Discover recorded its baseline, its header (for Today's pick, the caption mat) shows "New shelf: …" once. One caption shows per visit; other new shelves keep theirs for a later visit. The shelves already seen are stored in `tidilo_library_prefs` (`discover_seen_shelves`). The very first visit only records the baseline, so an existing library shows no captions.

## 4. Engagement

- A card tap opens Bookmark Detail with the card's shelf as the route's `surface` argument (`bookmark_detail/{id}?surface=…`). Detail records its single `DETAIL` event with that surface (`EngagementSurface.DISCOVER_*`); other callers default to `DETAIL`. The card's plate grows into the Detail hero and returns to it on Back (`docs/ui_design.md` §4); the Peek sheet's plate takes no part.
- An entity tap replaces the Search query with `#entity` (`LibraryViewModel.searchEntity`).
- A deck Like is written by `DiscoverViewModel` with `DISCOVER_DECK`. The heart flips at once, then shows the stored state; a failed write or a deleted bookmark restores it. Next card records `DECK_FLICK`.
- Hiding Private content removes Private cards from the dealt deck at once. The first save into an empty library deals the deck.
- **Impressions**: a card that stays at least 50% visible for one second records `IMPRESSION` (`Modifier.onVisibilityChanged`). The repository keeps at most one per item per Discover day.
- Each card merges its title, reason label, and domain into one content description.

## 5. Interactions

- **Deck**: the top postcard follows a horizontal drag and tilts 0.06° per pixel, while the preloaded second card (or the end-of-deck card behind the final card) lifts in sync (`±3° → 0°`, scale `0.98 → 1.0`, clipped opaque scrim `0.10 → 0`), the third card steps forward smoothly (`scale 0.95 → 0.98`, scrim `0.16 → 0.10`) at its own parity tilt, and an incoming fourth card (or end-of-deck card) fades in from `0.92 → 0.95` behind it. A fling faster than 1,000 dp/s or a drag past 40% of its width flicks it off (`GestureThresholdActivate` haptic) and records `DECK_FLICK`; anything shorter springs back (`motionScheme.fastSpatialSpec`). Tapping `Next card` plays a 220ms left-throw animation synced with the peeking card's lift-up without extra button haptics; rapid taps commit the active card and throw the promoted card without dropping presses, and tapping mid-drag throws smoothly from the current offset while a new drag catches a flying card. Drags are horizontal only, so a vertical swipe on the postcard still scrolls Discover. Double-tap likes the card with a small heart burst. Tapping `Deal another` plays a single-shot blank-paper stack-in (up to 3 surfaces bottom-to-top, staggered 65 ms) followed by a content reveal fade-in (interrupted immediately by pointer down or `Next card`, and never replayed on scroll/re-entry). TalkBack gets the custom actions Next card and Like / Remove like, plus Open (click) and Peek (long-press), and the state "Card N of M".
- **Peek sheet** (Library and Search use a reduced version; [Library UI §9](ui_library.md#9-library-layer)): a long-press on any card lifts it (scale 1.03 while pressed, `LongPress` haptic) and opens `TidiloModalBottomSheet`. The sheet blurs the screen behind it, or falls back to the opaque surface when blur is off. It shows the plate, reason, title, byline, and summary, with Like (`DISCOVER_PEEK`), Not now (30 days), Don't show again, and Add to collection. Opening records `PEEK` with `DISCOVER_PEEK`. Not now and Don't show again close the sheet, take the card off every shelf (a dealt deck card leaves the deck at once), and show a snackbar with Undo, which clears the suppression and puts a deck card back in its place. Add to collection opens the membership sheet, whose New collection opens the editor with the bookmark assigned. After the sheets close, input focus returns to the card (keyboard and D-pad; touch mode has no input focus).
- **Re-deal**: pull down at the top (`PullToRefreshBox`, `SegmentTick` haptic when the pull crosses the threshold) re-deals today's snapshot shelves (`DiscoverRepository.reDeal`). A pull during a running re-deal is ignored. Cards on Today's pick, On this day, Sleeping gems, Rising, and Connections turn face-down (rotationY 0° → 90°), then the new picks deal in from −90°, shelves staggered 30 ms. Just saved, the deck, Fresh from RSS, and the map do not flip.
- **Map mute**: a long-press on a bubble (`LongPress` haptic; TalkBack action "Mute topic") mutes the entity for rediscovery. The map, Rising, and Connections drop it at once, and the snackbar's Undo unmutes it.

## 6. Motion and reduced motion

- **Ambient bleed**: the shelf nearest the viewport center lights the app background with its first plate's domain color (owner `discover`; `MainActivity` allows ambient light on the Discover route). The background layer crossfades it (350 ms) and reads it in its draw phase.
- **Hero parallax**: the Today's pick plate trails the scroll at 0.32× (capped at 200dp) and slides under the caption mat.
- **First-open entrance**: on the first open of a Discover day (stored as `discover_entrance_day` in `tidilo_library_prefs`), the shelves rise 24dp and fade in, staggered 40 ms. Returning to Discover later that day does not replay it.
- **Reduced motion** (`ValueAnimator.areAnimatorsEnabled()` is false, which includes "Remove animations"): no ambient bleed, flip, parallax, entrance, heart burst, deck throw, or re-deal stack-in. Deck flicks and `Next card` still work and advance without throw animations.

## 7. Verification

JVM tests: `DiscoverTextTest` (reason plurals, shelf titles and surfaces, plate math, poster contrast, poster icon sharpness), `DiscoverViewModelTest` (cold start, import ordering and Private filtering, first-appearance captions, deck reducers and `dealGeneration`, hide and Undo, Peek, mute, re-deal, entrance, impressions), and `DiscoverMotionTest` (center item, deck lift/peeking/stack helpers). Instrumentation: `PosterDomainIconTest` checks the icon tile in every poster layout and the initial when the icon is missing or too small. `DeckShelfMotionTest` verifies virtual-time `Next card` left-throw intermediate frames, rapid multi-taps, Reduced Motion instant advance, mid-drag button handoff, external removal non-leakage, second-card preloading without premature impressions or duplicate image loads, uniform card/end-of-deck height, and single-shot re-deal Frame-1 hiding. `DiscoverShelvesTest` renders the screen from a fake source and checks the empty wall, the small-library layout, every shelf and its announcement, taps and entity navigation, import cards with Retry, deck buttons and `Deal another`, flicks and accessibility actions, the Peek sheet with snooze/hide/Undo, Like, Add to collection and focus return, map mute with Undo, pull-to-re-deal, impressions, and Japanese text in the light theme at 2× font scale. `SettingsDiscoverResetTest` covers the reset entry.
