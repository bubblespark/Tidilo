<p align="center">
  <img src="docs/assets/banner.webp" alt="Tidilo — Save it now. Rediscover it later. A local-first bookmark and RSS reader for Android that brings the links you forgot back to you." width="100%">
</p>

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/bubblespark/Tidilo">
    <img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54">
  </a>
  <br>
  or <a href="https://github.com/bubblespark/Tidilo/releases/latest">download the latest APK</a>
</p>

<p align="center">
  <a href="https://github.com/bubblespark/Tidilo/releases/latest"><img src="https://img.shields.io/github/v/release/bubblespark/Tidilo?style=flat-square&label=release" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-14%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 14+">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-lightgrey?style=flat-square" alt="MIT License"></a>
</p>

---

## Your saves don't have to disappear

Most bookmarks are saved once and never seen again. Tidilo opens on **Discover**, a home that brings old saves back a few at a time, chosen on your device from what you save and read.

<table>
  <tr>
    <td valign="middle">
      <ul>
        <li><strong>Today's pick</strong>: one page from your library, picked for today.</li>
        <li><strong>Sleeping gems</strong>: pages you saved a month or more ago and never opened.</li>
        <li><strong>On this day</strong>: what you saved a month, six months, or a year ago.</li>
        <li><strong>Shuffle deck</strong>: flick through random cards from your library. Like one to keep it, or deal a new hand.</li>
        <li><strong>Unread from RSS</strong>: new articles from your feeds, with a note when one is about to expire.</li>
        <li><strong>Your map</strong>: the topics you save most. Long-press one to mute it.</li>
      </ul>
      <p>Not interested? Hide a card for 30 days or for good, or mute a whole topic.</p>
    </td>
    <td align="center" valign="middle" width="280">
      <img src="docs/assets/discover-deck.gif" alt="Going through the Shuffle deck on Discover" width="260"><br>
      <sub>Shuffle deck on Discover</sub>
    </td>
  </tr>
</table>

<table>
  <tr>
    <td align="center"><img src="docs/assets/discover.webp" width="180" alt="Discover"><br><sub>Discover</sub></td>
    <td align="center"><img src="docs/assets/detail.webp" width="180" alt="Bookmark detail"><br><sub>Detail</sub></td>
    <td align="center"><img src="docs/assets/library.webp" width="180" alt="Library"><br><sub>Library</sub></td>
    <td align="center"><img src="docs/assets/collections.webp" width="180" alt="Collections"><br><sub>Collections</sub></td>
    <td align="center"><img src="docs/assets/search.webp" width="180" alt="Search"><br><sub>Search</sub></td>
  </tr>
</table>

---

## Features

### Save in one tap
- **Share from any app.** Send a link to Tidilo from the Android share sheet. A small card shows when it is saved.
- **Rich page details.** Tidilo picks up the title, description, preview image, and site icon, and opens each save in a full-bleed detail page.

### Follow your feeds
- **RSS and Atom.** Subscribe to sites and get new articles in your library.
- **On your schedule.** Fetch automatically every 1, 3, 6, 12, or 24 hours, over Wi-Fi only if you like, or turn it off and tap Fetch now.
- **Self-cleaning.** Articles leave after 10 days unread, or 30 days after you read them. Like an article or add it to a collection to keep it.

### Find and organize
- **Library.** Browse newest first, by site, by collection, or by feed, in a list or a grid.
- **Search.** Free-text search or search by tag.
- **Collections.** Group bookmarks into your own collections, each with an icon and a color.
- **Trash and undo.** Restore anything you delete by mistake.
- **Private content.** Mark a bookmark or a whole site as Private, then hide it from Library, Search, and Discover with one switch.

### Tag pages automatically
The optional **Keyword model** finds names of products, companies, and more in the title and description of a page and adds them as tags. It runs entirely on your phone and does not need Gemini Nano.

- **New pages.** Pages you save and articles from your feeds get their tags in the background, usually within a few minutes.
- **Existing bookmarks.** Tap Start on Discover or on the Keyword model screen to tag what you have already saved.
- **Suggestions.** Names the model is less sure of are not added. They wait in the tag editor, where one tap adds them.
- **Your choice.** Download the model (49 MB) in Settings > AI Analysis > Manage model, and turn it off or delete it whenever you like. Tags you already have stay.

It is made for pages in English and Japanese and needs a phone with a 64-bit ARM processor.

### Optional AI summaries
On [supported devices](https://developers.google.com/ml-kit/genai#prompt-device), Tidilo can use **Gemini Nano** to summarize each page and add a category and keywords. The analysis runs on the phone. Everything else in Tidilo works without it.

---

## Private by design

- **Your library stays on your phone.** Bookmarks, tags, and reading history are stored locally. No account, no sync server.
- **No ads, no tracking.** Tidilo itself does not report how you use it. Two libraries inside it can report technical data to their makers:
  - **Google ML Kit**, which connects to Gemini Nano, sends Google [diagnostic and usage data](https://developers.google.com/ml-kit/android-data-disclosure), such as the device model, app version, error codes, and identifiers. [According to Google](https://developers.google.com/ml-kit/terms), your pages and the AI results are not included. ML Kit has no documented setting to turn this off. New installations start with AI Analysis off, and Tidilo does not run ML Kit while AI Analysis is off; it starts only after you choose AICore in Settings > AI Analysis.
  - **ONNX Runtime**, which runs the Keyword model, can report usage to Microsoft. Tidilo keeps this turned off.
- **Discover is computed on the device.** Your reading history never leaves it.
- **Network only for your content.** Apart from these reports, Tidilo fetches only the pages you save, their images and icons, and the feeds you follow. When a site has no usable icon, Tidilo asks Google's favicon service for one, which shares that site's domain with Google. When you download the Keyword model, it comes from this project's GitHub releases; nothing about you or your library is sent.

---

## Install

Tidilo needs **Android 14 (API 34) or higher**.

- **Obtainium (recommended):** Tap the badge above, or add `https://github.com/bubblespark/Tidilo` in [Obtainium](https://github.com/ImranR98/Obtainium). It installs Tidilo and keeps it up to date.
- **APK:** Download `tidilo-<version>.apk` from the [latest release](https://github.com/bubblespark/Tidilo/releases/latest) and open it on your phone.

---

## License

MIT. See [LICENSE](LICENSE). It does not cover the Keyword model, which Tidilo downloads separately and which is under [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/).

<sub>Screenshots show public-domain NASA images saved from nasa.gov and Wikipedia. Architecture and specifications for contributors are in [docs/](docs/README.md).</sub>
