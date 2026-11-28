#!/usr/bin/env python3
"""Builds data/audiobooks.json, the catalogue the app's Audiobooks page reads.

Sources, all public and keyless:
  * archive.org: Persian audiobooks (persian_ids.txt, plus items newly tagged as Persian
    audiobooks) and LibriVox's most downloaded English recordings. Download counts come with them.
  * Apple's podcast search: Persian audiobooks published as podcast feeds (one episode a chapter).

Only book-level data is stored. The app reads a book's chapters from archive.org (or the feed)
when the book is opened, so a file that moves or is added needs no new catalogue.
"""
import concurrent.futures as cf
import datetime
import json
import os
import re
import sys
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "..", "..", "data", "audiobooks.json")
UA = {"User-Agent": "SimpMusicDark/1.0 (audiobook catalogue)"}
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
            ["identifier", "title", "subject"], 500, "downloads desc",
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
        "cover": "https://archive.org/services/img/" + identifier,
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
    for d in search(base, fields, 320, "downloads desc") + search(base, fields, 80, "month desc"):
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
            "seconds": int(seconds(first(d.get("runtime")))),
            "shelf": shelf,
            "downloads": int(d.get("downloads") or 0),
            "month": int(d.get("month") or 0),
        })
    return books


# ---- podcast feeds --------------------------------------------------------------------------

FEED_TERMS = ["کتاب صوتی", "رمان صوتی", "داستان صوتی", "کتاب گویا", "قصه صوتی", "کتاب صوتی رایگان", "audiobook farsi", "persian audiobook"]


def feed_books():
    seen, books = set(), []
    for term in FEED_TERMS:
        url = "https://itunes.apple.com/search?" + urllib.parse.urlencode({"term": term, "media": "podcast", "limit": "50"})
        try:
            results = get_json(url).get("results", [])
        except Exception as e:  # noqa: BLE001
            print("feed search failed:", term, e, file=sys.stderr)
            continue
        for r in results:
            feed = r.get("feedUrl") or ""
            name = (r.get("collectionName") or "").strip()
            if not feed.startswith("http") or feed in seen or (r.get("trackCount") or 0) < 3:
                continue
            if not PERSIAN.search(name) or not re.search(r"کتاب|رمان|داستان|قصه", name):
                continue
            seen.add(feed)
            title = re.sub(r"\s+", " ", re.sub(r"[|؛:\-–.]+", " ", name.replace("کتاب صوتی", " ").replace("Audio Book", " "))).strip() or name
            books.append({
                "id": "rss:" + str(r.get("collectionId")),
                "source": "rss",
                "ref": feed,
                "title": title[:90],
                "author": (r.get("artistName") or "")[:60],
                "narrator": "",
                "lang": "fa",
                "cover": r.get("artworkUrl600") or r.get("artworkUrl100") or "",
                "description": "",
                "chapters": int(r.get("trackCount") or 0),
                "seconds": 0,
                "shelf": "feeds",
                "downloads": 0,
                "month": 0,
            })
    return books


SHELVES = [
    ("fa_top", "پرشنونده‌ترین کتاب‌های فارسی"),
    ("fa_month", "این ماه بیشتر شنیده شده"),
    ("novel", "رمان و داستان"),
    ("mind", "اندیشه، تاریخ و توسعه فردی"),
    ("classic", "ادبیات کلاسیک و شعر"),
    ("tales", "قصه و افسانه"),
    ("feeds", "کتاب‌های صوتی در قالب پادکست"),
    ("en_top", "English: most downloaded"),
    ("en_month", "English: trending this month"),
    ("en_classic", "English classics"),
    ("en_mystery", "Mystery and detective"),
    ("en_scifi", "Science fiction, fantasy and horror"),
    ("en_ideas", "Ideas, history and philosophy"),
    ("en_children", "For children"),
]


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
    books = persian + english + feeds

    def ids_of(pool, key, limit, minimum=0):
        ranked = sorted(pool, key=lambda b: -b[key])
        return [b["id"] for b in ranked if b[key] >= minimum][:limit]

    shelves = {
        "fa_top": ids_of(persian, "downloads", 40),
        "fa_month": ids_of(persian, "month", 25, 1),
        "en_top": ids_of(english, "downloads", 40),
        "en_month": ids_of([b for b in english if b["downloads"] > 4 * b["month"]], "month", 25, 1),
    }
    for key in ("novel", "mind", "classic", "tales", "feeds", "en_classic", "en_mystery", "en_scifi", "en_ideas", "en_children"):
        shelves[key] = ids_of([b for b in books if b["shelf"] == key], "downloads", 60)
    for b in books:
        del b["shelf"]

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
    print(f"fa {len(persian)}, en {len(english)}, feeds {len(feeds)}")


if __name__ == "__main__":
    main()
