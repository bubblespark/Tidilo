"""Collects Japanese and English web pages from public datasets and splits them into train, dev, and test.

Usage: python collect_pages.py WORK_DIR
Writes WORK_DIR/pages.json and WORK_DIR/vocabulary.txt. The page texts belong to their authors: keep them out of the repository.
"""

import argparse
import html
import json
import random
import re
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path
from urllib.parse import urlsplit

import pyarrow.parquet as pq
from huggingface_hub import HfApi, HfFileSystem
from lxml import html as lxml_html

from common import page_text

REVISIONS = {
    "OmniAICreator/Qiita-1.07M": "c57aa5eb9b28e4734051e913a8a6c68b8a968618",
    "stanford-oval/ccnews": "d733e654c9a506df519e1a166a86c118c7657ce4",
    "epfml/FineWeb2-HQ": "c0c06e94fd3a44ae9e802b2b0fc533817601eb5e",
    "HuggingFaceFW/fineweb": "9bb295ddab0e05d785b879661af7260fed5140fc",
    "open-index/hacker-news": "c54ced5973b95d80cd934b8921f44ec8d87c3cd1",
}
NOISY_TITLE = re.compile(r"^(search|home|menu|出典|閲覧|実施日|日時|場所|投稿|文[:：]|by |written by|posted|page|free |this |in this|here|you |we |i )"
                         r"|^\W|\d{4}[./年-]\d{1,2}[./月-]\d{1,2}|詳細はこちら|Q[&＆]A一覧|copyright|cookie|javascript", re.I)
ADULT = re.compile(r"porn|xxx|sex|escort|casino|エロ|風俗|セフレ|出会い系|アダルト|カジノ|viagra|バイアグラ", re.I)
# Hosts whose pages people tend to bookmark: blogs, IT, games, food, travel, culture.
BOOKMARKED = re.compile(r"hatena|note\.(com|mu)|itmedia|impress|gigazine|natalie|famitsu|gamer|kakaku|cookpad|jalan|4travel|ascii|mynavi|cnet"
                        r"|techcrunch|wired|lifehacker|publickey|zenn|github|wikipedia|dengeki|ameblo|livedoor|fc2|seesaa|recipe|tabi|travel"
                        r"|cinema|eiga|anime|music|book|tech|blog|game|news|magazine|mag\.|cafe|gourmet|camera|car|bike|art", re.I)
# (language, genre): pages for (test, dev, train)
PLAN = {("ja", "qiita"): (30, 15, 340), ("ja", "like"): (55, 20, 520), ("ja", "web"): (35, 15, 340),
        ("en", "hn"): (35, 15, 200), ("en", "news"): (35, 15, 260), ("en", "web"): (50, 20, 340)}
HOST_LIMIT = {"web": 3, "news": 8, "like": 8}

files = HfFileSystem()


def parquet(dataset, path):
    return pq.ParquetFile(files.open(f"datasets/{dataset}@{REVISIONS[dataset]}/{path}", block_size=2 ** 22), pre_buffer=False)


def names(dataset, prefix):
    return sorted(n for n in HfApi().list_repo_files(dataset, repo_type="dataset", revision=REVISIONS[dataset]) if n.startswith(prefix))


def page(lang, source, id, url, title, body):
    title, body = (re.sub(r"\s+", " ", text or "").strip() for text in (title, body))
    return {"lang": lang, "source": source, "id": id, "url": url, "title": title, "body": body[:800]} if 6 <= len(title) <= 140 else None


def qiita(draw):
    for number in (28, 44, 51):
        file = parquet("OmniAICreator/Qiita-1.07M", f"data/train-000{number}-of-00052.parquet")
        groups = draw.sample(range(file.num_row_groups), 2)
        for r in file.read_row_groups(groups, columns=["id", "url", "title", "rendered_body", "stocks_count"]).to_pylist():
            if (r["stocks_count"] or 0) >= 3 and r["rendered_body"]:
                yield page("ja", "qiita", r["id"], r["url"], r["title"], lxml_html.fromstring(r["rendered_body"]).text_content())


def ccnews(draw):
    """The first file fills the English quota; all three are read because Japanese news is rare."""
    found, hosts, wanted = Counter(), Counter(), 2600
    for file in ("2024_0010", "2024_0025", "2023_0020"):
        columns = ["requested_url", "plain_text", "title", "language", "publisher"]
        for batch in parquet("stanford-oval/ccnews", f"{file}.parquet").iter_batches(batch_size=20000, columns=columns):
            for r in batch.to_pylist():
                lang = r["language"]
                if lang not in ("ja", "en") or found[lang] >= wanted or not r["plain_text"] or len(r["plain_text"]) < 200:
                    continue
                hosts[lang, r["publisher"]] += 1
                if hosts[lang, r["publisher"]] <= 12:
                    found[lang] += 1
                    yield page(lang, "ccnews", r["requested_url"], r["requested_url"], r["title"], r["plain_text"])


def fineweb(lang, source, dataset, chosen, groups_per_file, longest_title, draw):
    """These datasets have no title field; a short first line that is not a sentence stands in for it."""
    for path in chosen:
        file = parquet(dataset, path)
        groups = draw.sample(range(file.num_row_groups), min(groups_per_file, file.num_row_groups))
        for r in file.read_row_groups(groups, columns=["id", "url", "text"]).to_pylist():
            title, _, body = r["text"].strip().partition("\n")
            if len(body) >= 200 and len(title) <= longest_title and not title.rstrip().endswith(("。", ".", "、", ",")):
                yield page(lang, source, r["id"], r["url"], title, body)


def webja(draw):
    chosen = names("epfml/FineWeb2-HQ", "jpn_Jpan/")[-60::12]
    return fineweb("ja", "webja", "epfml/FineWeb2-HQ", chosen, 8, 70, draw)


def weben(draw):
    chosen = draw.sample(names("HuggingFaceFW/fineweb", "data/CC-MAIN-2025"), 4)
    return fineweb("en", "weben", "HuggingFaceFW/fineweb", chosen, 3, 120, draw)


def hn(draw):
    for month in ("2024/2024-09", "2025/2025-03"):
        for r in parquet("open-index/hacker-news", f"data/{month}.parquet").read(columns=["id", "url", "title", "score"]).to_pylist():
            if r["title"] and r["url"] and r["score"] >= 30:
                yield page("en", "hn", str(r["id"]), r["url"], re.sub(r"\s*\[(pdf|video)\]", "", html.unescape(r["title"])), "")


def usable(p):
    title, body = p["title"], p["body"]
    if NOISY_TITLE.search(title) or ADULT.search(title + body[:300]):
        return False
    if p["lang"] == "ja":
        if len(title) < 12 or not re.search(r"[ぁ-んァ-ン一-龥]", title):
            return False
    elif len(title) < 22 or len(title.split()) < 4 or sum(c.isascii() for c in title) / len(title) < .9:
        return False
    return p["source"] == "hn" or len(body) >= 250


def host(p):
    return urlsplit(p["url"]).hostname or ""


def split(raw):
    draw, pools, seen = random.Random(20261222), defaultdict(list), set()
    for p in raw:
        title = unicodedata.normalize("NFKC", p["title"]).casefold()
        if title not in seen and usable(p):
            seen.add(title)
            pools[p["lang"], {"ccnews": "news", "webja": "web", "weben": "web"}.get(p["source"], p["source"])].append(p)
    japanese = pools["ja", "web"] + pools["ja", "news"]
    pools["ja", "like"] = [p for p in japanese if BOOKMARKED.search(host(p))]
    pools["ja", "web"] = [p for p in pools["ja", "web"] if not BOOKMARKED.search(host(p))]
    pages = []
    for (lang, genre), sizes in PLAN.items():
        pool, hosts, picked = pools[lang, genre], Counter(), []
        draw.shuffle(pool)
        for p in pool:
            if hosts[host(p)] >= HOST_LIMIT.get(genre, len(pool)):
                continue
            hosts[host(p)] += 1
            picked.append(p)
            if len(picked) == sum(sizes):
                break
        for i, p in enumerate(picked):
            name = "test" if i < sizes[0] else "dev" if i < sizes[0] + sizes[1] else "train"
            pages.append({**p, "genre": genre, "split": name, "n": len(pages), "text": page_text(p["title"], p["body"])})
    return pages


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("work", type=Path)
    work = parser.parse_args().work
    work.mkdir(parents=True, exist_ok=True)
    raw = []
    for source in (qiita, ccnews, webja, weben, hn):
        found = [p for p in source(random.Random(11)) if p]
        print(source.__name__, len(found), flush=True)
        raw += found
    pages = split(raw)
    (work / "pages.json").write_text(json.dumps(pages, ensure_ascii=False), encoding="utf-8")
    held_out = {p["title"] for p in pages if p["split"] != "train"}
    corpus = [page_text(p["title"], p["body"]).replace("\n", " ") for p in raw if p["title"] not in held_out]
    (work / "vocabulary.txt").write_text("\n".join(corpus), encoding="utf-8")
    print(Counter((p["lang"], p["split"]) for p in pages))


if __name__ == "__main__":
    main()
