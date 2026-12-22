"""Scores predicted tags against the gold tags and checks the pass lines of docs/entity_tagger.md."""

import argparse
import json
import random
import sys
from pathlib import Path

from common import key

GOLD = Path(__file__).parent / "gold.jsonl"
LANGUAGES = ("ja", "en")
# Pass lines, for each language on its own, on title and text, with the quantized model that ships.
MIN_PRECISION = 0.85
MIN_RECALL = 0.80
MAX_F1_GAP = 0.05       # between the languages, so that a model strong in only one of them fails


def load_gold(path=GOLD):
    return {row["n"]: row for row in map(json.loads, open(path, encoding="utf-8"))}


def in_titles(gold, pages):
    """The gold tags with only the main tags that the title contains, for scoring titles alone."""
    return {n: {**row, "main": [group for group in row["main"] if any(key(tag) in key(pages[n]["title"]) for tag in group)]}
            for n, row in gold.items()}


def page_counts(gold, tags):
    """(correct tags, predicted tags, main tags found, main tags)."""
    keys = list(dict.fromkeys(filter(None, map(key, tags))))
    good = {key(tag) for group in gold["main"] for tag in group} | {key(tag) for tag in gold["accepted"]}
    found = sum(any(key(tag) in keys for tag in group) for group in gold["main"])
    return sum(k in good for k in keys), len(keys), found, len(gold["main"])


def rates(rows):
    correct, predicted, found, main = (sum(row[i] for row in rows) for i in range(4))
    precision, recall = correct / max(predicted, 1), found / max(main, 1)
    return precision, recall, 2 * precision * recall / max(precision + recall, 1e-9)


def score(predictions, gold, language, resamples=1000):
    rows = [page_counts(gold[n], tags) for n, tags in sorted(predictions.items()) if n in gold and gold[n]["lang"] == language]
    draw = random.Random(1)
    samples = [rates([draw.choice(rows) for _ in rows]) for _ in range(resamples)] if resamples else []
    interval = [(sorted(s[i] for s in samples)[int(.025 * resamples)], sorted(s[i] for s in samples)[int(.975 * resamples)])
                for i in range(3)] if samples else None
    missed = [row for row in rows if row[3]]
    return {"pages": len(rows), "precision": rates(rows)[0], "recall": rates(rows)[1], "f1": rates(rows)[2], "interval": interval,
            "missed_pages": sum(row[2] == 0 for row in missed) / max(len(missed), 1), "tags_per_page": sum(row[1] for row in rows) / len(rows)}


def show(name, predictions, gold):
    print(name)
    for language in LANGUAGES:
        s = score(predictions, gold, language)
        ci = "".join(f"  {label} {s[k]:.3f} [{low:.2f}-{high:.2f}]" for (label, k), (low, high) in
                     zip((("precision", "precision"), ("recall", "recall"), ("F1", "f1")), s["interval"]))
        print(f"  {language}: pages {s['pages']}{ci}  pages without a main tag {s['missed_pages']:.1%}  tags/page {s['tags_per_page']:.1f}")


def failures(predictions, gold):
    """The pass lines that [predictions] miss; empty when the model passes."""
    missing = len(gold.keys() - predictions.keys())
    if missing:
        return [f"{missing} gold pages have no prediction"]
    result = {language: score(predictions, gold, language, resamples=0) for language in LANGUAGES}
    failed = [f"{language} {name} {result[language][name]:.3f} is below {line:.2f}" for language in LANGUAGES
              for name, line in (("precision", MIN_PRECISION), ("recall", MIN_RECALL)) if result[language][name] < line]
    gap = abs(result["ja"]["f1"] - result["en"]["f1"])
    return failed + ([f"F1 gap between languages {gap:.3f} is above {MAX_F1_GAP:.2f}"] if gap > MAX_F1_GAP else [])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("predictions", type=Path, nargs="+", help='JSON lines: {"n": page number, "tags": [...]}')
    args = parser.parse_args()
    gold, passed = load_gold(), True
    for path in args.predictions:
        predictions = {row["n"]: row["tags"] for row in map(json.loads, open(path, encoding="utf-8"))}
        show(str(path), predictions, gold)
        failed = failures(predictions, gold)
        passed = passed and not failed
        print("  FAIL: " + "; ".join(failed) if failed else "  PASS")
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
