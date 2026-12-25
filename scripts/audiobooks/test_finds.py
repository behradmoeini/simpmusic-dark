"""python scripts/audiobooks/test_finds.py (no network)."""
import datetime
import json
import os
import tempfile
import unittest

import build_catalog
import finds
import spotify_names


def video(title, seconds=5 * 3600, id="aaaaaaaaaaa", channel="UC1"):
    return {"id": id, "title": title, "channel": channel, "owner": "Reader", "seconds": seconds, "views": 10}


class Titles(unittest.TestCase):
    def test_english_books_name_their_writer(self):
        for title, wanted in {
            "Dracula by Bram Stoker | Full Audiobook": ("Dracula", "Bram Stoker"),
            "FULL AUDIOBOOK - The Art of War by Sun Tzu": ("The Art of War", "Sun Tzu"),
            "1984 by George Orwell (Full Audiobook)": ("1984", "George Orwell"),
            "The Great Crash 1929 by John Kenneth Galbraith FULL AUDIOBOOK": ("The Great Crash 1929", "John Kenneth Galbraith"),
            "The Women by Kristin Hannah (The #1 Bestseller) Audiobook": ("The Women", "Kristin Hannah"),
        }.items():
            self.assertEqual(wanted, finds.split_english(title))

    def test_what_is_no_whole_english_book(self):
        for title in ("Atomic Habits Audiobook Summary by James Clear", "Pride and Prejudice by Jane Austen Audiobook Part 1", "Best audiobooks of 2026", "Regime Change#2 by Maggie Haberman | Politics Audiobook", "A day by the sea", "SAPIENS - UMA BREVE HISTÓRIA DA HUMANIDADE - YUVAL NOAH HARARI (Audiobook PARTE 01)"):
            self.assertIsNone(finds.split_english(title), title)

    def test_persian_video(self):
        book = finds.book_of_video(video("کتاب صوتی کیمیاگر | نوشته پائولو کوئیلو"), "fa")
        self.assertEqual(("کیمیاگر", "پائولو کوئیلو", 18000), (book["title"], book["author"], book["seconds"]))
        for part in ("قسمت دوم", "قسمت پایانی", "قسمت اخر", "قسمت آخر", "قسمت یازدهم", "جلد 2"):
            self.assertIsNone(finds.book_of_video(video("کتاب صوتی کیمیاگر " + part), "fa"), part)
        self.assertEqual("آخرین انار دنیا", finds.book_of_video(video("کتاب صوتی آخرین انار دنیا"), "fa")["title"])
        self.assertIsNone(finds.book_of_video(video("کتاب صوتی کیمیاگر", seconds=1200), "fa"))

    def test_newest_and_most_watched(self):
        day = lambda n: (datetime.date.today() - datetime.timedelta(days=n)).isoformat()  # noqa: E731
        self.assertEqual([day(21), day(0), ""], [finds.released(t) for t in ("3 weeks ago", "Streamed 5 hours ago", "1.2K views")])
        books = [
            dict(finds.book_of_video(dict(video("کتاب صوتی " + name, id=name), views=views, released=on), "fa"), **more)
            for name, views, on, more in (("کیمیاگر", 900, day(900), {}), ("بادبادک", 50, day(3), {}), ("سینوهه", 100, day(40), {"popular": "spotify"}))
        ]
        shelves = build_catalog.youtube_shelves([], books)
        self.assertEqual(["yt:سینوهه", "yt:کیمیاگر", "yt:بادبادک"], shelves["fa_popular"])
        self.assertEqual(["yt:بادبادک", "yt:سینوهه"], shelves["fa_new"])

    def test_no_row_names_a_site_and_none_repeats(self):
        titles = [title for _, title in build_catalog.SHELVES]
        self.assertEqual(len(titles), len(set(titles)))
        for title in titles:
            for site in build_catalog.SITES + ("پادکست", "spotify", "podcast"):
                self.assertNotIn(site, title.lower())

    def test_rows_that_became_the_same_are_one(self):
        rows = build_catalog.joined({"fa_popular": ["a", "b"], "fa_top": ["b", "c", "d"], "poetry": ["p"], "tales": ["t"]})
        self.assertEqual({"fa_popular": ["a", "b", "c", "d"], "en_popular": [], "classic": ["p"], "tales": ["t"]}, rows)

    def test_a_book_does_not_name_its_site(self):
        text = build_catalog.unnamed({
            "lang": "en", "narrator": "LibriVox",
            "description": "LibriVox recording of The Time Machine, by H. G. Wells. Read by LibriVox volunteers. For more free audio books, visit LibriVox.org",
        })
        self.assertEqual("Volunteer readers", text["narrator"])
        self.assertEqual("Recording of The Time Machine, by H. G. Wells. Read by volunteers.", text["description"])
        poems = build_catalog.unnamed({"lang": "fa", "narrator": "خوانش‌های گنجور", "description": "قاآنی » قصاید · 8 خوانش از گنجور (ganjoor.net)"})
        self.assertEqual(("گروه خوانندگان", "قاآنی » قصاید · 8 خوانش"), (poems["narrator"], poems["description"]))

    def test_a_shop_title_is_found_only_as_itself(self):
        wanted = {"title": "The Silent Patient: A Novel", "author": "Alex Michaelides", "lang": "en", "seconds": 30000}
        self.assertTrue(finds.is_it(wanted, video("The Silent Patient Full Audiobook by Alex Michaelides", 31000)))
        self.assertFalse(finds.is_it(wanted, video("The Silent Patient Full Audiobook", 31000)))
        self.assertFalse(finds.is_it(wanted, video("The Silent Patient by Alex Michaelides audiobook summary", 31000)))
        self.assertFalse(finds.is_it(wanted, video("The Silent Patient by Alex Michaelides audiobook", 4000)))
        # A Portuguese upload whose title still says "Audiobook" is not an English book (issue: Spanish/Portuguese Sapiens).
        sapiens = {"title": "Sapiens", "author": "Yuval Noah Harari", "lang": "en", "seconds": 40000}
        self.assertFalse(finds.is_it(sapiens, video("SAPIENS - UMA BREVE HISTÓRIA DA HUMANIDADE - YUVAL NOAH HARARI (Audiobook PARTE 01)", 42000)))


    def test_names_from_real_uploads(self):
        writers = ["فئودور داستایفسکی", "جول اوستین"]
        for title, wanted in {
            "کتاب صوتی جزء از کل اثر استیو تولتز": "جزء از کل",
            "کتاب تکه‌هایی از یک کل منسجم | پونه مقیمی | صمیمیت": "تکه‌هایی از یک کل منسجم",
            "راز تاریک یک ناپدید شدن |  کتاب صوتی «آخرین چیزی که او به من گفت»": "آخرین چیزی که او به من گفت",
            "باور نمی‌کنید این داستان واقعی باشد! | کتاب صوتی آدم‌خواران اثر ژان تولی": "آدم‌خواران",
            "چادر خالی - ناتاشا استون | کتاب صوتی معمایی، هیجان‌انگیز و تعلیق کامل": "چادر خالی",
            "کتاب‌گردان اثر کارستن سباستین هن": "کتاب‌گردان",
            "کتاب صوتی تفکر بهتر زندگی بهتر از جول اوستین": "تفکر بهتر زندگی بهتر",
            "کیمیاگر | روایتی طلایی از رویا (کتاب صوتی کامل)": "کیمیاگر",
        }.items():
            book = finds.book_of_video(video(title), "fa", writers)
            self.assertEqual(wanted, book and book["title"], title)
        for title in ("این کتاب از یه روانشناس هم قوی‌تره! از دستش نده! | کتاب صوتی", "داستایفسکی/ نازنین/ کتاب صوتی"):
            self.assertIsNone(finds.book_of_video(video(title), "fa", writers), title)

    def test_english_names_from_real_uploads(self):
        for title, wanted in {
            "MIND OVER MAGIC [Free Fantasy Audiobook - a Complete and Unabridged Novel] by Lindsay Buroker": ("Mind Over Magic", "Lindsay Buroker"),
            "Audiobook: The Bad Date Before Christmas - A.J. Pine Audiobook": ("The Bad Date Before Christmas", "A.J. Pine"),
            "Six Years - Harlan Coben (Read by Sheldon Romero) | Complete Audiobook": ("Six Years", "Harlan Coben"),
            "✨ Full 'Pride and Prejudice' Audiobook by Jane Austen - Get Sleepy": ("Pride and Prejudice", "Jane Austen"),
            "Sci Fi Audiobook - The Time Traders by Andre Norton - Full Audiobook": ("The Time Traders", "Andre Norton"),
        }.items():
            self.assertEqual(wanted, finds.split_english(title, ["A.J. Pine", "Harlan Coben"]), title)


class Translated(unittest.TestCase):
    """YouTube answered a Persian search with "چادر خالی" for the English "The Empty Tent" (2026-12-24)."""

    SAID = "چادر خالی - ناتاشا استون | کتاب صوتی معمایی، هیجان‌انگیز و تعلیق کامل"
    OWN = "The Empty Tent - Natasha Stone | Audiobook Mystery, Thriller & Suspense Full"

    def found(self, said, own, writers=("Natasha Stone",), titles=()):
        class Answers(finds.YouTube):
            def ask(self, path, **body):
                if path != "search" or body.get("params") == finds.CHANNELS:
                    return {}
                return {"videoRenderer": {"videoId": "aaaaaaaaaaa", "title": {"simpleText": said}, "lengthText": {"simpleText": "7:53:17"}}}

            def own(self, video):
                return own and dict(video, title=own)

        books = {}
        finds.find_videos({"channels": [], "titles": list(titles)}, books, set(), Answers(1), writers)
        return [(b["title"], b["author"], b["lang"], b["description"]) for b in books.values()]

    def test_an_english_book_keeps_its_english_title(self):
        self.assertEqual([("The Empty Tent", "Natasha Stone", "en", self.OWN)], self.found(self.SAID, self.OWN))

    def test_other_languages_are_not_taken_for_persian(self):
        self.assertEqual([], self.found(self.SAID, "La tienda vacía - Natasha Stone | Audiolibro completo"))

    def test_a_persian_book_stays_persian(self):
        self.assertEqual(["fa"], [b[2] for b in self.found(self.SAID, self.SAID)])

    def test_an_unknown_title_waits_for_the_next_run(self):
        self.assertEqual([], self.found(self.SAID, None))

    def test_a_shop_title_is_not_matched_by_a_translation(self):
        wanted = {"title": "چادر خالی", "author": "ناتاشا استون", "lang": "fa", "from": "spotify", "place": 1, "seen": ""}
        self.assertEqual([("The Empty Tent", "en")], [(b[0], b[2]) for b in self.found(self.SAID, self.OWN, titles=[wanted])])
        self.assertNotIn("video", wanted)


    def test_books_listed_before_the_check_are_looked_at_once(self):
        titles = {"aaaaaaaaaaa": self.OWN, "bbbbbbbbbbb": "کتاب صوتی بوف کور - صادق هدایت", "ccccccccccc": "La tienda vacía | Audiolibro", "ddddddddddd": None}
        asked = []

        class Answers:
            open = True

            def own(self, video):
                asked.append(video["id"])
                return titles[video["id"]] and dict(video, title=titles[video["id"]])

        books = {}
        for i in titles:
            book = finds.made({"id": i, "title": self.SAID, "seconds": 28397, "views": 7}, ("چادر خالی", "ناتاشا استون"), "fa")
            books[book["id"]] = dict(book, added="2026-01-01", parts="p", chapters=28)
        self.assertEqual(2, finds.check_titles(books, Answers(), ["Natasha Stone"]))
        tent = books["yt:aaaaaaaaaaa"]
        self.assertEqual(("The Empty Tent", "Natasha Stone", "en", "2026-01-01", "p", 28), tuple(tent[k] for k in ("title", "author", "lang", "added", "parts", "chapters")))
        self.assertEqual("fa", books["yt:bbbbbbbbbbb"]["lang"])
        self.assertNotIn("yt:ccccccccccc", books)
        self.assertNotIn("own", books["yt:ddddddddddd"])
        finds.check_titles(books, Answers(), [])
        self.assertEqual("ddddddddddd", asked[-1])
        self.assertEqual(5, len(asked))


class Chapters(unittest.TestCase):
    def test_times_in_the_description(self):
        page = {"attributedDescription": {"content": "Hello\n0:00 Opening\n12:30 - Chapter 1\n1:02:03 Chapter 2\nsee you"}}
        self.assertEqual([("Opening", 0), ("Chapter 1", 750), ("Chapter 2", 3723)], finds.chapters_of(page, 7200))
        self.assertEqual([], finds.chapters_of({"attributedDescription": {"content": "0:00 Only one"}}, 7200))

    def test_parts_cover_the_whole_video(self):
        class Answers:
            open = True

            def ask(self, path, **body):
                return {"attributedDescription": {"content": "0:10 A\n10:00 B\n20:00 C"}}

        book = finds.book_of_video(video("Dracula by Bram Stoker | Full Audiobook"), "en")
        with tempfile.TemporaryDirectory() as folder:
            finds.add_parts({book["id"]: book}, folder, "https://x/", Answers())
            with open(os.path.join(folder, "aaaaaaaaaaa.json"), encoding="utf-8") as f:
                rows = json.load(f)["chapters"]
        self.assertEqual("https://x/yt/aaaaaaaaaaa.json", book["parts"])
        self.assertEqual(0, rows[0]["at"])
        self.assertEqual(18000, sum(r["s"] for r in rows))


class Memory(unittest.TestCase):
    def test_nothing_is_forgotten(self):
        memory = {"channels": [], "titles": []}
        row = {"title": "Dune", "author": "Frank Herbert", "lang": "en", "from": "audible"}
        finds.add_titles(memory, [row])
        memory["titles"][0]["video"] = "bbbbbbbbbbb"
        finds.add_titles(memory, [dict(row, title="Dune: Book One")])
        self.assertEqual(["bbbbbbbbbbb"], [t["video"] for t in memory["titles"]])
        finds.add_channel(memory, "UC1", "Reader", "en", 3)
        finds.add_channel(memory, "UC1", "Reader", "en")
        self.assertEqual([3], [c["books"] for c in memory["channels"]])

    def test_a_refusing_youtube_loses_nothing(self):
        class Refuses(finds.YouTube):
            def ask(self, path, **body):
                self.refused = 3
                return {}

        memory = {"channels": [{"id": "UC1", "title": "R", "lang": "en", "books": 2, "first": "", "read": ""}], "titles": []}
        books = {"yt:a": {"id": "yt:a", "lang": "en", "title": "Dune"}}
        self.assertEqual({}, finds.find_videos(memory, books, set(), Refuses(1)))
        self.assertEqual((1, 1, ""), (len(books), len(memory["channels"]), memory["channels"][0]["read"]))


class Shop(unittest.TestCase):
    def product(self, **more):
        return {"title": "Dune", "language": "english", "release_date": "2006-12-31", "authors": [{"name": "Frank Herbert"}], "runtime_length_min": 1262,
                "content_delivery_type": "MultiPartBook", "product_images": {"500": "c.jpg"}, "rating": {"overall_distribution": {"num_ratings": 90000}}, **more}

    def test_only_books_that_are_out(self):
        self.assertEqual((90000, "c.jpg", 75720), tuple(finds.audible_row(self.product())[k] for k in ("ratings", "cover", "seconds")))
        for other in ({"release_date": "2999-01-01"}, {"language": "german"}, {"content_delivery_type": "PodcastParent"}, {"runtime_length_min": 20}):
            self.assertIsNone(finds.audible_row(self.product(**other)), other)

    def test_a_sample_is_not_the_book(self):
        memory = {"channels": [], "titles": [dict(finds.audible_row(self.product()), video="a", tried="2026-12-24", place=0)]}
        books = {"yt:a": {"id": "yt:a", "lang": "en", "title": "Dune", "author": "Frank Herbert", "seconds": 3700, "popular": "audible"}}
        finds.drop_wrong_lengths(memory, books)
        self.assertEqual((None, "", None), (memory["titles"][0].get("video"), memory["titles"][0]["tried"], books["yt:a"].get("popular")))
        self.assertEqual(([], []), finds.shop_shelves(memory, books.values()))

    def test_a_series_is_not_one_book(self):
        dune = finds.audible_row(self.product())
        self.assertEqual([True, False, True], [finds.right_length(dune, s) for s in (75000, 140000, 0)])

    def test_the_shop_names_the_book_in_full(self):
        memory = {"channels": [], "titles": [dict(finds.audible_row(self.product(title="Dune Messiah")), video="a", place=0)]}
        books = [{"id": "yt:a", "lang": "en", "title": "Dune", "author": "Frank Herbert", "seconds": 75000}]
        finds.shop_shelves(memory, books)
        self.assertEqual("Dune Messiah", books[0]["title"])

    def test_rows_with_covers_the_most_listened_first(self):
        new = finds.audible_row(self.product(title="Fresh", release_date=finds.today(), rating={"overall_distribution": {"num_ratings": 400}}))
        less = finds.audible_row(self.product(title="Emma", authors=[{"name": "Jane Austen"}], rating={"overall_distribution": {"num_ratings": 9000}}))
        memory = {"channels": [], "titles": [dict(less, place=0), dict(finds.audible_row(self.product()), video="a", place=1), dict(new, video="n", place=2)]}
        books = [{"id": "yt:a", "lang": "en", "title": "Dune", "author": "", "seconds": 75000, "cover": "x"}, {"id": "yt:n", "lang": "en", "title": "Fresh", "author": "", "seconds": 75000},
                 {"id": "ia:e", "lang": "en", "title": "Emma", "author": "Jane Austen", "seconds": 0}]
        self.assertEqual((["yt:a", "ia:e"], ["yt:n"]), finds.shop_shelves(memory, books))
        self.assertEqual("c.jpg", books[0]["cover"])


class Spotify(unittest.TestCase):
    def test_answer(self):
        body = {"data": {"searchV2": {"audiobooks": {"items": [{"data": {"name": "Dune", "authorsV2": {"items": [{"data": {"name": "Frank Herbert"}}]}}}]},
                                      "podcasts": {"items": [{"data": {"name": "کتاب صوتی", "publisher": {"name": "M"}}}]}}}}
        self.assertEqual({"books": [("Dune", "Frank Herbert")], "shows": [("کتاب صوتی", "M")]}, spotify_names.parse(body))


if __name__ == "__main__":
    unittest.main()
