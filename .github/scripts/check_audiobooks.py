"""Refuses an audiobook catalogue that lost a large part of a source: check_audiobooks.py <old> <new>.

Every source is read from another site (archive.org, podcast feeds, Ganjoor, YouTube), and a site that is down
or answers half leaves its books out without an error. The old catalogue then stays until the next
run. A source that really shrank is let through by starting the workflow by hand with "force".
"""
import json
import sys
from collections import Counter
from pathlib import Path

NAMES = {"ia": "archive.org", "rss": "podcast feeds", "list": "Ganjoor", "yt": "YouTube"}
SMALL = 10
SHARE = 0.6


def problems(old: dict, new: dict) -> list[str]:
    before = Counter(b.get("source") for b in old.get("books", []))
    after = Counter(b.get("source") for b in new.get("books", []))
    found = [
        f"{NAMES.get(source, source)}: {after[source]} books instead of {count}"
        for source, count in sorted(before.items(), key=str)
        if count >= SMALL and after[source] < count * SHARE
    ]
    ids = {b.get("id") for b in new.get("books", [])}
    empty = [s.get("id") for s in new.get("shelves", []) if not any(b in ids for b in s.get("books", []))]
    if empty:
        found.append("shelves with no book: " + ", ".join(map(str, empty)))
    if not new.get("shelves"):
        found.append("no shelves")
    return found


def main() -> int:
    old_path, new_path = map(Path, sys.argv[1:3])
    new = json.loads(new_path.read_text(encoding="utf-8"))
    old = json.loads(old_path.read_text(encoding="utf-8")) if old_path.exists() else {}
    found = problems(old, new)
    for text in found:
        print(f"::error title=Audiobooks::{text}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
