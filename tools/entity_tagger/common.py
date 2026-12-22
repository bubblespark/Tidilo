"""Shared parts of the entity tagger: tag identity, model input, tokenizer trimming, encoding, and decoding."""

import json
import re
import unicodedata
from collections import Counter

from tokenizers import Tokenizer, models

BODY_CHARS = 400        # the app has up to 800 characters of body at save time; the subject is in the first 400
MAX_TOKENS = 510        # the encoder takes 512 with <s> and </s>
MAX_TAGS = 10           # EntityTagPolicy.MAX_ENTITIES
VOCAB_SIZE = 64_000
SPECIALS = ["<s>", "<pad>", "</s>", "<unk>"]
O, B, I = 0, 1, 2
JOIN = 0.2              # neighboring words at least this likely to be in a tag form one span
KEEP = 0.7              # a span is a tag when its words are this likely on average

# Mirrors EntityTagPolicy.isAutomaticNoise in the app.
_NOISE = """latest 最新 最強 まとめ 入門 おすすめ guide news tech technology app apps blog blogs article articles post posts
general misc other uncategorized ニュース ブログ 記事 その他 未分類 engineering software development softwaredevelopment
programming pattern patterns practice practices user users type types module modules documentation specification website
none null undefined nil n/a""".split()


def key(value):
    """Tag identity; same result as entitySkeletonKey for the text seen here."""
    folded = unicodedata.normalize("NFKC", value).casefold()
    return re.sub(r"[\s._-]", "", folded).replace("’", "'").lstrip("#")


_NOISE_KEYS = {key(word) for word in _NOISE}


def is_noise(tag):
    text = unicodedata.normalize("NFKC", tag.strip())
    return (not key(tag) or re.fullmatch(r"(19|20)\d{2}", key(tag)) is not None or key(tag) in _NOISE_KEYS
            or re.fullmatch(r"[a-z0-9_-]+:[a-z0-9_.-]+", tag) is not None
            or "://" in text or text.endswith("/") or text.count("/") >= 2 or len(tag) > 40)


def page_text(title, body):
    return title + "\n" + body[:BODY_CHARS] if body else title


def trim_tokenizer(source, corpus, size=VOCAB_SIZE):
    """Keeps special and single-character pieces plus the pieces [corpus] uses most. Returns (tokenizer, kept source ids)."""
    full = Tokenizer.from_file(str(source))
    vocab = json.loads(full.to_str())["model"]["vocab"]
    counts = Counter()
    for text in corpus:
        counts.update(piece.id for piece in full.model.tokenize(full.normalizer.normalize_str(text).replace(" ", "▁").replace("\n", "▁")))
    special = [full.token_to_id(token) for token in SPECIALS]
    single = [i for i, (piece, _) in enumerate(vocab) if len(piece.lstrip("▁")) <= 1 and i not in special and counts[i]]
    kept = special + single
    seen = set(kept)
    for i in [i for i, _ in counts.most_common()] + list(range(len(vocab))):
        if len(kept) >= size:
            break
        if i not in seen:
            seen.add(i)
            kept.append(i)
    trimmed = Tokenizer(models.Unigram([tuple(vocab[i]) for i in kept], unk_id=SPECIALS.index("<unk>")))
    trimmed.normalizer = full.normalizer
    return trimmed, kept


def encode(tokenizer, text, words):
    """Token ids with <s> and </s>, the first token of each word, and the words that fit.

    Each ICU word is tokenized on its own, so a tag always starts and ends at a token boundary.
    """
    ids, first, kept, previous = [], [], [], 0
    for start, end in words:
        begin = previous if not text[previous:start].strip() else start
        previous = end
        piece = tokenizer.normalizer.normalize_str(text[begin:end].replace("\n", " ")).replace(" ", "▁")
        tokens = [token.id for token in tokenizer.model.tokenize(piece)]
        if not tokens:
            continue
        if len(ids) + len(tokens) > MAX_TOKENS:
            break
        first.append(len(ids) + 1)
        ids += tokens
        kept.append((start, end))
    return [0] + ids + [2], first, kept


def label(text, words, tags):
    """BIO label per word: every occurrence of every tag, longer tags first."""
    keys = [key(text[a:b]) for a, b in words]
    labels = [O] * len(words)
    for tag in sorted({key(tag) for tag in tags if not is_noise(tag)}, key=len, reverse=True):
        for start in range(len(words)):
            if not keys[start] or labels[start]:
                continue
            joined = ""
            for end in range(start, min(start + 24, len(words))):
                joined += keys[end]
                if not tag.startswith(joined):
                    break
                if joined == tag:
                    if not any(labels[start:end + 1]):
                        labels[start:end + 1] = [B] + [I] * (end - start)
                    break
    return labels


def _same_katakana_run(text, left, right):
    """True when ICU split one katakana word, as it does with names it does not know (フェラー|リ)."""
    return left[1] == right[0] and all(re.match("[ァ-ヺー]", char) for char in (text[left[1] - 1], text[right[0]]))


def decode(text, words, probabilities, title_length):
    """Tags from per-word [P(O), P(B), P(I)]: title tags first, then by score; policy noise dropped; at most MAX_TAGS."""
    spans, current = [], None
    for index, (p_o, p_b, p_i) in enumerate(probabilities):
        if 1 - p_o < JOIN:
            current = None
        elif current is None or p_b > p_i:
            current = [index, index, [1 - p_o]]
            spans.append(current)
        else:
            current[1] = index
            current[2].append(1 - p_o)
    found = {}
    for start, end, scores in spans:
        score = sum(scores) / len(scores)
        if score < KEEP:
            continue
        while start > 0 and _same_katakana_run(text, words[start - 1], words[start]):
            start -= 1
        while end + 1 < len(words) and _same_katakana_run(text, words[end], words[end + 1]):
            end += 1
        while start < end and not key(text[slice(*words[end])]):
            end -= 1
        while start < end and not any(char.isalnum() for char in text[slice(*words[start])]):
            start += 1
        value = re.sub(r"\s+", " ", text[words[start][0]:words[end][1]]).strip()
        lone = len(value) == 1 and not value.isascii()  # one kana or kanji is a piece of a word
        if lone or is_noise(value) or not any(char.isalnum() for char in value):
            continue
        in_title = words[start][0] < title_length
        old = found.get(key(value))
        found[key(value)] = (old[0] if old else value, in_title or bool(old and old[1]), max(score, old[2] if old else 0))
    return [value for value, _, _ in sorted(found.values(), key=lambda item: (not item[1], -item[2]))[:MAX_TAGS]]
