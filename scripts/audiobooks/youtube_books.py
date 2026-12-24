"""Persian audiobooks published as YouTube playlists, found anew by every weekly run.

YouTube's search for "کتاب صوتی" answers with recitations, cartoons, songs and playlists named just
"کتاب صوتی", so nothing is taken on its title alone. A playlist becomes a book when
  * its title is Persian and names one book, not "audiobooks" in general;
  * its videos carry that name, so it holds the book and not somebody's mixed favourites;
  * its parts run forwards, since a book is played in the playlist's order.
The same book uploaded by several people is kept once. The list only grows: a book that was found
stays, and leaves only when YouTube has no such playlist any more. Every run also searches for some
of the writers already known, so it looks in other places than the week before.
"""
import concurrent.futures as cf
import datetime
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request

WEB = {"clientName": "WEB", "clientVersion": "2.20260810.01.00", "hl": "en", "gl": "US"}
MUSIC = {"clientName": "WEB_REMIX", "clientVersion": "1.20260811.01.00", "hl": "en", "gl": "US"}
PLAYLISTS_ONLY = "EgIQAw=="

# Kinds of book and the words uploaders use, not titles: the titles are what the search is to find.
QUERIES = [
    "کتاب صوتی", "کتاب صوتی کامل", "کتاب صوتی نوشته", "کتاب صوتی اثر", "کتاب صوتی با صدای", "کتاب گویا",
    "رمان صوتی", "رمان صوتی ایرانی", "رمان صوتی عاشقانه", "کتاب صوتی رمان خارجی", "کتاب صوتی رمان کلاسیک",
    "کتاب صوتی روانشناسی", "کتاب صوتی موفقیت", "کتاب صوتی تاریخی", "کتاب صوتی خاطرات", "کتاب صوتی فلسفه",
    "کتاب صوتی جنایی", "کتاب صوتی علمی تخیلی", "کتاب صوتی ادبیات روسیه", "کتاب صوتی ادبیات معاصر ایران",
    "کتاب صوتی نوجوان", "کتاب صوتی زندگینامه", "کتاب صوتی اقتصاد", "داستان بلند صوتی",
]
# Per run. The writers and the known books take turns, week after week.
MAX_CHECKED = 400
WRITERS_ASKED = 25
KNOWN_REFRESHED = 200
MIN_PARTS = 3
MIN_SECONDS = 45 * 60

MARK = re.compile(r"کتاب|رمان|داستان|صوتی|گویا")
# What a playlist of anything but one book calls itself.
NOT_A_BOOK = re.compile(
    r"کتاب ?(?:های|ها|خانه|خوانی)|رمان ?(?:های|ها)|داستان ?(?:های|ها|ک)\b|قصه ?(?:های|ها)|مجموعه|پادکست|آهنگ|موسیقی|ترانه|قرآن|تفسیر|"
    r"سخنرانی|سریال|فیلم|دوبله|کارتون|انیمیشن|آموزش|خلاصه|معرفی|نقد|کتاب باز|بهترین|لیست|تریلر|#|لالایی|دعا|شعر"
)
# "چهار اثر" and "اثر مرکب" are titles, and so is an "اثر" with "نوشته" still to come ("زمانی یک اثر هنری
# بودم نوشته ..."); everywhere else "اثر" is followed by the writer.
WORK = r"(?<!چهار )اثر(?!\s+مرکب)(?!.*(?:نوشته|نویسنده))"
GENRE = r"ایرانی|خارجی|عاشقانه(?: ?ی)?|جنایی|پلیسی|تاریخی|انگیزشی|موفقیت|روانشناسی|فلسفی|کلاسیک|جدید|قدیمی|معروف|پرفروش"
# Kinds of book beside the name: "چادر خالی | کتاب صوتی معمایی، هیجان انگیز".
KIND = re.compile(rf"(?:{GENRE}|معمایی|هیجان ?انگیز|تعلیق|ترسناک|علمی ?تخیلی|شنیدنی|جذاب|زیبا|برای خواب|و|\s)+")
NOISE = re.compile(
    r"نسخه ?ی? ?کامل|کتاب ?صوتی|کتاب ?گویا|رمان ?صوتی|داستان ?صوتی|نسخه ?صوتی|متن کامل|بدون سانسور|به طور کامل|\b(?:کامل|رایگان|صوتی|گویا|فارسی|رمان|کتاب|ممنوعه)\b(?!\u200c)"
)
BY = re.compile(r"\s(?:نوشته ?ی?|نویسنده|" + WORK + r"|در امید|در یوتیوب|به قلم|با صدای|با خوانش|گوینده|راوی|خوانش|ترجمه|مترجم)(?=[\s:]|$)")
WRITER = re.compile(r"(?:نوشته ?ی?|نویسنده|" + WORK + r"|به قلم)[\s:]+([^|(\[،,\-–:._]{3,40}?)(?=\s(?:با|ترجمه|گوینده|راوی|مترجم|خوانش|کامل|به)\s|[|(\[،,\-–:._]|$)")
ARABIC_ONLY = re.compile(r"[ةأإ]|(?:^|\s)(?:في|من كتاب|على|كتاب|القرآن|الشيخ|بصوت|سلسلة)(?=\s|$)")
PERSIAN_SIGN = re.compile(r"[پچژگکی]")
LETTER = re.compile(r"[\u0600-\u06ff]")


def fold(text):
    """One spelling for the letters Persian and Arabic keyboards type differently, and Latin digits."""
    text = text.translate(str.maketrans("يكىۀئؤ", "یکیهیو")).replace("\u200c", " ").replace("\u200f", "").replace("\u200e", "")
    text = re.sub(r"[\u064b-\u0652\u0640]", "", text)
    return text.translate(str.maketrans("۰۱۲۳۴۵۶۷۸۹٠١٢٣٤٥٦٧٨٩", "01234567890123456789"))


SAYS_AUDIOBOOK = re.compile(r"(?:کتاب|رمان|داستان) ?(?:صوتی|گویا)")


def key(text):
    return re.sub(r"[\W_]+", "", fold(text)).replace("آ", "ا")


def is_persian(title):
    return bool(LETTER.search(title)) and not ARABIC_ONLY.search(title) and bool(PERSIAN_SIGN.search(title))


def split_title(title):
    """("ملت عشق", "الیف شافاک") from "کتاب صوتی ملت عشق | نوشته الیف شافاک"; None when it names no single book."""
    if not is_persian(title):
        return None
    text = " " + re.sub(r"\s+", " ", title.replace("\u200f", "").replace("ي", "ی").replace("ك", "ک")) + " "
    plain = text.replace("\u200c", " ")
    if not MARK.search(plain) or NOT_A_BOOK.search(plain):
        return None
    writer = WRITER.search(text)
    author = re.sub(r"[^\u0600-\u06ff\u200c ]+", " ", writer.group(1)) if writer else ""
    author = re.sub(r"^\s*(?:(?:از|خانم|آقای|دکتر|استاد|فاخر)\s+)*", "", re.sub(r"\s+", " ", author)).strip()
    # «کتاب صوتی «بوف کور»»: the quotes hold the name of what was just called an audiobook.
    text = re.sub(r"((?:صوتی|گویا)(?: کامل)?)\s*[«\"“]", r"\1 ", text)
    names = []
    for piece in re.split(r"[|｜/\\()\[\]«»\"“”؛;:,،–—_]|\s-\s|\s-|-\s", text):
        by = BY.search(piece)
        name = piece[: by.start()] if by else piece
        name = NOISE.sub(" ", name)
        # "رمان عاشقانه ایرانی همخونه": the kind of book stands before its name. After "کتاب صوتی" the
        # same word is the name's own: "کتاب صوتی روانشناسی تاریک".
        if "رمان" in piece:
            name = re.sub(rf"^\s*(?:(?:{GENRE}|و)(?=\s|$)\s*)+", " ", name)
        # "داستان" is a label only alone at the front; "داستان یک شهر" is a title.
        name = re.sub(r"^\s*داستان\s+(?!یک\s|دو\s)", " ", name)
        name = re.sub(r"\s(?:جلد|فصل|قسمت)\s+(?:اول|یکم|1|۱)\s*$|\s(?:فصل|قسمت)\s*$", " ", name)
        # Only the book's own letters: no emoji, no Latin transcription beside it.
        name = re.sub(r"[^\u0600-\u06ff\u200c0-9 ]+", " ", name)
        name = re.sub(r"\s+", " ", name).strip(" \u200c.")
        words = [w for w in name.split() if len(w) > 1]
        if len(key(name)) >= 3 and 1 <= len(words) <= 9 and not KIND.fullmatch(fold(name)) and "!" not in piece and (LETTER.search(name) or re.fullmatch(r"\d{4}", fold(name))) and not re.match(r"^(?:جلد|قسمت|فصل|بخش)\b", name):
            names.append((not SAYS_AUDIOBOOK.search(piece.replace("\u200c", " ")), len(names), name))
    # The piece that says "کتاب صوتی" holds the name; the others are mottoes and writers.
    return (min(names)[2], author) if names else None


def without_writer(name, writers):
    """The name without a writer's name at its end; "" when it is only a writer ("کتاب صوتی صادق هدایت")."""
    for writer in writers:
        if key(name) == key(writer):
            return ""
        if fold(name).endswith(" " + fold(writer)):
            return re.sub(r"\s+از$", "", name[: -len(writer)].strip())
    return name


def number_in(title):
    """The numbers of up to three digits in a part's title, in order."""
    return [int(n) for n in re.findall(r"\d+", fold(title)) if len(n) <= 3]


FIRST_PART = re.compile(r"(?:قسمت|فصل|بخش|پارت|جلد)\s+(?:اول|یکم|نخست|1)(?!\d)")


def runs_forwards(titles):
    """False when the numbered parts go backwards or are shuffled."""
    if FIRST_PART.search(fold(titles[-1])) and not FIRST_PART.search(fold(titles[0])):
        return False
    rows = [number_in(t) for t in titles]
    if sum(1 for r in rows if r) < len(rows) * 0.6:
        return True  # Not numbered in digits: nothing says it is out of order.
    # A title may hold other numbers ("1984", "قسمت 3 از 34"): take the place that changes most.
    best = 0.0
    for place in (0, 1, -1):
        seen = [r[place] for r in rows if r and (len(r) > place if place >= 0 else True)]
        if len(seen) < 2 or len(set(seen)) < len(seen) * 0.5:
            continue
        best = max(best, sum(1 for a, b in zip(seen, seen[1:]) if b >= a) / (len(seen) - 1))
    return best == 0.0 or best >= 0.8


def holds_book(name, titles):
    """Whether at least two thirds of the videos carry the book's name."""
    wanted = key(name)
    # Uploaders shorten long names in the parts, so the first two words are enough there.
    short = key(" ".join(name.replace("\u200c", " ").split()[:2]))
    hits = sum(1 for t in titles if wanted in key(t) or (len(short) >= 5 and short in key(t)))
    return hits >= len(titles) * 0.66


def post(host, path, body):
    request = urllib.request.Request(
        f"https://{host}/youtubei/v1/{path}?prettyPrint=false",
        data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json", "User-Agent": "Mozilla/5.0", "Origin": f"https://{host}"},
    )
    with urllib.request.urlopen(request, timeout=30) as r:
        return json.load(r)


def walk(node, name):
    if isinstance(node, dict):
        if name in node:
            yield node[name]
        for value in node.values():
            yield from walk(value, name)
    elif isinstance(node, list):
        for value in node:
            yield from walk(value, name)


def found_playlists(page):
    for item in walk(page, "lockupViewModel"):
        if "PLAYLIST" not in item.get("contentType", ""):
            continue
        meta = item["metadata"]["lockupMetadataViewModel"]
        video = re.search(r"i\.ytimg\.com/vi/([\w-]{11})/", json.dumps(item))
        yield {"id": item["contentId"], "title": meta["title"]["content"], "video": video.group(1) if video else ""}


def search(query, pages):
    page = post("www.youtube.com", "search", {"context": {"client": WEB}, "query": query, "params": PLAYLISTS_ONLY})
    for n in range(pages):
        yield from found_playlists(page)
        token = next((c["token"] for c in walk(page, "continuationCommand") if c.get("token")), None)
        if n + 1 == pages or not token:
            return
        time.sleep(1)
        page = post("www.youtube.com", "search", {"context": {"client": WEB}, "continuation": token})


def clock(text):
    total = 0
    for part in text.split(":"):
        total = total * 60 + int(part)
    return total


def text_of(column):
    return "".join(run["text"] for run in column["text"].get("runs", []))


def parts(playlist_id):
    """[(title, seconds)] of a playlist, read from YouTube Music as the app does; its first hundred."""
    page = post("music.youtube.com", "browse", {"context": {"client": MUSIC}, "browseId": "VL" + playlist_id})
    out = []
    for row in walk(page, "musicResponsiveListItemRenderer"):
        title = text_of(row["flexColumns"][0]["musicResponsiveListItemFlexColumnRenderer"])
        times = [text_of(c["musicResponsiveListItemFixedColumnRenderer"]) for c in row.get("fixedColumns", [])]
        length = next((clock(t) for t in times if re.fullmatch(r"[\d:]+", t)), 0)
        out.append((title, length))
    return out


def cover_of(video):
    """The video's large picture where it has one; the small one always exists, but without black bars."""
    large = f"https://i.ytimg.com/vi/{video}/hq720.jpg"
    try:
        with urllib.request.urlopen(urllib.request.Request(large, method="HEAD"), timeout=15):
            return large
    except Exception:  # noqa: BLE001
        return f"https://i.ytimg.com/vi/{video}/mqdefault.jpg"


def book_of(candidate, writers=()):
    """The playlist as a catalogue book, or None. Raises when YouTube does not answer."""
    named = split_title(candidate["title"])
    if not named or not without_writer(named[0], writers):
        return None
    named = (without_writer(named[0], writers), named[1])
    rows = parts(candidate["id"])
    time.sleep(1)
    titles = [t for t, _ in rows]
    total = sum(s for _, s in rows)
    if len(rows) < MIN_PARTS or not holds_book(named[0], titles) or not runs_forwards(titles):
        return None
    if total and total < MIN_SECONDS:
        return None
    video = candidate["video"]
    return {
        "id": "yt:VL" + candidate["id"],
        "source": "yt",
        "ref": "VL" + candidate["id"],
        "title": named[0],
        "author": named[1],
        "narrator": "",
        "lang": "fa",
        "cover": cover_of(video) if video else "",
        # The playlist's own title, which the next run reads again.
        "description": candidate["title"],
        "chapters": len(rows),
        "seconds": total,
        "downloads": 0,
        "month": 0,
        "added": datetime.date.today().isoformat(),
        "shelf": "youtube",
    }


def turn(items, size, week):
    """The [size] of [items] whose turn it is in [week]; every one of them comes round."""
    if len(items) <= size:
        return list(items)
    start = week * size % len(items)
    return (items + items)[start : start + size]


def refreshed(book):
    """A known book with its present number of parts; None when YouTube says the playlist is gone."""
    try:
        rows = parts(book["ref"][2:])
    except urllib.error.HTTPError as e:
        if e.code in (404, 410):
            return None
        raise
    time.sleep(1)
    # An empty answer is also what a refused runner gets, so it takes nothing away.
    return dict(whole_name(book), chapters=len(rows), seconds=sum(s for _, s in rows)) if rows else book


def whole_name(book):
    """The book with the rest of its name, where an earlier run cut it short ("جزء" of "جزء از کل")."""
    named = split_title(book["description"])
    return dict(book, title=named[0]) if named and fold(named[0]).startswith(fold(book["title"]) + " از ") else book


def youtube_books(old, writers_known=(), queries=None, pages=3, week=None, more=()):
    """[old], the published books, and every new one found; one playlist each. [more]: playlists of known channels."""
    week = datetime.date.today().toordinal() // 7 if week is None else week
    authors = sorted({b["author"] for b in old if len(b["author"].split()) > 1} | {w for w in writers_known if len(w.split()) > 1 and is_persian_name(w)})
    asked = list(queries or QUERIES) + [f"کتاب صوتی {w}" for w in turn(authors, WRITERS_ASKED, week)]
    known = {b["ref"][2:] for b in old}
    candidates = {p["id"]: p for p in more if p["id"] not in known}
    seen = len(candidates)
    for query in asked:
        try:
            for p in search(query, pages):
                seen += 1
                if p["id"] not in known:
                    candidates.setdefault(p["id"], p)
        except Exception as e:  # noqa: BLE001
            print(f"youtube search {query!r}: {e}", file=sys.stderr)
        time.sleep(1)
    named = [(c, split_title(c["title"])) for c in candidates.values()]
    # Writers named by any title tell the others apart: "ویکتور هوگو" is a shelf of books, not one.
    writers = sorted(set(authors) | {n[1] for _, n in named if n and len(n[1].split()) > 1}, key=len, reverse=True)
    have = {key(b["title"]) for b in old}
    fresh = [c for c, n in named if n and key(without_writer(n[0], writers)) not in have][:MAX_CHECKED]

    def check(c):
        try:
            return book_of(c, writers)
        except Exception as e:  # noqa: BLE001
            print(f"youtube playlist {c['id']}: {e}", file=sys.stderr)
            return None

    def again(b):
        try:
            return refreshed(b)
        except Exception as e:  # noqa: BLE001
            print(f"youtube playlist {b['ref']}: {e}", file=sys.stderr)
            return b

    due = {b["id"] for b in turn(old, KNOWN_REFRESHED, week)}
    with cf.ThreadPoolExecutor(2) as pool:
        found = [b for b in pool.map(check, fresh) if b]
        kept = [b for b in pool.map(lambda b: again(b) if b["id"] in due else b, old) if b]
    # One playlist per book. The known one stays, since listeners have their place in it; of new ones
    # the one that names its writer, then the longest.
    best = {key(b["title"]): b for b in reversed(kept)}
    for b in sorted(found, key=lambda b: (not b["author"], -b["seconds"])):
        best.setdefault(key(b["title"]), b)
    print(f"youtube: {seen} playlists seen, {len(fresh)} new ones name a book, {len(found)} hold it; {len(old)} known, {len(best)} now", file=sys.stderr)
    # The shelf's order: known writers first, and the many romances of a few channels last.
    return sorted(best.values(), key=lambda b: ("عاشقانه" in b["description"], not b["author"], -b["seconds"]))


def is_persian_name(text):
    return bool(re.fullmatch(r"[\u0600-\u06ff\u200c ]{5,40}", text))


if __name__ == "__main__":
    # A small run to look at by eye: youtube_books.py [queries] [pages]
    count = int(sys.argv[1]) if len(sys.argv) > 1 else 3
    result = youtube_books([], queries=QUERIES[:count], pages=int(sys.argv[2]) if len(sys.argv) > 2 else 1)
    for book in result:
        print(f"{book['title']} | {book['author']} | {book['chapters']} | {book['seconds'] / 3600:.1f}h | {book['description']}")
    if os.environ.get("OUT"):
        with open(os.environ["OUT"], "w", encoding="utf-8") as f:
            json.dump(result, f, ensure_ascii=False)
