package com.maxrave.simpmusic.recommendation

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.repository.AlbumRepository
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.ArtistRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.toTrack
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull

/** One tile of Home's "Jump back in" grid. */
sealed interface JumpTile {
    val title: String
    val picture: String?

    data class LikedSongs(
        override val title: String = "",
        override val picture: String? = null,
    ) : JumpTile

    data class Playlist(
        val id: Long,
        override val title: String,
        override val picture: String?,
    ) : JumpTile

    data class Album(
        val browseId: String,
        override val title: String,
        override val picture: String?,
    ) : JumpTile

    data class Artist(
        val channelId: String,
        override val title: String,
        override val picture: String?,
    ) : JumpTile
}

data class FavouriteArtist(
    val channelId: String,
    val name: String,
    val picture: String?,
)

/** What Home shows straight from the play history. All of it is on the device, so it is there offline too. */
data class HomeHistory(
    val tiles: List<JumpTile> = emptyList(),
    val recent: List<Track> = emptyList(),
    val onRepeat: List<Track> = emptyList(),
    val artists: List<FavouriteArtist> = emptyList(),
)

class HomeHistoryLoader(
    private val analytics: AnalyticsRepository,
    private val songs: SongRepository,
    private val albums: AlbumRepository,
    private val artists: ArtistRepository,
    private val playlists: LocalPlaylistRepository,
) {
    suspend fun load(): HomeHistory {
        val events = analytics.getPlaybackEventsByOffset(0, EVENTS).firstOrNull().orEmpty()
        val recentIds = events.map { it.videoId }.filter { it.isNotBlank() }.distinct()
        val known = songsOf(recentIds)
        val recent = recentIds.mapNotNull { known[it] }

        val repeated =
            analytics
                .queryTopPlayedSongsLastXDays(REPEAT_DAYS)
                .firstOrNull()
                .orEmpty()
                .filter { it.playCount >= REPEAT_PLAYS }
                .map { it.videoId }
                .take(ROW)
        val repeatedSongs = songsOf(repeated)

        val favourites =
            analytics.queryTopArtistsLastXDays(ARTIST_DAYS).firstOrNull().orEmpty().take(ARTISTS).mapNotNull { top ->
                val artist = artists.getArtistById(top.channelId).firstOrNull() ?: return@mapNotNull null
                FavouriteArtist(artist.channelId, artist.name, artist.thumbnails)
            }

        return HomeHistory(
            tiles = tiles(events.mapNotNull { it.albumBrowseId }.distinct(), favourites),
            recent = recent.take(ROW).map { it.toTrack() },
            onRepeat = repeated.mapNotNull { repeatedSongs[it]?.toTrack() },
            artists = favourites,
        )
    }

    private suspend fun songsOf(ids: List<String>): Map<String, SongEntity> =
        if (ids.isEmpty()) emptyMap() else songs.getSongsByListVideoId(ids).firstOrNull().orEmpty().associateBy { it.videoId }

    /** Liked songs first, then the listener's own playlists, the albums played last and the artists played most, in turn. */
    private suspend fun tiles(
        albumIds: List<String>,
        favourites: List<FavouriteArtist>,
    ): List<JumpTile> {
        val liked = if (songs.getLikedSongs().first().isEmpty()) emptyList() else listOf(JumpTile.LikedSongs())
        val own =
            playlists.getAllLocalPlaylists().first().sortedByDescending { it.inLibrary }.take(TILES / 2).map {
                JumpTile.Playlist(it.id, it.title, it.thumbnail)
            }
        val heard =
            albumIds.take(TILES).mapNotNull { id ->
                val album = albums.getAlbum(id).firstOrNull() ?: return@mapNotNull null
                JumpTile.Album(album.browseId, album.title, album.thumbnails)
            }
        val people = favourites.map { JumpTile.Artist(it.channelId, it.name, it.picture) }
        return interleaved(liked, listOf(own, heard, people), TILES)
    }

    companion object {
        private const val EVENTS = 150
        private const val ROW = 20
        private const val REPEAT_DAYS = 30
        private const val REPEAT_PLAYS = 3
        private const val ARTIST_DAYS = 90
        private const val ARTISTS = 12
        const val TILES = 8

        /** [first], then one from each of [rest] in turn, up to [limit], cut to an even number so the grid has no hole. */
        fun <T> interleaved(
            first: List<T>,
            rest: List<List<T>>,
            limit: Int,
        ): List<T> {
            val out = first.toMutableList()
            for (row in 0 until (rest.maxOfOrNull { it.size } ?: 0)) for (list in rest) list.getOrNull(row)?.let { out += it }
            val most = out.take(limit)
            return if (most.size % 2 == 0) most else most.dropLast(1)
        }
    }
}
