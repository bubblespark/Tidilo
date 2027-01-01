# Keyword Model

An optional on-device model that finds names in a bookmark's title and description and suggests them as keywords, without AICore and in the background.

> [!NOTE]
> This document fixes what the parts of the feature agree on: the model's files, marks, percentages, names, tagging states, and candidates. The screens are described in the documents of their areas, first of all [Settings](ui_settings.md#31-keyword-model-keywordmodelscreenkt).
>
> It describes the model that the app wants now. **A new model replaces the figures here; none is added beside them.** Values that belong to one model (checksums, percentage curve) stand only in the app's list (§2).

## 1. Overview

Title and description → marks (§3) → names with a percentage (§4) → keyword, candidate, or suggestion (§5).

- **It marks, it does not write.** Every name stands in the title or the description. It reads nothing else: no page text, no page tags, no category.
- **Opt-in.** The model is downloaded only after the user asks for it. Nothing about the user or the library is sent.
- **Only adds.** It never changes or removes a keyword.
- **Called a tag on screen.** What the model adds to a bookmark is a keyword in this document and in the code, and a tag in the texts of the app, as in the tag editor. The name of the model keeps the word keyword.
- **Saving does not wait for it.** A background job tags bookmarks a little later.
- **64-bit ARM only.** Where the running process cannot use the runtime, the feature is not shown and no job starts. Debug builds also run on x86_64 emulators.
- **The runtime sends nothing.** Its official build reports usage to Microsoft. The app opens it only through `openKeywordModelRuntime()`, which turns this off ([Tech stack §3](tech_stack.md#3-on-device-ai--web-scraping-libraries)).

### Limits

The feature ships only while all of these hold, on every phone it is measured on: at most **5% wrong keywords** among those added automatically, in Japanese and in English; 100 bookmarks within 60 s with the app closed while the phone stays awake; the model loaded within 3 s; at most 300 MB of extra memory.

When the phone goes to sleep or Android stops the run, the time does not count. The rest keeps waiting and is tagged later, at the next opening of the app at the latest (§6).

### Accuracy

Model 1, measured on 2026-12-27 with the rules in this document, on 1,500 pages (750 per language) from 168 sites that were used neither for training nor for tuning. Three devices: a PC, a phone from 2017, and a current phone. Highest value of the three:

| | Japanese | English |
| :--- | ---: | ---: |
| Wrong keywords | 3.1% | 1.9% |
| The same with every doubtful name counted as wrong | 3.6% | 3.2% |
| Pages with a keyword, library of 500 (lowest value) | 74% | 52% |

Three rules for names were corrected after this measurement: when a number is taken off, 部門 at the end, and the full stop of ".NET". On its stored marks, this adds, drops, or rates no name from 50% on differently; one is spelled with its full stop. So the figures stand.

The app's own code finds the same names on all of these pages, with the marks of all three devices. It adds two more Japanese keywords, one of them counted as wrong, because names beyond the tenth of a page count as support too. With them, at most 3.2% (Japanese) and 1.9% (English) are wrong.

A change to the model, the percentages, the rules for names, the words that are never a keyword, or the limits in §5 needs a new measurement on pages never used before. The app's own code has to give the same keywords as this measurement on the same pages.

- **Other languages** are not measured. The vocabulary has no Hangul, Cyrillic, Arabic, or Thai letters: names in these scripts are not found, names in Latin letters inside such texts often are. There is no language check.
- **Known weak points:** two names joined into one, the end of a name (version, edition), everyday words in a headline without a description, spelling mistakes taken over from the page. The full stop of a sentence can stay on a name ("Windows 10.", also in `marks.json`), because names such as "Inc." and "U.S.A." need theirs. It can become the library's spelling when no bookmark has the name yet (§5).

### Speed and memory

Model 1, measured on 2026-12-31 with made-up pages of average length, in a release build with the app closed. Every run began in a new process. Highest values:

| | Phone from 2017 | Current phone | Limit |
| :--- | ---: | ---: | ---: |
| 100 bookmarks, job lost at the start (§6) | 44 s | 21 s | 60 s |
| One bookmark | 2.1 s | 1.6 s | - |
| Loading | 1.4 s | 1.4 s | 3 s |
| Extra memory, 100 bookmarks | 142 MB | 199 MB | 300 MB |

The time counts from the start of the first run to the end of the last one. On the phone from 2017 the screen was off from about 5 s on; on the current phone it stayed on. In a run of 1,000 bookmarks on the current phone, the extra memory was 232 MB.

## 2. Model Files and Versions

### Release

Each model has its own GitHub release, tag `keyword-model-v<n>`, marked as a pre-release so that "Latest" and app updaters stay on the app. A published release is never changed or deleted. Its files, all starting with `tidilo-keyword-model-v<n>`:

- `.onnx` and `-vocab.txt`: model and vocabulary, on the phone `model.onnx` and `vocab.txt`. **They belong together:** the model knows a piece of text by its line number, so one never changes without the other.
- `-LICENSE.txt` and `-NOTICE.md`: CC BY-SA 4.0, base model, training sources, changes. The MIT licence of this repository does not cover the model. The app has the same two files in its assets and [shows them](ui_settings.md#12-licenses-licensesscreenkt) without a download.

### The app names its model

A list in the app's code holds the **wanted** model and, from the second model on, the **previous** one. There is no index file and no check for updates over the network. An entry holds everything that belongs to one model: its number, size and SHA-256 of both files, `a` and `b` of the percentage (§4), the longest input, the order of the kinds (§3), and the text of its check.

### On the phone

One folder per model, named by its number, in `noBackupFilesDir`. A download gets that name only after everything in it was checked, so **a folder that exists is complete**. Numbers are compared for equality only, never for larger or smaller, so a later app version can name an earlier model again.

| On the phone | State |
| :--- | :--- |
| No folder | Not downloaded |
| The wanted model | Up to date |
| The previous model | In use, update offered |
| Any other model | Tagging paused, update needed |
| The wanted or the previous model, but it cannot be loaded, or the app ended twice in a row while loading it | Tagging paused, download offered again |

Beside each of these, a finished download can wait for the user's decision ([Check](#check-of-a-downloaded-model)). It changes none of them.

- Only the wanted model is ever downloaded.
- **One store.** `KeywordModelStore.getInstance()` owns the state and the lock below. Everything that shows, downloads, or uses a model takes this one.
- **On** means that the switch is on **and** a model is on the phone, also while tagging is paused. Ask only `KeywordModelStore.taggingOn()`, or `KeywordTagging` in code that writes bookmarks; `AppConfig.keywordTaggingSwitch` alone says nothing about the model. The first download turns the switch on; an update leaves it.
- **`state` is null right after the start of the app, and null is not "no model".** It is set once `cleanUp()` has read the folders. A bookmark can be saved before that, for example by a share that starts the app. Whoever needs the state then waits for the first value, as `taggingOn()` does. **A save never waits**: `KeywordTagging.prepare()` reads the folders itself before the transaction, and inside it only the present value counts.
- **Loading** goes through `KeywordModelStore.load`. It writes a mark into the model's folder before it loads and removes it afterwards, so an end of the app is noticed at the next start. Only the runtime's own `OrtException` means that a model cannot be loaded; any other exception says nothing about it.
- **Deleting** a model takes its number away first, so a folder with a number is never half deleted. An unfinished download is renamed first in the same way: a stopped job that is still checking it finds all of it or nothing.
- **`delete()`**, for the user, removes every model and every download, also one that waits for a decision. It waits for the store's lock, so the screen stops a running tagging job before. **Use anyway** does the same and starts the job again afterwards.
- **Notice of a new model.** After `cleanUp()`, the start of the app adds one row to the Notification history when the model on the phone is another one than the wanted one, once per wanted model ([Notifications](notifications.md#keyword-model)). It needs no network.
- A new model replaces the old one after its checksums are right and it passed its check, or the user said yes to it.
- The switch waits for a running tagging job, which holds the store's lock as long as it uses a model. Reading the state never waits for it. Afterwards every other model folder and every leftover download is deleted; if the app ends before that, the next start does it.

### Check of a downloaded model

Before a downloaded model is used, it reads a fixed text with three names (`KeywordModelCheck`, the same as `self-check` in `marks.json`, §7).

- **Confidence** (`KeywordModel.confidence`): each of the three words has the percentage of the mark that covers all of it, also as part of a longer one such as "Ubuntu server", or 0%. The lowest of the three counts, with the curve of the downloaded model. An output that is not a number makes no mark, so it counts as 0%.
- **90% or more:** the model is used without a question. The names on two phones that had about these percentages on a PC never fell below that at the same place, so the check finds a model that is badly wrong on this phone. It says nothing about the 5% of wrong keywords.
- **Below 90%, the user decides** on the Keyword model screen ([Settings](ui_settings.md#31-keyword-model-keywordmodelscreenkt)). The download stays in `download-<n>`, with the confidence in the file `confidence` beside the model, so the decision needs neither a new download nor a new check, also after the app ended. Until then the model on the phone stays in use, if it still works. A file that cannot be read as a value from 0 to 1 counts as none: the next run of the job checks the model again.
- **Use anyway** (`useUndecided()`) switches to the model, which is not checked again while it is on the phone. **Delete without using** (`deleteUnfinished()`) goes back to what was there before. When a later app version wants another model, the waiting download goes like every other old one.
- **`status`** holds the state and the waiting confidence as one value. Whoever shows both reads only this one, so that no wrong card appears between two values.
- A model that the runtime cannot load, or that ended the app twice in a row, is a failed download. There is nothing to choose then.

### Download

One unique job, `KeywordModelDownload`, started only by the user.

- **Resume.** An unfinished download is in `download-<n>` beside the models. It stays when the user stops the job, and the next one goes on where it ended. Every start of the app deletes those of any other number.
- **Tried again by itself:** a lost connection, an unexpected answer of the server, an end of the job by Android. **Ends the job** until the user starts it again: too little space, a wrong checksum, a model that cannot be loaded. The output of the ended job names the failure and the number of the model. WorkManager keeps it for about a day, so the screen ignores a failure of another number, and one that the user answered by deleting the files.
- **[A lost job](#a-lost-job)** is noticed before the first request. The run then ends as succeeded, with one more run behind it under the same condition for the network. `observe()` skips the one that succeeded, so the screen shows no failed attempt. Stopping the job also ends the run behind it.
- **`observe()`** tells what the job does in the terms of the user. A queued job is waiting only when the present connection does not meet its condition. Otherwise it is between two attempts, or about to start.
- **Metered networks** only after the user's yes. It belongs to the one job, also when an app update in the middle changes the wanted model. Without it the job waits for an unmetered network, and a connection stays on the network it was opened on.
- **The request** names Tidilo as its sender and nothing else. Android's own value would name the model of the phone.

## 3. From Text to Marks

### Input

1. **Title without the site's own ending.** An ending follows " - ", " | ", "|", "｜", " – ", " — ", " » ", or "：" (spaces around "|", "｜", and "：" are optional). It is cut when
   - it is the stored name of the site or feed, which may itself hold such a sign, or
   - another bookmark of the same host has the same ending. The first bookmark of a site is therefore not cut when the site has no stored name.

   `titleForKeywords` does this. Endings are compared by `entitySkeletonKey`; a stored name that holds a sign itself has to match exactly. Only one ending is cut, a title is never cut to nothing, and the stored title does not change. The caller looks up the stored name and the other titles, never the bookmark itself. Marks count their positions in the cut title, so the names are read from the same text as the marks.
2. **The stored description**, or an empty text.

Together they are one text: `title + "\n" + description`. A title holds no line break.

### Model format

| | |
| :--- | :--- |
| Input `ids` | int64 `[batch, length]`: 1, pieces of the title, 2, pieces of the description, 2; cut after 256 |
| Input `mask` | int64 `[batch, length]`: 1 for text, 0 for padding |
| Output `logits` | float `[batch, length, 29]`: 0 = no name, `1 + 2k` = begins a name of kind k, `2 + 2k` = goes on in it |
| Vocabulary | One line per piece, piece and score divided by a tab. Line n, counted from 0, is id n + 4. 0 padding, 1 start, 2 separator, 3 unknown |

**One text per run, without padding, so `mask` is always 1.** The model takes the scale of its 8-bit numbers from the whole input: other texts in the batch, or padding, change the scores by up to 0.24, and the limits in §5 hold for single texts only. The session has two threads and no memory arena; everything else is the default of ONNX Runtime.

The first five kinds are keywords: product, organization, work, technology, event. The other nine (person, character, place, facility, species, food, disease, celestial, genre) exist so that such names can be told apart; they are not reported.

### From text to `ids`

Title and description go through these steps one by one, each on its own. Only the first 10,000 UTF-16 units of each are read, so that a very long description of a feed does not take seconds; the model reads about 1,000 characters, and no measured text was longer than 5,843:

1. **Normalize.** A character and the combining marks behind it (class other than 0, above U+02FF, and U+3099, U+309A, U+FF9E, U+FF9F) become NFKC together. White space (U+0009 to U+000D, U+001C to U+0020, U+0085, and every Unicode space, line, or paragraph separator) becomes one space, none at the start or the end. All other control, format, private, unassigned, and surrogate characters are dropped. Each resulting character remembers the range of the original text it came from. Android uses its ICU (`android.icu`) for this, because the character data of a JVM can have another Unicode version.
2. **Split** into the vocabulary pieces with the highest sum of scores (unigram model, Viterbi), after "▁" (U+2581) was put in front and in place of every space. A character without a piece is unknown and scores 10 below the lowest piece; unknown characters side by side are one piece. Of equal sums, the piece that starts first stays. An empty text has no piece, so `ids` of two empty texts are 1, 2, 2.
3. **Back to the text.** A piece covers the original ranges of its characters without the leading space, counted in UTF-16 units.

### Marks

A mark is `[start, end, score, kind]`.

- **Positions count UTF-16 units** of the one text, end not included, so `text.substring(start, end)` is the marked text.
- `score` is the raw score of the model from 0 to 1. **It is not the percentage** (§4) and is never shown or compared with a limit of §5.
- **From `logits`:** softmax per piece; a piece scores the sum of "begins" and "goes on" over the five kinds. Latin letters and digits (below U+0250 in the original text, so accents and "²" count and full-width letters do not) without a gap are one word with the mean of its pieces. So are the pieces of one character that became several ("㍿"), and such a word reaches to the end of its last piece ("ⅡDX" can be split into "I", "ID", and "X"). Words side by side, or with only white space between them on one line, form one mark until a word begins a new name (its first piece has at least as much "begins" as "goes on") or lies below the floor; a version number always goes on when nothing or exactly one U+0020 stands before it. A version number is a whole word of the form `v?\p{Nd}+(\.\p{Nd}+)*[a-z]?`. The mark has the mean of its words, rounded to four places.
- Marks do not overlap. They are read at a floor of 0.3, then at 0.2, 0.1, 0.05, and 0.02; a weaker mark is taken only where no stronger one lies.
- The kind is the one with the highest sum over the words, the first one when equal. It is for diagnosis only. No rule depends on it.
- **Rounding.** On x86_64 the marks equal the stored reference (§7) up to a difference of 0.0001 in the score. ARM processors round differently: a few percent of the texts get a slightly different mark, and that is no mistake.

## 4. From Marks to Names

Pure functions without Android and without the library: `KeywordModel.names` for steps 1 to 4, `EntityTagPolicy.dropWeakerForms` for step 5, when the names are saved. In this order:

1. **Repair or drop marks** that were cut: numbers, half words, brackets, quotation marks.
2. **Split and trim** what holds several names or signs at its ends. A full stop at the end stays.
3. **Drop** what is never a keyword, by `EntityTagPolicy` for every automatic source, and by the rules for weak words, tiers, and units of a company for the model alone. A weak word is English without a capital letter, or one or two kanji or hiragana; it is dropped below a **raw score** (not percentage) of 0.995.
4. **Turn the raw score into a percentage.**
5. **Two forms of one name on the page:** keep the longer one. Only when it adds nothing but a bracket at the end, keep the shorter one ("Acme 1", not "Acme 1（AB-1）").

**Order of strength.** Marks are worked through from the highest score down. A weaker mark never changes a name that was found with a stronger one. A name found several times has its highest score.

**Text patterns** are written so that they find the same characters on Android as on the JVM: no `\s`, `\d`, `\w`, `\b`, or `$`, and no `Regex.matchAt`, which throws on Android near characters outside the basic plane ("𠮷"). JVM tests do not show such a difference, so a change to a rule has to run on a device once.

**Percentage.** With `s` limited to 0.001 to 0.9995 and `a`, `b` of the model on the phone, never rounded before it is compared with a limit:

```text
percentage = 1 / (1 + exp(-(a + b * ln(s / (1 - s)))))
```

**Two forms.** Only names from 50% take part. A name of 95% or more gives way only to another one of 95% or more; otherwise a sure keyword would give way to one that still waits.

## 5. From Names to Keywords

| Percentage | On the bookmark |
| :--- | :--- |
| 95% or more | Keyword at once, from the highest percentage down |
| 70% to below 95% | **Candidate:** becomes a keyword with support |
| 50% to below 70% | **Suggestion:** shown in the [keyword sheet of the tag editor](ui_bookmark_detail.md#4-tag-editor-dialog--entity-picker-bookmarktageditdialogkt-entitytagpickerbottomsheetkt) only, never promoted, never support |
| Below 50% | Nothing |

- **Support** is the rule for page tags ([Page tags and entity candidates](bookmark_classification.md#page-tags-and-entity-candidates)): the name is a candidate on two active bookmarks, or already a keyword of an active bookmark. It is counted by `entitySkeletonKey`, after aliases.
- **Spelling.** A keyword is written the way the library already spells it, as on every other write (`BookmarkDao.canonicalizeEntities`). Two bookmarks never get two spellings of one name.
- **Both sources count together.** A page tag on one bookmark and a name of the model on another support each other. Both on the same bookmark count once.
- **Private.** Private bookmarks are tagged too. A bookmark that is not Private counts only evidence that is not Private.
- **At most 10 keywords** per bookmark (`EntityTagPolicy.MAX_ENTITIES`). What does not fit stays a candidate.
- **Beside keywords that are there:** they stay. A shorter form is not added beside a longer one; a longer form is added beside a shorter one. With a bracket it is the other way round: "Acme 1（AB-1）" is not added beside "Acme 1", and "Acme 1" is added beside "Acme 1（AB-1）".
- **Switch off:** names of the model are neither promoted nor counted as support. They stay visible in the keyword sheet. Page tags go on as before.

## 6. Stored State

### Tagging state of a bookmark

| State | Meaning |
| :--- | :--- |
| None | Saved before the feature or while tagging was off |
| Waiting | The job will read it |
| Left over | Was waiting when tagging was switched off or its run ended, or comes from a backup |
| Checked | The model is done with it and **never reads it again** |

| Event | From | To |
| :--- | :--- | :--- |
| Saved while tagging is on / off | - | Waiting / None |
| Included in a run over existing bookmarks | None, Left over | Waiting |
| Read by the model, or two attempts without a result | Waiting | Checked |
| User removes a keyword or uses AI review (only adding keywords changes nothing) | Any | Checked |
| Tagging switched off (also for bookmarks in Trash), run stopped or finished (its bookmarks only), backup restored | Waiting | Left over |
| Moved to Trash and back, or the page saved again | Any | The same |

- **Paused is not off.** While the model cannot be used (§2), bookmarks go on waiting.
- **The job** reads bookmarks that are Waiting, outside Trash, and whose page details are not still on the way.

### The job

`KeywordTaggingJob`, one unique job without a notification. It holds the store's lock, loads the model once, writes after each bookmark, and goes on until nothing waits, also with pages saved in the meantime. What waits is in the database, so a start only wakes the job up, and a stopped one goes on where it was.

| Event | Start |
| :--- | :--- |
| Share or manual save | After 1 minute. Later saves join and do not postpone it |
| End of an RSS fetch or of a single article's retry | At once |
| Browser bookmarks added; end of a run that fills in their page details | At once, for those whose details arrived, failed, or are switched off |
| The app comes to the front | After the first frame |
| Tagging is switched on, or a model can be used again after a pause | At once |

- Nothing starts while the model cannot be used. Except after a share or manual save, nothing starts while tagging is off or no bookmark is ready either. A start during a run adds one more run behind it, because the run may have passed its last look at the database.
- **[A lost job](#a-lost-job)** is noticed after each bookmark. The run then asks for one more run behind it and ends.
- **Order:** fewest attempts first, then the newest.
- **Title:** `titleForKeywords` gets the display name of the domain as the site's name. When that is empty or only the host, it is the title of the feed. The other titles are the newest 50 of the same domain.
- **Attempts** are counted before anything reads the page and taken back when Android stops the job. A bookmark with two is checked without keywords, so one page cannot end the app again and again.
- **The job never ends as failed**, because that would fail the run behind it too. After a failed write the rest waits for the next start.
- **Discover** is marked stale once at the end of a run, and only when a bookmark dated before the present Discover day got a keyword ([Discover](rediscovery.md)).
- **Switching off** stops the job, and `followKeywordTagging` then turns Waiting into Left over. That also happens at the start of the app, in case it ended in between.

### A lost job

When Android starts the app's process for a job, WorkManager 2.12.0 can schedule all open work again at the same moment: after the user ended the app (removed from Recents), or when a finished one-time work, such as a tagging job, left a row in WorkManager's `SystemIdInfo`. Android then takes the job for finished within a second while its worker runs on. Without a job, Android freezes the process about 10 s later, and nothing goes on until the app is opened.

`hasLostJob` (`data/LostJob.kt`) finds this: the process is cached, **and** JobScheduler lists no job that names the ID of the work. The first alone is not enough, because WorkManager begins a delayed work of a living process before its job. The new request gets a job in a process that is no longer new, so it is not lost again.

| Work | Asks | When the job is lost |
| :--- | :--- | :--- |
| Keyword tagging | After each bookmark, while another waits | One more run behind this one |
| [RSS fetch](rss.md) | Once, 1 s after its start and before the run is recorded | Retry after the usual backoff, at the first three attempts |
| [Details of browser bookmarks](backup_restore.md#filling-in-page-details) | Once, 1 s after its start and before the first request | One more run behind this one |
| [Download of the model](#download) | Once, 1 s after its start and before the first request | One more run behind this one |
| [Daily maintenance](library_maintenance.md) | Once, 1 s after its start and before the first step | Retry after the usual backoff, at the first three attempts |

Those that ask at their start do not wait while the app is on screen. `LostJobTest` checks that the job of real work is found, because that depends on WorkManager.

What stays as it was:

- While the app is on screen or another work of it has a job, the process is not cached. A loss is then not seen by the works that ask once at their start, and they can still freeze later.
- After a share or manual save, WorkManager can begin the tagging of a living process up to about 45 s before its job. Android can freeze a run longer than about 10 s in between; it goes on when the job arrives.
- When the app is removed from Recents while the job itself runs, the job stays with Android, which decides when to start it again. That took between 37 s and 4.5 minutes on a Pixel with Android 17, and more than 10 minutes on an idle emulator with Android 16. Opening the app starts it at once.

While the jobs cannot be read, none counts as lost. The new runs of the tagging, of the details, and of the download have no upper bound, unlike the three retries of an RSS fetch and of the maintenance. Each run of the tagging still tags at least one bookmark.

### Run over existing bookmarks

The user starts it on a card, on the Keyword model screen ([Settings](ui_settings.md#31-keyword-model-keywordmodelscreenkt)) or on Discover ([Discover](ui_discover.md#2-layout)). Both show and change the same run. `KeywordRuns` is the only place that decides what is shown (`keywordRunCard`) and that starts, stops, and closes.

- **Offered** are active bookmarks, RSS articles included, that are Left over, and those with None that have no keyword. Not while their page details are on the way, and Private ones only while Private content is shown. A run covers exactly these. Hiding Private content later changes nothing about it.
- **It is stored**, not kept by a screen or the job: `inRun` marks its bookmarks, and the row of `keyword_run_result` is a finished run. It goes on after a new start of the app, and when Android stopped the job.
- **Trash:** bookmarks in Trash or deleted count neither for its state nor for its numbers, because the job does not read them.

| State | When | Both places show | Actions |
| :--- | :--- | :--- | :--- |
| Offer | Something is offered: from 1 bookmark on the Keyword model screen, from 5 on Discover | The count | Start; on Discover also Close |
| Running | A bookmark of the run is outside Trash | Done and all | Stop |
| Waiting | The same, while the model cannot be used (§2) | What it waits for | Stop; on Discover also Open Keyword model |
| Finished | The last run has a result and there is no new offer | What the run did | Close |

- **Only on Discover:** without a model, a card introduces the feature, until **Don't show again**. While the model cannot be used, a card instead of the offer says what it needs. After a finished run, that one follows only when the result is closed.
- **Close of the offer** hides it on Discover for 30 days, also the card that says what the model needs. The time is a setting of this device (`AppConfig.keywordOfferClosedAt`) and not in the library backup. Close of a result deletes it in both places and hides nothing.
- **No card** with the switch off, and on a phone that cannot run the model.
- **Start** does nothing while a run is open. A tap within half a second after another one is ignored, because Stop appears where Start was. It deletes the last result, so every run counts from zero.
- **Stop** ends the run: keywords stay, and what was not read is Left over and offered again. It does nothing once everything was read, because the result is about to follow. Switching tagging off and deleting the model also stop a run. A finished one keeps its result.
- **Finish:** the last waiting bookmark can also go to Trash, be deleted, or be edited, without the job. So the app watches for a run that is over (`finishRuns`) and finishes it, also at its next start.
- **Numbers of a result** are fixed when the run finishes. Later changes in the library do not change them.
  - **Added** are all keywords of the run (`keyword_run_additions`), also those promoted on other bookmarks and those the user removed during the run. Keywords of new pages that were read meanwhile do not count.
  - **Without keywords** are the bookmarks of the run that had none at its start (`emptyAtStart`), and how many of these have none at its end.

### Keywords added while the tag editor is open

The editor knows the keywords from when it opened, also after a rotation or an end of the process. Saving writes the user's list and then what was added since, up to 10 keywords; what does not fit is left out. Only a keyword that was there when the editor opened counts as removed by the user.

### Candidates

- A candidate has a source (page tag or model) and, from the model, its percentage. Suggestions are stored the same way; the percentage tells them apart.
- Writing one source never deletes the rows of the other. Two exceptions, where the rows of a name go **from both sources**, because it could come back otherwise: it becomes a keyword of the bookmark, or the user turns it off in AI review.
- **Trash deletes candidates.** A restored bookmark has its keywords and its state, but neither page tags nor names of the model that were still waiting, and a checked bookmark is not read again.
- `pageTags` in a [library backup](backup_restore.md) holds page tags only. State and candidates of the model are optional values of their own.
- **One write.** Keywords, aliases, candidates, and the state Checked are written in one transaction. A bookmark that was deleted, or is no longer Waiting, is skipped. The write does not change the updated time, does not count as an edit by the user, and moves the bookmark in no list.

## 7. Reference Data

`app/src/test/resources/keyword-model/`. Every text is made up. Marks and percentages belong to the wanted model and are made again for a new one.

| File | One case holds | Checks |
| :--- | :--- | :--- |
| `titles.json` | `title`, `siteName`, `otherTitles` of the same host → `result` | §3, the site's ending |
| `marks.json` | `title`, `description` → `marks` → `names`, `kept` | §3 and §4 with the real model |
| `names.json` | `title`, `description`, `marks` → `names`, `kept` | §4, at least one case per rule |
| `decisions.json` | `on` (the switch), `bookmarks` → `result` per bookmark | §5, small libraries |

- `names` are `[name, raw score, percentage rounded to four places]`, before two forms of one name are resolved, also below 50%. `kept` are the names from 50% after that.
- In `decisions.json`, `names` are `[name, percentage]` after §4, `keywords` and `pageTags` are there before. `result.waiting` lists candidates of the model only. All bookmarks are on the device before anything is promoted.
- Everything except `marks` in `marks.json` can be tested on the JVM. Comparing `marks` needs the downloaded model and Android's ICU, so it is a separate run on an x86_64 emulator, not part of the automated tests.

## 8. Publishing the Next Model

1. Measure it on pages never used before, with the rules of the app version that will name it (§1). When the rules for names change as well, measure the previous model with them too, because phones keep using it until the user updates.
2. Publish the release with the four files (§2). The text says that this is not the app and that Tidilo downloads it by itself, links to the latest app, and names purpose, languages, base model, INT8 format, licence, and the first app version that uses it.
3. In the app, make the wanted entry the previous one and add the new one. Replace `keyword-model-LICENSE.txt` and `keyword-model-NOTICE.md` in the assets in the same change; while the previous model can still be in use, the notice covers both. Replace the accuracy here and the reference data. Check the raw score of 0.995 from which weak words are kept (§4): it was chosen for one model.
4. Check that "Latest" still shows the app, and that the notes of the next app release are compared with the previous app version, not with the tag of the model.
