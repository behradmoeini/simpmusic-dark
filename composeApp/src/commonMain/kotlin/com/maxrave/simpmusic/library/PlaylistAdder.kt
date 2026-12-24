package com.maxrave.simpmusic.library

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.repository.ImportRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.LocalResource
import com.maxrave.domain.utils.trackMatchScore
import kotlinx.coroutines.flow.firstOrNull
import org.jetbrains.compose.resources.getString
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.added_to_playlist
import simpmusic.composeapp.generated.resources.added_to_youtube_playlist
import simpmusic.composeapp.generated.resources.error

/** What adding a song to a playlist would do. */
enum class PlaylistAdd {
    /** The song is not in it: just add it. */
    NEW,

    /** This very song is in it. */
    SAME_SONG,

    /** The same recording is in it under another id: its music video, or another upload. */
    OTHER_VERSION,
}

/** Whether [song] is already among [songs], the songs of a playlist. A live take or a remix is another song. */
fun playlistAdd(
    song: SongEntity,
    songs: List<SongEntity>,
): PlaylistAdd =
    when {
        songs.any { it.videoId == song.videoId } -> PlaylistAdd.SAME_SONG
        songs.any { trackMatchScore(song.title, song.artistName.orEmpty(), it.title, it.artistName.orEmpty()) >= SAME_TITLE } ->
            PlaylistAdd.OTHER_VERSION
        else -> PlaylistAdd.NEW
    }

private const val SAME_TITLE = 0.95f

/** Adds a song to the listener's own playlists, for the "Add to playlist" sheet. */
class PlaylistAdder(
    private val songRepository: SongRepository,
    private val localPlaylistRepository: LocalPlaylistRepository,
    private val importRepository: ImportRepository,
) {
    suspend fun check(
        playlistId: Long,
        videoId: String,
    ): PlaylistAdd {
        val song = song(videoId) ?: return PlaylistAdd.NEW
        return playlistAdd(song, localPlaylistRepository.getFullPlaylistTracks(playlistId))
    }

    /** Adds it at the end, even when it is there already. The text to show the listener. */
    suspend fun add(
        playlistId: Long,
        videoId: String,
    ): String {
        val failed = getString(Res.string.error)
        val song = song(videoId) ?: return failed
        var message = failed
        localPlaylistRepository
            .addTrackToLocalPlaylist(
                id = playlistId,
                song = song,
                successMessage = getString(Res.string.added_to_playlist),
                updatedYtMessage = getString(Res.string.added_to_youtube_playlist),
                errorMessage = failed,
            ).collect { result ->
                when (result) {
                    is LocalResource.Success -> message = result.data ?: message
                    is LocalResource.Error -> message = result.message ?: failed
                    is LocalResource.Loading -> Unit
                }
            }
        return message
    }

    /** Makes the playlist [title] with the song in it. The text to show the listener. */
    suspend fun create(
        title: String,
        videoId: String,
    ): String {
        val song = song(videoId)
        val id = song?.let { importRepository.addToImportedPlaylist(null, title, null, listOf(it)) }
        return getString(if (id != null) Res.string.added_to_playlist else Res.string.error)
    }

    private suspend fun song(videoId: String): SongEntity? = songRepository.getSongById(videoId).firstOrNull()
}
