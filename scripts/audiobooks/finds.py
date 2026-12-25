"""The weekly search for audiobooks on YouTube, in Persian and English, and its memory.

What a run learns is kept in data/audiobook_finds.json, so no run starts from nothing:
  * channels: whose uploads turned out to be audiobooks. Their videos and playlists are read again,
    in turns, so a new book of theirs is found without a search;
  * titles: books that are popular or new on Spotify, Audible (Amazon's audiobooks) and Apple Books. Their
    sound is locked there; each title is looked for on YouTube once in a while until it is found.
Nothing is ever taken out of the memory. Books are taken on what their title says and on their length.

YouTube translates titles: a search in Persian names an English audiobook in Persian, whatever language
the page is asked in. So a new book is read again from the title its uploader gave it (own_title).
"""
import datetime
import itertools
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

import spotify_names
import youtube_books as yt

DATA = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "data")
MEMORY = os.path.join(DATA, "audiobook_finds.json")
AGENT = {"User-Agent": "ListenAudiobookCatalogue/1.0"}

# Search filters of YouTube's own page.
CHANNELS = "EgIQAg=="
LONG = "EgQQARgC"  # videos over 20 minutes
LONG_POPULAR = "CAMSBBABGAI="
LONG_NEWEST = "CAISBBABGAI="
TAB_VIDEOS = "EgZ2aWRlb3PyBgQKAjoA"
TAB_PLAYLISTS = "EglwbGF5bGlzdHPyBgQKAkIA"

SEARCHES = {
    "fa": ["کتاب صوتی", "کتاب صوتی کامل", "رمان صوتی کامل", "کتاب گویا", "persian audiobook"],
    "en": ["full audiobook", "audiobook unabridged", "full audiobook fiction", "full audiobook nonfiction", "classic audiobook full length"],
}
STORE_WORDS = {"fa": ["کتاب صوتی", "رمان صوتی", "کتاب گویا"], "en": ["audiobook", "bestseller audiobook", "new audiobook"]}

MIN_BOOK = 60 * 60
LONG_VIDEO = 60 * 60
# Per run. What is over its share waits for the next one.
CHANNELS_READ = 60
CHANNEL_PAGES = 6
TITLES_TRIED = {"fa": 80, "en": 260}
PARTS_READ = 200
CHANNEL_NEEDS = 2

NOT_ENGLISH_BOOK = re.compile(
    r"\b(?:summary|summari[sz]ed|review|reviews|trailer|preview|sample|excerpt|teaser|recap|podcast|playlist|music|ambience|asmr|reaction|interview|"
    r"part|pt|chapters?|episode|ep|vol|volume|book ?club|top \d+|best audiobooks?|free audiobooks|how to|learn english|english learning|"
    r"audiobooks|collection|compilation|minutes|hindi|urdu|tamil|telugu|bangla|spanish|espa[nñ]ol|french|german|arabic|indonesia|tagalog|"
    r"tts|ai voice|ai narrat\w+|libro|audiolibro|h[oö]rbuch|livre)\b", re.I)
# A Portuguese, Spanish, Italian or French upload whose title still says "audiobook": the ç/ã/õ/ñ
# English never uses, and a few foreign words for part / complete / chapter / book. This is what let
# a Portuguese "Sapiens ... (Audiobook PARTE 01)" through — the word "Audiobook" satisfied the mark.
NOT_ENGLISH_SCRIPT = re.compile(
    r"[ãõñç]|\b(?:parte|completo|completa|capitulo|cap[ií]tulo|audiolivro|livro|portugu[eêé]s|uma|una|hist[oó]ria)\b", re.I)
ENGLISH_MARK = re.compile(r"\baudio ?-?book\b", re.I)
ENGLISH_NOISE = re.compile(
    r"\b(?:full length|full|complete|entire|whole|unabridged|audio ?-?book|free|hd|hq|4k|best ?seller|bestselling|new york times|novel by|novel|classic|"
    r"with text|with subtitles|subtitles|captions|black screen|dark screen|read ?along|read aloud|human voice|remastered|by request|20[12]\d|"
    r"the )?(?:audio ?-?book|audiobook)\b|\b(?:full length|full|complete|unabridged|free|black screen|dark screen|with text|with subtitles|remastered)\b", re.I)
ENGLISH_BY = re.compile(r"(?<!read)(?<!Read)(?<!READ)(?<!arrated)(?<!ARRATED)(?<!erformed)\s(?:written )?[Bb][Yy]\s+(?:author\s+)?([A-Z][\w.'’-]*(?:\s+(?:[A-Z][\w.'’-]*|de|von|van|la|le)){0,4})")
PERSIAN_PART = re.compile(r"(?:قسمت|بخش|فصل|جلد|پارت|اپیزود|دیسک)\s*(?:\d|پایانی|[آا]خر|(?:یاز|دواز|سیز|چهار|پانز|شانز|هف|هج|هژ|نوز)دهم|بیستم|اول|دوم|سوم|چهارم|پنجم|ششم|هفتم|هشتم|نهم|دهم|یک|دو|سه)|part ?\d|\b\d+ ?(?:از|/) ?\d+", re.I)

# "Regime Change#2 by Maggie Haberman": the second half alone. "The #1 Bestseller" is no part.
ENGLISH_PART = re.compile(r"\w ?#\d+\b(?=\s+(?:by\b|[|\-–—(])|\s*$)", re.I)
AGO = re.compile(r"(\d+) (minute|hour|day|week|month|year)s? ago")
AGO_DAYS = {"minute": 0, "hour": 0, "day": 1, "week": 7, "month": 30, "year": 365}


def released(said):
    """The day of "3 weeks ago", as near as YouTube says it; "" when it does not."""
    m = AGO.search(said or "")
    return (datetime.date.today() - datetime.timedelta(days=int(m.group(1)) * AGO_DAYS[m.group(2)])).isoformat() if m else ""


def words(text):
    return [w for w in re.split(r"[^\w]+", yt.fold(text).lower()) if w]


def core(title):
    """The name without its subtitle: "Atomic Habits: An Easy…" is "Atomic Habits"."""
    title = re.sub(r"(?:کتاب|رمان) ?(?:صوتی|گویا[ی]?)|نمایش صوتی|audio ?book", " ", title, flags=re.I)
    return re.sub(r"\s+", " ", re.split(r"\s*(?::|\(|\[|\||—| - |؛)", title.strip())[0]).strip(" -–")


def split_english(title, writers=()):
    """("Dracula", "Bram Stoker") from "Dracula by Bram Stoker | Full Audiobook"; None when no book and writer are named."""
    if not ENGLISH_MARK.search(title) or NOT_ENGLISH_BOOK.search(title) or NOT_ENGLISH_SCRIPT.search(title) or ENGLISH_PART.search(title):
        return None
    letters = [c for c in title if c.isalpha()]
    if not letters or sum(1 for c in letters if c.isascii()) < 0.95 * len(letters):
        return None
    text = " " + re.sub(r"[^\x20-\x7eÀ-ɏ’‘“”–—|]+", " ", title) + " "
    by = ENGLISH_BY.search(text)
    if by:
        author = re.sub(r"\s+(?:Full|Audio.*|Unabridged|Complete|Narrated|Read)\b.*$", "", by.group(1), flags=re.I).strip(" .-")
        before = text[: by.start()]
    else:
        # "The Bad Date Before Christmas - A.J. Pine Audiobook": only a writer already known tells the two apart.
        lower = text.lower()
        author = next((w for w in writers if len(w.split()) > 1 and re.search(r"[|\-–—]\s*" + re.escape(w.lower()) + r"\b", lower)), "")
        before = text[: lower.find(author.lower())] if author else ""
    pieces = re.split(r"[|()\[\]“”\"–—]|\s-\s|:\s*$", before)
    clean = [re.sub(r"\s+", " ", ENGLISH_NOISE.sub(" ", p)).strip(" -:,.*'‘’") for p in pieces]
    ranked = sorted(((bool(ENGLISH_NOISE.search(p)), -n, c) for n, (p, c) in enumerate(zip(pieces, clean)) if len(yt.key(c)) >= 3))
    name = ranked[0][2] if ranked else ""
    if not name or len(name.split()) > 12 or len(author.split()) < 2:
        return None
    return calm(name), " ".join(w.capitalize() if w.isupper() and len(w) > 3 and "." not in w else w for w in author.split())


def calm(name):
    """"THE TIME MACHINE" as "The Time Machine"."""
    return re.sub(r"(?<!\w)\w", lambda m: m.group().upper(), name.lower()) if name.isupper() and len(name) > 4 else name


def text_of(node):
    if not node:
        return ""
    return node.get("simpleText") or node.get("content") or "".join(r.get("text", "") for r in node.get("runs", []))


def count_of(text):
    m = re.search(r"([\d.,]+)\s*([KMB]?)", text or "")
    if not m:
        return 0
    number = float(m.group(1).replace(",", "") or 0)
    return int(number * {"": 1, "K": 1e3, "M": 1e6, "B": 1e9}[m.group(2)])


def videos_in(page):
    """The videos of a search page or a channel's page, in either of the two shapes YouTube sends."""
    for v in list(yt.walk(page, "videoRenderer")) + list(yt.walk(page, "gridVideoRenderer")):
        owner = v.get("ownerText") or v.get("longBylineText") or {}
        yield {
            "id": v["videoId"], "title": text_of(v.get("title")), "channel": next((e.get("browseId") for e in yt.walk(owner, "browseEndpoint")), ""),
            "owner": text_of(owner), "seconds": seconds_of(text_of(v.get("lengthText"))), "views": count_of(text_of(v.get("viewCountText"))),
            "released": released(text_of(v.get("publishedTimeText"))),
        }
    for item in yt.walk(page, "lockupViewModel"):
        if "VIDEO" not in item.get("contentType", ""):
            continue
        meta = item["metadata"]["lockupMetadataViewModel"]
        said = [text_of(p.get("text")) for row in yt.walk(meta, "metadataParts") for p in row]
        clock = next((b for b in (t.get("text", "") for t in yt.walk(item, "thumbnailBadgeViewModel")) if re.fullmatch(r"[\d:]+", b)), "")
        yield {
            "id": item["contentId"], "title": text_of(meta.get("title")), "channel": next((b for b in yt.walk(meta, "browseId") if str(b).startswith("UC")), ""),
            "owner": "", "seconds": seconds_of(clock), "views": count_of(next((s for s in said if "view" in s), "")),
            "released": next(filter(None, map(released, said)), ""),
        }


def seconds_of(clock):
    return yt.clock(clock) if re.fullmatch(r"[\d:]+", clock or "") else 0


def own_title(video_id):
    """The title as its uploader wrote it. YouTube's embed address never translates it; "" for a video that may not be embedded."""
    url = "https://www.youtube.com/oembed?" + urllib.parse.urlencode({"format": "json", "url": "https://www.youtube.com/watch?v=" + video_id})
    try:
        return get(url)["title"]
    except urllib.error.HTTPError as e:
        if e.code in (401, 403):
            return ""
        raise


def channels_in(page):
    for c in yt.walk(page, "channelRenderer"):
        yield {"id": c["channelId"], "title": text_of(c.get("title"))}


class YouTube:
    """Asks YouTube, one question a second at most, until the time is up or YouTube says no three times running."""

    def __init__(self, minutes):
        self.ends = time.monotonic() + minutes * 60
        self.refused = 0

    @property
    def open(self):
        return self.refused < 3 and time.monotonic() < self.ends

    def ask(self, path, **body):
        if not self.open:
            return {}
        try:
            page = yt.post("www.youtube.com", path, {"context": {"client": yt.WEB}, **body})
            self.refused = 0
        except Exception as e:  # noqa: BLE001
            print(f"youtube {path} {str(body)[:80]}: {e}", file=sys.stderr)
            self.refused += 1
            page = {}
        time.sleep(1)
        return page

    def search(self, query, filters):
        return self.ask("search", query=query, params=filters)

    def own(self, video):
        """The video under its uploader's title; None when YouTube does not tell, so that a later run asks again."""
        if not self.open:
            return None
        try:
            title = own_title(video["id"])
            self.refused = 0
        except Exception as e:  # noqa: BLE001
            print(f"youtube title of {video['id']}: {e}", file=sys.stderr)
            self.refused += 1
            return None
        time.sleep(0.2)
        return dict(video, title=title or video["title"])

    def tab(self, channel, which, pages=1):
        """The pages of a channel's tab, the newest uploads first."""
        page = self.ask("browse", browseId=channel, params=which)
        for n in range(pages):
            if not page:
                return
            yield page
            token = next((c["token"] for c in yt.walk(page, "continuationCommand") if c.get("token")), None)
            if n + 1 == pages or not token:
                return
            page = self.ask("browse", continuation=token)


def book_of_video(video, lang, writers=()):
    """A single long video as a catalogue book, or None."""
    if video["seconds"] < MIN_BOOK:
        return None
    if lang == "fa":
        if PERSIAN_PART.search(yt.fold(video["title"])):
            return None
        named = yt.split_title(video["title"])
        said = yt.key(video["title"])
        writer = named and (named[1] or next((w for w in writers if len(w.split()) > 1 and yt.key(w) in said), ""))
        named = named and (yt.without_writer(named[0], [writer] if writer else ()), writer)
        # "داستایفسکی/ نازنین/ کتاب صوتی": a writer's name alone is not a book's.
        if named and any(yt.key(named[0]) == yt.key(w.split()[-1]) for w in writers if w):
            return None
    else:
        named = split_english(video["title"], writers)
    return made(video, named, lang) if named and named[0] else None


def made(video, named, lang):
    return {
        "id": "yt:" + video["id"], "source": "yt", "ref": video["id"], "title": named[0], "author": named[1], "narrator": "", "lang": lang,
        "cover": f"https://i.ytimg.com/vi/{video['id']}/hq720.jpg", "description": video["title"], "chapters": 1, "seconds": video["seconds"],
        "downloads": 0, "month": 0, "views": video["views"], "released": video.get("released", ""), "added": today(), "shelf": "youtube" if lang == "fa" else "en_youtube",
    }


def today():
    return datetime.date.today().isoformat()


def is_it(wanted, video):
    """Whether the video is the book [wanted]: its name and a name of its writer in the title, and long enough."""
    title = words(video["title"])
    name = words(core(wanted["title"]))
    if not name or video["seconds"] < MIN_BOOK or not right_length(wanted, video["seconds"]):
        return False
    if wanted["lang"] == "en" and (NOT_ENGLISH_BOOK.search(video["title"]) or NOT_ENGLISH_SCRIPT.search(video["title"]) or ENGLISH_PART.search(video["title"]) or not ENGLISH_MARK.search(video["title"])):
        return False
    if wanted["lang"] == "fa" and (PERSIAN_PART.search(yt.fold(video["title"])) or yt.NOT_A_BOOK.search(yt.fold(video["title"]))):
        return False
    if not any(title[i:i + len(name)] == name for i in range(len(title))):
        return False
    writer = [w for part in wanted["author"].split(",")[:1] for w in words(re.sub(r"\(.*?\)", " ", part))]
    if writer and writer[-1] in title:
        return True
    # Persian uploads often leave the writer out; a name of three words or more is enough there.
    return wanted["lang"] == "fa" and len(name) >= 3


# ---- the memory ------------------------------------------------------------------------------


def remembered():
    try:
        with open(MEMORY, encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        return {"channels": [], "titles": []}


def remember(memory):
    with open(MEMORY, "w", encoding="utf-8") as f:
        json.dump(memory, f, ensure_ascii=False, indent=1)


def title_key(row):
    return row["lang"] + ":" + yt.key(core(row["title"])).lower() + ":" + "".join(words(row["author"].split(",")[0])[-1:])


def add_titles(memory, rows):
    known = {title_key(t): t for t in memory["titles"]}
    for row in rows:
        if len(yt.key(core(row["title"]))) < 2:
            continue
        old = known.get(title_key(row))
        if old:
            old["seen"] = today()
            old.update({k: row[k] for k in ("seconds", "ratings", "cover", "released") if row.get(k)})
        else:
            old = known[title_key(row)] = dict(row, first=today(), seen=today())
        old["place"] = row.get("place", 99)
    memory["titles"] = list(known.values())


def add_channel(memory, channel, title, lang, books=0):
    old = next((c for c in memory["channels"] if c["id"] == channel), None)
    if old:
        old["books"] = max(old["books"], books)
    elif channel.startswith("UC"):
        memory["channels"].append({"id": channel, "title": title, "lang": lang, "books": books, "first": today(), "read": ""})


# ---- what is popular and new elsewhere ----------------------------------------------------------


def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers=AGENT), timeout=40) as r:
        return json.load(r)


AUDIBLE = "https://api.audible.com/1.0/catalog/"
AUDIBLE_SAYS = "contributors,product_desc,product_attrs,media,rating"
AUDIBLE_PAGES = 2
# Erotica stays out of the rows.
AUDIBLE_LEFT_OUT = {"18573351011"}
# The shop's own best-seller list is mostly this week's unknown books and next year's announcements. How many
# listeners rated a book tells the ones people really know.
WELL_KNOWN = 5000
NEW_KNOWN = 300
# What a title from the other shops needs: their lists are shorter, and a search result there is no best seller yet.
KNOWN = 1000
NEW_HEARD = 50
NEW_BOOK_DAYS = 180


def audible_row(p):
    """An Audible product as a title to look for; None for a podcast, a book not out yet or one in another language."""
    out = p.get("release_date") or "9999"
    minutes = p.get("runtime_length_min") or 0
    if (p.get("language") or "").lower() != "english" or out > today() or not p.get("authors") or not p.get("title"):
        return None
    if "Book" not in (p.get("content_delivery_type") or "") or minutes < 60 or re.search(r"dramatized|part \d|\d of \d", p["title"], re.I):
        return None
    ratings = ((p.get("rating") or {}).get("overall_distribution") or {}).get("num_ratings") or 0
    return {
        "title": p["title"], "author": p["authors"][0]["name"], "lang": "en", "from": "audible", "released": out, "seconds": 60 * minutes,
        "ratings": ratings, "cover": (p.get("product_images") or {}).get("500", ""),
    }


def is_new(row):
    return (row.get("released") or "") >= (datetime.date.today() - datetime.timedelta(days=NEW_BOOK_DAYS)).isoformat()


def audible_titles():
    """Amazon's audiobook shop: what sells best in every genre, the well-known books and the new ones by turns."""
    genres = [c["id"] for c in get(AUDIBLE + "categories")["categories"] if c["id"] not in AUDIBLE_LEFT_OUT]
    rows = {}
    for genre in genres:
        for page in range(1, AUDIBLE_PAGES + 1):
            query = {"num_results": 50, "page": page, "products_sort_by": "BestSellers", "category_id": genre, "response_groups": AUDIBLE_SAYS}
            for row in filter(None, map(audible_row, get(AUDIBLE + "products?" + urllib.parse.urlencode(query)).get("products", []))):
                rows.setdefault(title_key(row), row)
            time.sleep(0.5)
    ranked = sorted(rows.values(), key=lambda r: -r["ratings"])
    new = [r for r in ranked if is_new(r) and r["ratings"] >= NEW_KNOWN]
    known = [r for r in ranked if not is_new(r) and r["ratings"] >= WELL_KNOWN]
    return [r for pair in itertools.zip_longest(known, new) for r in pair if r]


def complete(memory):
    """Asks Audible for the length, the cover and the listeners of the English titles that came without them."""
    for t in memory["titles"]:
        if t["lang"] != "en" or t.get("cover") or t.get("looked") or not (t.get("video") or t["from"] != "audible"):
            continue
        query = {"num_results": 10, "title": core(t["title"]), "author": t["author"].split(",")[0], "response_groups": AUDIBLE_SAYS}
        try:
            found = [r for r in map(audible_row, get(AUDIBLE + "products?" + urllib.parse.urlencode(query)).get("products", [])) if r and title_key(r) == title_key(t)]
        except Exception as e:  # noqa: BLE001
            print(f"audible, {t['title']}: {e}", file=sys.stderr)
            return
        t["looked"] = today()
        if found:
            best = max(found, key=lambda r: r["ratings"])
            t.update({k: best[k] for k in ("seconds", "ratings", "cover")})
            t["released"] = t.get("released") or best["released"]
        time.sleep(0.5)


def right_length(wanted, seconds):
    """Whether a recording of [seconds] can be the book: no sample or summary under its name, and no whole series."""
    length = wanted.get("seconds", 0)
    return not seconds or not length or 0.6 * length <= seconds <= 1.5 * length


def drop_wrong_lengths(memory, books):
    """Takes back what was matched before the length of the book was known; the title is looked for again."""
    for t in memory["titles"]:
        book = books.get("yt:" + (t.get("video") or ""))
        if book and not right_length(t, book["seconds"]):
            t.pop("video")
            t["tried"] = ""
            book.pop("popular", None)


def shop_shelves(memory, books):
    """(best sellers, new releases): the shops' English titles that can be played, the most listened first. Gives them their covers."""
    by_id = {b["id"]: b for b in books}
    by_name = {}
    for b in books:
        if b["lang"] == "en" and b.get("author"):
            by_name.setdefault(title_key(b), b)
    best, new = [], []
    for t in sorted(memory["titles"], key=lambda t: (-t.get("ratings", 0), t.get("place", 99))):
        if t["lang"] != "en":
            continue
        book = by_id.get("yt:" + (t.get("video") or "")) or by_name.get(title_key(t))
        if not book or not right_length(t, book["seconds"]):
            continue
        ratings = t.get("ratings", 0)
        if not (ratings >= NEW_HEARD if is_new(t) else ratings >= KNOWN or t["from"] == "apple"):
            continue
        if book["id"].startswith("yt:") and t.get("cover"):
            book["cover"] = t["cover"]
            # An upload's own title can be cut short: "Dune" for Dune Messiah.
            if t["from"] == "audible":
                book["title"] = core(t["title"])
        if is_new(t):
            new.append(book["id"])
        else:
            best.append(book["id"])
    return list(dict.fromkeys(best)), list(dict.fromkeys(new))


def apple_titles():
    for p in get("https://rss.marketingtools.apple.com/api/v2/us/audio-books/top/50/audio-books.json")["feed"]["results"]:
        yield {"title": re.sub(r"\s*\(Unabridged\)", "", p["name"]), "author": p["artistName"], "lang": "en", "from": "apple", "released": p.get("releaseDate", "")}


def spotify_titles(shows):
    spotify = spotify_names.Spotify()
    for lang, searches in STORE_WORDS.items():
        for query in searches:
            answer = spotify.search(query)
            if lang == "fa":
                shows.extend(name for name, _ in answer["shows"] if yt.is_persian(name))
            for title, author in answer["books"]:
                if (lang == "fa") == yt.is_persian(title):
                    yield {"title": title, "author": author, "lang": lang, "from": "spotify"}
            time.sleep(1)


def shop_titles(memory):
    """Adds what the shops list to the memory; returns the Persian shows Spotify named."""
    shows = []
    for name, read in (("audible", audible_titles), ("apple", apple_titles), ("spotify", lambda: spotify_titles(shows))):
        rows = []
        try:
            for row in read():
                # Its place in the shop's list: the first of every shop are looked for first.
                rows.append(dict(row, place=len(rows)))
        except Exception as e:  # noqa: BLE001
            print(f"{name}: {e}", file=sys.stderr)
        add_titles(memory, rows)
        print(f"{name}: {len(rows)} titles", file=sys.stderr)
    return shows


# ---- the search -----------------------------------------------------------------------------


def find_videos(memory, books, taken, youtube, writers=()):
    """Adds single-video books to [books] (by id). [taken] holds the names other sources have already."""
    # Writers known by now tell a book's name from its writer's in the titles of videos.
    by_lang = {lang: sorted({re.sub(r"\s*\(.*?\)", "", t["author"].split(",")[0]).strip() for t in memory["titles"] if t["lang"] == lang} | {w for w in writers if yt.is_persian(w) == (lang == "fa")} | {b["author"] for b in books.values() if b["lang"] == lang and b.get("author")}, key=len, reverse=True) for lang in SEARCHES}
    names = {(b["lang"], yt.key(b["title"]).lower()) for b in books.values()} | taken

    def take(book, video):
        name = (book["lang"], yt.key(core(book["title"])).lower())
        if book["id"] in books or name in names:
            return False
        names.add(name)
        books[book["id"]] = book
        if video["channel"]:
            owners.setdefault((video["channel"], book["lang"]), [video["owner"], 0])[1] += 1
        return True

    def read(video, lang):
        """The video as a book in the language it is really in, or None. Only a new one is asked for its own title."""
        book = book_of_video(video, lang, by_lang[lang])
        if not book or book["id"] in books or (lang, yt.key(core(book["title"])).lower()) in names:
            return book
        own = youtube.own(video)
        if own and own["title"] != video["title"]:
            book = next(filter(None, (book_of_video(own, each, by_lang[each]) for each in SEARCHES)), None)
        return dict(book, own=True) if own and book else None

    owners = {}
    playlists = {}
    # 1. The popular and the newest of what YouTube finds.
    for lang, searches in SEARCHES.items():
        for query in searches:
            for filters in (LONG_POPULAR, LONG_NEWEST, LONG):
                for video in videos_in(youtube.search(query, filters)):
                    book = read(video, lang)
                    if book:
                        take(book, video)
        # 2. Channels that call themselves audiobook channels.
        for query in searches[:3]:
            for c in channels_in(youtube.search(query, CHANNELS)):
                said = yt.fold(c["title"])
                if re.search(r"کتاب|رمان|داستان", said) if lang == "fa" else ENGLISH_MARK.search(said) or re.search(r"audio ?books", said, re.I):
                    add_channel(memory, c["id"], c["title"], lang)
    # 3. Titles the shops list, those not tried for the longest time first and popular ones before old ones.
    open_titles = [t for t in memory["titles"] if not t.get("video")]
    open_titles.sort(key=lambda t: (t.get("tried", ""), t["seen"] != today(), t["place"]))
    turns = dict(TITLES_TRIED)
    for wanted in open_titles:
        if not youtube.open:
            break
        if turns[wanted["lang"]] <= 0:
            continue
        turns[wanted["lang"]] -= 1
        label = "کتاب صوتی" if wanted["lang"] == "fa" else "full audiobook"
        page = youtube.search(f"{core(wanted['title'])} {wanted['author'].split(',')[0]} {label}", LONG)
        if not page:
            continue
        wanted["tried"] = today()
        named = (youtube.own(v) for v in videos_in(page) if is_it(wanted, v))
        match = next((v for v in named if v and is_it(wanted, v)), None)
        if match:
            wanted["video"] = match["id"]
            book = made(match, (core(wanted["title"]), re.sub(r"\s*\(.*?\)", "", wanted["author"].split(",")[0])), wanted["lang"])
            book["popular"] = wanted["from"]
            if not take(book, match) and match["id"] and "yt:" + match["id"] in books:
                books["yt:" + match["id"]]["popular"] = wanted["from"]
    # 4. Everything the known channels have, the longest unread first.
    for (channel, lang), (owner, count) in owners.items():
        if count >= CHANNEL_NEEDS:
            add_channel(memory, channel, owner, lang, count)
    for c in sorted(memory["channels"], key=lambda c: (bool(c["read"]) and not c["books"], c["read"], -c["books"]))[:CHANNELS_READ]:
        if not youtube.open:
            break
        # The first visit goes far back; later ones only need what was added since.
        pages = 1 if c["read"] else CHANNEL_PAGES
        found, answered = 0, False
        for page in youtube.tab(c["id"], TAB_VIDEOS, pages):
            answered = True
            for video in videos_in(page):
                book = read(video, c["lang"])
                if book:
                    take(book, dict(video, channel=""))
                    found += 1
        if c["lang"] == "fa":
            for page in youtube.tab(c["id"], TAB_PLAYLISTS, pages):
                lists = list(yt.found_playlists(page))
                found += sum(1 for p in lists if yt.split_title(p["title"]))
                for p in lists:
                    playlists.setdefault(p["id"], p)
        if answered:
            c["read"] = today()
            c["books"] = max(c["books"], found)
    return playlists


def check_titles(books, youtube, writers=()):
    """Gives the books listed before titles were checked (no "own") their uploader's title: one listed under a
    translation becomes a book of its own language, or goes when that is neither of ours. Persian ones first."""
    changed = 0
    for book in sorted(books.values(), key=lambda b: b["lang"] != "fa"):
        if book["ref"].startswith("VL") or book.get("own"):
            continue
        if not youtube.open:
            break
        video = {"id": book["ref"], "title": book["description"], "seconds": book["seconds"], "views": book.get("views", 0), "released": book.get("released", "")}
        own = youtube.own(video)
        if not own:
            continue
        if yt.is_persian(own["title"]) == (book["lang"] == "fa"):
            book["own"] = True
            continue
        changed += 1
        said = next(filter(None, (book_of_video(own, each, [w for w in writers if yt.is_persian(w) == (each == "fa")]) for each in SEARCHES)), None)
        print(f"translated title: {book['title']} -> {said['title'] if said else 'left out'} ({own['title']})", file=sys.stderr)
        if said:
            books[book["id"]] = dict(said, own=True, **{k: book[k] for k in ("added", "asked", "parts", "chapters") if k in book})
        else:
            del books[book["id"]]
    return changed


# ---- chapters of long videos ----------------------------------------------------------------------


def chapters_of(page, seconds):
    """[(title, start)] as the uploader named them: YouTube's own chapters, or times in the description."""
    rows = [(text_of(c.get("title")), c.get("timeRangeStartMillis", 0) // 1000) for c in yt.walk(page, "chapterRenderer")]
    if len(rows) < 3:
        rows = []
        for item in yt.walk(page, "macroMarkersListItemRenderer"):
            start = next((e.get("startTimeSeconds", 0) for e in yt.walk(item, "watchEndpoint")), 0)
            rows.append((text_of(item.get("title")), start))
    if len(rows) < 3:
        rows = []
        for text in yt.walk(page, "attributedDescription"):
            for line in (text.get("content") or "").splitlines():
                m = re.search(r"(?<![\d:])(\d{1,2}(?::\d{2}){1,2})(?![\d:])", yt.fold(line))
                if m:
                    name = (yt.fold(line)[: m.start()] + yt.fold(line)[m.end():]).strip(" -–—:|()[]\t.")
                    rows.append((name, yt.clock(m.group(1))))
    out = []
    for title, start in sorted(set(rows), key=lambda r: r[1]):
        if start < seconds and (not out or start > out[-1][1]):
            out.append((title, start))
    # Two or three marks in ten hours do not divide a book.
    return out if len(out) >= 3 and out[0][1] < 600 else []


def add_parts(books, folder, base_url, youtube):
    """Writes the chapter list of single videos that have none yet; the app cuts the others into equal pieces itself."""
    left = PARTS_READ
    os.makedirs(folder, exist_ok=True)
    for book in sorted(books.values(), key=lambda b: (b.get("asked", ""), -b.get("views", 0))):
        if book["ref"].startswith("VL") or book.get("parts") or book.get("asked") or book["seconds"] < LONG_VIDEO:
            continue
        if left == 0 or not youtube.open:
            break
        left -= 1
        page = youtube.ask("next", videoId=book["ref"])
        if not page:
            continue
        book["asked"] = today()
        marks = chapters_of(page, book["seconds"])
        if not marks:
            continue
        ends = [s for _, s in marks[1:]] + [book["seconds"]]
        rows = [{"t": t or str(n + 1), "v": book["ref"], "at": 0 if n == 0 else s, "s": e - (0 if n == 0 else s)} for n, ((t, s), e) in enumerate(zip(marks, ends))]
        with open(os.path.join(folder, book["ref"] + ".json"), "w", encoding="utf-8") as f:
            json.dump({"chapters": rows}, f, ensure_ascii=False, separators=(",", ":"))
        book["parts"] = base_url + "yt/" + book["ref"] + ".json"
        book["chapters"] = len(rows)
