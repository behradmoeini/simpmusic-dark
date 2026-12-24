package com.maxrave.simpmusic.audiobook

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class AudiobookLibraryTest {
    private fun item(files: String) = Json.parseToJsonElement("""{"files":[$files]}""").jsonObject

    @Test
    fun chaptersAreTheOriginalMp3FilesInNaturalOrder() {
        val chapters =
            AudiobookLibrary.parseArchiveChapters(
                "Book One",
                item(
                    """
                    {"name":"part 10.mp3","format":"VBR MP3","source":"original","length":"61.5","title":"Book"},
                    {"name":"part 2.mp3","format":"VBR MP3","source":"original","length":"1:01:05","title":"Book"},
                    {"name":"part 2.ogg","format":"Ogg Vorbis","source":"derivative","length":"3665"},
                    {"name":"cover.jpg","format":"JPEG","source":"original"}
                    """,
                ),
            )
        assertEquals(listOf("Part 1", "Part 2"), chapters.map { it.title })
        assertEquals("https://archive.org/download/Book%20One/part%202.mp3", chapters[0].audioUrl)
        assertEquals(listOf(3665L, 61L), chapters.map { it.durationSeconds })
    }

    @Test
    fun fileTitlesAreKeptWhenTheyDiffer() {
        val chapters =
            AudiobookLibrary.parseArchiveChapters(
                "x",
                item(
                    """
                    {"name":"b.mp3","format":"VBR MP3","source":"original","title":"Second night"},
                    {"name":"a.mp3","format":"VBR MP3","source":"original","title":"Preface"}
                    """,
                ),
            )
        assertEquals(listOf("Preface", "Second night"), chapters.map { it.title })
    }

    @Test
    fun aDerivedMp3IsUsedWhenTheUploadHasNone() {
        val chapters =
            AudiobookLibrary.parseArchiveChapters(
                "x",
                item("""{"name":"a.mp3","format":"64Kbps MP3","source":"derivative","length":"10"}"""),
            )
        assertEquals(1, chapters.size)
    }

    @Test
    fun searchFindsPersianTitlesHoweverTheyAreTyped() {
        val catalog =
            AudiobookCatalog(
                books =
                    listOf(
                        Audiobook(id = "1", title = "بلندی‌های بادگیر", author = "امیلی برونته", downloads = 5),
                        Audiobook(id = "2", title = "کیمیاگر", author = "پائولو کوئیلو", downloads = 9),
                    ),
            )
        assertEquals(listOf("1"), AudiobookLibrary.filter(catalog, "بلندي های").map { it.id })
        assertEquals(listOf("2"), AudiobookLibrary.filter(catalog, "كیمیاگر کوئیلو").map { it.id })
        assertEquals(emptyList(), AudiobookLibrary.filter(catalog, "  "))
    }

    @Test
    fun chapterListKeepsItsOrderAndSkipsBrokenEntries() {
        val chapters =
            AudiobookLibrary.parseChapterList(
                """{"chapters":[{"t":"غزل شمارهٔ ۲","u":"https://i.ganjoor.net/a/2131-ff.mp3"},
                {"t":"no link"},{"t":"غزل شمارهٔ ۱","u":"https://i.ganjoor.net/a/2130-ff.mp3","s":95}]}""",
            )
        assertEquals(listOf("غزل شمارهٔ ۲", "غزل شمارهٔ ۱"), chapters.map { it.title })
        assertEquals(listOf(null, 95L), chapters.map { it.durationSeconds })
        assertEquals("https://i.ganjoor.net/a/2131-ff.mp3", chapters[0].audioUrl)
    }

    @Test
    fun theSmallCopyPlaysAndTheUploadNamesIt() {
        val files =
            item(
                """
                {"name":"01.mp3","format":"128Kbps MP3","source":"original","length":"100","title":"One"},
                {"name":"01_64kb.mp3","format":"64Kbps MP3","source":"derivative","original":"01.mp3","length":"100"},
                {"name":"whole.m4b","format":"LibriVox Apple Audiobook","source":"derivative","original":"whole.zip"}
                """,
            )
        val chapter = AudiobookLibrary.parseArchiveChapters("x", files).single()
        assertEquals("One", chapter.title)
        assertEquals("https://archive.org/download/x/01_64kb.mp3", chapter.audioUrl)
    }

    @Test
    fun aBookWithoutMp3StillHasItsParts() {
        val files = item("""{"name":"a.m4b","format":"M4B","source":"original"},{"name":"b.m4b","format":"M4B","source":"original"}""")
        assertEquals(listOf("بخش 1", "بخش 2"), AudiobookLibrary.parseArchiveChapters("x", files, persian = true).map { it.title })
    }

    @Test
    fun progressFollowsItsPartWhenTheListGrows() {
        val parts = listOf("a", "b", "c").map { AudiobookChapter(it, "https://e.com/$it.mp3", 600) }
        val progress =
            AudiobookProgress(Audiobook(id = "1"), 1, 3, "b", 0, chapterId = parts[1].audioId, secondsTotal = 1800, secondsBefore = 600)
        assertEquals(1, progress.indexIn(parts))
        assertEquals(2, progress.indexIn(listOf(AudiobookChapter("0", "https://e.com/0.mp3", 600)) + parts))
        assertEquals(1100L, progress.secondsLeft(100_000))
        assertEquals(null, progress.copy(secondsTotal = 0).secondsLeft(0))
    }

    @Test
    fun aStartedBookTakesOverACorrectedName() {
        val started = Audiobook(id = "yt:U4Lzr4WoRZw", source = "yt", ref = "U4Lzr4WoRZw", title = "چادر خالی", lang = "fa", cover = "c", seconds = 28397)
        val listed = started.copy(title = "The Empty Tent", author = "Natasha Stone", lang = "en", description = "d")
        assertEquals(listed.copy(description = ""), started.namedAs(listed))
        assertEquals(started, started.namedAs(null))
    }
}
