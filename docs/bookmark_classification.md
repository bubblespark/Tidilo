# Standards-based bookmark classification

Tidilo can assign a page-kind category and a topic subcategory when saving a bookmark without AI. This applies to manual and shared Direct imports, RSS imports, and background page-detail enrichment for added browser bookmarks (`BookmarkEnricher`). Classification runs on the device and reuses the HTML acquired by the fetch. It requires no additional request, saved history, or user setup.

## Evidence and precedence

1. Read Schema.org JSON-LD from the HTML, reusing the blocks `WebArticleExtractor` already parsed for metadata and page tags. A block with text after its JSON value is ignored here. Recognize full Schema.org identifiers and compact names under a supported Schema.org context. Resolve references within the document and skip malformed or unsupported metadata.
2. Prefer recognized nodes associated with the current page through `mainEntity` or `mainEntityOfPage`. Resolve fragment references to the corresponding page or content node. If these relationships yield no supported types, accept a recognized top-level or graph node whose `url` matches the page only when the matching node is unique.
3. Evaluate each axis independently. A single distinct Schema.org label sets that axis. Conflicting Schema.org labels leave the affected axis empty. If Schema.org yields no category, use the first `og:type` declaration directly in the HTML head when its value is supported. Open Graph supplies category only.

URLs identify the page and its nodes. Titles, descriptions, headings, entity tags, host names, and path keywords contribute no classification evidence. The identifier mappings are independent of the page's language.

Open Graph type values are matched case-insensitively. For example, `VIDEO.OTHER` and `Video.Other` both match `video.other`.

## Supported mappings

| Source | Identifier | Category | Subcategory |
| --- | --- | --- | --- |
| Schema.org | `Article`, `NewsArticle` | `Article` | — |
| Schema.org | `TechArticle` | `Article` | `Tech` |
| Schema.org | `Recipe` | — | `Food` |
| Schema.org | `Product` | `Commerce` | — |
| Schema.org | `VideoObject` | `Media` | — |
| Schema.org | `DiscussionForumPosting` | `Community` | — |
| Schema.org | `Dataset` | `Reference` | — |
| Schema.org | `LearningResource` | — | `Education` |
| Open Graph | `article` | `Article` | — |
| Open Graph | `video.movie`, `video.episode`, `video.tv_show`, `video.other` | `Media` | — |

A primary `Recipe` paired with `og:type=article` yields `Article / Food`. A recipe without category evidence gets only `Food`. A `Product` with an unrelated embedded video gets `Commerce`.

## Saving and persistence

- Unsupported or missing evidence leaves the corresponding axis null. A bookmark can have both axes, either one, or neither. Entity tags follow the existing manual-import or RSS rules independently.
- Prepared tasks store the two nullable IDs and an evaluation marker so later saves can reuse the result. Room migration 16 to 17 preserves existing queued data and marks older rows as unevaluated. Normal HTML acquisition or refresh supplies new evidence.
- Successful AI analysis uses its own output. Existing bookmarks are not reclassified in bulk.

## Page tags and entity candidates

Publisher keywords never become entities directly. They seed **entity candidates** that become entities only when the library corroborates them. Names found by the [keyword model](keyword_model.md#5-from-names-to-keywords) that are not sure enough to be keywords at once are candidates too. Both sources share the promotion below and support each other; a name in both on one bookmark counts once.

- **Sources**: `article:tag`, `parsely-tags`, `news_keywords`, `keywords`, then JSON-LD `keywords`, in that order. Values of `keywords`, `news_keywords`, `parsely-tags`, and a string-valued JSON-LD `keywords` are split on `,`, `、`, and `，`. An `article:tag` value and each element of a JSON-LD `keywords` array is one tag and is never split.
- **Selection (`selectPageTags`)**: The split tags pass `EntityTagPolicy.filterAutomatic` (see [AICore](aicore.md)), are deduplicated by skeleton key, keep one of two forms of one name, and the first `MAX_PAGE_TAGS = 5` are kept.
- **When collected**: on a new Direct save (the prepared task carries them in `import_tasks.pageTags` until the save commits), and when the user applies a Detail AI review to a non-RSS bookmark. Closing the review without Apply writes nothing. RSS articles keep their feed categories as their entity source and collect no page tags. Existing bookmarks are never refetched. Collecting replaces the bookmark's earlier page tags, not the model's names, and skips tags it already holds as entities; those tags still count as evidence for other holders. It also skips a weaker form of an entity it holds (`Switch 2` beside `Nintendo Switch 2`, see [AICore](aicore.md)).
- **Promotion**: A candidate becomes an entity of its bookmark when its skeleton key is a candidate on at least two active bookmarks (itself included) or is already an entity of an active bookmark. For a non-Private bookmark only non-Private bookmarks count as evidence; a Private bookmark may use any. Every holder under the 10-entity limit that does not hold a stronger form of the name is promoted in the same transaction through `BookmarkDao.updateTagAndPrivate`, which resolves the library's canonical spelling. It does not change the bookmark's updated time. Names of the model take part from 70%, and only while tagging is on. Promotion runs when candidates are written and again in the daily maintenance run for candidates whose key has since become an entity elsewhere (see [library maintenance](library_maintenance.md)).
- **AI review**: Apply stores the page tags as candidates but does not promote them onto the reviewed bookmark, so it gains no keyword the review did not show. Other holders are promoted as usual, and the daily maintenance run still evaluates every candidate.
- **Keywords turned off in AI review**: Apply deletes the bookmark's candidates of both sources for each keyword the user turned off, whether it was current or proposed, also when a proposal was turned on first, so the daily maintenance run does not add it again. This also applies to RSS bookmarks and to pages without tags. A proposal that started unselected and was never turned on keeps its candidate. Known limitation: the choice is not remembered. Running AI review again later can collect the same page tag as a candidate again, and maintenance may then promote it.
- **Lifecycle**: A promoted candidate, or one the user turns on in the keyword sheet of the tag editor and saves, is deleted from both sources, so removing that entity later never brings it back. A candidate skipped at the 10-entity limit, or beside a stronger form of its name, stays and remains available for manual adoption. A candidate that is never corroborated appears only in its bookmark's keyword sheet, never in Library, Search, or Discover.

## Body lead for pages without a description

When a Direct save finds no page description, it stores a body lead as the description: whole sentences from the start of the filtered body (`java.text.BreakIterator` sentence instance), at most two, while they fit in 200 characters. Before extracting the article body, `WebArticleExtractor` removes ad and MediaWiki boilerplate blocks (see [AICore §3](aicore.md#3-web-content-preprocessing-pipeline)) so both the stored body lead and on-device AI input start with the article text. A first sentence longer than 200 characters is cut at a word boundary and ends with `…`. The lead is computed only when the save is persisted, so AI review prompts never send the same text twice. RSS articles keep their feed description.

See also [Import task and Room models](data_models.md), [RSS imports](rss.md), and [AICore](aicore.md).
