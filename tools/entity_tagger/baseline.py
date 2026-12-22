"""Scores today's matching (title and description words looked up in the library's existing tags) on the gold pages.

Usage: python baseline.py WORK_DIR
The library is every tag of the training pages in the same language, as if the user had saved and tagged all of them.
"""

import argparse
import json
import random
from pathlib import Path

from common import is_noise, key
from evaluate import load_gold, show

MAX_WINDOW = 6          # EntityCandidateExtractor.MAX_WINDOW
DESCRIPTION_CHARS = 200  # the start of the text stands in for the page description


def match(text, words, library):
    """Longer windows first, as extractCandidateKeys; at most 10 tags, as normalizeEntities."""
    keys = [k for k in (key(text[a:b]) for a, b in words) if k]
    found = []
    for start in range(len(keys)):
        for length in range(min(MAX_WINDOW, len(keys) - start), 0, -1):
            candidate = "".join(keys[start:start + length])
            if candidate in library and library[candidate] not in found:
                found.append(library[candidate])
    return found[:10]


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("work", type=Path)
    work = parser.parse_args().work
    pages = {p["n"]: p for p in json.loads((work / "pages.json").read_text(encoding="utf-8"))}
    segments = {int(n): w for n, w in json.loads((work / "segments.json").read_text(encoding="utf-8")).items()}
    labels = [row for row in map(json.loads, open(work / "labels.jsonl", encoding="utf-8")) if pages[row["n"]]["split"] == "train"]
    gold = load_gold()
    for saved in (100, len(labels)):
        library = {"ja": {}, "en": {}}
        for row in random.Random(0).sample(labels, saved):
            for tag in row["tags"]:
                if not is_noise(tag):
                    library[pages[row["n"]]["lang"]].setdefault(key(tag), tag)
        predictions = {}
        for n in gold:
            page = pages[n]
            end = len(page["title"]) + 1 + DESCRIPTION_CHARS
            predictions[n] = match(page["text"], [w for w in segments[n] if w[1] <= end], library[page["lang"]])
        show(f"library of {saved} tagged pages ({len(library['ja'])} ja, {len(library['en'])} en tags)", predictions, gold)


if __name__ == "__main__":
    main()
