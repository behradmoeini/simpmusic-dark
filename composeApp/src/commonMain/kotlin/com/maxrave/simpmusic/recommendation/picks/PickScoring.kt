package com.maxrave.simpmusic.recommendation.picks

import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.library.link.SourceSong
import com.maxrave.simpmusic.podcast.SpokenLanguage
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.recommendation.engine.Calibration

/** A playlist somebody made, with the songs it opens with. */
data class OpenedPlaylist(
    val service: LinkService,
    val id: String,
    val name: String,
    val image: String?,
    val songs: List<SourceSong>,
    /** How many songs the whole playlist has. */
    val total: Int = songs.size,
)

/** How well a playlist suits a listener, and why. */
data class JudgedPlaylist(
    val playlist: OpenedPlaylist,
    val score: Double,
    /** The listener's own artists in it, the ones it holds most of first. */
    val because: List<String>,
    /** Songs in it the listener never played, among those that were read. */
    val newSongs: Int,
    /** The taste group it speaks to. */
    val group: Int,
    val songKeys: Set<String>,
    val artistKeys: Set<String>,
)

/**
 * Judges a playlist by its songs and nothing else. Its title never counts: "Best Persian Songs" can hold
 * anything, and the best playlist for a listener may be called "🌙". Pure, so it can be tested.
 */
object PickScoring {
    /** Null when the playlist is not for this listener. */
    fun judge(
        taste: ListenerTaste,
        playlist: OpenedPlaylist,
        /** Epoch millis, to tell a playlist somebody still looks after. */
        now: Long,
        newestSongAt: Long? = null,
    ): JudgedPlaylist? {
        val songs = playlist.songs.filter { it.artists.isNotEmpty() && it.title.isNotBlank() }.distinctBy { SimilarMix.trackKey(it.artist, it.title) }
        if (songs.size < MIN_SONGS || playlist.total > MAX_SONGS) return null
        if (!speaks(taste, songs)) return null

        var fit = 0.0
        var strangers = 0
        var refused = 0
        val mine = HashMap<LikedArtist, Int>()
        val perArtist = HashMap<String, Int>()
        for (song in songs) {
            val lead = SimilarMix.key(song.artist)
            perArtist[lead] = (perArtist[lead] ?: 0) + 1
            if (song.artists.any(taste::isRefused)) {
                refused++
                continue
            }
            // A guest the listener likes counts a little less than the one whose song it is.
            val near = song.artists.mapIndexed { index, name -> taste.nearness(name) * (if (index == 0) 1.0 else GUEST) }.max()
            fit += near
            if (near < KNOWN_AT_ALL) strangers++
            song.artists.mapNotNull(taste::likedArtist).distinct().forEach { mine[it] = (mine[it] ?: 0) + 1 }
        }
        fit = (fit - refused * REFUSED_COST) / songs.size
        // Several of the listener's own artists side by side say something the map of artists may not know yet.
        val enough = MIN_FIT - EACH_OWN * (mine.size - 1).coerceIn(0, MOST_OWN)
        if (fit < enough || strangers > songs.size * MAX_STRANGERS || refused > songs.size * MAX_REFUSED) return null
        // With none of the listener's own artists in it there is nothing to say why it is here.
        if (mine.isEmpty()) return null

        val fresh = songs.count { song -> song.artists.none { taste.hasPlayed(it, song.title) } }
        val freshShare = fresh.toDouble() / songs.size
        // One artist's songs are that artist's page, not a playlist to discover.
        val topShare = perArtist.values.max().toDouble() / songs.size
        if (topShare > ONE_ARTIST) return null
        val breadth = mine.entries.sumOf { it.key.weight } / taste.liked.take(BREADTH_OF).sumOf { it.weight }.coerceAtLeast(0.01)
        val age = newestSongAt?.let { (now - it) / DAY_MS }

        val score =
            fit *
                (BREADTH_FLOOR + (1 - BREADTH_FLOOR) * breadth.coerceAtMost(1.0)) *
                (if (freshShare < FEW_NEW) 0.35 + freshShare else 1.0) *
                (if (topShare > HALF_ONE_ARTIST) 0.7 else 1.0) *
                (if (songs.size < SHORT) 0.8 else 1.0) *
                (if (age == null) 1.0 else if (age <= RECENT_DAYS) 1.12 else if (age > OLD_DAYS) 0.9 else 1.0)

        val byGroup = HashMap<Int, Double>()
        mine.forEach { (artist, count) -> taste.groupOf(artist)?.let { byGroup[it] = (byGroup[it] ?: 0.0) + count * artist.weight } }
        return JudgedPlaylist(
            playlist = playlist,
            score = score,
            because = mine.entries.sortedByDescending { it.value * (0.3 + it.key.weight) }.take(NAMED).map { it.key.name },
            newSongs = fresh,
            group = byGroup.maxByOrNull { it.value }?.key ?: 0,
            songKeys = songs.mapTo(HashSet()) { SimilarMix.trackKey(it.artist, it.title) },
            artistKeys = perArtist.keys.toSet(),
        )
    }

    /**
     * Whether the playlist is in languages the listener listens to. Only alphabets tell: Persian titles are
     * often written in Latin letters, and so is everything Western, so Latin says nothing either way.
     */
    private fun speaks(
        taste: ListenerTaste,
        songs: List<SourceSong>,
    ): Boolean {
        val spoken = songs.mapNotNull { song -> SpokenLanguage.of(song.title, song.artist) }.groupingBy { it }.eachCount()
        return spoken.none { (language, count) ->
            language != SpokenLanguage.LATIN && language != SpokenLanguage.PERSIAN && count >= songs.size * FOREIGN_SHARE && (taste.languages[language] ?: 0.0) < SPOKEN_SHARE
        }
    }

    /**
     * The [count] playlists to show: each taste group gets places by its weight, and a playlist that shares
     * much with one already chosen gives way, so the shelf is not the same forty songs in five covers.
     */
    fun choose(
        judged: List<JudgedPlaylist>,
        taste: ListenerTaste,
        count: Int,
    ): List<JudgedPlaylist> {
        val chosen = ArrayList<JudgedPlaylist>()

        fun fits(next: JudgedPlaylist) = chosen.none { overlap(it.songKeys, next.songKeys) > SAME_SONGS || SimilarMix.key(it.playlist.name) == SimilarMix.key(next.playlist.name) }

        fun worth(next: JudgedPlaylist) = next.score * (1 - SAMENESS * (chosen.maxOfOrNull { overlap(it.artistKeys, next.artistKeys) } ?: 0.0))
        val places = Calibration.allocate(count, taste.groups.map { it.weight })
        val byGroup = judged.groupBy { it.group }
        places.forEachIndexed { group, slots ->
            val pool = byGroup[group].orEmpty().toMutableList()
            repeat(slots) {
                val next = pool.filter(::fits).maxByOrNull(::worth) ?: return@repeat
                chosen += next
                pool -= next
            }
        }
        // Places a small group could not fill go to the best of the rest.
        while (chosen.size < count) {
            chosen += judged.filter { it !in chosen && fits(it) }.maxByOrNull(::worth) ?: break
        }
        return chosen.sortedByDescending { it.score }
    }

    /** The share of the smaller set that is in both. */
    fun overlap(
        a: Set<String>,
        b: Set<String>,
    ): Double = if (a.isEmpty() || b.isEmpty()) 0.0 else (if (a.size <= b.size) a.count { it in b } else b.count { it in a }).toDouble() / minOf(a.size, b.size)

    private const val MIN_SONGS = 12
    private const val SHORT = 20
    private const val MAX_SONGS = 1_500

    /** Nearness a song has to have, on average. */
    private const val MIN_FIT = 0.42
    private const val EACH_OWN = 0.03
    private const val MOST_OWN = 4
    private const val KNOWN_AT_ALL = 0.2
    private const val MAX_STRANGERS = 0.55
    private const val MAX_REFUSED = 0.2
    private const val REFUSED_COST = 0.8
    private const val GUEST = 0.7
    private const val FEW_NEW = 0.25
    private const val ONE_ARTIST = 0.6
    private const val HALF_ONE_ARTIST = 0.4
    private const val BREADTH_OF = 12
    private const val BREADTH_FLOOR = 0.6
    private const val RECENT_DAYS = 45
    private const val OLD_DAYS = 900
    private const val DAY_MS = 86_400_000L
    private const val NAMED = 3
    private const val FOREIGN_SHARE = 0.2
    private const val SPOKEN_SHARE = 0.03
    private const val SAME_SONGS = 0.5
    private const val SAMENESS = 0.45
}
