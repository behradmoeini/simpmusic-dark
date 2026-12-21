package com.maxrave.simpmusic.chart

import com.maxrave.domain.data.type.ChartItem

/** Prefix on a chart item's id that marks a playlist from the daily snapshot. */
const val SPOTIFY_CHART_PREFIX = "spotify:"

/**
 * One library card per playlist in the daily snapshot (Spotify and YouTube), named as the playlist
 * is named there. Each card opens the playlist in its own order.
 */
class PersianTrendingChart {
    suspend fun loadItems(): List<ChartItem> {
        val playlists = loadSpotifySnapshot()?.playlists?.filter { it.tracks.isNotEmpty() }.orEmpty()
        SnapshotCovers.set(
            playlists.mapNotNull { p -> p.artwork?.let { SPOTIFY_CHART_PREFIX + p.id to it } }.toMap(),
        )
        return playlists.map { ChartItem(name = it.name, ytPlaylistId = SPOTIFY_CHART_PREFIX + it.id) }
    }
}

/**
 * Each snapshot playlist's own cover, by its card id. [ChartItem] lives in core and has no picture,
 * so the card asks here; filled whenever the cards load.
 */
object SnapshotCovers {
    @Volatile
    private var byId: Map<String, String> = emptyMap()

    fun set(covers: Map<String, String>) {
        byId = covers
    }

    fun of(cardId: String): String? = byId[cardId]
}
