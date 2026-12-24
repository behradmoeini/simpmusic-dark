package com.maxrave.simpmusic.audiobook

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LongVideosTest {
    private fun video(
        id: String,
        minutes: Long,
    ) = AudiobookChapter("Video $id", "", minutes * 60, videoId = id)

    @Test
    fun `a book in one long video is cut into parts that cover all of it`() {
        val parts = cutLongVideos(listOf(video("aaaaaaaaaaa", 125)), persian = true)
        assertEquals(4, parts.size)
        assertEquals("بخش 1", parts.first().title)
        assertEquals(125L * 60, parts.sumOf { it.durationSeconds!! })
        parts.zipWithNext { a, b -> assertEquals(a.startSeconds!! + a.durationSeconds!!, b.startSeconds) }
        assertEquals(4, parts.map { it.audioId }.toSet().size)
    }

    @Test
    fun `videos of an hour or less and parts named already stay as they are`() {
        val short = listOf(video("aaaaaaaaaaa", 60), video("bbbbbbbbbbb", 20))
        assertEquals(short, cutLongVideos(short, persian = false))
        val named = listOf(video("aaaaaaaaaaa", 90).copy(startSeconds = 0))
        assertEquals(named, cutLongVideos(named, persian = false))
    }

    @Test
    fun `the part that plays is found by the place in the video`() {
        val parts = cutLongVideos(listOf(video("aaaaaaaaaaa", 120)), persian = false)
        assertEquals("Part 1", partAt(parts, "aaaaaaaaaaa", 0)?.title)
        assertEquals("Part 2", partAt(parts, "aaaaaaaaaaa", 30 * 60_000L)?.title)
        assertEquals("Part 4", partAt(parts, "aaaaaaaaaaa", 119 * 60_000L)?.title)
        assertNull(partAt(listOf(video("aaaaaaaaaaa", 20)), "aaaaaaaaaaa", 0))
    }

    @Test
    fun `a book whose parts are cut anew goes on at the same minute`() {
        val before = cutLongVideos(listOf(video("aaaaaaaaaaa", 120)), persian = true)
        // Ten minutes into the third half hour: minute 70.
        val mine = AudiobookProgress(Audiobook(id = "yt:aaaaaaaaaaa"), 2, 4, "بخش 3", chapterId = before[2].audioId, positionMs = 10 * 60_000L)
        assertEquals(2, mine.indexIn(before))
        assertEquals(10 * 60_000L, mine.placeIn(before[2], before))
        assertNull(mine.placeIn(before[1], before))
        val named = listOf(0L, 5L, 65L, 100L).map { AudiobookChapter("At $it", "", 60, videoId = "aaaaaaaaaaa", startSeconds = it * 60) }
        assertEquals("At 65", named[mine.indexIn(named)!!].title)
        assertEquals(5 * 60_000L, mine.placeIn(named[2], named))
        assertNull(mine.placeIn(named[3], named))
        assertNull(mine.copy(finished = true).placeIn(named[2], named))
        assertNull(mine.placeIn(video("bbbbbbbbbbb", 20), named))
    }

    @Test
    fun `a chapter list names parts of a video`() {
        val list = AudiobookLibrary.parseChapterList("""{"chapters":[{"t":"One","v":"aaaaaaaaaaa","at":0,"s":60},{"t":"Two","v":"aaaaaaaaaaa","at":60,"s":90},{"t":"No link"}]}""")
        assertEquals(listOf("aaaaaaaaaaa#0", "aaaaaaaaaaa#60"), list.map { it.audioId })
        assertEquals(60_000L, list[1].startMs)
    }

    @Test
    fun `the parts of one video are one download, and the videos of a playlist one each`() {
        val parts = cutLongVideos(listOf(video("aaaaaaaaaaa", 125), video("bbbbbbbbbbb", 20)), persian = false)
        assertEquals(5, parts.size)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), parts.map { it.downloadId }.distinct())
        val file = AudiobookChapter("One", "https://example.org/1.mp3", 60)
        assertEquals(file.audioId, file.downloadId)
    }
}
