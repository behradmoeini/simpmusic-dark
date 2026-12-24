package com.maxrave.simpmusic.ui.component

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Lyrics without times still move with the song on a TV; these are the times they move by. */
class GuessedLyricTimesTest {
    private val song = listOf("اون که واست بهم میریخت", "پشتتو کرده خالی", "", "بمیرم از تنهایی چشمم نمیبینه تورو", "برو")

    @Test
    fun `lines come in order, inside the song, and blank ones are never current`() {
        val starts = guessedLineStarts(song, 200_000)
        assertEquals(listOf(0, 1, 3, 4), starts.map { it.index })
        assertEquals(starts.sortedBy { it.startTimeMs }, starts)
        assertEquals(12_000, starts.first().startTimeMs)
        assertEquals(182_000, starts.last().startTimeMs)
    }

    @Test
    fun `a longer line keeps the page longer`() {
        val (first, second, third, fourth) = guessedLineStarts(song, 200_000).map { it.startTimeMs }
        assertTrue(fourth - third > third - second)
        assertTrue(second > first)
    }

    @Test
    fun `nothing to go by gives nothing`() {
        assertEquals(emptyList(), guessedLineStarts(song, 0))
        assertEquals(emptyList(), guessedLineStarts(listOf("one line"), 200_000))
        assertEquals(emptyList(), guessedLineStarts(listOf("", "♫"), 200_000))
    }

    @Test
    fun `the lines around the guess stand out, not one alone`() {
        assertEquals(listOf(0f, 0.6f, 1f, 1f, 1f, 0.6f, 0f), (-3..3).map { guessedFocus(it) })
    }
}
