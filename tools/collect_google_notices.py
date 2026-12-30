"""Collect the third-party notices inside Google's libraries, each different text once.

Run it after updating ML Kit, from the repository root:

    ./gradlew -q :app:dependencies --configuration releaseRuntimeClasspath | python tools/collect_google_notices.py
"""

import json
import os
from pathlib import Path
import re
import sys
import zipfile

TARGET = Path(__file__).resolve().parents[1] / "app/src/main/assets/licenses/google-notices.txt"
MODULE = re.compile(r"--- (com\.google\.[\w.]+):([\w.-]+):(?:\S+ -> )?([\w.-]+)")


def main() -> int:
    cache = Path(os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle") / "caches/modules-2/files-2.1"
    modules = sorted(set(MODULE.findall(sys.stdin.read())))
    names_of: dict[str, set[str]] = {}
    missing = []
    for group, artifact, version in modules:
        archives = list((cache / group / artifact / version).glob(f"*/{artifact}-{version}.[aj]ar"))
        if not archives:
            missing.append(f"{group}:{artifact}:{version}")
        for archive in archives:
            with zipfile.ZipFile(archive) as library:
                for index in (name for name in library.namelist() if name.endswith("third_party_licenses.json")):
                    texts = library.read(index.removesuffix("json") + "txt")
                    for name, part in json.loads(library.read(index)).items():
                        text = texts[part["start"]:part["start"] + part["length"]].decode("utf-8")
                        names_of.setdefault(text.replace("\r\n", "\n").strip("\n"), set()).add(name)
    if missing:
        print("Not downloaded, build the app first: " + ", ".join(missing), file=sys.stderr)
        return 1
    if not names_of:
        print("No notices found. Is the output of the dependencies task piped in?", file=sys.stderr)
        return 1
    parts = sorted((", ".join(sorted(names)), text) for text, names in names_of.items())
    TARGET.write_text("\n\n\n".join(f"{names}\n\n{text}" for names, text in parts) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(parts)} texts from {len(modules)} modules")
    return 0


if __name__ == "__main__":
    sys.exit(main())
