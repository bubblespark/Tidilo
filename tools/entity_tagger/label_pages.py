"""Tags the train and dev pages with an openly licensed LLM served by llama.cpp. Can be stopped and run again.

Usage: llama-server -m gemma-4-E4B_q4_0-it.gguf --port 8091 -c 12288 -np 6 --jinja --swa-full
       python label_pages.py WORK_DIR [--split gold]
Writes WORK_DIR/labels.jsonl. With --split gold it tags the gold pages into WORK_DIR/teacher.jsonl, to score the teacher itself.
"""

import argparse
import json
import re
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from common import BODY_CHARS
from evaluate import load_gold

RULES = """You tag saved web pages so that the reader can find them again by topic.
List the specific names that the page is about: products, tools, technologies, companies, organizations, people, places, creative works, events, laws, species, dishes, medical conditions, and well-defined topics.

Rules:
- Copy each tag exactly as it is written in the title or text. Never translate, shorten, join, or invent.
- Use the full name (Jetpack Compose, not Jetpack; 無印良品, not 無印). Leave out version numbers, honorifics (さん, 氏, 先生), and brackets around it.
- Main subjects first. Add a secondary name only if the page really tells something about it. 1 to 6 tags; fewer is better than weak ones.
- Never tag generic words (guide, summary, features, 方法, まとめ, 記事, お知らせ), dates, numbers, or the name of the site that publishes the page.
- If the page is about nothing specific, answer NONE.

Answer with the tags only, separated by " | ".

Example
Title: Raspberry Pi 5でHome Assistantを動かしてSwitchBotを連携する方法
Text: こんにちは、管理人です。今回はRaspberry Pi 5にHome Assistantを入れて、SwitchBotの温湿度計をつなぎます。
Tags: Raspberry Pi 5 | Home Assistant | SwitchBot

Example
Title: Why We Moved Our Checkout Service from Kafka to NATS
Text: Last spring our team at Acme had a problem. The Kafka cluster behind the checkout service was hard to operate.
Tags: Kafka | NATS

Example
Title: 今週のお知らせとご挨拶
Text: いつもご覧いただきありがとうございます。今週は更新をお休みします。
Tags: NONE

Example
Title: 京都・嵐山の紅葉を楽しむ一日コース
Text: 渡月橋から天龍寺へ歩き、昼は湯豆腐をいただきました。人が多いので朝早く行くのがおすすめです。
Tags: 嵐山 | 紅葉 | 渡月橋 | 天龍寺 | 京都

Now tag this page.
"""


def ask(server, page):
    prompt = f"{RULES}Title: {page['title']}\nText: {page['body'][:BODY_CHARS]}\nTags:"
    request = {"messages": [{"role": "user", "content": prompt}], "temperature": 0, "max_tokens": 90, "cache_prompt": True,
               "chat_template_kwargs": {"enable_thinking": False}}
    call = urllib.request.Request(f"{server}/v1/chat/completions", json.dumps(request).encode(), {"Content-Type": "application/json"})
    answer = json.load(urllib.request.urlopen(call, timeout=600))["choices"][0]["message"]["content"]
    line = re.sub(r"^Tags:\s*", "", answer.strip().split("\n")[0])
    return {"n": page["n"], "tags": [] if line.upper().startswith("NONE") else [t.strip() for t in line.split("|") if t.strip()]}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("work", type=Path)
    parser.add_argument("--split", choices=("train", "gold"), default="train")
    parser.add_argument("--server", default="http://127.0.0.1:8091")
    parser.add_argument("--workers", type=int, default=6)
    args = parser.parse_args()
    pages = json.loads((args.work / "pages.json").read_text(encoding="utf-8"))
    if args.split == "gold":
        gold, output = load_gold(), args.work / "teacher.jsonl"
        pages = [p for p in pages if p["n"] in gold]
    else:
        output = args.work / "labels.jsonl"
        pages = [p for p in pages if p["split"] != "test"]
    done = {json.loads(line)["n"] for line in open(output, encoding="utf-8")} if output.exists() else set()
    with open(output, "a", encoding="utf-8") as file, ThreadPoolExecutor(args.workers) as pool:
        for row in pool.map(lambda p: ask(args.server, p), [p for p in pages if p["n"] not in done]):
            file.write(json.dumps(row, ensure_ascii=False) + "\n")
            file.flush()


if __name__ == "__main__":
    main()
