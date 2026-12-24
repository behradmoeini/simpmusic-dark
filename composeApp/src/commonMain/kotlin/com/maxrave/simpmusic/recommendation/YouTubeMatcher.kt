package com.maxrave.simpmusic.recommendation

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.SearchKind
import com.maxrave.domain.data.model.searchResult.SearchOutcome
import com.maxrave.domain.data.model.searchResult.SearchPriority
import com.maxrave.domain.data.model.searchResult.albums.AlbumsResult
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.toTrack
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.locked
import kotlinx.serialization.Serializable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A song as another catalogue names it. */
@Serializable
data class NamedSong(
    val title: String,
    /** The main artist first. */
    val artists: List<String>,
    /** Null when the catalogue does not say. */
    val durationSeconds: Int? = null,
    /** Set when the song is already known on YouTube: it is not looked up. */
    val track: Track? = null,
)

sealed class SongMatch {
    data class Found(
        val track: Track,
    ) : SongMatch()

    /** YouTube Music answered, and none of its songs can be trusted to be this one. */
    data object NotThere : SongMatch()

    /** Nobody could look: offline, or YouTube is refusing searches. Worth asking again later. */
    data class Unavailable(
        val refused: Boolean,
    ) : SongMatch()
}

/**
 * Finds on YouTube Music what another catalogue only names. The choice itself is
 * [SimilarMix.confidentMatch]; this is one instance for the whole app, so every caller shares its
 * memory ([MatchStore]) and a song is searched for once.
 */
class YouTubeMatcher(
    private val searchRepository: SearchRepository,
    private val store: MatchStore = MatchStore(),
) {
    /** Two callers after the same song at once: the second waits and reads the first one's answer. */
    private val turns = HashMap<String, Mutex>()

    /** The song found as [videoId] before, if any. */
    fun known(videoId: String): Track? = store.trackOf(videoId)

    /** The song [song] was found as before, without looking; null when it never was. */
    fun foundBefore(song: NamedSong): Track? = song.track ?: store.get(SimilarMix.matchKey(song.artists.firstOrNull().orEmpty(), song.title))?.track

    suspend fun find(
        song: NamedSong,
        priority: SearchPriority = SearchPriority.BACKGROUND,
        /** Looks again for a song that was not there last time, instead of repeating that answer. */
        again: Boolean = false,
    ): SongMatch {
        song.track?.let { return SongMatch.Found(it) }
        val key = SimilarMix.matchKey(song.artists.firstOrNull().orEmpty(), song.title)
        remembered(key)?.takeUnless { again && it is SongMatch.NotThere }?.let { return it }
        val turn = locked(turns) { turns.getOrPut(key) { Mutex() } }
        try {
            return turn.withLock {
                remembered(key)?.takeUnless { again && it is SongMatch.NotThere } ?: look(song, priority).also { answer ->
                    when (answer) {
                        is SongMatch.Found -> store.put(key, answer.track)
                        is SongMatch.NotThere -> store.put(key, null)
                        is SongMatch.Unavailable -> Unit
                    }
                }
            }
        } finally {
            locked(turns) { if (!turn.isLocked) turns.remove(key) }
        }
    }

    private fun remembered(key: String): SongMatch? = store.get(key)?.let { entry -> entry.track?.let { SongMatch.Found(it) } ?: SongMatch.NotThere }

    /** The song for (artist, title), or null when there is none, it is in [exclude], or nobody could look. */
    suspend fun song(
        artist: String,
        title: String,
        exclude: Set<String> = emptySet(),
        durationSeconds: Int? = null,
    ): Track? = (find(NamedSong(title, listOf(artist), durationSeconds)) as? SongMatch.Found)?.track?.takeIf { it.videoId !in exclude }

    private suspend fun look(
        song: NamedSong,
        priority: SearchPriority,
    ): SongMatch {
        val query = (listOf(song.title) + song.artists.take(1)).joinToString(" ")
        val songs =
            when (val outcome = searchRepository.searchPage(SearchKind.SONG, query, priority = priority)) {
                is SearchOutcome.Found -> outcome.value.items.filterIsInstance<SongsResult>()
                is SearchOutcome.Blocked -> return SongMatch.Unavailable(refused = true)
                is SearchOutcome.Failed -> return SongMatch.Unavailable(refused = false)
            }.filter { it.videoId.isNotBlank() }.take(POOL)
        pick(song, songs.map { SimilarMix.NamedResult(it.title.orEmpty(), it.artists.orEmpty().joinToString(" ") { a -> a.name }, it.durationSeconds) })
            ?.let { return found(song, songs[it].toTrack(), "song") }

        // Many Persian releases are on YouTube Music only as the artist's video, not as a song, and a
        // song search then finds nothing at all ("To Hamishe Bekhand" is the video "Bekhand").
        val videos =
            when (val outcome = searchRepository.searchPage(SearchKind.VIDEO, query, priority = priority)) {
                is SearchOutcome.Found -> outcome.value.items.filterIsInstance<VideosResult>()
                is SearchOutcome.Blocked -> return SongMatch.Unavailable(refused = true)
                is SearchOutcome.Failed -> return SongMatch.Unavailable(refused = false)
            }.filter { it.videoId.isNotBlank() }.take(POOL)
        pick(song, videos.map { SimilarMix.NamedResult(it.title, it.artists.orEmpty().joinToString(" ") { a -> a.name }, it.durationSeconds) })
            ?.let { return found(song, videos[it].toTrack(), "video") }
        Logger.i(TAG, "\"$query\": none of ${songs.size} songs and ${videos.size} videos")
        return SongMatch.NotThere
    }

    private fun pick(
        song: NamedSong,
        results: List<SimilarMix.NamedResult>,
    ): Int? = SimilarMix.confidentMatch(song.artists, song.title, song.durationSeconds, results).takeIf { it >= 0 }

    private fun found(
        song: NamedSong,
        track: Track,
        what: String,
    ): SongMatch {
        Logger.d(TAG, "\"${song.title}\" by ${song.artists.firstOrNull()} is the $what ${track.videoId}")
        return SongMatch.Found(track)
    }

    /** Browse id of the album (or single) for (artist, title). Someone tapped it, so it is asked for at once. */
    suspend fun album(
        artist: String,
        title: String,
    ): String? {
        val outcome = searchRepository.searchPage(SearchKind.ALBUM, "$title $artist", priority = SearchPriority.USER)
        val results =
            outcome
                .valueOrNull()
                ?.items
                .orEmpty()
                .filterIsInstance<AlbumsResult>()
                .filter { it.browseId.isNotBlank() }
                .take(POOL)
        val index = SimilarMix.bestMatch(artist, title, results.map { it.title to it.artists.joinToString(" ") { a -> a.name } })
        return results.getOrNull(index)?.browseId
    }

    private companion object {
        const val TAG = "Matcher"
        const val POOL = 10
    }
}
