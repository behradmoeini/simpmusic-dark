package com.maxrave.simpmusic.soundcloud

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.SearchPriority
import com.maxrave.domain.data.player.BackupAudio
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.library.link.SourceSong
import com.maxrave.simpmusic.recommendation.NamedSong
import com.maxrave.simpmusic.recommendation.SongMatch
import com.maxrave.simpmusic.recommendation.YouTubeMatcher
import kotlinx.coroutines.CancellationException

/** [song] as SoundCloud has it; null when it has not, or could not be asked. */
suspend fun SoundCloud.standIn(song: NamedSong): Track? {
    if (song.artists.isEmpty()) return null
    return try {
        find(song.title, song.artists, song.durationSeconds)?.let {
            SourceSong(song.title, song.artists, (it.durationMs / 1000).toInt(), it.artwork).asTrack(BackupAudio.idFor(it.id))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w("StandIn", "SoundCloud could not be asked: ${e.message}")
        null
    }
}

/**
 * The song on YouTube, or on SoundCloud when YouTube does not have it or refuses to be searched. The
 * answer from SoundCloud is not remembered.
 */
suspend fun YouTubeMatcher.findAnywhere(
    song: NamedSong,
    priority: SearchPriority = SearchPriority.BACKGROUND,
): SongMatch {
    val match = find(song, priority)
    if (match is SongMatch.Found || (match is SongMatch.Unavailable && !match.refused)) return match
    return SoundCloud.standIn(song)?.let { SongMatch.Found(it) } ?: match
}
