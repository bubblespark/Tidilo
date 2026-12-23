# How to Use Tidilo

The guide shows what Tidilo does and how, mostly in moving pictures. It never opens by itself.

Code: `ui/screens/howto/` — `HowToScreen.kt` (page and layout), `HowToScene.kt` (scene host, timing helpers, colors, shared shapes), `SaveScene.kt` (the save scene and its steps), `HowToScenes.kt` (the other eight scenes).

## 1. Entry points

- The navigation rail, above Settings ([Library Navigation](library_navigation.md#rail-and-library-header)).
- Discover without bookmarks, and its How to save card up to 49 bookmarks ([Discover §3](ui_discover.md#3-cold-start)).

Route: `how_to`. Back returns to the page it was opened from.

## 2. Cards

| Card | Opens |
| :--- | :--- |
| Save (with the three steps of sharing) | — |
| Meet it again | — |
| Find | Search |
| Group | Library |
| Get new articles | RSS settings |
| Hide | Private Content |
| Back up, Move from a browser | Backup & restore |
| Summarize with AI | AI Analysis |

- Save and Meet it again tell the main story and are not tappable. Every other card is one button.
- Summarize with AI follows the AI action of Bookmark Detail: it is hidden once the device is known not to support Gemini Nano.
- A card that opens Search or Library closes the guide first. Otherwise the guide would be saved with the Discover stack and cover Discover later.

## 3. Layout

- 16dp margins and gaps. Save, Meet it again, and Summarize with AI fill a phone's width; the others stand in two columns. Cards in a row share the height of the tallest.
- Wide windows get three or four columns, up to 840dp. With four, the two main cards share the first row.
- One column below 308dp of content or from font scale 1.5, then at most 480dp wide.
- The steps, and the buttons of the empty Discover, stand below each other when their text needs the room.

## 4. Pictures

- A `Scene` draws in its own units with Compose and gets the progress, 0..1, of its loop: 7 s for the two main scenes, 5.6 s for AI, 4.6 s for the small ones. There are no image, GIF, or video files.
- The progress is read only while drawing, so a running scene recomposes nothing. The steps read it through `derivedStateOf`. Paths and strokes are built once.
- A scene runs while its picture is in sight, and the save scene also while its steps are. Otherwise it stops, even when its list item is still partly on screen, and later goes on from the same moment.
- With animations removed (`rememberReducedMotion`), each scene shows its poster: the one moment that explains it best.
- Colors come from the theme, so they follow light, dark, and Material You. Only the launcher icon colors (`TidiloOrange`, `OnTidiloOrange`, `TidiloCream`) are fixed. Orange marks the saved page and the thing to press or notice; the sun is a pale orange.
- Pictures hold no text except the name Tidilo, and have no semantics: the text of the card says the same.

## 5. Verification

`HowToSceneTimingTest` (JVM): steps and timing helpers. `HowToSceneVisibilityTest`: scenes stop out of sight, and run again when animations are restored. `HowToScreenTest`: targets, main cards, AI card, narrow window with large text. `HowToNavigationTest`: rail, double tap, Back, and leaving for Library.
