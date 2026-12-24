package com.maxrave.simpmusic.recommendation

import kotlinx.coroutines.delay
import com.maxrave.common.Config
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.SearchPriority
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.recommendation.GrowingQueue
import com.maxrave.domain.data.player.BackupAudio
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.soundcloud.findAnywhere
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.StringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.home_shelf_not_found
import simpmusic.composeapp.generated.resources.search_refused
import simpmusic.composeapp.generated.resources.you_are_offline

/**
 * Plays a list of songs known by name (a chart, a mix, a shelf). The first one is looked up and
 * starts at once; the rest join the queue in the list's order, looked up only a few songs ahead of
 * the one playing. It belongs to the app, not to a screen: leaving the list does not end the queue.
 */
class NamedSongsPlayer(
    private val matcher: YouTubeMatcher,
    private val handler: MediaPlayerHandler,
) {
    enum class Started {
        PLAYING,
        NOT_THERE,
        REFUSED,
        OFFLINE,
        ;

        /** What to tell the listener; null when it plays. */
        fun message(): StringResource? =
            when (this) {
                PLAYING -> null
                NOT_THERE -> Res.string.home_shelf_not_found
                REFUSED -> Res.string.search_refused
                OFFLINE -> Res.string.you_are_offline
            }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var filling: Job? = null
    private var count = 0

    /**
     * Starts [songs] from their first one. When it cannot be found nothing plays: starting the next one
     * would play a song nobody picked. With [skipMissing] (a mix, where no song was picked) the first
     * that can be found starts.
     */
    suspend fun play(
        songs: List<NamedSong>,
        name: String,
        skipMissing: Boolean = false,
        onFound: suspend (NamedSong, Track) -> Unit = { _, _ -> },
    ): Started {
        var index = 0
        var first: Track? = null
        while (first == null) {
            val song = songs.getOrNull(index) ?: return Started.NOT_THERE
            when (val match = matcher.findAnywhere(song, SearchPriority.USER)) {
                is SongMatch.Found -> {
                    first = match.track
                    if (!BackupAudio.isOwn(match.track.videoId)) onFound(song, match.track)
                }
                is SongMatch.NotThere -> if (!skipMissing) return Started.NOT_THERE
                is SongMatch.Unavailable -> return if (match.refused) Started.REFUSED else Started.OFFLINE
            }
            index++
        }
        filling?.cancel()
        val id = GrowingQueue.ID_PREFIX + (++count) + "-" + first.videoId
        val rest = songs.drop(index)
        GrowingQueue.id = id.takeIf { rest.isNotEmpty() }
        withContext(Dispatchers.Main) {
            handler.reset()
            handler.setQueueData(
                QueueData.Data(
                    listTracks = arrayListOf(first),
                    firstPlayedTrack = first,
                    playlistId = id,
                    playlistName = name,
                    playlistType = PlaylistType.PLAYLIST,
                    continuation = null,
                ),
            )
            handler.loadMediaItem(first, Config.PLAYLIST_CLICK, 0)
        }
        if (rest.isNotEmpty()) filling = scope.launch { fill(id, rest, first, onFound) }
        return Started.PLAYING
    }

    /** Songs from the playing one to the end of the queue, both counted. */
    private fun left(): Int = handler.queueData.value?.data?.listTracks.orEmpty().size - handler.currentOrderIndex().coerceAtLeast(0)

    private suspend fun fill(
        id: String,
        rest: List<NamedSong>,
        first: Track,
        onFound: suspend (NamedSong, Track) -> Unit,
    ) {
        val queued = hashSetOf(first.videoId)
        try {
            // Starting the first song also loads the queue, in a job of its own that reads the list and
            // puts every song of it in the player. One added before it is done goes in twice.
            withTimeoutOrNull(QUEUE_LOAD_MS) {
                handler.queueData.first { it?.data?.playlistId != id || it.queueState == QueueData.StateSource.STATE_INITIALIZED }
            }
            for (song in rest) {
                // The next few songs are enough; the list may be a hundred long and never be heard out.
                combine(handler.queueData, handler.currentSongIndex) { _, _ -> !isCurrent(id) || left() <= AHEAD }.first { it }
                if (!isCurrent(id)) return
                var match = matcher.findAnywhere(song)
                // Refused or offline: the list goes on once that is over. Only when the last song is
                // already playing does the queue carry on without the rest.
                while (match is SongMatch.Unavailable) {
                    if (!isCurrent(id) || left() < 2) {
                        Logger.w(TAG, "The rest of the list cannot be looked up now (refused: ${match.refused})")
                        return
                    }
                    delay(RETRY_MS)
                    match = matcher.findAnywhere(song)
                }
                when (match) {
                    is SongMatch.Found -> {
                        if (!isCurrent(id)) return
                        if (queued.add(match.track.videoId)) {
                            handler.loadMoreCatalog(arrayListOf(match.track))
                            if (!BackupAudio.isOwn(match.track.videoId)) onFound(song, match.track)
                        }
                    }
                    else -> Unit
                }
            }
        } finally {
            if (GrowingQueue.id == id) {
                GrowingQueue.id = null
                // From here on the queue carries on like any other.
                if (isCurrent(id) && left() < 3) handler.loadMore()
            }
        }
    }

    private fun isCurrent(id: String): Boolean = handler.queueData.value?.data?.playlistId == id

    private companion object {
        const val TAG = "NamedSongs"
        const val AHEAD = 12
        const val QUEUE_LOAD_MS = 10_000L

        /** How long to leave YouTube alone before asking for the next song again. */
        private const val RETRY_MS = 60_000L
    }
}
