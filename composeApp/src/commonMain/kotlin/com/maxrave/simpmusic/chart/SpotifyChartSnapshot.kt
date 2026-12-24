package com.maxrave.simpmusic.chart

import com.maxrave.domain.utils.videoCredit
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.recommendation.NamedSong
import com.maxrave.simpmusic.recommendation.RecommenderFiles
import com.maxrave.simpmusic.recommendation.recommenderHttp
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** data/spotify_playlists.json on main, written daily by the spotify-playlists workflow (Spotify and YouTube playlists). */
const val SPOTIFY_SNAPSHOT_URL = "https://raw.githubusercontent.com/behradmoeini/simpmusic-dark/main/data/spotify_playlists.json"

@Serializable
data class SpotifySnapshot(
    val updated: String = "",
    val playlists: List<SpotifySnapshotPlaylist> = emptyList(),
)

@Serializable
data class SpotifySnapshotPlaylist(
    val id: String = "",
    val name: String = "",
    /** The playlist's own cover, as Spotify or YouTube shows it. */
    val artwork: String? = null,
    val tracks: List<SpotifySnapshotTrack> = emptyList(),
)

@Serializable
data class SpotifySnapshotTrack(
    val uri: String? = null,
    val title: String = "",
    val artists: List<String> = emptyList(),
    val durationMs: Long? = null,
    val artwork: String? = null,
    /** Set for a song from a YouTube playlist: it plays as this video, with no search. */
    val videoId: String? = null,
)

/**
 * The daily snapshot, one copy for the whole app: read from the device at once, and asked for again
 * at most every [FRESH_MS], with its ETag, so an unchanged file costs a few hundred bytes. When it
 * cannot be fetched the last copy serves, which also makes the cards work offline.
 */
object SnapshotStore {
    @Serializable
    private data class Saved(
        val etag: String? = null,
        val snapshot: SpotifySnapshot = SpotifySnapshot(),
    )

    private const val FILE = "playlists.json"
    private const val FRESH_MS = 6 * 3_600_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val files = RecommenderFiles()
    private val turn = Mutex()
    private var saved: Saved? = null
    private var checkedAt = 0L

    /** Null only when it has never been read and cannot be read now. */
    suspend fun get(): SpotifySnapshot? =
        turn.withLock {
            withContext(Dispatchers.IO) {
                val last = saved ?: files.read(FILE, Saved.serializer())?.also { saved = it }
                if (last != null && System.currentTimeMillis() - checkedAt < FRESH_MS) return@withContext last.snapshot
                try {
                    val response =
                        recommenderHttp.get(SPOTIFY_SNAPSHOT_URL) {
                            last?.etag?.let { header("If-None-Match", it) }
                        }
                    when (response.status.value) {
                        200 -> {
                            val fresh = Saved(response.headers["ETag"], json.decodeFromString(SpotifySnapshot.serializer(), response.bodyAsText()).cleaned())
                            saved = fresh
                            checkedAt = System.currentTimeMillis()
                            files.write(FILE, Saved.serializer(), fresh)
                        }
                        304 -> checkedAt = System.currentTimeMillis()
                        else -> Logger.w("Snapshot", "The playlists answered ${response.status.value}")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w("Snapshot", "The playlists could not be read: ${e.message}")
                }
                saved?.snapshot
            }
        }

    /** A song from a YouTube playlist is named as its uploader named the video; shown as a song is. */
    private fun SpotifySnapshotTrack.credited(): SpotifySnapshotTrack {
        if (videoId.isNullOrBlank()) return this
        val credit = videoCredit(title, artists.map { Artist(id = null, name = it) })
        return copy(title = credit.title, artists = credit.artists.map { it.name })
    }

    /** YouTube's "hqdefault" is a 4:3 picture with black bars over and under the video; "mqdefault" is the frame alone. */
    private fun SpotifySnapshot.cleaned(): SpotifySnapshot {
        fun String?.unbarred() = this?.replace("/hqdefault.jpg", "/mqdefault.jpg")
        return copy(
            playlists =
                playlists.map { list ->
                    list.copy(artwork = list.artwork.unbarred(), tracks = list.tracks.map { it.copy(artwork = it.artwork.unbarred()).credited() })
                },
        )
    }
}

/** All playlists merged in order, each track once (by uri, else title + artists). */
fun List<SpotifySnapshotPlaylist>.mergedTracks(): List<SpotifySnapshotTrack> {
    val seen = HashSet<String>()
    return flatMap { it.tracks }.filter { track ->
        val key = track.uri ?: track.videoId ?: (track.title + "|" + track.artists.joinToString(","))
        seen.add(key)
    }
}

/** The song as the shared list player takes it. One from a YouTube playlist names its video, so it is not looked up. */
fun SpotifySnapshotTrack.named(): NamedSong {
    val seconds = durationMs?.let { (it / 1000).toInt() }
    return NamedSong(title, artists, seconds, track = videoId?.takeIf { it.isNotBlank() }?.let { asYouTubeTrack(it, seconds) })
}

/** The song as a row shows it: this list's own words and picture, under the video's id once that is known. */
fun SpotifySnapshotTrack.asRow(videoId: String): Track = asYouTubeTrack(videoId, durationMs?.let { (it / 1000).toInt() })

private fun SpotifySnapshotTrack.asYouTubeTrack(
    videoId: String,
    seconds: Int?,
): Track =
    Track(
        album = null,
        artists = artists.map { Artist(id = null, name = it) },
        duration = seconds?.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
        durationSeconds = seconds,
        isAvailable = true,
        isExplicit = false,
        likeStatus = null,
        thumbnails = artwork?.let { listOf(Thumbnail(height = 180, url = it, width = 320)) },
        title = title,
        videoId = videoId,
        videoType = "MUSIC_VIDEO_TYPE_OMV",
        category = null,
        feedbackTokens = null,
        resultType = null,
    )
