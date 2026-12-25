"""python scripts/audiobooks/test_known.py (no network)."""
import datetime
import unittest

import known


def edition(title, writers, votes=10, audio=False, readers=(), seconds=0, cover="https://img/c.jpg"):
    return {"title": title, "writers": list(writers), "readers": list(readers), "votes": votes, "cover": cover, "audio": audio, "seconds": seconds, "seen": "2026-12-01"}


def book(title, author="", description="", lang="fa", source="yt", **more):
    return dict({"id": "yt:" + title, "title": title, "author": author, "description": description or title, "lang": lang, "source": source,
                 "cover": "still.jpg", "narrator": "", "seconds": 0, "views": 0, "downloads": 0}, **more)


class Names(unittest.TestCase):
    def test_one_writer_spelled_two_ways(self):
        self.assertTrue(known.names_person("جنایت و مکافات اثر داستایوفسکی", "فئودور داستایفسکی"))
        self.assertTrue(known.names_person("کیمیاگر | پائولو کوئیلو", "پائولو کوئیلو"))
        self.assertFalse(known.names_person("کیمیاگر | پائولو کوئیلو", "الیف شافاک"))

    def test_a_reader_needs_the_whole_name(self):
        self.assertTrue(known.says_name("کتاب صوتی بیگانه با صدای آرمان سلطان زاده", "آرمان سلطان‌زاده"))
        self.assertFalse(known.says_name("کتاب صوتی بیگانه با صدای آرمان", "آرمان سلطان‌زاده"))
        self.assertFalse(known.says_name("علی", "علی"))

    def test_the_names_a_book_may_stand_under(self):
        self.assertIn((known.key("یک اتفاق مسخره"), True), known.title_names(book("یک اتفاق مسخره نوشته‌ی", "فئودور داستایفسکی")))
        self.assertIn((known.key("ملت عشق"), True), known.title_names(book("کتاب صوتی ملت عشق")))
        self.assertIn((known.key("شاهنامه"), True), known.title_names(book("شاهنامه · بخش 6", "ابوالقاسم فردوسی")))
        # A title that ends in its writer: the name without them is only half a match.
        self.assertIn((known.key("مالون می میرد"), False), known.title_names(book("مالون می میرد ساموئل بکت")))
        self.assertEqual(known.key("مورچه آرژانتینی"), known.key("مورچه‌ی آرژانتینی"))


class Persian(unittest.TestCase):
    def match(self, b, editions):
        return known.persian_match(b, editions)

    def test_the_writer_has_to_agree(self):
        mine = edition("بیگانه", ["آلبر کامو"], 500)
        other = edition("بیگانه", ["کسی دیگر"], 900)
        found, writer = self.match(book("بیگانه", "آلبر کامو"), [mine, other])
        self.assertEqual([mine], found)
        self.assertEqual("آلبر کامو", writer)
        self.assertEqual(([], ""), self.match(book("بیگانه", "نویسنده ناشناس"), [mine, other]))

    def test_a_writer_named_only_in_the_recording_s_own_words(self):
        mine = edition("بیگانه", ["آلبر کامو"])
        found, writer = self.match(book("بیگانه", description="کتاب صوتی بیگانه | آلبر کامو | کامل"), [mine])
        self.assertEqual(("آلبر کامو", 1), (writer, len(found)))

    def test_a_short_name_without_a_writer_is_no_match(self):
        self.assertEqual(([], ""), self.match(book("بیگانه"), [edition("بیگانه", ["آلبر کامو"])]))

    def test_a_long_name_only_one_writer_used(self):
        found, writer = self.match(book("سمفونی مردگان بزرگ"), [edition("سمفونی مردگان بزرگ", ["عباس معروفی"]), edition("سمفونی مردگان بزرگ", ["عباس معروفی"], audio=True)])
        self.assertEqual((2, "عباس معروفی"), (len(found), writer))
        self.assertEqual(([], ""), self.match(book("سمفونی مردگان بزرگ"), [edition("سمفونی مردگان بزرگ", ["عباس معروفی"]), edition("سمفونی مردگان بزرگ", ["کسی دیگر"])]))

    def test_half_a_name_needs_the_writer(self):
        shop = [edition("مالون می میرد", ["ساموئل بکت"])]
        self.assertEqual(1, len(self.match_cut(book("مالون می میرد ساموئل بکت"), shop)))
        self.assertEqual(0, len(self.match_cut(book("مالون می میرد در پاریس"), shop)))

    def match_cut(self, b, editions):
        return known.persian_match(b, editions, whole=False)[0]

    def test_a_short_name_with_the_length_of_the_book(self):
        shop = [edition("ساداکو", ["سوزوکی کوجی"], audio=True, seconds=30000)]
        self.assertEqual(1, len(self.match(book("ساداکو", seconds=27000), shop)[0]))
        self.assertEqual(0, len(self.match(book("ساداکو", seconds=9000), shop)[0]))
        # It names a writer, and not the shop's: another book of that name.
        self.assertEqual(0, len(self.match(book("ساداکو", seconds=27000, description="ساداکو نوشته کسی دیگر"), shop)[0]))

    def test_a_whole_series_is_not_the_book(self):
        shop = [edition("بیگانه", ["آلبر کامو"], audio=True, seconds=10000)]
        self.assertEqual(0, len(self.match(book("بیگانه", "آلبر کامو", seconds=90000), shop)[0]))

    def test_a_publisher_s_text_may_say_summary(self):
        shop = [edition("صید قزل آلا", ["ریچارد براتیگان"])]
        mine = book("صید قزل آلا", source="ia", description="معرفی کتاب صوتی صید قزل آلا اثر ریچارد براتیگان")
        self.assertEqual(1, len(self.match(mine, shop)[0]))

    def test_a_summary_is_not_the_book(self):
        whole = edition("بیگانه", ["آلبر کامو"], audio=True, seconds=20000)
        self.assertEqual(([], ""), self.match(book("بیگانه", "آلبر کامو", seconds=3700), [whole]))
        self.assertEqual(([], ""), self.match(book("بیگانه", "آلبر کامو", description="خلاصه کتاب بیگانه آلبر کامو"), [whole]))
        self.assertEqual(1, len(self.match(book("بیگانه", "آلبر کامو", seconds=15000), [whole])[0]))

    def test_the_printed_cover_before_the_audio_one(self):
        printed = edition("بیگانه", ["آلبر کامو"], 5, cover="https://img/front.jpg")
        audio = edition("بیگانه", ["آلبر کامو"], 900, audio=True, cover="https://img/audio.jpg")
        self.assertEqual("https://img/front.jpg?w=600", known.persian_cover([audio, printed]))
        self.assertEqual("https://img/audio.jpg?w=600", known.persian_cover([audio]))

    def test_a_book_is_marked_and_a_wrong_match_does_not_confirm_itself(self):
        memory = {"fa": {"7": edition("سمفونی مردگان بزرگ", ["عباس معروفی"], 40), "8": edition("سمفونی مردگان بزرگ", ["عباس معروفی"], 60, audio=True)}}
        b = book("سمفونی مردگان بزرگ")
        self.assertEqual(1, known.know_persian([b], memory, names={}))
        self.assertEqual((100, "عباس معروفی", "https://img/c.jpg?w=600", "still.jpg"), (b["known"], b["author"], b["cover"], b["own_cover"]))
        # A recording named with its writer takes the book's own name, and a volume keeps its number.
        named = book("سمفونی مردگان بزرگ عباس معروفی")
        third = book("سمفونی مردگان بزرگ 3", "عباس معروفی")
        known.know_persian([named, third], memory, names={})
        self.assertEqual(("سمفونی مردگان بزرگ", "سمفونی مردگان بزرگ 3"), (named["title"], third["title"]))
        self.assertEqual(named["known_as"], third["known_as"])
        seventh = book("سمفونی مردگان بزرگ 7", known_as=third["known_as"])
        self.assertEqual([third], known.one_each([seventh, third]))
        known.forget(named)
        self.assertEqual("سمفونی مردگان بزرگ عباس معروفی", named["title"])
        # The shop gains a second writer under the same name: the writer it gave last time must not count as the book's own.
        memory["fa"]["9"] = edition("سمفونی مردگان بزرگ", ["کسی دیگر"], 5)
        self.assertEqual(0, known.know_persian([b], memory, names={}))
        self.assertEqual(("", "still.jpg", False), (b["author"], b["cover"], "known" in b))


class English(unittest.TestCase):
    def test_what_the_shop_knows_marks_the_book(self):
        mine = book("Dune", "Frank Herbert", lang="en", seconds=76000)
        archive = book("Emma", "Jane Austen", lang="en", source="ia")
        unknown = book("My Own Story", "Nobody Atall", lang="en")
        shop = [{"title": "Dune", "author": "Frank Herbert", "lang": "en", "ratings": 90000, "cover": "dune.jpg", "seconds": 75600},
                {"title": "Emma", "author": "Jane Austen", "lang": "en", "ratings": 7000, "cover": "emma.jpg", "seconds": 60000}]
        memory = {"en": {known.finds.title_key(unknown): {"ratings": 0, "cover": "", "seconds": 0, "seen": "2026-12-01"}}}
        self.assertEqual(2, known.know_english([mine, archive, unknown], memory, shop))
        self.assertEqual((90000, "dune.jpg"), (mine["known"], mine["cover"]))
        # A reading by volunteers keeps its own cover.
        self.assertEqual((7000, "still.jpg"), (archive["known"], archive["cover"]))
        self.assertNotIn("known", unknown)


class Readers(unittest.TestCase):
    MEMORY = {"fa": {
        "1": edition("الف", ["نویسنده یک"], 900, audio=True, readers=["آرمان سلطان‌زاده"]),
        "2": edition("ب", ["نویسنده دو"], 300, audio=True, readers=["آرمان سلطان‌زاده", "مهدی پاکدل"]),
        "3": edition("ج", ["نویسنده سه"], 50, readers=["چاپی نیست"]),
    }}

    def test_voices_come_from_audio_editions(self):
        self.assertEqual({"آرمان سلطان‌زاده": 1200, "مهدی پاکدل": 300}, known.voices(self.MEMORY))

    def test_a_reader_is_named_from_the_recording_s_own_words(self):
        mine = book("کتابی", description="کتاب صوتی کتابی با صدای آرمان سلطان زاده")
        other = book("دیگری", description="کتاب صوتی دیگری")
        kept = book("سومی", narrator="کسی که خودش گفته", description="با صدای مهدی پاکدل")
        found = known.name_readers([mine, other, kept], self.MEMORY)
        self.assertEqual("آرمان سلطان‌زاده", mine["narrator"])
        self.assertEqual("", other["narrator"])
        self.assertEqual("کسی که خودش گفته", kept["narrator"])
        self.assertEqual({"آرمان سلطان‌زاده": 1200}, found)

    def test_a_writer_who_also_reads_is_not_called_the_reader_of_their_own_book(self):
        memory = {"fa": {"1": edition("الف", ["x"], 900, audio=True, readers=["عباس معروفی"])}}
        mine = book("سمفونی مردگان", "عباس معروفی", description="سمفونی مردگان عباس معروفی")
        known.name_readers([mine], memory)
        self.assertEqual("", mine["narrator"])


class Order(unittest.TestCase):
    def test_known_books_first_then_the_most_heard(self):
        a = book("a", known=5000, views=100)
        b = book("b", known=20, views=900000)
        c = book("c", views=5000000)
        d = book("d", views=10)
        self.assertEqual(["a", "b", "c", "d"], [x["title"] for x in known.front([d, c, b, a])])

    def test_new_books_by_how_they_were_received(self):
        now = datetime.date(2026, 12, 20)
        quiet = book("quiet", released="2026-12-18", views=40)
        loved = book("loved", released="2026-11-01", views=90000)
        famous = book("famous", released="2026-12-01", views=3000, known=4000)
        ranked = sorted([quiet, loved, famous], key=lambda x: -known.received(x, now))
        self.assertEqual(["famous", "loved", "quiet"], [x["title"] for x in ranked])
        self.assertEqual(0.0, known.received(book("undated"), now))

    def test_voices_take_turns(self):
        readers = {"الف": 5000, "ب": 400, "پ": 10}
        books = [book(f"{r}{n}", narrator=r, known=100 - n) for r in readers for n in range(4)]
        row = known.voice_row(books, readers, 40)
        self.assertEqual(["yt:الف0", "yt:ب0", "yt:الف1", "yt:ب1", "yt:الف2", "yt:ب2"], row)


if __name__ == "__main__":
    unittest.main()
