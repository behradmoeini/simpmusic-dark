"""Which recordings are real, known books: their fame, their cover and who reads them.

A recording found on the web says little about the book it reads: a playlist with a name looks the same as
a novel half the country has read. A bookshop knows the difference. This looks every book up where books
are sold, Persian ones in Taaghche's public list of books and English ones at Audible, and takes from there:

- that the book exists at all (its name, and its writer wherever one of the two sides names one),
- how many readers rated it, which is how well known it is,
- its cover, in the language the book is read in,
- the names of the people who read audiobooks, to recognise them in a recording's own words.

What a shop says about its own edition is not said about ours: a narrator is only taken from the recording's
own title and description. Nothing here names a book or a person; all of it comes from the shops, and is
remembered in data/audiobook_known.json so that each book is asked for once.
"""
import concurrent.futures as cf
import datetime
import functools
import gzip
import json
import math
import os
import re
import sys
import time
import urllib.parse
import urllib.request

import finds
import youtube_books as yt

DATA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "data")
MEMORY = os.path.join(DATA, "audiobook_known.json")
AGENT = {"User-Agent": "Mozilla/5.0 (compatible; ListenAudiobookCatalogue/1.0)", "Accept-Encoding": "gzip"}

SITEMAP = "https://taaghche.com/sitemap.xml"
BOOK = "https://get.taaghche.com/v2/book/"
# Roles in the shop's list of people behind a book.
WRITER, TRANSLATOR, NARRATOR = 1, 2, 4
# Editions of one name looked at: the print and the audio ones of a known book are few, a common word has many.
EDITIONS_ASKED = 6
# New editions asked for in one run, and old answers asked for again; the rest waits for the next run.
ASKED_A_RUN = int(os.environ.get("KNOWN_ASKED", "400"))
REFRESHED_A_RUN = 40
COVER_WIDTH = 600
# A recording this much shorter than the book read aloud is a summary of it.
SUMMARY = 0.3
SUMMARY_WORD = re.compile(r"خلاصه|معرفی کتاب|چکیده|نقد و بررسی|summary|review", re.I)
# Another recording of a book runs about as long: within this of the shop's audio edition, the two are one book.
SAME_LENGTH = (0.65, 1.5)
# Longer than this many times the book, a recording is a whole series or a channel's collected uploads.
TOO_LONG = 3
WRITER_WORD = re.compile(r"نویسنده|نویسندگان|نوشته|(?<!\S)اثر(?!\S)|به قلم")
EZAFE = re.compile(r"ه[\u200c ]?ی(?=\s|$)")
# A reader known by this many ratings of what they read is a voice people look for.
KNOWN_VOICE = 300
VOICES_EACH = 3
LETTERS_SOFT = str.maketrans("", "", "اویهءئآ")


def today():
    return datetime.date.today().isoformat()


def fetch(url, tries=3):
    for attempt in range(tries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=AGENT), timeout=40) as r:
                body = r.read()
                return gzip.decompress(body) if body[:2] == b"\x1f\x8b" else body
        except Exception:  # noqa: BLE001
            if attempt == tries - 1:
                raise
            time.sleep(2 * (attempt + 1))


def key(text):
    """One spelling of a name: no spaces, marks or the letters typed two ways."""
    return yt.key(EZAFE.sub("ه", (text or "").translate(str.maketrans("ةأإ", "هاا")))).lower()


def bones(name):
    """A name without the letters its spellings disagree on: داستایفسکی and داستایوفسکی are one writer."""
    return key(name).translate(LETTERS_SOFT)


def near(a, b):
    """Whether two short strings differ by one letter at most."""
    if a == b:
        return True
    if abs(len(a) - len(b)) > 1 or min(len(a), len(b)) < 4:
        return False
    if len(a) > len(b):
        a, b = b, a
    for i in range(len(b)):
        if a == b[:i] + b[i + 1:] or (len(a) == len(b) and a[:i] + a[i + 1:] == b[:i] + b[i + 1:]):
            return True
    return False


def names_person(text, person):
    """Whether [text] names [person]: the family name, or the whole name when that is short."""
    parts = [p for p in re.split(r"\s+", yt.fold(person).strip()) if p]
    if not parts:
        return False
    family = bones(parts[-1])
    said, as_written = said_words(text or "")
    if len(family) >= 3 and (family in said or any(near(family, w) for w in said)):
        return True
    # کوئیلو is two letters once the ones spelled both ways are gone: such a name has to be there as it is.
    if len(family) < 3 and len(key(parts[-1])) >= 3 and key(parts[-1]) in as_written:
        return True
    whole = bones(person)
    return len(whole) >= 5 and whole in "".join(said)


@functools.lru_cache(maxsize=4096)
def said_words(text):
    """The words of [text], once: (each without the letters spellings disagree on, the set of them as written)."""
    words = list(dict.fromkeys(w for w in re.split(r"[^\w]+", yt.fold(text)) if w))
    return tuple(dict.fromkeys(bones(w) for w in words)), frozenset(key(w) for w in words)


def says_name(text, person):
    """Whether [text] holds the full name of [person], first and family, as a reader's name must be found."""
    name = full_name(person)
    return bool(name) and name in key(text)


def full_name(person):
    """[person] as searched for in a text: both names run together, or "" for a name too short to be told apart."""
    parts = [key(p) for p in yt.fold(person).split() if p]
    return "".join(parts) if len(parts) >= 2 and len("".join(parts)) >= 7 else ""


def forget(book):
    """Takes back what an earlier run gave [book], so that a match is made anew and a wrong one does not confirm itself."""
    book.pop("known", None)
    book.pop("known_as", None)
    if "own_title" in book:
        book["title"] = book.pop("own_title")
    if "own_cover" in book:
        book["cover"] = book.pop("own_cover")
    if book.pop("author_known", None):
        book["author"] = ""


# ---- Persian: the shop's public list of books ---------------------------------------------------


def persian_names():
    """{name: [(id, audio?)]} from the shop's sitemaps: every book it has, by the name in its address."""
    out = {}
    index = fetch(SITEMAP).decode("utf-8", "replace")
    for part in re.findall(r"<loc>([^<]*/sitemap/books\d+\.xml)</loc>", index):
        page = fetch(part).decode("utf-8", "replace")
        for kind, number, slug in re.findall(r"<loc>https://taaghche\.com/(book|audiobook)/(\d+)/([^<]*)</loc>", page):
            name = key(urllib.parse.unquote(slug).replace("-", " "))
            if len(name) >= 2:
                out.setdefault(name, []).append((number, kind == "audiobook"))
        time.sleep(0.3)
    return out


def persian_edition(number):
    """What the shop says about one edition, as it is remembered."""
    b = json.loads(fetch(BOOK + number)).get("book") or {}
    people = b.get("authors") or []

    def named(role):
        return [re.sub(r"\s+", " ", f"{p.get('firstName') or ''} {p.get('lastName') or ''}").strip() for p in people if p.get("type") == role]

    return {
        "title": (b.get("title") or "").strip(), "writers": named(WRITER), "readers": named(NARRATOR),
        "votes": int(b.get("rateCounts") or sum(r.get("count", 0) for r in b.get("rates") or [])),
        "cover": b.get("coverUri") or "", "audio": b.get("type") == "Audio", "seconds": int(b.get("sumDurationSeconds") or 0), "seen": today(),
    }


TITLE_TAIL = re.compile(r"\s+(?:نوشته|اثر|نویسنده|به قلم|ترجمه|با صدای|با ترجمه)(?:\s?‌?ی)?(?:\s.*)?$")
TITLE_HEAD = re.compile(r"^(?:کتاب صوتی|کتاب گویای?|رمان صوتی|داستان صوتی|نمایشنامه صوتی|نمایش صوتی|رمان|کتاب)\s+")
TITLE_NUMBER = re.compile(r"\s*(?:[·\-–—]\s*)?(?:جلد|قسمت|بخش|فصل|دفتر|کتاب)?\s*(?:\d+|اول|دوم|سوم|چهارم|پنجم)$")


def volume(title):
    """The number a title ends in, for one volume of a book in several; None for a book in one."""
    found = re.search(r"(\d+)\s*$", yt.fold(title or ""))
    return int(found.group(1)) if found else None


def title_names(book):
    """[(name, whole?)]: the names a book may stand under in the shop.

    Whole names first: as it is, without its subtitle, its writer or a volume number. Then the name without its
    last words, for a title that ends in its writer ("مالون می میرد ساموئل بکت"); such a cut name is only half a
    match, and the words cut off have to be the writer.
    """
    title = yt.fold(book.get("title") or "")
    out = [title, finds.core(title)]
    plain = TITLE_HEAD.sub("", TITLE_TAIL.sub("", finds.core(title))).strip()
    out.append(plain)
    writer = book.get("author") or ""
    if writer:
        out.append(yt.without_writer(plain, [writer]))
    out.append(TITLE_NUMBER.sub("", plain).strip())
    whole = [k for k in dict.fromkeys(key(t) for t in out) if len(k) >= 3]
    words = plain.split()
    cut = [" ".join(words[:-n]) for n in (1, 2, 3) if len(words) - n >= 2]
    return [(k, True) for k in whole] + [(k, False) for k in dict.fromkeys(key(t) for t in cut) if len(k) >= 6 and k not in whole]


def persian_match(book, editions, whole=True):
    """The editions among [editions] that are [book]: (editions, writer to give the book, or "").

    The name is the same already ([whole]), or the same but for its last words. A writer has to agree wherever
    the recording names one; where it names none, its own words are searched for the shop's writer. A name that
    only one writer used is taken without one when it is long, or when the recording runs as long as the book.
    """
    title = book.get("title") or ""
    # A recording off the web is described by its own title; elsewhere the description is the publisher's text about the book.
    own = " ".join((title, book.get("description") or "")) if book.get("source") == "yt" else title
    if SUMMARY_WORD.search(own):
        return [], ""
    said = " ".join((title, book.get("description") or "", book.get("author") or ""))
    with_writer = [e for e in editions if e["writers"]]
    agreeing = [e for e in with_writer if any(names_person(said, w) for w in e["writers"])]
    seconds = book.get("seconds") or 0
    lengths = [e["seconds"] for e in with_writer if e["audio"] and e["seconds"]]
    if not agreeing and whole and not book.get("author") and not WRITER_WORD.search(own):
        writers = {bones(e["writers"][0].split()[-1]) for e in with_writer}
        name = key(TITLE_HEAD.sub("", yt.fold(title)))
        long_name = len(name) >= 9 and len(title.split()) >= 2
        as_long = seconds and any(SAME_LENGTH[0] * length <= seconds <= SAME_LENGTH[1] * length for length in lengths)
        if len(writers) == 1 and (long_name or as_long):
            agreeing = with_writer
    if not agreeing:
        return [], ""
    length = max((e["seconds"] for e in agreeing if e["audio"]), default=0)
    if length and seconds and not SUMMARY * length <= seconds <= TOO_LONG * length:
        return [], ""
    best = max(agreeing, key=lambda e: e["votes"])
    return agreeing, best["writers"][0]


def persian_cover(editions):
    """The cover of the book as printed, from its best-known edition; the audio edition's when it was never printed."""
    printed = [e for e in editions if not e["audio"] and e["cover"]]
    pool = printed or [e for e in editions if e["cover"]]
    if not pool:
        return ""
    return max(pool, key=lambda e: e["votes"])["cover"] + f"?w={COVER_WIDTH}"


def know_persian(books, memory, names=None):
    """Marks the Persian [books] the shop has: "known" (ratings), the cover, and the writer where none was named."""
    seen = memory.setdefault("fa", {})
    for b in books:
        forget(b)
    listed = names is None
    try:
        names = persian_names() if names is None else names
    except Exception as e:  # noqa: BLE001
        print("known: no list of Persian books today:", e, file=sys.stderr)
        names, listed = {}, False
    # What was asked before answers by its name even on a day the list cannot be read.
    for number, e in seen.items():
        # Under the name it was found by: the shop's title can carry a subtitle its address does not.
        name = e.get("name") or key(e["title"])
        if not name:
            continue
        ids = names.setdefault(name, [])
        if all(number != i for i, _ in ids):
            ids.append((number, e["audio"]))
    wanted = {}
    for b in books:
        wanted[b["id"]] = [(name, whole) for name, whole in title_names(b) if name in names]
    asked, under = [], {}
    for name in dict.fromkeys(name for found in wanted.values() for name, _ in found):
        ids = names[name]
        # Half from each kind, so that both the book and its audio edition are among them; what is remembered counts,
        # and the rest is taken in an order that does not change with the list's.
        for audio in (True, False):
            have = sum(1 for i, kind in ids if kind == audio and i in seen)
            more = sorted((i for i, kind in ids if kind == audio and i not in seen), key=int)[: max(0, EDITIONS_ASKED // 2 - have)]
            asked += [i for i in more if i not in under]
            under.update((i, name) for i in more if i not in under)
    old = sorted(seen, key=lambda i: seen[i]["seen"])[:REFRESHED_A_RUN] if listed and names else []
    todo = asked[:ASKED_A_RUN] + old

    def ask(number):
        try:
            return number, persian_edition(number)
        except Exception as e:  # noqa: BLE001
            return number, e

    failed = 0
    with cf.ThreadPoolExecutor(3) as pool:
        for number, answer in pool.map(ask, todo):
            if isinstance(answer, Exception):
                failed += 1
            else:
                # Also an edition the shop no longer shows: remembered, it is not asked for every week.
                seen[number] = dict(answer, name=under.get(number) or seen.get(number, {}).get("name", ""))
    matched = 0
    for b in books:
        agreeing, writer = [], ""
        for name, whole in wanted[b["id"]]:
            editions = [seen[i] for i, _ in names[name] if i in seen]
            agreeing, writer = persian_match(b, editions, whole) if editions else ([], "")
            if agreeing:
                break
        if not agreeing:
            continue
        matched += 1
        b["known"] = sum(e["votes"] for e in agreeing)
        b["known_as"] = "fa:" + name
        # The book's own name, where the recording's had its writer or the uploader's words in it. A volume keeps its number.
        named = max(agreeing, key=lambda e: e["votes"])["title"].strip()
        if volume(b["title"]) is None and key(named) == name and key(b["title"]) != name:
            b["own_title"], b["title"] = b["title"], named
        cover = persian_cover(agreeing)
        if cover:
            b["own_cover"], b["cover"] = b.get("cover", ""), cover
        if writer and not b.get("author"):
            b["author"], b["author_known"] = writer, True
    print(f"known: {matched} of {len(books)} Persian books; asked {len(todo)}, {failed} failed, {max(0, len(asked) - ASKED_A_RUN)} wait", file=sys.stderr)
    return matched


# ---- English: Audible ----------------------------------------------------------------------------


def know_english(books, memory, shop_titles=()):
    """Marks the English [books] Audible sells: "known" (ratings), and for a recording off the web its cover."""
    seen = memory.setdefault("en", {})
    for b in books:
        forget(b)
    for t in shop_titles:
        if t.get("lang") == "en" and t.get("ratings") and t.get("cover"):
            seen.setdefault(finds.title_key(t), {"ratings": t["ratings"], "cover": t["cover"], "seconds": t.get("seconds", 0), "seen": today()})
    asked = failed = 0
    for b in books:
        if not b.get("author") or len(key(finds.core(b["title"]))) < 2:
            continue
        name = finds.title_key(b)
        if name not in seen and asked < ASKED_A_RUN and failed < 5:
            query = {"num_results": 10, "title": finds.core(b["title"]), "author": b["author"].split(",")[0], "response_groups": finds.AUDIBLE_SAYS}
            try:
                rows = [r for r in map(finds.audible_row, finds.get(finds.AUDIBLE + "products?" + urllib.parse.urlencode(query)).get("products", [])) if r]
            except Exception as e:  # noqa: BLE001
                print(f"known, {b['title']}: {e}", file=sys.stderr)
                failed += 1
                continue
            asked += 1
            same = [r for r in rows if finds.title_key(r) == name]
            best = max(same, key=lambda r: r["ratings"]) if same else {}
            seen[name] = {"ratings": best.get("ratings", 0), "cover": best.get("cover", ""), "seconds": best.get("seconds", 0), "seen": today()}
            time.sleep(0.4)
    matched = 0
    for b in books:
        found = seen.get(finds.title_key(b)) if b.get("author") else None
        if not found or not found.get("cover"):
            continue
        matched += 1
        b["known"] = found["ratings"]
        b["known_as"] = finds.title_key(b)
        # A reading by volunteers keeps the cover it was published with; one off the web has only a video still.
        if b.get("source") == "yt" and finds.right_length(found, b.get("seconds", 0)):
            b["own_cover"], b["cover"] = b.get("cover", ""), found["cover"]
    print(f"known: {matched} of {len(books)} English books; asked {asked}, {failed} failed", file=sys.stderr)
    return matched


# ---- who reads ------------------------------------------------------------------------------------


def voices(memory):
    """{reader: ratings of everything they read} for the people who read audiobooks, from the shop's audio editions."""
    out = {}
    for e in memory.get("fa", {}).values():
        if e["audio"]:
            for reader in e["readers"]:
                if len(reader.split()) >= 2:
                    out[reader] = out.get(reader, 0) + e["votes"]
    return out


def name_readers(books, memory):
    """Gives a Persian recording its reader when its own title or description names one of the known [voices].

    Returns {reader: ratings} of the readers found. A reader the catalogue already names is kept, and counted
    when the shops know them too.
    """
    known = voices(memory)
    # The longest name first: of two readers where one's name holds the other's, the whole one is meant.
    by_length = sorted(((full_name(n), n) for n in known if full_name(n)), key=lambda pair: -len(pair[0]))
    found = {}
    for b in books:
        if b.get("lang") != "fa":
            continue
        own = b.get("narrator") or ""
        said = key(" ".join((own, b.get("own_title") or "", b.get("description") or "")))
        reader = next((n for name, n in by_length if name in said and not names_person(n, b.get("author") or "\0")), "")
        if not reader:
            continue
        if not own or says_name(own, reader):
            b["narrator"] = reader
            found[reader] = known[reader]
    return found


# ---- order ----------------------------------------------------------------------------------------


def heard(book):
    return max(book.get("views", 0) or 0, book.get("downloads", 0) or 0)


def weight(book):
    """How much a book belongs at the front of a row: how well known it is, and how much this recording is heard."""
    return 2 * math.log10(1 + (book.get("known") or 0)) + math.log10(1 + heard(book))


def received(book, now=None):
    """How well a new recording was received: listens for each day it has been out, lifted by a known book."""
    now = now or datetime.date.today()
    try:
        days = max(3, (now - datetime.date.fromisoformat(book.get("released") or "")).days)
    except ValueError:
        return 0.0
    return math.log10(1 + heard(book) / days) + 0.5 * math.log10(1 + (book.get("known") or 0))


def front(books):
    """[books] in the order of a row: the known ones by [weight], then the rest by how much they are heard."""
    return sorted(books, key=lambda b: (not b.get("known"), -weight(b)))


def one_each(books):
    """[books] with one recording of each known book: the first in the order given, and of volumes the lowest."""
    kept, place = [], {}
    for b in books:
        name = b.get("known_as")
        if name is None:
            kept.append(b)
        elif name not in place:
            place[name] = len(kept)
            kept.append(b)
        else:
            mine, theirs = volume(b["title"]), volume(kept[place[name]]["title"])
            if mine is not None and theirs is not None and mine < theirs:
                kept[place[name]] = b
    return kept


def voice_row(books, readers, size):
    """Books read by the best-known voices, a few from each in turn, the best-known voice first."""
    by_reader = {}
    for b in one_each(front(books)):
        if readers.get(b.get("narrator") or "", 0) >= KNOWN_VOICE:
            by_reader.setdefault(b["narrator"], []).append(b)
    order = sorted(by_reader, key=lambda r: -readers[r])
    out = []
    for turn in range(VOICES_EACH):
        out += [by_reader[r][turn]["id"] for r in order if len(by_reader[r]) > turn]
    return out[:size]


def remembered():
    try:
        with open(MEMORY, encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        return {"fa": {}, "en": {}}


def remember(memory):
    with open(MEMORY, "w", encoding="utf-8") as f:
        json.dump(memory, f, ensure_ascii=False, indent=0, sort_keys=True)


if __name__ == "__main__":
    # Asks the shops about the published catalogue and says what it found: python known.py [books to show]
    with open(os.path.join(DATA, "audiobooks.json"), encoding="utf-8") as f:
        catalogue = json.load(f)["books"]
    memory = remembered()
    persian = [b for b in catalogue if b["lang"] == "fa" and b["source"] != "list"]
    english = [b for b in catalogue if b["lang"] == "en"]
    know_persian(persian, memory)
    remember(memory)
    know_english(english, memory, finds.remembered()["titles"])
    remember(memory)
    readers = name_readers(persian, memory)
    print(f"readers named: {len(readers)}; with a reader: {sum(1 for b in persian if b.get('narrator'))}")
    for b in front([b for b in persian if b.get("known")])[: int(sys.argv[1]) if len(sys.argv) > 1 else 30]:
        print(f"{b['known']:>6} {heard(b):>9} {b['title'][:40]} | {b.get('author', '')[:25]} | {b.get('narrator', '')[:20]}")
