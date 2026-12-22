# Entity Tagger (background tagging model)

This document specifies a small on-device model that proposes entity tags in the background, where AICore cannot run: its base model, input, output rules, and the **pass lines** a trained model must meet before it ships. The app does not use it yet. Training and evaluation scripts are in [`tools/entity_tagger/`](../tools/entity_tagger/README.md).

## Why

A Direct save matches the words of the title and description against tags the library already has (`ImportRepository.resolveSkippedTag`), so it can never find a name that is new to the library. AICore can, but only while the app is in the foreground. On the gold pages below, today's matching finds 6% (Japanese) and 1% (English) of the main tags with 100 tagged pages in the library, and 23% and 18% with 2,000.

## Model

| Item | Choice |
| :--- | :--- |
| Base model | `intfloat/multilingual-e5-small` (MIT), 12 layers, 384 wide |
| Head | One linear layer that marks each word B (starts a tag), I (continues it), or O |
| Vocabulary | 64,000 of 250,037 pieces: every single character seen, then the pieces Japanese and English pages use most |
| Quantization | int8 linear layers (per channel), 4-bit embedding table: **37.9 MB** |

`sbintuitions/modernbert-ja-30m` is smaller and slightly better in Japanese (F1 0.890 against 0.881 on public named-entity data), but clearly weaker in English (0.807 against 0.841), and more English training data did not close the gap. Tidilo supports both languages, so the balanced model was chosen.

The model copies words from the page. It writes no summary and picks no category.

## Input and output

An app implementation must follow `tools/entity_tagger/common.py`, or the measured quality does not apply.

1. **Text**: the title, a line break, and the first 400 characters of the body (`bodySnippet`). At most 510 tokens plus `<s>` and `</s>`.
2. **Words**: ICU word segments (`IcuTextSegmenter` rules, keeping punctuation). Each word is tokenized on its own, so a tag always starts and ends at a word boundary. Without this, Japanese F1 fell by about 0.11 in a test with `modernbert-ja-30m`.
3. **Spans**: neighboring words with a tag probability of at least 0.2 form one span; a span is a tag when its average is at least 0.7.
4. **Repair**: a span that ends inside a katakana word grows to the whole word. A lone kana or kanji is dropped.
5. **Policy**: `EntityTagPolicy.filterAutomatic`, title tags first, at most 10.

## Pass lines

Measured with the quantized model that ships, on title and text, **for each language on its own**. `evaluate.py` checks them and exits with 1 when one is missed.

| Measure | Pass line | Aim | Meaning |
| :--- | :--- | :--- | :--- |
| Precision | **≥ 0.85** | 0.90 | Share of proposed tags that are right |
| Recall of main tags | **≥ 0.80** | 0.88 | Share of the page's main subjects that were found |
| F1 gap between languages | **≤ 0.05** | | A model that is strong in only one language fails |
| Model file | **< 50 MB** | | |

The lines sit between what the app does today and what the labeling model reaches. A page gets about four tags in Japanese and three in English, so 0.85 allows about one wrong tag in two pages.

| Title and text | ja precision | ja recall | en precision | en recall | F1 gap | Result |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| Today's matching, 2,000 tagged pages | 0.546 | 0.231 | 0.575 | 0.181 | 0.049 | Fail |
| Trained on 1,000 pages | 0.886 | 0.857 | 0.892 | 0.768 | 0.046 | Fail |
| **Trained on 2,000 pages**, mean of 3 seeds | **0.903** | **0.857** | **0.915** | **0.825** | 0.011 | **Pass** (each seed) |
| Labeling model (Gemma 4 E4B) | 0.977 | 0.934 | 0.970 | 0.921 | 0.010 | Pass |

The 95% interval of one measurement is about ±0.03 for precision and ±0.05 for recall, so a difference of 0.02 between two models means little.

## Gold pages

`tools/entity_tagger/gold.jsonl` holds 118 Japanese and 115 English pages (tech articles, blogs, news, general sites, headlines) that are never used for training. It stores the URL, a hash of the text, and the tags, but no page text. Pages about private persons are left out.

- **Main** tags are the subjects of the page and count for recall. Spellings of one subject form a group, and one of them is enough.
- **Accepted** tags are right but secondary. They count as correct for precision and are not required.
- Cut names (`フェラー`), generic words, and the publishing site's name count as wrong.

## Known limits

- An AI assistant wrote the gold tags, and no person has reviewed them yet. Review a sample before relying on the absolute numbers.
- The span rules were chosen on dev pages, but the kinds of error they fix were first seen on the gold pages, so the results may be slightly high. Add fresh gold pages before the release decision.
- **Title only** is weaker: precision about 0.91 in both languages, but recall of main tags in the title is 0.65 (Japanese) and 0.77 (English). Bookmarks saved earlier have no body, so tag new saves first.
- Speed and memory on a phone, and conversion to LiteRT, are not measured. ONNX Runtime 1.32 runs the model on a PC.

## Using the tags

Recommended for the integration, not built yet: a proposed tag whose skeleton key is already in the library becomes an entity, as with today's matching. A new one becomes an [entity candidate](bookmark_classification.md#page-tags-and-entity-candidates) and is promoted once a second bookmark has it. This keeps single wrong tags out of Discover, and the bookmark stays eligible for a Tagging Session.
