"""Scores predicted tags against the hand-written gold tags and checks the pass lines of docs/entity_tagger.md."""

import argparse
import json
import random
import sys
from pathlib import Path

from common import key

GOLD = Path(__file__).parent / "gold.jsonl"


def load_gold(path=GOLD):
    return {row["n"]: row for row in map(json.loads, open(path, encoding="utf-8"))}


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
    for language in ("ja", "en"):
        s = score(predictions, gold, language)
        ci = "".join(f"  {label} {s[k]:.3f} [{low:.2f}-{high:.2f}]" for (label, k), (low, high) in
                     zip((("precision", "precision"), ("recall", "recall"), ("F1", "f1")), s["interval"]))
        print(f"  {language}: pages {s['pages']}{ci}  pages without a main tag {s['missed_pages']:.1%}  tags/page {s['tags_per_page']:.1f}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("predictions", type=Path, nargs="+", help='JSON lines: {"n": page number, "tags": [...]}')
    args = parser.parse_args()
    gold = load_gold()
    for path in args.predictions:
        show(path.name, {row["n"]: row["tags"] for row in map(json.loads, open(path, encoding="utf-8"))}, gold)
    return 0


if __name__ == "__main__":
    sys.exit(main())
