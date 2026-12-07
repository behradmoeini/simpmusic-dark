package com.maxrave.simpmusic.recommendation.engine

import com.maxrave.simpmusic.recommendation.SpotifySong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpotifyBlendTest {
    private fun song(
        title: String,
        artist: String,
    ) = SpotifySong(title.lowercase(), title, listOf(artist))

    @Test
    fun aSongSeveralRadiosNameBeatsOneASingleRadioRanksHigh() {
        val a = listOf(song("Seed A", "X"), song("Only A", "P"), song("Both", "Q"))
        val b = listOf(song("Seed B", "Y"), song("Other", "R"), song("Both", "Q"))
        val ranked = SpotifyBlend.rank(listOf(1.0 to a, 1.0 to b), { _, _ -> false }, { 1.0 })
        assertEquals("Both", ranked.first().song.title)
        assertEquals(2, ranked.first().radios)
    }

    @Test
    fun seedsExcludedSongsAndRemovedArtistsAreLeftOut() {
        val a = listOf(song("Seed", "X"), song("Played", "P"), song("Hidden artist", "H"), song("Keep", "K"), song("Seed", "X"))
        val ranked =
            SpotifyBlend.rank(
                listOf(1.0 to a),
                exclude = { key, _ -> key.endsWith("|played") },
                artistFactor = { if (it == "h") 0.0 else 1.0 },
            )
        assertEquals(listOf("Keep"), ranked.map { it.song.title })
    }

    @Test
    fun theListenersRecordReordersSpotifysRanking() {
        val a = listOf(song("Seed", "X"), song("First", "Skipped"), song("Second", "Loved"))
        val ranked = SpotifyBlend.rank(listOf(1.0 to a), { _, _ -> false }, { if (it == "skipped") 0.15 else 1.0 })
        assertEquals(listOf("Second", "First"), ranked.map { it.song.title })
    }

    @Test
    fun capPerArtistKeepsTheBestOfEach() {
        val a = listOf(song("Seed", "X")) + (1..5).map { song("S$it", "Same") } + song("Other", "O")
        val capped = SpotifyBlend.capPerArtist(SpotifyBlend.rank(listOf(1.0 to a), { _, _ -> false }, { 1.0 }), 2)
        assertEquals(listOf("S1", "S2", "Other"), capped.map { it.song.title })
        assertTrue(SpotifyBlend.positionWeight(0) > SpotifyBlend.positionWeight(13))
    }
}
