package com.maxrave.simpmusic.utils

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SearchRelevanceTest {
    @Test
    fun accentsAndKeyboardsDoNotMatter() {
        assertEquals("beyonce", foldForSearch("Beyoncé"))
        assertEquals(foldForSearch("علي"), foldForSearch("علی"))
        assertEquals(foldForSearch("آهنگ"), foldForSearch("اهنگ"))
        assertEquals("2020 12", foldForSearch("۲۰۲۰ ١٢"))
        assertEquals(foldForSearch("بازنده ها"), foldForSearch("بازنده\u200Cها"))
        assertEquals("dont stop", foldForSearch("Don't Stop"))
    }

    @Test
    fun closerTitlesScoreHigher() {
        val scores = listOf("Hello", "Hello Again", "Say Hello", "Goodbye").map { searchRelevance("hello", it) }
        assertEquals(listOf(4, 3, 2, 0), scores)
    }

    @Test
    fun theArtistCountsForTheWordsTheTitleLacks() {
        assertEquals(1, searchRelevance("ed sheeran shape of you", "Shape of You", "Ed Sheeran"))
        assertEquals(0, searchRelevance("ed sheeran shape of you", "Shape of You"))
    }

    @Test
    fun aPersianNameTypedInLatinIsFound() {
        assertTrue(searchRelevance("shadmehr", "تقدیر", "شادمهر عقیلی") > 0)
        assertEquals(0, searchRelevance("googoosh", "تقدیر", "شادمهر عقیلی"))
    }
}
