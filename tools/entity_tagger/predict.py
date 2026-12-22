"""Tags pages with a trained model and scores it on the gold pages.

Usage: python predict.py WORK_DIR MODEL_DIR
Writes MODEL_DIR/test.jsonl (title and text) and MODEL_DIR/test_titles.jsonl (title only, as for bookmarks saved earlier).
"""

import argparse
import json
from pathlib import Path

import numpy as np
import onnxruntime as ort
from tokenizers import Tokenizer

from common import decode, encode, key, label
from evaluate import in_titles, load_gold, show


def load_pages(work):
    """(pages, ICU word spans, teacher tags), each by page number."""
    pages = {p["n"]: p for p in json.loads((work / "pages.json").read_text(encoding="utf-8"))}
    words = {int(n): w for n, w in json.loads((work / "segments.json").read_text(encoding="utf-8")).items()}
    labels = {row["n"]: row["tags"] for row in map(json.loads, open(work / "labels.jsonl", encoding="utf-8"))}
    return pages, words, labels


def example(tokenizer, page, words, tags=None):
    ids, first, kept = encode(tokenizer, page["text"], words)
    result = {"n": page["n"], "text": page["text"], "title": len(page["title"]), "ids": ids, "first": first, "words": kept}
    if tags is not None:
        result["labels"] = label(page["text"], kept, tags)
    return result


def title_only(page, words):
    end = len(page["title"])
    return {**page, "text": page["title"]}, [w for w in words if w[1] <= end]


def softmax(logits):
    e = np.exp(logits - logits.max(-1, keepdims=True))
    return e / e.sum(-1, keepdims=True)


def onnx_runner(path, threads=4):
    options = ort.SessionOptions()
    options.intra_op_num_threads = threads
    session = ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])

    def run(e):
        ids = np.array([e["ids"]])
        return softmax(session.run(None, {"input_ids": ids, "attention_mask": np.ones_like(ids)})[0][0])
    return run


def predict(run, examples):
    return {e["n"]: decode(e["text"], e["words"], run(e)[e["first"]] if e["first"] else [], e["title"]) for e in examples}


def agreement(predictions, labels):
    """F1 against the teacher's tags; for choosing settings without the gold pages."""
    hit = predicted = expected = 0
    for n, tags in predictions.items():
        a, b = {key(t) for t in tags}, {key(t) for t in labels[n]}
        hit, predicted, expected = hit + len(a & b), predicted + len(a), expected + len(b)
    return 2 * hit / max(predicted + expected, 1)


def write(path, predictions):
    path.write_text("".join(json.dumps({"n": n, "tags": tags}, ensure_ascii=False) + "\n" for n, tags in predictions.items()), encoding="utf-8")


def score_model(work, directory, name="tagger.onnx"):
    pages, words, labels = load_pages(work)
    gold = load_gold()
    tokenizer = Tokenizer.from_file(str(directory / "tokenizer.json"))
    run = onnx_runner(directory / name)
    dev = predict(run, [example(tokenizer, pages[n], words[n]) for n in sorted(labels) if pages[n]["split"] == "dev"])
    print(f"agreement with the teacher on dev pages {agreement(dev, labels):.3f}")
    full = predict(run, [example(tokenizer, pages[n], words[n]) for n in sorted(gold)])
    titles = predict(run, [example(tokenizer, *title_only(pages[n], words[n])) for n in sorted(gold)])
    write(directory / "test.jsonl", full)
    write(directory / "test_titles.jsonl", titles)
    show("title and text", full, gold)
    show("title only (main tags that are in the title)", titles, in_titles(gold, pages))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("work", type=Path)
    parser.add_argument("model", type=Path)
    args = parser.parse_args()
    score_model(args.work, args.model)


if __name__ == "__main__":
    main()
