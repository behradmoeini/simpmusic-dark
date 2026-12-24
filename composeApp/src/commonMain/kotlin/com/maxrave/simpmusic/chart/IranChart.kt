package com.maxrave.simpmusic.chart

/**
 * Iran in Home's chart picker. YouTube publishes no chart for Iran, so this one is built from the
 * daily Spotify snapshot (data/spotify_playlists.json) the fork already keeps for its Persian cards.
 */
const val IRAN_CHART_KEY = "IR"
const val IRAN_CHART_NAME = "Iran"

data class IranChartArtist(
    val name: String,
    val artwork: String?,
    val songCount: Int,
)

data class IranChart(
    val updated: String,
    /** Spotify's Persian playlist, in its own order. */
    val topSongs: List<SpotifySnapshotTrack>,
    val topName: String,
    val playlists: List<SpotifySnapshotPlaylist>,
    /** Artists by how many charted songs they have, then by their best position. */
    val artists: List<IranChartArtist>,
)

private val ELSEWHERE = Regex("global|today.s top hits|rock classics|russian", RegexOption.IGNORE_CASE)

fun SpotifySnapshot.toIranChart(): IranChart? {
    // The snapshot also holds a few playlists from elsewhere (Top 50 Global, Rock Classics).
    val withTracks = playlists.filter { it.tracks.isNotEmpty() && !ELSEWHERE.containsMatchIn(it.name) }
    if (withTracks.isEmpty()) return null
    // Spotify's own Persian playlist is the one that is renewed; the YouTube ones are collections.
    val top = withTracks.firstOrNull { list -> list.tracks.any { it.videoId == null } } ?: withTracks.first()

    data class Tally(
        var count: Int,
        val firstPosition: Int,
        val artwork: String?,
    )
    val tallies = LinkedHashMap<String, Tally>()
    withTracks.mergedTracks().forEachIndexed { position, track ->
        track.artists.forEach { name ->
            val tally = tallies.getOrPut(name) { Tally(0, position, track.artwork) }
            tally.count++
        }
    }
    val artists =
        tallies.entries
            .sortedWith(compareByDescending<Map.Entry<String, Tally>> { it.value.count }.thenBy { it.value.firstPosition })
            .take(30)
            .map { IranChartArtist(it.key, it.value.artwork, it.value.count) }

    return IranChart(
        updated = updated.take(10),
        topSongs = top.tracks,
        topName = top.name,
        playlists = withTracks,
        artists = artists,
    )
}
