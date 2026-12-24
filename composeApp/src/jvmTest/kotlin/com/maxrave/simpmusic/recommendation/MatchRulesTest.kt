package com.maxrave.simpmusic.recommendation

import com.maxrave.simpmusic.recommendation.SimilarMix.NamedResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class MatchRulesTest {
    private fun match(
        artist: String,
        title: String,
        seconds: Int?,
        vararg results: NamedResult,
    ) = SimilarMix.confidentMatch(listOf(artist), title, seconds, results.toList())

    @Test
    fun anotherRecordingIsAnotherSong() {
        val studio = NamedResult("Tehran", "Sogand", 200)
        val live = NamedResult("Tehran (Live)", "Sogand", 201)
        assertEquals(1, match("Sogand", "Tehran", 200, live, studio))
        assertEquals(-1, match("Sogand", "Tehran", 200, live))
        assertEquals(0, match("Sogand", "Tehran (Live)", 200, live, studio))
        assertNotEquals(SimilarMix.matchKey("Sogand", "Tehran"), SimilarMix.matchKey("Sogand", "Tehran (Remix)"))
    }

    @Test
    fun aSharedTitleNeedsTheArtistOrTheLength() {
        assertEquals(-1, match("Adele", "Hello", 295, NamedResult("Hello", "Lionel Richie", 247)))
        assertEquals(-1, match("Adele", "Hello", null, NamedResult("Hello", "Lionel Richie", 247)))
        assertEquals(0, match("Adele", "Hello", 295, NamedResult("Hello", "Some Channel", 296)))
    }

    @Test
    fun anUploadNamedArtistDashTitleIsTheSong() {
        assertEquals(0, match("Roody", "Mahi", 180, NamedResult("Roody - Mahi (Official Music Video)", "Roody", 184)))
    }

    @Test
    fun aCommaInsideANameDoesNotSplitIt() {
        assertEquals(listOf("Tyler, The Creator", "Kali Uchis"), SpotifyCatalog.splitArtists("Tyler, The Creator,\u00A0Kali Uchis"))
    }
}
