# AICore & Gemini Nano Architecture and Prompt Design Specification

This document details optional on-device AI integration (AI Analysis can be disabled), prompt engineering architecture, generation configuration parameters, and output parsing for Tidilo.

## 1. Overview & On-Device AI Architecture

### Manual analysis

Manual URL entry, sharing, and RSS acquisition save directly ([direct import & metadata preparation](bookmark_classification.md)). From Bookmark Detail, the user can trigger on-demand AI review (`BookmarkAiReviewScreen`) when AI Analysis is enabled and the model is ready. The generation service checks the saved mode and the model before fetching the page. It acquires the page through `WebArticleExtractor` over the same `DirectArticleNetwork` instance as manual imports, so HTTP status, size, content-type, challenge-page, and empty-content failures match Direct save and reach the review screen as `AiProposalPageException`. It closes the check client before page acquisition and opens a separate client after prompt preparation. It checks the mode and model again before inference and closes the inference client on exit. It checks the mode again after reserving usage, at the SDK call boundary. A blocked request releases its unused usage reservation. Closing review preserves the stored record.

The review shares its prompt (§4) and response parsing (§7) with Tagging Sessions, and adds a summary. Every proposed entity is offered as a chip, and the ones found in the text the model read can start selected (page matching below). Every field can be without a proposal, and Apply keeps the stored value of such a field ([AI Proposal Review](ui_bookmark_detail.md)). A failed inference is never retried automatically, unlike in a session.

### Tagging Session

A Tagging Session (`ui/screens/tagging/`) reviews up to 10 bookmarks that have no entities, one bookmark at a time, in the foreground only. It is offered from Discover and from AI Analysis settings ([Discover](ui_discover.md), [Settings](ui_settings.md)) while AI is ready: the saved mode is `AICORE` and the status remembered by `AiCoreStatusStore` is `AVAILABLE`.

- **Eligibility** (`TaggingSessionDao`, `TaggingSessionRepository`): active bookmarks with no entities, excluding RSS articles, bookmarks hidden from Discover (Not now while it lasts, Don't show again), bookmarks skipped in a session within 30 days (`tidilo_tagging_session_prefs`, key `skips`; filtered in Kotlin, never bound as SQL variables), and Private bookmarks while Private content is hidden. Never-opened bookmarks (`lastInteractedAt IS NULL`) come first, then the oldest. The entry count re-reads the clock every minute while observed, so expired snoozes and skips count again.
- **One client per session**: `openSessionModel` checks the mode and status, reads `getAvailableFeatures()` once (a failed lookup means neither feature), and closes the client on every path that does not return it. The session closes it when it ends or its ViewModel is cleared.
- **Prompt**: the shared prompt (§4) without the summary section. The static instructions form `promptPrefix` when `PREFIX_CACHING` is available, so it is identical for every page. Without prefix caching, and always in Detail (one inference per visit), the full prompt is sent as one text part.
- **Page matching** (`SessionVocabulary`): one matcher, shared with Detail AI review, picks the preferred spellings and decides which proposed entities are in the text. Entities and aliases are read at session or review start; those that exist only on Private bookmarks are left out while Private content is hidden. An alias found in the text counts as its target, and only while a visible bookmark holds that target. Keys are skeleton keys, matched over the whole of each field:
  - Letters and digits only, except a single ASCII letter or digit: whole tokens (`Java` is not in `JavaScript`, `本` is not in `日本語`).
  - Any key with a symbol (`C++`, `AT&T`, names with `・`): text search, because word segmentation drops symbols. A match whose alphanumeric (ASCII) end touches another alphanumeric is rejected (`R&D` is not in `BEAR&DOG`); a Japanese neighbor is accepted.
  - One ASCII letter or digit (`C`, `R`): text search, rejected beside an alphanumeric, `+`, `#`, or `&` (`C` is in `C/C++` but not in `C++`).
- **Initial selection**: a proposed entity found in the text starts selected. Any other is shown unselected, because code cannot tell a translation from an invention; Accept stores it only after the user selects it. As an exception to that rule, proposed keywords matching a category-guideline example name (listed in §7) are dropped when absent from the text the model read (and kept when present), so for those example names only, an English proposal is dropped when a page uses only a katakana spelling without a registered alias. Page tags start unselected.
- **Pages** are fetched through `WebArticleExtractor` on `DirectArticleNetwork`, like Direct save. The next page is fetched once the current bookmark's proposal is shown; inference runs one bookmark at a time. A fetch or inference failure shows its reason on the page, does not count toward the 10, and three in a row end the session.
- **Foreground only**: leaving the screen's foreground (`ON_STOP`) cancels start-up, inference, and the prefetch; returning resumes the current card. Error 30 pauses the card instead of failing it.
- **Errors**: error 27 ends the session with the time it can resume (`GenAiException.getRetryDelay()`, or one hour when zero). Error 9 is retried three times after 1 s, 2 s, and 4 s. Errors 8, 604, and -101, or a mode switched to Disable, end the session as unavailable. Structured Output response or token errors (-105, -106) and an empty response count as a parse failure: the page shows page tags only. No remaining-call prediction is shown; usage is recorded through `AiCoreUsageRepository` like manual review.
- **Accept** writes only the selected chips as entities and only the classification axes left selected (an unselected axis keeps the stored value, read inside the write transaction) through `BookmarkRepository.acceptTaggingProposal`, returning the canonicalized entities actually stored on the bookmark (or null when the bookmark is gone). Page tags the user did not select are neither stored as candidates nor promoted. An Accept without entities also records a skip. **Skip** writes nothing to the bookmark and records the skip date.
- **End screen & continuation**: when a session finishes, it shows how many distinct stored keywords were added to how many bookmarks and lists those stored keywords (or says that no keywords were added), alongside the reviewed count and any stop reason. After a normal 10-bookmark completion while unvisited eligible bookmarks remain in the queue, it offers `Review N more` (at most 10) next to `Done` to start a new session with a freshly loaded queue and vocabulary without returning to Discover; continuation is never offered when nothing is left or after a quota, repeated-failure, or unavailable end.
- **Discover refresh**: each stored Accept persists Discover's stale mark (`DiscoverRepository.markStale`) so the next refresh still picks up new keywords if the process dies before exit; when a session that stored at least one change ends or is left early (including via Back or while an Accept write is in flight), `TaggingSessionRepository.requestDiscoverRefresh` runs `DiscoverRepository.markStaleAndRecompute()` once on a repository scope outside the screen lifecycle, preserving the stored `dealCount`; a failed recompute leaves the stale mark so the next refresh retries. Skip-only sessions change nothing.
- **Logging**: each inference logs `TaggingSession` (`latencyMs`, `structured`, `prefix`, `parsed`, outcome) without page content. Debug settings can turn prefix caching off for the next session to compare latency.

### Merge closed choice

`service/EntityMergeChoice.kt` backs the Keywords screen's **Check with AI** ([Settings](ui_settings.md)). It runs only on that tap, in the foreground (calls from the background fail), while AI is ready.

- **Prompt** (`mergeChoicePrompt`): the two spellings as A and B, each with up to 3 titles of bookmarks holding it (newest first; Private titles only while Private content is shown). It asks for the letter of the subject's official spelling, or "neither" for different things or translations of a common noun.
- **Output**: with `STRUCTURED_OUTPUT`, a typed request for the `@Generable` `EntityMergeAnswer` (`answer` limited to `A`, `B`, `neither`); otherwise the first word of the text (`parseMergeChoice`). `maxOutputTokens = 16`. Any failure gives no answer; usage is recorded as `NORMAL`.
- **Both orders** (`chooseInBothOrders`): on-device answers lean toward one position, so the pair is asked again with A and B swapped and the result is used only when both agree. Disagreement is `UNDECIDED`.
- **Use**: the answer is a recommendation on the card. A or B also sets the shown direction; "neither" and `UNDECIDED` change nothing, and no answer is stored.
- **Client**: `openMergeChoiceModel` opens one client per check, inspects readiness and features, and closes it afterwards.

### Key Technical Attributes
- **Library Coordinate**: `com.google.mlkit:genai-prompt:1.0.0-beta5`
- **Underlying Engine**: Google AICore System Service powering **Gemini Nano**.
- **Execution Target**: Dedicated hardware NPU (e.g., Google Tensor G3 / G4 on Pixel 8 / 9 / 10 / 11 devices).
- **Execution Thread**: `Dispatchers.IO` for all model preparation, IPC dispatch, and post-processing.
- **Resource Lifecycle**: `openGenerativeModel()` in `AiCoreAvailability.kt` is the only way to open a `GenerativeModel`; it calls `MlKit.initialize(TidiloApplication.instance)` once per process before `Generation.getClient()`. Every opened instance must be explicitly released via `model.close()` inside a `finally` block (including manual review) to free binder tokens and GPU/NPU memory.

## 2. Device Readiness & Status Checking

Before dispatching prompts, the system verifies model availability through the AICore client:

```kotlin
val model = openGenerativeModel()
try {
    val status = model.checkStatus()
    when (status) {
        FeatureStatus.AVAILABLE    -> // Ready for zero-latency inference
        FeatureStatus.DOWNLOADABLE -> // Model supported but requires OTA download
        FeatureStatus.DOWNLOADING  -> // Model download actively in progress
        FeatureStatus.UNAVAILABLE  -> // Device, OS, or SoC lacks Gemini Nano support
    }
} finally {
    model.close()
}
```

### Model Setup

AI Analysis settings exposes the Android AICore model status and invokes the existing Prompt API download flow after an explicit user action when the SDK reports `DOWNLOADABLE`. While AI Analysis is off, opening the screen does not check readiness; choosing `AICore` runs the check and, if `DOWNLOADABLE`, surfaces the download action. The screen observes progress, checks readiness after completion, and can refresh the current status while `AICore` is selected. Readiness checks and downloads preserve the saved mode until the user explicitly enables `AICore` once the model is ready.

## 3. Web Content Preprocessing Pipeline

To fit within the limited context window of on-device LLMs and minimize inference latency and RAM usage, the raw HTML is cleaned and truncated before prompt assembly:

1. **Title & OGP Extraction**:
   - Priority 1: `og:title` from `<meta property="og:title">`.
   - Priority 2: `<title>` element.
   - Priority 3: Fallback to host domain (e.g. `github.com`).
2. **Metadata Description**:
   - `og:description` or `<meta name="description">`.
3. **Body Text Normalization**:
   - **Ad-Block & MediaWiki DOM Filter**: After metadata and icon extraction, remove elements whose class or ID contains a case-insensitive, whitespace/hyphen/underscore-delimited `ad`, `ads`, `advert`, `advertisement`, `advertising`, or `adsbygoogle` token, `af_box` class/ID widgets, and—on MediaWiki pages (`#mw-content-text`, `.mw-parser-output`, or `meta[name=generator]` starting with `MediaWiki`)—MediaWiki site lines, hatnotes, and maintenance boxes (`#siteSub`, `.shortdescription`, `.hatnote`, `.ambox`, `.mbox-*`), while preserving `html`, `body`, `main`, and `article` roots. Substring matches (e.g., `download`, `af_boxed`), product names, prices, and purchase links remain untouched.
   - **Extraction & Normalization**: Direct save, RSS, and AI review (`WebArticleExtractor`) run Readability once, on the filtered DOM. `WebPageInspector`, used only by the Debug Web Parser, also keeps an unfiltered Readability pass for comparison, reusing it when no blocks were removed. Both fall back only to filtered Jsoup text (never original ads). Clean newlines (`replace("\n", " ")`) and hard-truncate to the first **800 characters** (`bodySnippet.take(800)`).
   - **Prompt Preview Contract**: AI review builds its prompt from the prepared fields of the `WebArticleExtractor` result. The Debug Web Parser Prompt mode shows `WebPageInspector`'s `ParsedWebPage.promptBodyText` (full filtered body before 800-char truncation/newline normalization) for the page fetched through Direct save's transport. Filtering updates neither staged snippets nor saved tags. See [Debug Web Parser UI](ui_settings.md#5-debug-web-parser).

## 4. Prompt Engineering Architecture

`buildTaggingPrompt` (`TaggingSessionPrompt.kt`) builds the prompt of Detail AI review and Tagging Sessions. The rules are identical for both. Two parts are optional:

- **Summary section**: only Detail passes a `summaryLanguage`.
- **Output format**: only without `STRUCTURED_OUTPUT`. With it, the request is a `generateTypedContentRequest` whose schema is added by the SDK.

The preferred spellings line names up to 30 library entities found in the page text, most frequent first. It is left out when none is found. It belongs to the page part, so the instructions stay the same for every page.

The model writes the summary last. Generated first, it makes the model pad the keyword list with words that are not on the page. The preferred spellings line stays before the page and does not ask for every entity: measured variants that came after the page or asked for every entity made the model copy the list and drop the page's own names. The summary language is repeated after the page, because a summary written last otherwise follows the language of the page more often.

### Complete Prompt Structure

```
You are a Web Content Tagging and Categorization Assistant.
Analyze the provided web page information, <Detail: write a one- or two-sentence summary,> accurately classify categories, and extract entity tags.

[Summary Rules]                      <Detail only>
<Language-specific summary instruction>

[Category Guidelines]
Select EXACTLY 1 most suitable category from the following 7 choices (use exact English key):
- Article: Articles, blog posts, editorials, news, technical explainers, opinions.
- Media: Illustrations, artwork, photos, videos, music (e.g., Pixiv, YouTube, portfolios).
- Tool: Web applications, utilities, SaaS, code repositories, productivity tools (e.g., GitHub, Figma, online tools).
- Commerce: E-commerce, online stores, product sales, pricing pages (e.g., Amazon, shopping sites).
- Community: Social networks, discussion forums, Q&A, online communities (e.g., X/Twitter, Reddit, Discord).
- Official: Company official portals, product landing pages, corporate overviews.
- Reference: Official documentation, API references, dictionaries, wikis, specifications (e.g., MDN, Android Docs, Wikipedia).

[Subcategory Rules]
Select EXACTLY 1 most relevant subcategory from the following 11 choices (use exact English key):
- Tech: Software, hardware, AI, programming, IT gadgets, engineering, internet infrastructure.
- Business: Startups, finance, marketing, corporate management, careers, economy, B2B services.
- Society: News, politics, law, environmental issues, social phenomena, culture, public affairs.
- Life: Daily living, housing, health, wellness, relationships, parenting, personal finance, self-care.
- Food: Recipes, cooking, restaurants, gourmet reviews, beverages, food culture, dining guides.
- Travel: Tourism, local guides, hotels, transport, outdoor adventures, destination tips, sightseeing.
- Game: Video games, board games, esports, gameplay guides, gaming news, game development.
- Entertainment: Movies, TV shows, anime, manga, pop music, celebrity news, theater, humor.
- Hobby: Crafts, photography, DIY, fitness, collecting, pet care, cars, personal creative pursuits.
- Adult: NSFW content, pornography, mature dating services, erotic illustrations, age-restricted themes (18+).
- Education: Academic subjects, language learning, tutorials, study resources, qualifications, courses.

[Entities Tag Rules]
- Extract between 2 to 10 specific noun keywords (e.g., tool/product names, company/brand names, technologies, creative work titles).
- Copy each keyword exactly as it is written in the page. Do NOT combine, shorten, or invent names. Fewer than 10 is fine.
- STRICTLY PROHIBIT the following noise expressions:
  * Dates, years, and temporal terms (e.g., "2026", "2025", "latest", "October", "spring", "today").
  * Subjective or exaggerated words (e.g., "best", "greatest", "ultimate", "recommended", "useful").
  * Ambiguous modifiers, annotations, or generic formats (e.g., "guide (latest)", "summary", "for beginners", "how-to", "tutorial").
  * Generic abstract nouns (e.g., "settings", "features", "methods", "list").
- Keep the original or canonical notation as used in the content (e.g., keep "Android" as "Android", do NOT transliterate into Katakana "アンドロイド", and keep Japanese terms like "イラスト" in Japanese). Do NOT force translation.

[Output Format]                      <without Structured Output only>
Respond with ONLY a valid JSON object. Do not include any explanations, markdown code blocks (such as ```json), or backticks.
{
  "category": "One of the 7 Category keys",
  "subcategory": "One of the 11 Subcategory keys",
  "entities": ["entity1", "entity2", "entity3"],
  "summary": "one- or two-sentence summary"   <Detail only>
}

Preferred spellings: these keywords occur in the page. Put every one that is a subject of the page first, spelled exactly like this: <entity>, <entity>

[Web Page]
URL: <url>
Site: <siteName>
Title: <title>
Description: <description>
Content: <bodySnippet (up to 800 chars)>

Write the summary in <language>, even if the page is in another language. Keep the keywords as they are written in the page.   <Detail only>
```

## 5. Summary Rules Design (JA vs. EN)

Only Detail AI review asks for a summary. The instruction adapts to the language of the screen (`currentAppLanguage()`), focusing strictly on what the page introduces, explains, or provides (no dictionary definitions, sales talk, or subjective opinions):

| Language | Length Guidance |
| :--- | :--- |
| **Japanese (`AppLanguage.JAPANESE`)** | 1–2 concise sentences (~50–100 characters). |
| **English (`AppLanguage.ENGLISH`)** | 1–2 concise sentences (< 200 characters, ~15–40 words). |

## 6. Model Parameters & Hyperparameter Configuration

Inference is dispatched via `generateContentRequest`:

```kotlin
val request = generateContentRequest(TextPart(prompt.full)) {
    maxOutputTokens = DETAIL_MAX_OUTPUT_TOKENS
}
val typed = model.generateContent(generateTypedContentRequest(request, DetailTagging::class)) // Structured Output
val text = model.generateContent(request)                                                     // otherwise
```

### Parameter Reference & Production Settings

| Parameter | Production Value | Debug Configurable (`GenerateContentRequestViewModel`) | Purpose & Rationale |
| :--- | :--- | :--- | :--- |
| **`maxOutputTokens`** | `256` | Yes (`Int`, default `4096`, disabled, numeric) | Detail (`DETAIL_MAX_OUTPUT_TOKENS`) and sessions (`SESSION_MAX_OUTPUT_TOKENS`) have separate limits, because only Detail writes a summary; debug screen overrides without UI range clamping. |
| **`temperature`** | *Unset (SDK default)* | Yes (`Float`, default `0.0`, enabled, slider `0.0..1.0`, `0.1` step) | Greedy deterministic decoding (`0.0` default in debug) enforces JSON formatting and taxonomy adherence. |
| **`topK`** | *Unset (SDK default)* | Yes (`Int`, default `3`, disabled, numeric) | Restricts candidate tokens when enabled in debug diagnostics. |
| **`candidateCount`** | *Unset (SDK default)* | Yes (`Int`, default `1`, enabled, numeric) | Single candidate minimizes memory pressure and execution time on mobile NPUs. |
| **`seed`** | *Unset* | Yes (`Int`, default `0`, disabled, numeric) | Optional seed for reproducible debug diagnostic testing. |
| **`cachedContextName`** | *Unset* | Yes (`String`, default `""`, disabled) | Context caching identifier when provided in debug diagnostics. |

`GenerateContentRequestViewModel` also persists `enableThinking` (`Boolean`, default `false`, disabled), which `DebugPromptTester` does not currently forward to `generateContentRequest`. Production tagging sets only `maxOutputTokens`, plus `promptPrefix` in sessions.

## 7. Output Parsing & Error Resilience Pipeline

Both response paths end in one `TaggingProposal`, in which a missing value means "no proposal":

1. **Structured Output**: `SessionTagging` (sessions) and `DetailTagging` (Detail, with a summary) are mapped by `toProposal()`.
2. **Text**: on-device SLMs can emit conversational preambles or markdown fences, so `extractJsonSubstring` takes the text between the first `'{'` and the last `'}'`, and `parseTaggingJson` reads it.
3. **Guards**: an unknown category or subcategory and a blank summary become null. They are never replaced with a default, the page description, or the title. The model sometimes joins several keywords into one (`Linux」「macOS」「FreeBSD`), so each entity first loses a surrounding `「…」` pair and is split at `」「`. Entities then pass `EntityTagPolicy.filterAutomatic()`, the noise policy shared by every automatic entity source (AI proposals, RSS categories, and page tags; manual tags never pass it). It drops an entry when:
   - the whole entry is a year from 1900 to 2099 (`2026`); entries that only contain a number stay (`Cyberpunk 2077`, `ISO 27001`);
   - its skeleton key exactly equals a listed word: `latest`, `最新`, `最強`, `まとめ`, `入門`, `おすすめ`, `guide`, or a generic label (`News`, `Tech`, `Technology`, `App`, `Apps`, `Blog`, `Blogs`, `Article`, `Articles`, `Post`, `Posts`, `General`, `Misc`, `Other`, `Uncategorized`, `ニュース`, `ブログ`, `記事`, `その他`, `未分類`, `engineering`, `software`, `development`, `software development`, `programming`, `pattern`, `patterns`, `practice`, `practices`, `user`, `users`, `type`, `types`, `module`, `modules`, `documentation`, `specification`, `website`), or a placeholder (`None`, `null`, `undefined`, `nil`, `N/A`); names that contain one stay (`Hacker News`, `Guidepost`, `General Motors`, `Design Patterns`, `Software Engineering at Google`, `Material Design`); `-` and blank entries have an empty skeleton key and are always dropped. A year (`19xx` or `20xx`, also with `年`) before or after the word is ignored, so `Advent Calendar 2026` goes and `Acme Advent Calendar 2026` stays;
   - it is one of these words, compared in the same way. `OSS`, `SRE`, `CLI`, `GUI`, `Service`, and `Experience` are not on the list, because people search for them:
     - Page furniture and company forms: `TL;DR`, `株式会社`, `合同会社`, `有限会社`, `公式サイト`, `公式ストア`, `ストアページ`, `プレスリリース`, `インタビュー`, `レビュー`, `Review`, `Settings`, `Account`, `Inbox`, `Mailbox`
     - Events without their host: `Advent Calendar`, `アドベントカレンダー`, `Conference`, `Summit`, `Meetup`, `Workshop`, `Webinar`, `Hackathon`, `Award`, `Awards`, `カンファレンス`, `勉強会`, `ミートアップ`, `ハッカソン`, `ウェビナー`
     - States of a release: `GA`, `General Availability`, `Preview`, `Public Preview`, `Private Preview`, `Early Access`, `EA版`, `Beta`, `Alpha`, `Canary`, `Nightly`, `LTS`, `EOL`, `RC`, `Release Candidate`, `WIP`, `Changelog`, `Release Notes`, `Patch Notes`, `Hotfix`, `Patch`, `Update`, `Demo`, `アップデート`, `アプデ`, `体験版`, `製品版`, `無料版`, `早期アクセス`
     - Sales: `MSRP`, `Deal`, `Deals`, `Sale`, `Wishlist`, `ウィッシュリスト`, `キャンペーン`, `プレゼントキャンペーン`, `クーポン`, `ポイント還元`, `福袋`, `初売り`, `新春初売り`, `年末年始セール`, `クリスマスセール`, `クリスマスSale`, `Christmas Sale`, `期間限定セール`, `ホリデーセール`, `中古品`, `未使用品`
     - Parts of a project or product without its name: `Issue`, `Issues`, `Pull Request`, `Pull Requests`, `Commit`, `Branch`, `Repository`, `Repo`, `Fork`, `Release`, `Package`, `Library`, `Framework`, `Plugin`, `Extension`, `Component`, `Cluster`, `Pod`, `Server`, `Client`, `Platform`, `Dashboard`, `Workspace`, `Organization`, `Project`, `Team`, `Tenant`, `Business`, `Order`, `Orders`, `Session`, `Bundle`, `Artwork`, `Task`, `Tasks`, `Trailer`, `トレイラー`
     - Short forms with several meanings: `PR`, `IR`, `PM`, `PO`, `EM`, `HR`, `IP`, `DB`, `EC`, `CD`, `ESG`
   - it is a lowercase ASCII `key:value` token (`pagetype:stream`); `Re:Zero` stays;
   - it is a URL or path (contains `://`, ends in `/`, or contains two or more `/`, such as `webassembly/spec/issues/` or `https://example.com/a`); `CI/CD` and `TCP/IP` stay;
   - it is longer than 40 code points.

   Then it deduplicates and keeps one of **two forms of one name** (`EntityTagPolicy.dropWeakerForms`), before the limit of ten, so that a dropped form takes no place. Only the first 500 names of a page take part, because a page may declare any number of tags:
   - The longer one stays when the shorter one is its end, after a space or colon (`Switch 2` beside `Nintendo Switch 2`) or where the text changes between Japanese and another script after a capital letter, katakana, or kanji (`ドコモ` beside `NTTドコモ`).
   - The shorter one stays when the longer one only adds a bracket at the end (`Acme 1` beside `Acme 1（AB-1）`).
   - Both stay when the shorter one is the front part (`Switch` beside `Switch 2`), or when `for`, `with`, `and`, `of`, or `kit` stands before it (`PCIe 5.0` beside `Kit for PCIe 5.0`), or when a `・` separates them (`Android` beside `iOS・Android`).

   Keywords already on the bookmark stay, and Detail AI review does not offer a weaker form of one of them. A stronger form is offered beside a weaker one.

   Stored entities are never rewritten by this policy.
4. **Unreadable response**: no JSON object, an empty response, or a Structured Output error (-105 response, -106 token limit). Detail shows its error state with Retry and writes nothing; a session shows page tags only.

`GeminiTaggingService.proposalResult` turns the proposal into Detail's `TaggingResult`. Both Detail AI review and Tagging Sessions first drop any proposed keyword whose skeleton key equals a category-guideline example name (`Pixiv`, `YouTube`, `GitHub`, `Figma`, `Amazon`, `X/Twitter`, `X`, `Twitter`, `Reddit`, `Discord`, `MDN`, `Android Docs`, `Wikipedia`) when it is not found in the text the model read (`dropUngroundedPromptExamples`); unlike other ungrounded proposals kept unselected so translations survive, an English example name is dropped when the page has only a katakana spelling and no alias is registered. Each remaining entity becomes a `ProposedKeyword`: the spelling the library would store (`BookmarkRepository.canonicalSpellings`, aliases included) and whether the text mentions the word the model returned. Presence is decided on that word before it is resolved, so a page that only says `コトリン` still supports `Kotlin`. Entities that resolve to one spelling are merged.

## 8. Error Handling & Rate Limiting

Manual review displays generation failures in the review UI. Acquisition and persistence failures remain in the direct import task list for retry. The Tagging Session's quota, busy, background, and capability handling is described in §1 Tagging Session.

## 9. Diagnostic & Test Tooling

- **`AiCoreAvailability.kt`**: Shared passive Prompt API status query for Debug, AI Analysis, Bookmark Detail, and the manual generation service, plus `openGenerativeModel()` (the sole entry point that initializes ML Kit once per process before calling `Generation.getClient()`). `MlKitInitProvider` is removed from `AndroidManifest.xml` while `MlKitComponentDiscoveryService` stays so ML Kit discovers its components on demand. The same file provides explicit model setup for AI Analysis settings. Readiness checks distinguish a failed check from an unavailable model. Every check records its result in `AiCoreStatusStore`, persisted in SharedPreferences and exposed as a `StateFlow`; a failed check clears the stored status. New installations and cleared app data save `DISABLE` without starting ML Kit. While AI Analysis is disabled, app launch, AI Analysis settings, and Debug never check or initialize ML Kit, leaving the remembered status unchanged; only choosing `AICore` in AI Analysis settings triggers a check. When `AICORE` is saved, app launch checks `PackageManager` for `com.google.android.aicore` without starting ML Kit: if absent, it saves `DISABLE` and skips the check; if installed, one passive check runs off the main thread while keeping `AICORE`. Bookmark Detail reads the stored status to hide its AI action on unsupported devices.
- **Settings ➔ Debug**: When AI Analysis is enabled, status inspection checks on entry, supports manual refresh, and runs a single explicit prompt through `DebugPromptTester.kt` on supported physical devices. When AI Analysis is disabled, Debug skips the check and disables both controls (`DebugPromptTester` also refuses to open a client while disabled).

### Release SDK initialization and shrinking

Structured Output deserializes `@Generable` classes (`SessionTagging`, `DetailTagging`, `EntityMergeAnswer`) by reflection, so `app/proguard-rules.pro` keeps every class annotated `@Generable`. R8 renames their KSP `*_GeneratedProvider` classes but rewrites the `ServiceLoader` registration to match.

ML Kit discovers `CommonComponentRegistrar` from manifest metadata and instantiates it via its public no-argument constructor. Keep that constructor explicitly in `app/proguard-rules.pro` (keeping the class name alone is stripped by R8, causing `NoSuchMethodException` and a message-less `NullPointerException` in `Generation.getClient()`), while keeping R8 minification and resource shrinking enabled.

Verify the actual release manifest and DEX after shrinking:

```sh
./gradlew assembleRelease
python tools/verify_mlkit_release.py
```

`verify_mlkit_release.py` requires Android SDK Command-Line Tools (`apkanalyzer` via `ANDROID_HOME` or `ANDROID_SDK_ROOT`; override via `--apkanalyzer` / `--apk`). It confirms every declared ML Kit registrar keeps its public no-arg constructor, but does not validate device/model readiness; confirm `Check Status`, `Run Test`, and detail-screen AI Review on a supported physical Pixel device using the signed release APK.

## 10. Local Inference Usage Accounting

All four Prompt API SDK call sites—`GeminiTaggingService.runNanoInference` (Detail AI review), `GeminiSessionModel.infer` (Tagging Session), `GeminiMergeChoiceModel.choose` (Merge closed choice), and `ui/screens/debug/DebugPromptTester.kt` (`DEBUG`)—are wrapped by `AiCoreUsageRepository` at the SDK attempt boundary (including retries; setup, parsing, and persistence excluded). Results and cancellation retain original behavior if stats persistence fails. `AiCoreUsageRepository` tracks daily outcomes and the first quota-27 benchmark per start date. See [Storage Dashboard](application_summary.md).
