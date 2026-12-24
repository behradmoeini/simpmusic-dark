package com.maxrave.simpmusic.ui.navigation.destination.list

import androidx.navigation.NavController
import kotlinx.serialization.Serializable

/** One Spotify playlist from the daily snapshot, played in its own order. */
@Serializable
data class SpotifyChartDestination(
    val playlistId: String,
)

/**
 * Opens a playlist of the daily snapshot. A YouTube one opens as what it is, with the playlist page's
 * shuffle, download and like; Spotify's have no such page and open as a list.
 */
fun NavController.openSnapshotPlaylist(id: String) {
    if (id.startsWith("PL")) navigate(PlaylistDestination(playlistId = id)) else navigate(SpotifyChartDestination(playlistId = id))
}
