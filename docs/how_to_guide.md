# How to Use Tidilo

The guide shows what Tidilo does and how, mostly in moving pictures. It never opens by itself.

Code: `ui/screens/howto/` — `HowToScreen.kt` (the cards and their layout), `HowToPage.kt` (what each explanation page holds), `HowToPageScreen.kt` (their layout), `HowToScene.kt` (scene host, timing helpers, colors, shared shapes), `SaveScene.kt` (the save scene and its steps), `HowToScenes.kt` (the other nine scenes of the cards), `HowToPageScenes.kt` (the ten scenes of the pages).

## 1. Entry points

- The navigation rail, above Settings ([Library Navigation](library_navigation.md#rail-and-library-header)).
- Discover without bookmarks, and its How to save card up to 49 bookmarks ([Discover §3](ui_discover.md#3-cold-start)).

Routes: `how_to`, and `how_to/{page}` for an [explanation page](#3-explanation-pages). Back returns to the page it was opened from.

## 2. Cards

In order: Save (with the three steps of sharing), Meet it again, Library, Find, Get new articles, Hide, Back up, Move from a browser, Add tags automatically, Summarize with AI.

- Save shows its steps itself and is not tappable. Every other card is one button and opens its explanation page.
- Add tags automatically is the [keyword model](keyword_model.md). It is hidden where the running process cannot use the runtime.
- Summarize with AI follows the AI action of Bookmark Detail: it is hidden once the device is known not to support Gemini Nano.

## 3. Explanation pages

`HowToPage` lists the pages. Each has a picture, short rows that follow it, a hint, and one button at the end that opens the feature.

| Page | Rows | Button opens |
| :--- | :--- | :--- |
| Meet it again | Like, collection, Discover gets closer to your taste; the hint names Reset rediscovery history in Settings | Discover |
| Library | Browse: what the four tabs first show (Newest, Domain, RSS, Collection). Group: long-press a card, Add to collection, check | Library |
| Find | open Search, words, #tag | Search |
| Get new articles | Add feed, feed URL, Automatic fetch interval | RSS settings |
| Hide | check a site, turn off Show Private Content, gone; the hint tells how to make a single bookmark private | Private Content |
| Back up | Back up, choose a place, Restore on the new phone | Backup & restore |
| Move from a browser | export HTML, choose the file, Add | Backup & restore |
| Add tags automatically | download the model, new pages get their tags, Start for existing bookmarks | Keyword model |
| Summarize with AI | choose AICore, the AI button in details, apply | AI Analysis |

- The rows describe real controls. When one of them is renamed or moved, update its row and picture too.
- The rows are not tappable. The rows of a picture share its loop equally; the current one has a `primary` marker and bold text.
- Meet it again says what steers Discover without speaking of scores. The [interest model](rediscovery.md#2-interest-model) has the weights.
- Library has two pictures with a heading each. Each runs while it or its rows are in sight.
- The button for Discover, Search, or Library closes the page and the guide first. Otherwise they would be saved with the Discover stack and cover Discover later. From the other features, Back returns to the page.

## 4. Layout

The guide:

- 16dp margins and gaps. Save, Meet it again, Add tags automatically, and Summarize with AI fill a phone's width; the others stand in two columns. Cards in a row share the height of the tallest.
- Wide windows get three or four columns, up to 840dp. With four, the two main cards share the first row, and Summarize with AI stands alone in the last one.
- One column below 308dp of content or from font scale 1.5, then at most 480dp wide.
- The steps, and the buttons of the empty Discover, stand below each other when their text needs the room.

An explanation page:

- One column up to 480dp wide. From 600dp of content, up to 840dp, the picture stands left of its rows, with the hint and the button below the rows. In a low window, such as a phone in landscape, the picture shrinks until all of it shows at once. From font scale 1.5 it stays in one column.
- Pictures have `extraLarge` corners on `primaryContainer`. Rows are at least 72dp high on `surfaceContainerLow`, 3dp apart, with `extraLarge` outer and 8dp inner corners. The button is at least 56dp high and fills the column. Japanese rows, hints, and buttons break between phrases, not inside a word.

## 5. Pictures

- A `Scene` draws in its own units with Compose and gets the progress, 0..1, of its loop: 7 s for the two main scenes, 5.6 s for tags and AI, 4.6 s for the small ones, 8 s for the explanation pages. There are no image, GIF, or video files.
- The progress is read only while drawing, so a running scene recomposes nothing. The steps read it through `computedStateOf`. Paths and strokes are built once.
- A scene runs while its picture is in sight, and a scene with steps or rows also while those are. Otherwise it stops, even when its list item is still partly on screen, and later goes on from the same moment.
- With animations removed (`rememberReducedMotion`), each scene shows its poster: the one moment that explains it best.
- Colors come from the theme, so they follow light, dark, and Material You. Only the launcher icon colors (`TidiloOrange`, `OnTidiloOrange`, `TidiloCream`) are fixed. Orange marks the saved page and the thing to press or notice; the sun is a pale orange.
- Pictures hold no text except the name Tidilo, and have no semantics: the text of the card says the same.

## 6. Verification

`HowToSceneTimingTest` (JVM): steps, rows, and timing helpers. `HowToScreenTest`: the page of each card, save card, the cards that depend on the device, narrow window with large text. `HowToPageScreenTest`: the target of each button, the rows of Library, narrow window with large text, wide window, landscape phone. `HowToRouteTest`: an unknown page, a double tap on Open Search. `HowToNavigationTest`: rail, double taps, Back through feature, page, and guide, and leaving for Discover and Library.
