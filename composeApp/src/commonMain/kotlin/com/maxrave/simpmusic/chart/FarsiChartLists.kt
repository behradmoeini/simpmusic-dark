package com.maxrave.simpmusic.chart

import com.maxrave.simpmusic.library.link.SourcePages
import com.maxrave.simpmusic.library.link.at
import com.maxrave.simpmusic.library.link.list
import com.maxrave.simpmusic.library.link.text
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/** The charts FarsiChart fills its playlists from, taken apart. No network here. */
internal object FarsiChartLists {
    /**
     * [days] keeps only the songs that came out since; for a page of the site, which says when they did.
     * [ranked] is false for a list in the order of coming out, which says nothing of where a song belongs.
     */
    data class Chart(
        val address: String,
        val days: Int? = null,
        val ranked: Boolean = true,
    )

    private fun list(id: String) = Chart("https://farsichart.com/api/get_fc_scores.php?list=$id")

    /**
     * Which chart a playlist is filled from. The site does not say, so each was compared with every chart on
     * 2026-12-24 and named here where they are the same songs. A singer's own playlist has no chart.
     */
    private val charts =
        mapOf(
            "top50" to list("trending"),
            "trending" to list("trending"),
            "trendpop" to list("trending-pop"),
            "raptop50" to list("trending-rap"),
            "new" to Chart("https://farsichart.com/music/new", days = 30, ranked = false),
            "newrap" to Chart("https://farsichart.com/music/trending/rap", days = 90),
            "hits2026" to list("persian-songs-1405"),
            "alltime" to list("song-score"),
            "rap" to list("persian-rap-songs"),
            "party" to list("persian-party-songs"),
            "happy" to list("persian-happy-songs"),
            "newhappy" to list("persian-new-happy-songs"),
            "love" to list("persian-love-songs"),
            "newlove" to list("persian-new-love-songs"),
            "sad" to list("persian-sad-songs"),
            "newsad" to list("persian-new-sad-songs"),
            "oldsad" to list("persian-old-sad-songs"),
            "sadrap" to list("persian-sad-rap-songs"),
            "sadtrad" to list("persian-sad-traditional-songs"),
            "car" to list("persian-car-songs"),
            "carrap" to list("persian-rap-car-songs"),
            "gym" to list("persian-workout-songs"),
            "wedding" to list("persian-wedding-songs"),
            "women" to list("persian-female-songs"),
            "femalepop" to list("persian-female-pop-songs"),
            "femalerap" to list("persian-female-rap-songs"),
            "womensad" to list("persian-female-sad-songs"),
            "chill" to list("persian-soft-songs"),
            "upbeat" to list("persian-upbeat-songs"),
            "trad" to list("persian-traditional-songs"),
            "loverap" to list("persian-rap-love-songs"),
            "nowruz" to list("persian-nowruz-songs"),
            "d1360" to list("persian-songs-1360s"),
            "d1370" to list("persian-songs-1370s"),
            "d1380" to list("persian-songs-1380s"),
            "d1390" to list("persian-songs-1390s"),
        )

    fun of(playlist: String): Chart? = charts[playlist]

    fun parse(
        chart: Chart,
        body: String,
        now: Long,
    ): List<FarsiChartSong> {
        val listed = SourcePages.parse(body).at("rows").list()
        if (chart.days == null) {
            return listed.mapNotNull { row ->
                FarsiChartSong(row.at("title").text() ?: return@mapNotNull null, row.at("artist").text().orEmpty(), page = row.at("url").text() ?: return@mapNotNull null)
            }
        }
        val since = kotlin.time.Instant.fromEpochMilliseconds(now - chart.days * DAY_MS).toString().take(10)
        return DATA.findAll(body).firstNotNullOfOrNull { rowsIn(SourcePages.parse(it.groupValues[1])) }.orEmpty().mapNotNull { row ->
            val song = row.at("item")
            if ((song.at("datePublished").text() ?: return@mapNotNull null) < since) return@mapNotNull null
            val by = song.at("byArtist")
            FarsiChartSong(
                title = song.at("name").text() ?: return@mapNotNull null,
                artist = (if (by is JsonArray) by.list() else listOf(by)).mapNotNull { it.at("name").text() }.joinToString(),
                page = song.at("url").text() ?: return@mapNotNull null,
            )
        }
    }

    /** The songs of the first list in a page's own description of itself. */
    private fun rowsIn(data: JsonElement?): List<JsonElement>? {
        if (data is JsonArray) return data.firstNotNullOfOrNull(::rowsIn)
        if (data.at("@type").text() == "ItemList") return data.at("itemListElement").list().filter { it.at("item").at("byArtist") != null }.takeIf { it.isNotEmpty() }
        return listOf("mainEntity", "@graph").firstNotNullOfOrNull { rowsIn(data.at(it) ?: return@firstNotNullOfOrNull null) }
    }

    /**
     * [playlist] with the songs of its [chart] that none of the site's playlists has, which is to say the ones
     * Spotify does not: each right after the song it follows in the chart, or at the end when that is not [ranked]. A "Top 50" stays fifty.
     */
    fun whole(
        playlist: FarsiChartPlaylist,
        chart: List<FarsiChartSong>,
        all: List<FarsiChartPlaylist>,
        ranked: Boolean = true,
    ): List<FarsiChartSong> {
        val songs = all.flatMap { it.songs }
        val onSpotify = songs.mapTo(HashSet()) { it.page }
        val pictures = HashMap<String, String>()
        songs.forEach { song -> song.image?.let { pictures.getOrPut(song.artist.lead()) { it } } }
        val names = playlist.songs.mapTo(HashSet()) { it.name() }
        val whole = playlist.songs.toMutableList()
        var after = if (ranked) -1 else whole.lastIndex
        (if (ranked) chart.take(maxOf(playlist.songs.size, AT_LEAST)) else chart).forEach { song ->
            val at = whole.indexOfFirst { it.page == song.page }
            when {
                at >= 0 -> if (ranked) after = at
                song.page !in onSpotify && names.add(song.name()) -> whole.add(++after, song.copy(image = pictures[song.artist.lead()]))
            }
        }
        return if (playlist.id.endsWith("top50")) whole.take(playlist.songs.size) else whole
    }

    private fun String.lead() = substringBefore(", ").trim().lowercase()

    private fun FarsiChartSong.name() = title.substringBefore(" (").trim().lowercase() to artist.lead()

    private const val AT_LEAST = 50
    private const val DAY_MS = 86_400_000L
    private val DATA = Regex("<script type=\"application/ld\\+json\">(.*?)</script>", RegexOption.DOT_MATCHES_ALL)
}
