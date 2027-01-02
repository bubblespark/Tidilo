# Changelog

What changes for users in each version of Tidilo. Earlier versions are on the [Releases](https://github.com/bubblespark/Tidilo/releases) page. See [docs/changelog.md](docs/changelog.md) for how to write entries.

## [Unreleased]

### Other changes

- **Heart effect everywhere**: Liking from the Shuffle deck on Discover or while selecting bookmarks in Library and Search now scatters small hearts around your finger too, and active heart icons are red everywhere including the Shuffle deck and Peek. When animations are turned off in Android, nothing moves.

## [0.7.1] - 2027-01-02

### New features

- **Open failed pages in the browser**: Pages and RSS feeds listed under Needs attention in Notification now have an Open in browser button, so you can check the page yourself, for example when it was not found.
- **Livelier touches**: Liking a bookmark scatters small hearts around your finger. Cards lift while you press them, the stacked cards of Domain, RSS and Collection fan out, and the bar at the bottom changes tabs more smoothly. When animations are turned off in Android, nothing moves.
- **Livelier lists**: When a bookmark, collection, notification or recent search leaves a list, it fades out and the rest closes up. Tags spring in when you add them to a bookmark, and a check mark shows when your note is saved. When animations are turned off in Android, nothing moves.
- **Feedback**: Settings > About Tidilo > Feedback lets you report a bug or suggest a feature. It opens a form on GitHub in your browser, so you need a GitHub account, and what you send is public. For a bug report, the app version, Android version and device model are filled in. The app shows them first and sends nothing by itself.
- **Calmer images**: When an image is still loading, the detail page of a bookmark now keeps a place for it, so the text no longer moves while you read. On Discover, Library and the detail page, an image that arrives late comes into focus instead of popping in. When animations are turned off in Android, it is shown at once.
- **Smoother loading**: While a tab of Library loads, it already shows the shape of its cards, and the cards then fade in at the same place. Other pages show one common loading indicator, which fades into the content. When animations are turned off in Android, the content is shown at once.
- **Your saved pages as books**: The menu at the top left of Discover and Library now shows the pages you saved as a pile of books, one for each month and one for each year before last year. Thicker books hold more pages, and the color comes from the site you saved most. RSS articles do not count until you save them yourself. Trash moved below the pile.

### Bug fixes

- **Open in browser**: The button on a bookmark's detail page now also works when the saved address starts with HTTPS in capital letters.
- **Searching for tags of several words**: A tag such as "Android Studio" now stays one tag when you choose it under Tag Selection or tap it on Discover, and the results show every bookmark with that tag. It appears in the search field as #Android_Studio, and you can type it that way too. Spaces, "-", "_" and "." in tags no longer matter in a search, so #wi-fi and #WiFi find the same bookmarks.
- **Work in the background**: Fixed a problem where the download of the keyword model and the daily cleanup of old RSS articles could stop partway after Android started Tidilo in the background, and wait until you opened the app.

## [0.7.0] - 2027-01-01

### New features

- **Keyword model**: An optional model finds names of products, companies and more in the title and description of a page, right on your device and without AICore. New pages get these names as tags in the background, within a few minutes after you save them. Bookmarks you already have get them when you tap Start on the new card on Discover or on the Keyword model screen. Names the model is less sure of wait under Suggestions from this page when you choose existing tags while editing a bookmark's tags, where a tap turns them on or off. Download it (49 MB) in Settings > AI Analysis > Manage model, where you can also turn it off, update it and delete it. Tidilo tests it on your device first, and lets you choose whether to use it if the result is low. How to use Tidilo shows the steps.
- **Confirmation after sharing**: When you share a page to Tidilo, an indicator shows while the page is being saved, then turns into a check mark. It also tells you when the page was already saved or could not be saved. You can turn this off in Settings > Notification.
- **Licenses**: Settings > About Tidilo > Licenses shows the licenses of Tidilo, the keyword model and the libraries in the app. The full texts are part of the app, so you can read them offline.

### Bug fixes

- **Editing tags**: A tag that Tidilo adds by itself while you edit a bookmark's tags is no longer lost when you save.
- **Error when saving tags**: When a bookmark's tags cannot be saved, the message now always appears above the buttons. Before, you could have to scroll to see it.
- **Error when choosing collections**: When a change in Choose collections cannot be saved, the message and Retry now always appear below the list. Before, with many collections, you had to scroll to the end to see them, and TalkBack did not read the message. When Retry fails, the message now disappears briefly and comes back, and TalkBack reads it again.
- **Updates in the background**: Fixed a problem where automatic RSS updates, and fetching the descriptions and images of bookmarks added from a browser, could stop partway after Android started Tidilo in the background, and wait until you opened the app.

### Other changes

- **Fewer error notifications**: Sharing or adding a page that is already saved no longer sends an Import Errors notification while the result is shown on screen.
- **Buttons on the detail page**: The Back and Close all details buttons over the image are lighter, so more of the image shows through.
- **Automatic tags**: Words that say little on their own, such as "Release", "Beta" or "Sale", are no longer added or suggested as tags. When a page gives two forms of one name, such as "Nintendo Switch 2" and "Switch 2", only one is used. Tags you already have, and those you type yourself, do not change.
- **Discover and RSS**: Your map and the order of picks in Discover now follow what you save and read. An RSS article counts once you open, peek at or like it, write a note, or add it to a collection. Your map changes within a week after the update.
- **Tags from the page**: The tags a page brings along are no longer listed in the tag editor. They are now under Suggestions from this page in Select Entity Tags, which you open with the list button. There you can also turn one off again in the same place, and the tags are further apart, so they are easier to tap.
- **Updated date**: The "Updated" date on a bookmark's detail page no longer changes when Tidilo adds a tag by itself.
- **AI Analysis off by default**: New installations now start with AI Analysis off, and Tidilo does not start Google ML Kit on launch or on any screen until you choose AICore in Settings > AI Analysis. On phones without the AICore app, a saved AICore setting is turned off automatically.
- **Tagging session removed**: The tagging session in Settings > AI Analysis is gone. The keyword model replaces it: it adds tags to the bookmarks you already have, in the background and without AICore. Categories are now suggested only by "Summarize with AI" on a bookmark's detail page.

## [0.6.6] - 2026-12-27

### New features

- **How to use Tidilo**: An illustrated guide shows how to save, find and organize pages, and explains Library, RSS, backup and other features step by step. Open it from the menu, or from Discover while your library is small.

### Bug fixes

- **Language of notifications**: Notifications about RSS now use the language of the app, also when Tidilo was closed. The titles, and the names in Android's notification settings, are translated too.
- **Text over the background**: Small text on Discover, Library and Search, such as the reasons for suggestions and the counts, is now easier to read over every background. So are the words that match your search, and the text on a bookmark's detail page where the color of the site shines behind it.
- **Faint text**: Supporting text across the app, such as the URL and dates at the end of a bookmark's detail page, the character count of a note, and hints in Settings, is now easier to read. So are the tags on search results in the dark theme on Android 17. In the Gallery theme, a tag that matches your search now has a border.
- **Error messages**: Notifications about pages that could not be saved, and errors about RSS feeds, now explain the problem in the language of the app instead of showing a technical message in English. Adding an address that is not a feed says so.
- **RSS page errors**: Errors when adding or deleting RSS feeds, or changing RSS settings, now appear at the bottom of the screen instead of hiding behind the header or off-screen.

### Other changes

- **Japanese names of screens**: In Japanese, screens and features that kept an English name, such as Library, Search and Settings, now have Japanese names everywhere. Nothing changes in English.
- **Icons**: Icons across the app now share one outlined style. An icon that shows something is on, such as a like or the open tab, stays filled.
- **Language**: Until you choose a language, Tidilo now follows your device: Japanese on a Japanese device, and English on any other. If you never chose one, Tidilo may change to Japanese with this update. A language you chose stays. You can change it in Settings > Language or in Android's settings for Tidilo.
- **Empty start**: A new library no longer starts with a sample bookmark. A sample already in your library stays after the update, but restoring a backup can remove one you never edited.
- **Copying a URL**: Copying a bookmark's URL from its detail page now shows only Android's own confirmation, not a second message on top of it.
- **Background**: With Settings > Background set to None, Discover and an opened site, feed or collection in Library now have a plain background, without the colored light from the top right. To add color, choose a moving background.

## [0.6.5] - 2026-12-23

### New features

- **Moving backgrounds**: Settings > Background now offers five moving backgrounds (Aurora, Liquid, Water, Stardust and Light rays) for Discover, Library and Search, with a choice of colors. The default is None, which looks as before.
- **Pinned collections**: Pin up to three collections to the top of the Collection tab, and sort the others by newest first, name or most bookmarks. The lists for choosing collections use the same order.
- **Automatic fetch interval for RSS**: RSS Settings now has one Automatic fetch setting: Off, or every 1, 3, 6, 12 or 24 hours. It replaces the daily trigger times and starts as Off after the update, so choose an interval to keep fetching automatically.
- **What’s new after an update**: The first time you open Tidilo after an update, a sheet shows what changed in the new version.
- **Changelog in Settings**: Settings > About Tidilo > Changelog lists past versions and shows what changed in each. You can also open it from the end of the What’s new screen.

### Bug fixes

- **RSS fetching**: One feed that keeps failing no longer stops fetching for all the other feeds.
- **Text over site colors**: Counts and subtitles in Library stay readable over the colors of sites and collections.
- **Background during a back swipe**: When you hold a back swipe on a bookmark's detail screen, the page behind it now keeps its background light instead of showing a plain background.
- **Shuffle deck postmark**: The postmark on Shuffle deck cards is no longer cut off when the title is in Japanese.

### Other changes

- **RSS results and notifications**: The result of Fetch now appears under its button instead of in a notification. After an automatic fetch, the completion notification appears only when new articles were saved. Error notifications are unchanged.
- **Selection panel**: The selection panel in Library, Search and Keywords is back to the neutral toolbar color and keeps its outline.

## [0.6.4] - 2026-12-20

### New features

- **Related bookmarks**: A bookmark's detail screen now shows related bookmarks under the note, picked by shared keywords and from the same site, with a short reason on each card. Tap a card to open its details, or long-press it to peek. Moving between details animates each card into the next page, and a Close all details button at the top right takes you back to your list once two or more details are open.
- **Select several bookmarks**: Library and Search now have a Select button, also offered in Peek. Select bookmarks one by one or with Select all, then like or unlike them, make them private or not, add them to collections, remove them from the current collection, or delete them, with Undo after each action. Up to 100 bookmarks go to Trash; more are deleted permanently after a stronger confirmation.
- **Notice for an interrupted backup or restore**: If the app was closed during a backup, a restore or adding browser bookmarks, it now tells you when you next open it, with a button to open Backup & restore.
- **Discover rows fit the screen**: Cards in On this day, Just saved and Rising now size to the screen width, with page dots when a row scrolls. Tapping a card that is cut off at the edge scrolls the row instead of opening it.

### Bug fixes

- **Selection count**: The selection count in the Keywords selection panel no longer wraps one character per line at large font sizes.

### Other changes

- **Selection panel**: The selection panel in Library, Search and Keywords now has its own color and outline, so it stands apart from the cards behind it.

## [0.6.3] - 2026-12-18

### New features

- **Backup and restore**: Settings > Data Management > Backup & restore can now save your whole library to one JSON file and restore it later. Before a restore changes anything, it checks the file and shows what it will add, then adds only what is missing from your library.
- **Add browser bookmarks**: You can now add bookmarks from an HTML bookmark export file from Chrome, Edge, Firefox and other browsers. Folders become collections, and the notes and dates in the file are kept.
- **Page details for added browser bookmarks**: After you add browser bookmarks, Tidilo fetches each page's description, image and tags in the background, following the Wi-Fi only setting in RSS Settings. Bookmarks whose details could not be fetched are listed in Notification history.
- **OPML for RSS feeds**: RSS Settings can now add feeds from an OPML file and save your feeds as an OPML file. You choose which feeds to add, and Private feeds are left out of a saved file unless you include them.

### Bug fixes

- **Shuffle deck**: The Shuffle deck in Discover now deals a new deck when its cards are removed from the library, for example by a restore, instead of staying on "That's the whole deck".
- **Placeholder keywords**: Placeholder keywords such as "None", "null", "undefined", "nil" and "N/A" in a page's metadata no longer become tags or tag suggestions. Tags that are already saved are not changed.
- **Bot check pages**: Pages that show a "Client Challenge" bot check are now recognized as blocked, so the check's text is no longer saved as the bookmark's description.

### Other changes

- **Database upgrade**: The app's database is upgraded to version 27 automatically to support adding browser bookmarks.
