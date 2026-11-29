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
}
