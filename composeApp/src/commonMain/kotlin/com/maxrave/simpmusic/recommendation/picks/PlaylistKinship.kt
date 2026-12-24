package com.maxrave.simpmusic.recommendation.picks

import com.maxrave.simpmusic.library.link.SourceSong
import com.maxrave.simpmusic.podcast.SpokenLanguage
import com.maxrave.simpmusic.recommendation.SimilarMix

/** A playlist found close to another, and how close. */
data class KindredPlaylist(
    val playlist: OpenedPlaylist,
    val score: Double,
    /** The artists it holds most of. */
    val artists: List<String>,
    val songKeys: Set<String>,
    val artistKeys: Set<String>,
)

/**
 * How close two playlists are, for "More like <playlist>". Three things say it: how near the artists of the
 * one are to those of the other on the map of who is played with whom, how many artists they share, and
 * whether their names mean the same thing ([PlaylistMeaning]). Two sad playlists of the same singers are
 * closer than a sad and a party one; two "Sad songs" in different languages are not close at all.
 * Pure, so it can be tested.
 */
object PlaylistKinship {
    /** Null when [other] is not of the same kind, or is the same playlist under another name. */
    fun judge(
        /** What is near the source: a taste made of its own artists, as if it were a listener. */
        near: ListenerTaste,
        source: OpenedPlaylist,
        other: OpenedPlaylist,
        otherAbout: String? = null,
    ): KindredPlaylist? {
        val mine = songs(source)
        val theirs = songs(other)
        if (theirs.size < MIN_SONGS || mine.isEmpty()) return null
        if (!speaks(near, theirs)) return null
        val keys = theirs.mapTo(HashSet()) { SimilarMix.trackKey(it.artist, it.title) }
        if (PickScoring.overlap(mine.mapTo(HashSet()) { SimilarMix.trackKey(it.artist, it.title) }, keys) > SAME) return null

        val myShares = shares(mine)
        val theirShares = shares(theirs)
        if (theirShares.values.max() > ONE_ARTIST && myShares.values.max() < ONE_ARTIST) return null
        val fit = theirs.sumOf { song -> song.artists.maxOf(near::nearness) } / theirs.size
        if (fit < MIN_FIT) return null
        val shared = myShares.entries.sumOf { (artist, share) -> minOf(share, theirShares[artist] ?: 0.0) }
        val meaning = PlaylistMeaning.closeness(PlaylistMeaning.of(source.name), PlaylistMeaning.of(other.name, otherAbout))
        val score = FIT * fit + SHARED * (shared * 2).coerceAtMost(1.0) + MEANING * meaning
        return KindredPlaylist(other, score, prominent(theirs), keys, theirShares.keys.toSet())
    }

    /** The best [count], none much like one already taken. */
    fun choose(
        judged: List<KindredPlaylist>,
        count: Int,
    ): List<KindredPlaylist> {
        val out = ArrayList<KindredPlaylist>()
        for (next in judged.sortedByDescending { it.score }) {
            if (out.size == count) break
            if (out.none { PickScoring.overlap(it.songKeys, next.songKeys) > TWINS || PlaylistMeaning.plain(it.playlist.name) == PlaylistMeaning.plain(next.playlist.name) }) out += next
        }
        return out
    }

    /** The artists a playlist holds most of, as it writes them. */
    fun prominent(
        songs: List<SourceSong>,
        count: Int = 4,
    ): List<String> =
        songs.filter { it.artist.isNotBlank() }.groupingBy { it.artist }.eachCount().entries.sortedByDescending { it.value }.take(count).map { it.key }

    private fun songs(playlist: OpenedPlaylist) =
        playlist.songs.filter { it.artist.isNotBlank() && it.title.isNotBlank() }.distinctBy { SimilarMix.trackKey(it.artist, it.title) }

    /** Each artist's share of the songs, one name in two alphabets counted as one. */
    private fun shares(songs: List<SourceSong>): Map<String, Double> =
        songs
            .groupingBy { SimilarMix.skeleton(it.artist).takeIf { bones -> bones.length >= 5 } ?: SimilarMix.key(it.artist) }
            .eachCount()
            .mapValues { it.value.toDouble() / songs.size }

    /** Not a playlist in an alphabet the source hardly uses. Latin and Persian say nothing against each other: Persian titles are written in both. */
    private fun speaks(
        near: ListenerTaste,
        songs: List<SourceSong>,
    ): Boolean {
        val spoken = songs.mapNotNull { SpokenLanguage.of(it.title, it.artist) }.groupingBy { it }.eachCount()
        return spoken.none { (language, count) ->
            language != SpokenLanguage.LATIN && language != SpokenLanguage.PERSIAN && count >= songs.size * FOREIGN && (near.languages[language] ?: 0.0) < SPOKEN
        }
    }

    private const val MIN_SONGS = 10
    private const val MIN_FIT = 0.3
    private const val SAME = 0.6
    private const val TWINS = 0.5
    private const val ONE_ARTIST = 0.6
    private const val FIT = 0.5
    private const val SHARED = 0.25
    private const val MEANING = 0.25
    private const val FOREIGN = 0.2
    private const val SPOKEN = 0.05
}
