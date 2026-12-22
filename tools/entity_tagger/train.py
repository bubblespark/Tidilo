"""Fine-tunes multilingual-e5-small to mark entity tags, quantizes it, and writes tag predictions for the gold pages.

Usage: python train.py WORK_DIR --encoder DIR [--seed 0]
WORK_DIR holds pages.json, segments.json, and labels.jsonl (see README.md); outputs go to WORK_DIR/<name>/.
"""

import argparse
import json
import logging
import math
import random
import time
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from onnxruntime.quantization.matmul_nbits_quantizer import MatMulNBitsQuantizer
from safetensors.torch import load_file
from torch import nn
from transformers import AutoConfig, BertModel

from common import decode, encode, key, label, trim_tokenizer
from evaluate import load_gold, show

logging.disable(logging.INFO)
THRESHOLDS = [.2, .25, .3, .35, .4, .45, .5, .55, .6, .65, .7]


class Tagger(nn.Module):
    """Encoder with one linear layer that gives B, I, or O for each token."""

    def __init__(self, encoder, width):
        super().__init__()
        self.encoder, self.head, self.dropout = encoder, nn.Linear(width, 3), nn.Dropout(0.1)

    def forward(self, input_ids, attention_mask):
        hidden = self.encoder(input_ids=input_ids, attention_mask=attention_mask).last_hidden_state
        return self.head(self.dropout(hidden))


def load_encoder(directory, kept):
    config = AutoConfig.from_pretrained(directory)
    weights = load_file(Path(directory) / "model.safetensors")
    name = "embeddings.word_embeddings.weight"
    weights[name] = weights[name][kept]
    config.vocab_size, config.pad_token_id = len(kept), 1
    encoder = BertModel(config, add_pooling_layer=False)
    encoder.load_state_dict({k: v.float() for k, v in weights.items() if not k.startswith("pooler.")}, strict=False)
    return encoder, config.hidden_size


def batches(examples, size, shuffle):
    order = list(examples)
    if shuffle:
        random.shuffle(order)
        chunks = [sorted(order[i:i + size * 16], key=lambda e: len(e["ids"])) for i in range(0, len(order), size * 16)]
        groups = [chunk[i:i + size] for chunk in chunks for i in range(0, len(chunk), size)]
        random.shuffle(groups)
        return groups
    return [order[i:i + size] for i in range(0, len(order), size)]


def collate(group):
    # Few distinct lengths keep the CPU kernels' shape caches, and so the memory use, small.
    width = min(-(-max(len(e["ids"]) for e in group) // 32) * 32, 512)
    ids, mask = torch.ones(len(group), width, dtype=torch.long), torch.zeros(len(group), width, dtype=torch.long)
    target = torch.full_like(ids, -100)
    for row, e in enumerate(group):
        ids[row, :len(e["ids"])] = torch.tensor(e["ids"])
        mask[row, :len(e["ids"])] = 1
        if "labels" in e and e["first"]:
            target[row, torch.tensor(e["first"])] = torch.tensor(e["labels"])
    return ids, mask, target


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


def predict(run, examples, threshold):
    return {e["n"]: decode(e["text"], e["words"], run(e)[e["first"]] if e["first"] else [], threshold, e["title"]) for e in examples}


def agreement(predictions, labels):
    """F1 against the teacher's tags; only used to choose the threshold."""
    hit = predicted = expected = 0
    for n, tags in predictions.items():
        a, b = {key(t) for t in tags}, {key(t) for t in labels[n]}
        hit, predicted, expected = hit + len(a & b), predicted + len(a), expected + len(b)
    return 2 * hit / max(predicted + expected, 1)


def export(model, directory):
    """fp32 ONNX, then int8 linear layers (per channel) and a 4-bit embedding table."""
    model.eval()
    model.encoder.config._attn_implementation = "eager"
    fp32, int8, final = directory / "tagger.fp32.onnx", directory / "tagger.int8.onnx", directory / "tagger.onnx"
    sample = torch.randint(5, 1000, (1, 32))
    torch.onnx.export(model, (sample, torch.ones_like(sample)), str(fp32), input_names=["input_ids", "attention_mask"], output_names=["logits"],
                      dynamic_axes={"input_ids": {1: "n"}, "attention_mask": {1: "n"}, "logits": {1: "n"}}, opset_version=17, dynamo=False)
    quantize_dynamic(fp32, int8, op_types_to_quantize=["MatMul"], weight_type=QuantType.QInt8, per_channel=True)
    quantizer = MatMulNBitsQuantizer(onnx.load(int8), bits=4, block_size=32, is_symmetric=False, op_types_to_quantize=("Gather",))
    quantizer.process()
    quantizer.model.save_model_to_file(str(final))
    int8.unlink()
    return fp32, final


def onnx_runner(path):
    options = ort.SessionOptions()
    options.intra_op_num_threads = torch.get_num_threads()
    session = ort.InferenceSession(str(path), options, providers=["CPUExecutionProvider"])

    def run(e):
        ids = np.array([e["ids"]])
        return softmax(session.run(None, {"input_ids": ids, "attention_mask": np.ones_like(ids)})[0][0])
    return run


def write(path, predictions):
    path.write_text("".join(json.dumps({"n": n, "tags": tags}, ensure_ascii=False) + "\n" for n, tags in predictions.items()), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("work", type=Path)
    parser.add_argument("--encoder", type=Path, required=True, help="local copy of intfloat/multilingual-e5-small")
    parser.add_argument("--name", default="model")
    parser.add_argument("--seed", type=int, default=0)
    parser.add_argument("--lr", type=float, default=1e-4)
    parser.add_argument("--epochs", type=int, default=5)
    parser.add_argument("--batch", type=int, default=16)
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--limit", type=int, default=0, help="use only this many training pages")
    args = parser.parse_args()
    torch.set_num_threads(args.threads)
    torch.manual_seed(args.seed)
    random.seed(args.seed)
    out = args.work / args.name
    out.mkdir(exist_ok=True)

    pages = {p["n"]: p for p in json.loads((args.work / "pages.json").read_text(encoding="utf-8"))}
    words = {int(n): w for n, w in json.loads((args.work / "segments.json").read_text(encoding="utf-8")).items()}
    labels = {row["n"]: row["tags"] for row in map(json.loads, open(args.work / "labels.jsonl", encoding="utf-8"))}
    gold = load_gold()
    corpus = [p["text"] for p in pages.values() if p["split"] == "train"] + (args.work / "vocabulary.txt").read_text(encoding="utf-8").split("\n")
    tokenizer, kept = trim_tokenizer(args.encoder / "tokenizer.json", corpus)
    tokenizer.save(str(out / "tokenizer.json"))

    train_pages = [pages[n] for n in sorted(labels) if pages[n]["split"] == "train"]
    if args.limit:
        train_pages = random.Random(0).sample(train_pages, args.limit)
    train = [example(tokenizer, p, words[p["n"]], labels[p["n"]]) for p in train_pages]
    # Bookmarks saved earlier have no body, so half of the pages are also learned from the title alone.
    train += [example(tokenizer, *title_only(p, words[p["n"]]), labels[p["n"]]) for p in train_pages[::2] if p["text"] != p["title"]]
    dev = [example(tokenizer, pages[n], words[n]) for n in sorted(labels) if pages[n]["split"] == "dev"]
    test = [example(tokenizer, pages[n], words[n]) for n in sorted(gold)]
    titles = [example(tokenizer, *title_only(pages[n], words[n])) for n in sorted(gold)]
    print(f"train {len(train)} examples from {len(train_pages)} pages, dev {len(dev)}, test {len(test)}, vocabulary {len(kept)}", flush=True)

    encoder, width = load_encoder(args.encoder, kept)
    model = Tagger(encoder, width)
    decay = [p for n, p in encoder.named_parameters() if p.ndim > 1 and "embeddings" not in n]
    plain = [p for n, p in encoder.named_parameters() if p.ndim <= 1 or "embeddings" in n]
    optimizer = torch.optim.AdamW([{"params": decay, "weight_decay": .01}, {"params": plain, "weight_decay": 0.},
                                   {"params": model.head.parameters(), "lr": 1e-3}], lr=args.lr)
    total = args.epochs * math.ceil(len(train) / args.batch)
    schedule = torch.optim.lr_scheduler.LambdaLR(optimizer, lambda s: min((s + 1) / (.1 * total), max(total - s, 1) / (.9 * total)))
    started = time.time()
    model.train()
    for epoch in range(args.epochs):
        running = 0.
        groups = batches(train, args.batch, shuffle=True)
        for group in groups:
            ids, mask, target = collate(group)
            with torch.autocast("cpu", dtype=torch.bfloat16):
                logits = model(ids, mask)
            loss = nn.functional.cross_entropy(logits.float().view(-1, 3), target.view(-1), ignore_index=-100)
            loss.backward()
            nn.utils.clip_grad_norm_(model.parameters(), 1.)
            optimizer.step()
            schedule.step()
            optimizer.zero_grad(set_to_none=True)
            running += loss.item()
        print(f"epoch {epoch + 1} loss {running / len(groups):.4f} {time.time() - started:.0f}s", flush=True)

    fp32, final = export(model, out)
    run = onnx_runner(final)
    dev_scores = [(agreement(predict(run, dev, t), labels), t) for t in THRESHOLDS]
    threshold = max(dev_scores)[1]
    print("dev agreement with the teacher:", " ".join(f"{t}:{s:.3f}" for s, t in dev_scores), "-> threshold", threshold)
    (out / "config.json").write_text(json.dumps({"threshold": threshold, "args": {k: str(v) for k, v in vars(args).items()}}, indent=1))
    print(f"{final.name}: {final.stat().st_size / 1e6:.1f} MB")
    write(out / "test.jsonl", predict(run, test, threshold))
    write(out / "test_titles.jsonl", predict(run, titles, threshold))
    write(out / "test_fp32.jsonl", predict(onnx_runner(fp32), test, threshold))
    fp32.unlink()
    for name in ("test_fp32", "test", "test_titles"):
        show(f"{args.name}/{name}", {r["n"]: r["tags"] for r in map(json.loads, open(out / f"{name}.jsonl", encoding="utf-8"))}, gold)


if __name__ == "__main__":
    main()
