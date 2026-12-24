package com.maxrave.simpmusic.recommendation.engine

import com.maxrave.simpmusic.compat.putIfMissing
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.recommendation.SpotifySong

/** A song Spotify's radios suggest, with how strongly, after the listener's own record is applied. */
data class BlendedSong(
    val song: SpotifySong,
    val trackKey: String,
    val artistKey: String,
    val score: Double,
    /** How many of the radios named it. */
    val radios: Int,
)

/**
 * The hybrid: Spotify's song radios say WHICH songs go with the ones the listener plays; the
 * listener's own record here says how much each of those is worth to them.
 *
 * Pure, so it is tested on its own (`SpotifyBlendTest`).
 */
object SpotifyBlend {
    /** A radio's 2nd song is worth about twice its 14th; its 50th still counts. */
    fun positionWeight(position: Int): Double = 1.0 / (1.0 + 0.08 * position)

    /**
     * Ranks the songs of several radios. Each radio comes with the weight of its seed (how much the
     * listener likes the song it started from); a song gets the sum over every radio that names it,
     * so a song several favourites lead to beats one a single radio ranks high. The seed songs
     * themselves (each radio's first entry) are left out, and so is anything [exclude] names.
     * [artistFactor] is the listener's record for an artist: 0 removes them, below 1 holds them back.
     */
    fun rank(
        radios: List<Pair<Double, List<SpotifySong>>>,
        exclude: (trackKey: String, artistKey: String) -> Boolean,
        artistFactor: (artistKey: String) -> Double,
    ): List<BlendedSong> {
        val scores = HashMap<String, Double>()
        val counts = HashMap<String, Int>()
        val songs = LinkedHashMap<String, SpotifySong>()
        val seeds = radios.mapNotNull { it.second.firstOrNull()?.let { s -> SimilarMix.trackKey(s.artist, s.title) } }.toSet()
        for ((weight, radio) in radios) {
            if (weight <= 0) continue
            val seen = HashSet<String>()
            radio.drop(1).forEachIndexed { index, song ->
                val key = SimilarMix.trackKey(song.artist, song.title)
                if (key in seeds || !seen.add(key)) return@forEachIndexed
                scores[key] = (scores[key] ?: 0.0) + weight * positionWeight(index)
                counts[key] = (counts[key] ?: 0) + 1
                songs.putIfMissing(key, song)
            }
        }
        return songs.entries
            .mapNotNull { (key, song) ->
                val artistKey = SimilarMix.key(song.artist)
                if (artistKey.isEmpty() || exclude(key, artistKey)) return@mapNotNull null
                val factor = artistFactor(artistKey)
                if (factor <= 0) return@mapNotNull null
                BlendedSong(song, key, artistKey, (scores[key] ?: 0.0) * factor, counts[key] ?: 0)
            }.sortedByDescending { it.score }
    }

    /** At most [perArtist] songs of any one artist, best first, keeping the ranking. */
    fun capPerArtist(
        ranked: List<BlendedSong>,
        perArtist: Int,
    ): List<BlendedSong> {
        val taken = HashMap<String, Int>()
        return ranked.filter { ((taken[it.artistKey] ?: 0) + 1).also { n -> taken[it.artistKey] = n } <= perArtist }
    }
}
