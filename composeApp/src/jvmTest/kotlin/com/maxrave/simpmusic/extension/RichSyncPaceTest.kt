package com.maxrave.simpmusic.extension

import com.maxrave.domain.data.model.metadata.Line
import kotlin.test.Test
import kotlin.test.assertEquals

/** The words of a line fill up to the next line instead of finishing a second early. */
class RichSyncPaceTest {
    private fun line(
        start: Long,
        end: Long,
    ) = Line(endTimeMs = "$end", startTimeMs = "$start", words = "")

    private fun parsed(
        start: Long,
        end: Long,
        vararg words: Long,
    ) = ParsedRichSyncLine(words.map { WordTiming("w", start + it) }, start, end)

    // The first lines of a real song: words done after about 2 s, the next line after 3, one break.
    private val quick = listOf(line(33_930, 35_999), line(36_950, 38_953), line(40_030, 42_233), line(43_320, 45_405), line(54_740, 57_109), line(58_200, 60_086))

    @Test
    fun `the last word is full as the next line starts`() {
        val slowed = parsed(33_930, 35_999, 0, 300, 684, 1_234, 1_668, 1_952).stretchedTo(36_950, usualLineStretch(quick))
        assertEquals(36_950.0, slowed.lineEndTimeMs.toDouble(), 1.0)
        assertEquals(33_930, slowed.words.first().startTimeMs)
        assertEquals(33_930 + 1_952 * 3_020.0 / 2_069, slowed.words.last().startTimeMs.toDouble(), 1.0)
    }

    @Test
    fun `before a break the words keep the song's own pace`() {
        val usual = usualLineStretch(quick)
        assertEquals(1.49, usual, 0.06)
        val slowed = parsed(43_320, 45_405, 0, 285, 620).stretchedTo(54_740, usual)
        assertEquals(43_320 + 2_085 * usual, slowed.lineEndTimeMs.toDouble(), 1.0)
        assertEquals(slowed.lineEndTimeMs, parsed(43_320, 45_405, 0, 285, 620).stretchedTo(null, usual).lineEndTimeMs)
    }

    @Test
    fun `a song whose words already fill its lines is left alone`() {
        val tight = listOf(line(0, 2_900), line(3_000, 5_950), line(6_000, 7_500), line(8_900, 11_800), line(12_000, 14_900))
        assertEquals(1.0, usualLineStretch(tight))
        val line = parsed(6_000, 7_500, 0, 500)
        assertEquals(line, line.stretchedTo(8_900, usualLineStretch(tight)))
    }

    @Test
    fun `lines without an end keep their times`() {
        val line = parsed(0, Long.MAX_VALUE, 0, 500)
        assertEquals(line, line.stretchedTo(3_000, 1.5))
        assertEquals(1.0, usualLineStretch(listOf(Line(endTimeMs = "", startTimeMs = "0", words = ""), line(3_000, 4_000))))
    }
}
