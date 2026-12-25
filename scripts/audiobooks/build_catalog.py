#!/usr/bin/env python3
"""Builds data/audiobooks.json, the catalogue the app's Audiobooks page reads.

Sources, all public and keyless:
  * archive.org: Persian audiobooks (persian_ids.txt, plus items newly tagged as Persian
    audiobooks) and LibriVox's most downloaded English recordings. Download counts come with them.
  * Apple's podcast search: Persian audiobooks, stories, plays and readings of the classics
    published as podcast feeds (one episode a chapter).
  * Ganjoor (api.ganjoor.net): classical Persian poetry and prose, one recitation per poem. A book
    is a work or one large section of it; its chapters go to data/audiobook_chapters/gj/<book>.json,
    which the app reads when the book is opened.
  * YouTube: Persian audiobooks uploaded as a playlist, one playlist a book (youtube_books.py).

For archive.org and feeds only book-level data is stored: the app reads the chapters from
archive.org (or the feed) when the book is opened, so a file that moves or is added needs no new
catalogue.
"""
import concurrent.futures as cf
import datetime
import itertools
import json
import os
import re
import shutil
import sys
import urllib.parse
import urllib.request

import finds
import known
from youtube_books import is_persian, key as youtube_key, youtube_books

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "..", "data", "audiobooks.json")
CHAPTERS_DIR = os.path.join(HERE, "..", "..", "data", "audiobook_chapters")
CHAPTERS_URL = "https://raw.githubusercontent.com/behradmoeini/simpmusic-dark/main/data/audiobook_chapters/"
UA = {"User-Agent": "SimpMusicDark/1.0 (audiobook catalogue)"}
PICTURE = (".jpg", ".jpeg", ".png", ".gif", ".webp")
AUDIO = ("VBR MP3", "MP3", "64Kbps MP3", "128Kbps MP3")
PERSIAN = re.compile(r"[؀-ۿ]")


def get_json(url, tries=3):
    last = None
    for _ in range(tries):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=60) as r:
                return json.load(r)
        except Exception as e:  # noqa: BLE001
            last = e
    raise last


def search(query, fields, rows, sort):
    params = [("q", query), ("rows", str(rows)), ("output", "json"), ("sort[]", sort)]
    params += [("fl[]", f) for f in fields]
    url = "https://archive.org/advancedsearch.php?" + urllib.parse.urlencode(params)
    return get_json(url)["response"]["docs"]


def seconds(value):
    try:
        if isinstance(value, str) and ":" in value:
            total = 0.0
            for part in value.split(":"):
                total = total * 60 + float(part)
            return total
        return float(value or 0)
    except ValueError:
        return 0.0


def runtime(value):
    """LibriVox's running time: "11:36:48", or "11:36" for hours and minutes. Theirs, not archive.org's
    file lengths, where two parts are minutes and seconds."""
    if isinstance(value, str) and value.count(":") == 1:
        value += ":00"
    return seconds(value)


def first(value):
    if isinstance(value, list):
        return value[0] if value else None
    return value


def strip_html(text):
    text = re.sub(r"<[^>]+>", " ", text or "")
    text = text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", '"')
    return re.sub(r"\s+", " ", text).strip()


# ---- Persian titles -------------------------------------------------------------------------

# Uploaders write the book's name in "creator" or "subject" and leave "Track 07 01" as the title.
JUNK_TITLE = re.compile(r"^(track|tarck|trackz|cd|fasle|part|chapter)?[\s\d._\-]*$", re.I)
PREFIX = re.compile(
    r"^(دانلود\s+(رایگان\s+)?|پادکست\s+|(نسخه|فایل)\s+صوتی\s+(کتاب\s+)?|کتاب\s+(شعر\s+)?صوتی(\s+و\s+تصویری)?\s+|داستان\s+صوتی\s+|افسانه\s*ی?\s+صوتی\s+|کتاب\s+)+"
)
NARRATOR = re.compile(r"(?:با صدای|به خوانش|به گویندگی|گوینده|به روایت|روایت|اجرا(?:ی)?)[:\s]+(?:بانو |جناب |آقای |خانم )?(.+?)(?=\s+(?:از کانال|ارائه|نویسنده|نوشته|ترجمه|و \d)|[؛،(]|$)")
AUTHOR = re.compile(r"(?<=\S\s)(?:اثر|نوشته\s*‌?ی?|نویسنده|به نویسندگی|به قلم)[:\s]+(.+?)(?=\s+(?:با صدای|به خوانش|و خوانش|خوانش|و گویندگی|گویندگی|گوینده|و مترجم|مترجم|ترجمه|و ترجمه|به روایت|اجرا|ارائه)|[؛،(]|$)")
CUT = re.compile(r"\s+(?:با صدای|به خوانش|به گویندگی|گوینده|به روایت|روایت|نویسنده|نوشته|اثر|به نویسندگی|به قلم|ترجمه|مترجم|خوانش|گویندگی|اجرا|ارائه|از کانال|برنامه ای)[\s:‌].*$")

# Writers of the best known books: archive.org's uploads rarely name them.
AUTHORS = {
    "ملت عشق": "الیف شافاک", "دالان بهشت": "نازی صفوی", "سمفونی مردگان": "عباس معروفی",
    "دنیای سوفی": "یوستین گردر", "برتری خفیف": "جف اولسون", "یک عاشقانه آرام": "نادر ابراهیمی",
    "من پیش از تو": "جوجو مویز", "قمارباز": "فئودور داستایفسکی", "عشق در زمان وبا": "گابریل گارسیا مارکز",
    "عقاید یک دلقک": "هاینریش بل", "کیمیا خاتون": "سعیده قدس", "مرگ ایوان ایلیچ": "لئو تولستوی",
    "بلندی‌های بادگیر": "امیلی برونته", "صد سال تنهایی": "گابریل گارسیا مارکز", "غروب بت‌ها": "فریدریش نیچه",
    "بیشعوری": "خاویر کرمنت", "چشم‌هایش": "بزرگ علوی", "گتسبی بزرگ": "اف. اسکات فیتزجرالد",
    "سرگذشت فلسفه": "برایان مگی", "کیمیاگر": "پائولو کوئیلو", "ناتور دشت": "جی. دی. سلینجر",
    "ما ایرانیان": "مقصود فراستخواه", "بیندیشید و ثروتمند شوید": "ناپلئون هیل", "نیروی حال": "اکهارت تله",
    "1984": "جورج اورول", "۱۹۸۴": "جورج اورول", "تسلی بخشی های فلسفه": "آلن دو باتن", "مرگ در ونیز": "توماس مان",
    "هنر عشق ورزیدن": "اریک فروم", "پاییز فصل آخر سال است": "نسیم مرعشی", "مگه تو مملکت شما خر نیس": "عزیز نسین",
    "کتابخانه نیمه شب": "مت هیگ", "والدین سمی": "سوزان فوروارد", "بینوایان": "ویکتور هوگو",
    "قلعه حیوانات": "جورج اورول", "خوشه های خشم": "جان اشتاین‌بک", "دور دنیا در هشتاد روز": "ژول ورن",
    "اثر مرکب": "دارن هاردی", "قورباغه را بخور": "برایان تریسی", "خودت باش دختر": "ریچل هالیس",
    "چه کسی پنیر مرا جا به جا کرد": "اسپنسر جانسون", "جاناتان مرغ دریایی": "ریچارد باخ",
    "آنا کارنینا": "لئو تولستوی", "داستان جاوید": "اسماعیل فصیح", "مردی به نام اوه": "فردریک بکمن",
    "کلمات سارتر": "ژان پل سارتر", "در رویای بابل": "ریچارد براتیگان", "تنفس هوای تازه": "جورج اورول",
    "عشق اول": "ایوان تورگنیف", "ژن خودخواه": "ریچارد داوکینز", "پخمه": "عزیز نسین",
    "مغازه خودکشی": "ژان تولی", "خنده در تاریکی": "ولادیمیر ناباکوف",
}

SHELF_RULES = [
    ("classic", re.compile(r"شاهنامه|shahnam|سعدی|گلستان|golest|مثنوی|masnav|mathnaw|حافظ(?!ه)|هزار و یک\s?شب|هزارویک|1001|گیلگمش|فروغ|forugh|خیام")),
    ("tales", re.compile(r"افسانه|قصه|پریان|کودک|هری پاتر")),
    ("mind", re.compile(r"فلسفه|موفقیت|ثروتمند|عادت|تنبل|رهبری|مدیریت|هوش هیجانی|نیروی حال|اثر مرکب|قورباغه|والدین|بیشعوری|ما ایرانیان|هنر عشق|برتری خفیف|اخلاق|تاریخ|شوروی|ژن خودخواه|هاوکینگ|ایمان|خودت باش|پنیر|فشار|هیولای درون|تفتیش")),
]


def persian_digits_to_latin(text):
    return text.translate(str.maketrans("۰۱۲۳۴۵۶۷۸۹", "0123456789"))


def clean_persian(md):
    """(title, author, narrator) from archive.org metadata, or None when no name can be found."""
    raw_title = (first(md.get("title")) or "").strip()
    creator = (first(md.get("creator")) or "").strip()
    subject = md.get("subject")
    subjects = subject if isinstance(subject, list) else re.split(r"[;،]", subject or "")
    subjects = [s.strip() for s in subjects if s and s.strip()]
    persian_subject = next((s for s in subjects if PERSIAN.search(s)), None)

    author, narrator = "", ""
    lowered = (raw_title + " " + " ".join(subjects)).lower()
    if re.search(r"شاهنامه|shahnam", lowered) and not PERSIAN.search(raw_title):
        number = re.findall(r"\d+", raw_title)
        title = "شاهنامه" + (" · بخش " + str(int(number[-1])) if number and int(number[-1]) < 500 else "")
        return title, "ابوالقاسم فردوسی", creator if PERSIAN.search(creator) else ""
    if re.search(r"1001|hezar", lowered) and not PERSIAN.search(raw_title):
        return "هزار و یک شب", "", ""
    if re.search(r"golest", lowered) and not PERSIAN.search(raw_title):
        return "گلستان سعدی", "سعدی", ""
    if re.search(r"mas?t?h?nawi|masnavi", lowered) and not PERSIAN.search(raw_title):
        return "مثنوی معنوی", "مولانا", ""

    numbered = re.match(r"^[\d\s._]+\S", persian_digits_to_latin(raw_title)) and PERSIAN.search(creator)
    if not numbered and PERSIAN.search(raw_title) and not JUNK_TITLE.match(persian_digits_to_latin(raw_title)) and len(raw_title) > 3:
        full = raw_title
        if PERSIAN.search(creator):
            author = creator
    else:
        # The name sits in creator or subject; creator is then the book, not its writer.
        full = creator if PERSIAN.search(creator) else (persian_subject or "")
    if not full:
        return None

    m = NARRATOR.search(full)
    if m:
        narrator = m.group(1).strip(" .،")
    m = AUTHOR.search(full)
    if m and not author:
        author = m.group(1).strip(" .،")
    title = CUT.sub("", PREFIX.sub("", full)).strip(" .،-|:؛")
    title = re.sub(r"\s+", " ", title.replace("کتاب صوتی", " "))
    title = re.sub(r"\s*[-–]\s*[^-–]{3,30}$", "", title) if author and author.split()[-1] in title else title
    title = re.sub(r"\s+(به|با|از|و)$", "", title.strip()).strip(" .،-|:؛")
    if narrator in ("نویسنده", "نویسنده اثر"):
        narrator = ""
    if len(title) < 2 or title in ("صوتی", "کتاب صوتی"):
        return None
    for name, writer in AUTHORS.items():
        if name in title.replace("‌", " ") or name in title:
            author = author or writer
            break
    author = re.sub(r"\(راوی.*$", "", author).strip()
    return title[:90], author[:60], narrator[:60]


def shelf_of(text):
    for key, rule in SHELF_RULES:
        if rule.search(text):
            return key
    return "novel"


# ---- archive.org ----------------------------------------------------------------------------

def persian_candidates():
    with open(os.path.join(HERE, "persian_ids.txt"), encoding="utf-8") as f:
        ids = [line.strip() for line in f if line.strip() and not line.startswith("#")]
    # Anything newly uploaded that calls itself a Persian audiobook.
    block = re.compile(r"قرآن|قران|quran|تفسیر|نوحه|مداح|music|موسیقی|آهنگ|خطبه|bible|انجیل|urdu|اردو|sermon|radio|رادیو|podcast|سخنرانی|تدریس|شرح |حدیث|فقه|دعا", re.I)
    try:
        docs = search(
            'mediatype:audio AND language:(per OR fas OR Persian OR Farsi) AND ("کتاب صوتی" OR "audio book" OR audiobook)',
            ["identifier", "title", "subject"], 1500, "downloads desc",
        )
        for d in docs:
            text = f"{d.get('title')} {d.get('subject')}"
            if not block.search(text):
                ids.append(d["identifier"])
    except Exception as e:  # noqa: BLE001
        print("discovery failed:", e, file=sys.stderr)
    seen, out = set(), []
    for i in ids:
        if i not in seen:
            seen.add(i)
            out.append(i)
    return out


def has_picture(item):
    return any(
        f.get("source") == "original" and f.get("name", "") != "__ia_thumb.jpg" and f.get("name", "").lower().endswith(PICTURE)
        for f in item.get("files", [])
    )


def persian_book(identifier):
    try:
        item = get_json("https://archive.org/metadata/" + urllib.parse.quote(identifier))
    except Exception as e:  # noqa: BLE001
        print("skip", identifier, e, file=sys.stderr)
        return None
    md = item.get("metadata") or {}
    if not md or item.get("is_dark"):
        return None
    files = [f for f in item.get("files", []) if f.get("format") in AUDIO]
    originals = [f for f in files if f.get("source") == "original"] or files
    total = sum(seconds(f.get("length")) for f in originals)
    if not originals or total < 1800:
        return None
    names = clean_persian(md)
    if not names:
        return None
    title, author, narrator = names
    return {
        "id": "ia:" + identifier,
        "source": "ia",
        "ref": identifier,
        "title": title,
        "author": author,
        "narrator": narrator,
        "lang": "fa",
        # Without an uploaded picture archive.org answers with the sound wave of a chapter; the app
        # draws a cover with the title instead.
        "cover": "https://archive.org/services/img/" + identifier if has_picture(item) else "",
        "description": strip_html(first(md.get("description")) or "")[:600],
        "chapters": len(originals),
        "seconds": int(total),
        "shelf": shelf_of(title + " " + str(md.get("subject"))),
    }


def with_downloads(books):
    """Adds all-time and last-month download counts, which the metadata API does not carry."""
    by_ref = {b["ref"]: b for b in books}
    refs = list(by_ref)
    for start in range(0, len(refs), 20):
        chunk = refs[start:start + 20]
        try:
            docs = search("identifier:(" + " OR ".join('"%s"' % r for r in chunk) + ")", ["identifier", "downloads", "month"], 100, "downloads desc")
        except Exception as e:  # noqa: BLE001
            print("downloads failed:", e, file=sys.stderr)
            continue
        for d in docs:
            b = by_ref.get(d["identifier"])
            if b:
                b["downloads"] = int(d.get("downloads") or 0)
                b["month"] = int(d.get("month") or 0)
    for b in books:
        b.setdefault("downloads", 0)
        b.setdefault("month", 0)


ENGLISH_GENRES = [
    ("en_mystery", re.compile(r"mystery|detective|crime|sherlock", re.I)),
    ("en_scifi", re.compile(r"science fiction|sci-fi|fantasy|horror|gothic", re.I)),
    ("en_ideas", re.compile(r"philosophy|stoic|psychology|self-help|economics|politic|history|essay|strategy|war", re.I)),
    ("en_children", re.compile(r"children|fairy|juvenile|fable", re.I)),
]


def english_books():
    fields = ["identifier", "title", "creator", "downloads", "month", "description", "subject", "runtime"]
    base = "collection:librivoxaudio AND language:(eng OR English)"
    docs = {}
    for d in search(base, fields, 1200, "downloads desc") + search(base, fields, 250, "month desc"):
        docs.setdefault(d["identifier"], d)
    books = []
    for identifier, d in docs.items():
        title = re.sub(r"\s*\((version \d+|dramatic reading)[^)]*\)", "", first(d.get("title")) or "", flags=re.I).strip()
        if not title or re.search(r"covermakers|librivox volunteers", str(d.get("creator")), re.I) or re.search(r"\bcollection\b|^thumbs", title, re.I):
            continue
        subject = d.get("subject")
        subject_text = " ".join(subject) if isinstance(subject, list) else (subject or "")
        shelf = next((k for k, rule in ENGLISH_GENRES if rule.search(subject_text + " " + title)), "en_classic")
        books.append({
            "id": "ia:" + identifier,
            "source": "ia",
            "ref": identifier,
            "title": title[:90],
            "author": (first(d.get("creator")) or "")[:60],
            "narrator": "LibriVox",
            "lang": "en",
            "cover": "https://archive.org/services/img/" + identifier,
            "description": strip_html(first(d.get("description")) or "")[:600],
            "chapters": 0,
            "seconds": int(runtime(first(d.get("runtime")))),
            "shelf": shelf,
            "downloads": int(d.get("downloads") or 0),
            "month": int(d.get("month") or 0),
        })
    with cf.ThreadPoolExecutor(8) as pool:
        list(pool.map(add_parts, books))
    return books


def add_parts(book):
    """Counts the book's parts and adds up their lengths, which the search does not tell."""
    try:
        files = get_json("https://archive.org/metadata/" + urllib.parse.quote(book["ref"]) + "/files").get("result") or []
    except Exception as e:  # noqa: BLE001
        print("parts failed:", book["ref"], e, file=sys.stderr)
        return
    files = [f for f in files if f.get("format") in AUDIO]
    # One of the copies of each part: every part has the same set of them.
    originals = [f for f in files if f.get("source") == "original"] or [f for f in files if f.get("format") == "64Kbps MP3"]
    book["chapters"] = len(originals)
    total = sum(seconds(f.get("length")) for f in originals)
    if total > 0:
        book["seconds"] = int(total)


# ---- podcast feeds --------------------------------------------------------------------------

FEED_TERMS = [
    "کتاب صوتی", "رمان صوتی", "داستان صوتی", "کتاب گویا", "قصه صوتی", "کتاب صوتی رایگان", "audiobook farsi", "persian audiobook",
    "رمان", "داستان", "قصه", "نمایش رادیویی", "نمایشنامه", "افسانه", "شاهنامه", "مثنوی", "حافظ", "سعدی", "شعر فارسی", "کتاب",
    "هزار و یک شب", "کلیله و دمنه", "ادبیات", "داستان های شاهنامه", "قصه کودک",
]
FEED_NAME = re.compile(r"کتاب|رمان|داستان|قصه|افسانه|شاهنامه|مثنوی|حافظ|سعدی|گلستان|هزار ?و ?یک ?شب|کلیله|نمایش|خوانی|خواني|خوانش")
# Arabic and Urdu shows, book summaries, language lessons, religion, business: not books to listen to.
FEED_BLOCK = re.compile(
    r"قصص|بودكاست|القارئ|[ةہےٹ]|خلاصه|آموزش|انگلیسی|آلمانی|bible|مقدس|استارت|برند|کسب ?و ?کار|اقتصاد|بیزینس|business|اربعین|ایمان|پزشکی|سلامتی|"
    r"معماری|موسیقی|اپرا|خودکشی|سفر|بازی|مصاحبه|سخنرانی|تحلیل|بررسی|باشگاه|book club|تالکین|رهبری|درمانی|مهارت|mirazi|مجاہد|کریپتو",
    re.I,
)
FEED_GENRES = {
    "Books", "Fiction", "Drama", "Comedy Fiction", "Science Fiction", "Stories for Kids", "Kids & Family", "Education for Kids",
    "Arts", "Performing Arts", "History", "Society & Culture",
}
FEED_KIDS = re.compile(r"کودک|کوچ|بچه|نوجوان|kids", re.I)
FEED_CLASSIC = re.compile(r"شاهنامه|مثنوی|حافظ|سعدی|گلستان|هزار ?و ?یک ?شب|کلیله|خیام|مولانا|نظامی|شعر")


def feed_books():
    seen, books = set(), []
    for term in FEED_TERMS:
        url = "https://itunes.apple.com/search?" + urllib.parse.urlencode({"term": term, "media": "podcast", "limit": "200"})
        try:
            results = get_json(url).get("results", [])
        except Exception as e:  # noqa: BLE001
            print("feed search failed:", term, e, file=sys.stderr)
            continue
        for r in results:
            feed = r.get("feedUrl") or ""
            name = (r.get("collectionName") or "").strip()
            genre = r.get("primaryGenreName") or ""
            if not feed.startswith("http") or feed in seen or (r.get("trackCount") or 0) < 5:
                continue
            if not PERSIAN.search(name) or re.search(r"[Ѐ-ӿ]", name) or not FEED_NAME.search(name) or FEED_BLOCK.search(name) or genre not in FEED_GENRES:
                continue
            seen.add(feed)
            title = re.sub(r"\s+", " ", re.sub(r"[|؛:\-–.]+", " ", name.replace("کتاب صوتی", " ").replace("Audio Book", " "))).strip() or name
            if genre in ("Stories for Kids", "Kids & Family", "Education for Kids") or FEED_KIDS.search(name):
                shelf = "feeds_kids"
            elif FEED_CLASSIC.search(name):
                shelf = "feeds_classic"
            else:
                shelf = "feeds"
            books.append({
                "id": "rss:" + str(r.get("collectionId")),
                "source": "rss",
                "ref": feed,
                "title": title[:90],
                "author": (r.get("artistName") or "").replace("None", "").strip()[:60],
                "narrator": "",
                "lang": "fa",
                "cover": r.get("artworkUrl600") or r.get("artworkUrl100") or "",
                "description": "",
                "chapters": int(r.get("trackCount") or 0),
                "seconds": 0,
                "shelf": shelf,
                # Feeds carry no listener count; the longer ones lead their shelf.
                "downloads": 0,
                "month": 0,
            })
    return books


# ---- Ganjoor --------------------------------------------------------------------------------

GANJOOR = "https://api.ganjoor.net/api/"
# A work whose sections are this large is listed section by section (a divan's ghazals, its
# quatrains); smaller sections are the work's chapters (Golestan's eight babs, Shahnameh's reigns).
GANJOOR_SPLIT = 150
GANJOOR_MIN = 8
GANJOOR_PART = 500
GANJOOR_GENERIC = re.compile(r"^(غزل|رباعی|قطع|قصاید|قصیده|دیوان|مثنوی(?! معنوی)|دوبیتی|ترجیع|ترکیب|اشعار|گزیده|چند|مفردات|ملحقات|مقطعات|تک ?بیت|مسمط|مراثی)")
# Shown first on the shelf; the rest follow by size.
GANJOOR_FIRST = ["hafez", "saadi", "moulavi", "ferdousi", "khayyam", "nezami", "attar", "babataher", "parvin", "shahriar", "roodaki", "beyhaghi"]


def ganjoor_recitations():
    def page(number):
        rows = get_json(GANJOOR + f"audio/published?PageNumber={number}&PageSize=1000")
        return [{k: r.get(k) for k in ("poemId", "poemFullTitle", "poemFullUrl", "audioArtist", "audioOrder", "mp3Url")} for r in rows]

    rows, number = [], 1
    while True:
        with cf.ThreadPoolExecutor(4) as pool:
            pages = list(pool.map(page, range(number, number + 4)))
        for p in pages:
            rows += p
        if any(len(p) < 1000 for p in pages) or number > 200:
            return rows
        number += 4


def ganjoor_books():
    """(books, {file name: chapter list}) from every published recitation on Ganjoor."""
    poets = {p["fullUrl"].strip("/"): p for p in get_json(GANJOOR + "ganjoor/poets")}
    best = {}
    for r in ganjoor_recitations():
        url, title, audio = r.get("poemFullUrl") or "", r.get("poemFullTitle") or "", r.get("mp3Url") or ""
        if not audio.startswith("http") or url.count("/") < 2 or " » " not in title:
            continue
        # One recitation a poem: the one Ganjoor's listeners put first.
        if r["poemId"] not in best or (r.get("audioOrder") or 99) < (best[r["poemId"]].get("audioOrder") or 99):
            best[r["poemId"]] = r

    sections = {}  # (poet, work, section or "") -> recitations
    for r in best.values():
        parts = r["poemFullUrl"].strip("/").split("/")
        key = (parts[0], parts[1] if len(parts) > 2 else "", parts[2] if len(parts) > 3 else "")
        sections.setdefault(key, []).append(r)
    works = {}
    for (poet, work, section), rows in sections.items():
        works.setdefault((poet, work), {})[section] = rows

    books, files = [], {}
    for (poet, work), parts in works.items():
        split = work and any(section and len(rows) >= GANJOOR_SPLIT for section, rows in parts.items())
        groups = [(section, rows) for section, rows in parts.items()] if split else [(None, [r for rows in parts.values() for r in rows])]
        for section, rows in groups:
            if len(rows) < GANJOOR_MIN:
                continue
            depth = 1 + (1 if work else 0) + (1 if section else 0)  # title parts that name the book
            # Sections in the site's order (poem ids were given in it), poems by their own number.
            first_id = {}
            for r in rows:
                folder = r["poemFullUrl"].rsplit("/", 1)[0]
                first_id[folder] = min(first_id.get(folder, 1 << 60), r["poemId"])
            rows.sort(key=lambda r: (first_id[r["poemFullUrl"].rsplit("/", 1)[0]], natural(r["poemFullUrl"])))
            names = [p.strip() for p in rows[0]["poemFullTitle"].split(" » ")]
            poet_name = (poets.get(poet) or {}).get("nickname") or names[0]
            named = names[1:depth]
            if not named:
                title = "اشعار " + poet_name
            elif GANJOOR_GENERIC.search(named[-1]) and len(named[-1].split()) <= 3:
                owner = named[-2] if len(named) > 1 and not GANJOOR_GENERIC.search(named[-2]) else poet_name
                title = named[-1] + " " + owner
            elif len(named) > 1 and not GANJOOR_GENERIC.search(named[-2]):
                title = named[-2] + " · " + named[-1]  # "مثنوی معنوی · دفتر اول"
            else:
                title = named[-1]
            # A book of thousands of poems is too long a queue: it is listed in parts.
            size = len(rows) if len(rows) <= GANJOOR_PART + 100 else GANJOOR_PART
            whole_title, base = title, "-".join(x for x in (poet, work, section) if x)
            for part, start in enumerate(range(0, len(rows), size), 1):
                part_rows = rows[start:start + size]
                title = whole_title if size == len(rows) else f"{whole_title} · بخش {part}"
                slug = base if size == len(rows) else f"{base}-{part}"
                add_ganjoor_book(books, files, poets, poet, names, depth, title, slug, part_rows)
    return books, files


def add_ganjoor_book(books, files, poets, poet, names, depth, title, slug, rows):
    poet_name = (poets.get(poet) or {}).get("nickname") or names[0]
    if True:
        if True:
            artists = {}
            for r in rows:
                artists[r.get("audioArtist") or ""] = artists.get(r.get("audioArtist") or "", 0) + 1
            top_artist, top_count = max(artists.items(), key=lambda kv: kv[1])
            narrator = top_artist if top_count >= 0.8 * len(rows) else "خوانش‌های گنجور"
            name = "gj/" + slug + ".json"
            chapters = []
            for r in rows:
                own = [p.strip() for p in r["poemFullTitle"].split(" » ")][depth:]
                chapters.append({"t": " » ".join(own)[:160] or title, "u": r["mp3Url"]})
            files[name] = {"chapters": chapters}
            image = ((poets.get(poet) or {}).get("imageUrl") or "").replace(".gif", ".png")
            books.append({
                "id": "gj:" + name[3:-5],
                "source": "list",
                "ref": CHAPTERS_URL + name,
                "title": title[:90],
                "author": poet_name[:60],
                "narrator": narrator[:60],
                "lang": "fa",
                "cover": ("https://api.ganjoor.net" + image) if image else "",
                "description": " » ".join(names[:depth]) + " · " + str(len(rows)) + " خوانش از گنجور (ganjoor.net)",
                "chapters": len(rows),
                "seconds": 0,
                "shelf": "poetry",
                "downloads": 0,
                "month": 0,
                "poet": poet,
            })


def natural(text):
    return [int(p) if p.isdigit() else p for p in re.split(r"(\d+)", text)]


# What the app shows above each row. Listen speaks for itself: no row, book or description names the
# site it was found on, and no two rows say the same thing (owner, 2026-12-24).
SHELVES = [
    ("best", "Best sellers"),
    ("fresh", "New releases"),
    ("fa_popular", "کتاب‌های پرطرفدار"),
    ("fa_voices", "با صدای گویندگان سرشناس"),
    ("fa_new", "تازه‌ترین کتاب‌ها"),
    ("fa_month", "این ماه بیشتر شنیده شده"),
    ("novel", "رمان و داستان"),
    ("mind", "اندیشه، تاریخ و توسعه فردی"),
    ("classic", "ادبیات کلاسیک و شعر"),
    ("feeds_classic", "شاهنامه، مثنوی، حافظ و سعدی"),
    ("tales", "قصه و افسانه"),
    ("feeds", "داستان و نمایش"),
    ("feeds_kids", "قصه برای کودکان"),
    ("youtube", "کتاب‌های بیشتر"),
    ("en_popular", "English: popular"),
    ("en_new", "English: new"),
    ("en_month", "English: trending this month"),
    ("en_classic", "English: classics"),
    ("en_mystery", "English: mystery and detective"),
    ("en_scifi", "English: science fiction, fantasy and horror"),
    ("en_ideas", "English: ideas, history and philosophy"),
    ("en_children", "English: for children"),
    ("en_youtube", "English: more audiobooks"),
]

# Rows that came out the same once they no longer named a site: the first takes the second one in.
MERGED = {"fa_popular": "fa_top", "en_popular": "en_top", "classic": "poetry"}


def joined(shelves):
    """[shelves] with each [MERGED] pair as one row, taking turns, a book once."""
    out = dict(shelves)
    for into, other in MERGED.items():
        first_row, second_row = out.pop(into, None) or [], out.pop(other, None) or []
        turns = [i for pair in itertools.zip_longest(first_row, second_row) for i in pair if i]
        out[into] = list(dict.fromkeys(turns))
    return out


READERS = {"en": "Volunteer readers", "fa": "گروه خوانندگان"}
SITES = ("librivox", "youtube", "یوتیوب", "ganjoor", "گنجور", "archive.org")


def unnamed(book):
    """[book] without the site it was found on, which its texts name as often as not."""
    book = dict(book)
    if any(site in (book.get("narrator") or "").lower() for site in SITES):
        book["narrator"] = READERS.get(book["lang"], "")
    book["title"] = re.sub(r"\s*\(librivox[^)]*\)", "", book.get("title") or "", flags=re.I)
    text = book.get("description") or ""
    text = re.sub(r"\s*خوانش از گنجور \(ganjoor\.net\)", " خوانش", text)
    text = re.sub(r"\s*\bدر یوتیوب\b", "", text)
    text = re.sub(r"\bLibrivox recording of\b", "Recording of", text, flags=re.I)
    text = re.sub(r"\b(by|of) (the )?Librivox (volunteers|community)\b", r"\1 volunteers", text, flags=re.I)
    if any(site in text.lower() for site in SITES):
        # "For more free audio books, visit LibriVox.org": the sentence is about the site, not the book.
        kept = [part for part in re.split(r"(?<=[.!?؟])\s+|\n+", text) if not any(site in part.lower() for site in SITES)]
        text = " ".join(kept)
    book["description"] = text.strip()
    return book


def main():
    ids = persian_candidates()
    with cf.ThreadPoolExecutor(8) as pool:
        persian = [b for b in pool.map(persian_book, ids) if b]
    with_downloads(persian)
    # One upload per book: the same title twice keeps the more downloaded copy.
    best = {}
    for b in sorted(persian, key=lambda b: -b["downloads"]):
        best.setdefault((b["title"], b["narrator"]), b)
    persian = list(best.values())
    english_best = {}
    for b in sorted(english_books(), key=lambda b: -b["downloads"]):
        english_best.setdefault((b["title"].lower().split(",")[0], b["author"].lower()[:12]), b)
    english = list(english_best.values())
    feeds = feed_books()
    old_feeds = previous_books("rss")
    if len(feeds) < len(old_feeds) / 2:
        # Apple refuses a runner that asks too often; the books already published stay.
        print(f"feeds: only {len(feeds)} found, keeping the {len(old_feeds)} known", file=sys.stderr)
        kept = {b["ref"] for b in feeds}
        feeds += [b for b in old_feeds if b["ref"] not in kept]
    youtube, videos, memory = youtube_shelf(persian, english)
    try:
        poetry, chapter_files = ganjoor_books()
    except Exception as e:  # noqa: BLE001
        # Ganjoor down: the books already published keep their chapter files.
        print("ganjoor failed:", e, file=sys.stderr)
        poetry, chapter_files = [dict(b, shelf="poetry") for b in previous_books("list")], None
    books = persian + english + feeds + poetry + youtube + videos
    # Which of them are books people know, with the covers they are sold under and the voices that read them.
    shops = known.remembered()
    known.know_persian([b for b in books if b["lang"] == "fa" and b["source"] != "list"], shops)
    known.know_english([b for b in books if b["lang"] == "en"], shops, memory["titles"])
    readers = known.name_readers(books, shops)

    def ids_of(pool, key, limit=None, minimum=0):
        ranked = sorted(pool, key=lambda b: -b[key])
        return [b["id"] for b in ranked if b[key] >= minimum][:limit]

    shelves = {
        "fa_top": ids_of(persian, "downloads", 40),
        "fa_month": ids_of(persian, "month", 25, 1),
        "en_top": ids_of(english, "downloads", 40),
        "en_month": ids_of([b for b in english if b["downloads"] > 4 * b["month"]], "month", 25, 1),
    }
    for key in ("feeds", "feeds_classic", "feeds_kids"):
        shelves[key] = ids_of([b for b in feeds if b["shelf"] == key], "chapters")
    order = {name: index for index, name in enumerate(GANJOOR_FIRST)}
    shelves["poetry"] = [b["id"] for b in sorted(poetry, key=lambda b: (order.get(b.get("poet"), 99), -b["chapters"]))]
    shelves.update(youtube_shelves(youtube, videos))
    # Whole shelves: a book on none can only be found by searching for it.
    for key in ("novel", "mind", "classic", "tales", "en_classic", "en_mystery", "en_scifi", "en_ideas", "en_children"):
        shelves[key] = [b["id"] for b in known.front([b for b in books if b["shelf"] == key])]
    shelves.update(known_shelves(books, readers, shelves))
    shelves = joined(shelves)
    shelves["best"], shelves["fresh"] = finds.shop_shelves(memory, english + videos)
    books = [unnamed(b) for b in books]
    for b in books:
        b.pop("shelf", None)
        b.pop("poet", None)

    out = {
        "updated": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "shelves": [{"id": key, "title": title, "books": shelves[key]} for key, title in SHELVES if shelves.get(key)],
        "books": books,
    }
    if len(persian) < 50 or len(english) < 100:
        # A bad day at archive.org must not replace a good catalogue with a thin one.
        print(f"too few books (fa {len(persian)}, en {len(english)}); keeping the old file", file=sys.stderr)
        sys.exit(1)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False, indent=1)
    if chapter_files is not None and len(chapter_files) >= 30:
        shutil.rmtree(os.path.join(CHAPTERS_DIR, "gj"), ignore_errors=True)
        for name, content in chapter_files.items():
            path = os.path.join(CHAPTERS_DIR, name)
            os.makedirs(os.path.dirname(path), exist_ok=True)
            with open(path, "w", encoding="utf-8") as f:
                json.dump(content, f, ensure_ascii=False, separators=(",", ":"))
    finds.remember(memory)
    known.remember(shops)
    print(f"fa {len(persian)}, en {len(english)}, feeds {len(feeds)}, ganjoor {len(poetry)}, youtube {len(youtube)} playlists and {len(videos)} videos")


def youtube_shelf(persian, english):
    """(books in playlists, books in one video, what the search remembers for its next run)."""
    old = previous_books("yt")
    lists = [b for b in old if b["ref"].startswith("VL")]
    writers = [b["author"] for b in persian + english if len(b["author"].split()) > 1]
    memory = finds.remembered()
    found = {b["id"]: b for b in old}
    taken = {(b["lang"], youtube_key(finds.core(b["title"])).lower()) for b in persian + english}
    finds.shop_titles(memory)
    finds.complete(memory)
    finds.drop_wrong_lengths(memory, found)
    finds.check_titles(found, finds.YouTube(minutes=9), writers)
    more = finds.find_videos(memory, found, taken, finds.YouTube(minutes=28), writers)
    lists = youtube_books(lists, [w for w in writers if is_persian(w)], more=more.values())
    in_lists = {youtube_key(b["title"]) for b in lists}
    videos = {i: b for i, b in found.items() if not b["ref"].startswith("VL") and (b["lang"] != "fa" or youtube_key(b["title"]) not in in_lists)}
    finds.add_parts(videos, os.path.join(CHAPTERS_DIR, "yt"), CHAPTERS_URL, finds.YouTube(minutes=6))
    return lists, list(videos.values()), memory


SHELF_SIZE = 40
NEW_DAYS = 120


KNOWN_ROW = 10


def known_shelves(books, readers, shelves):
    """The rows led by the books people know: the best known of each language, and the best-known voices.

    A language with too few known books (the shops could not be asked yet) keeps the rows it had.
    """
    out = {}
    for prefix, lang in (("fa", "fa"), ("en", "en")):
        well_known = known.one_each(known.front([b for b in books if b["lang"] == lang and b.get("known") and b["source"] != "list"]))
        if len(well_known) >= KNOWN_ROW:
            out[prefix + "_popular"] = [b["id"] for b in well_known[:SHELF_SIZE]]
            out[prefix + "_top"] = []
    out["fa_voices"] = known.voice_row([b for b in books if b["lang"] == "fa"], readers, SHELF_SIZE)
    return out


def youtube_shelves(lists, videos):
    """What the shops list and what is watched most, then the newest uploads, then all of them, in each language."""
    def ids(books, order):
        return [b["id"] for b in sorted(books, key=order, reverse=True)]

    persian = lists + [b for b in videos if b["lang"] == "fa"]
    english = [b for b in videos if b["lang"] == "en"]
    since = (datetime.date.today() - datetime.timedelta(days=NEW_DAYS)).isoformat()
    out = {}
    for prefix, books in (("fa", persian), ("en", english)):
        out[prefix + "_popular"] = ids([b for b in books if b.get("popular") or b.get("views")], lambda b: (bool(b.get("popular")), b.get("views", 0)))[:SHELF_SIZE]
        # The new ones by how they were received, not by the day alone: the newest upload is often one nobody wanted.
        fresh = sorted([b for b in books if b.get("released", "") >= since], key=lambda b: -known.received(b))
        out[prefix + "_new"] = [b["id"] for b in known.one_each(fresh)][:SHELF_SIZE]
    out["youtube"] = [b["id"] for b in known.front(lists + [b for b in videos if b["lang"] == "fa"])]
    out["en_youtube"] = [b["id"] for b in known.front(english)]
    return out


def previous_books(source):
    """The published books from [source], each with the shelf it stood on."""
    try:
        with open(OUT, encoding="utf-8") as f:
            old = json.load(f)
    except Exception:  # noqa: BLE001
        return []
    shelf_by_id = {i: shelf["id"] for shelf in old.get("shelves", []) for i in shelf["books"]}
    books = [dict(b, shelf=shelf_by_id.get(b["id"], "feeds")) for b in old.get("books", []) if b.get("source") == source]
    for b in books:
        # As the recording itself was named: what the shops added is added again, or not, at the end of this run.
        known.forget(b)
    return books


if __name__ == "__main__":
    main()
