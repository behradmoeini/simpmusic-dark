package com.maxrave.simpmusic.chart

import com.maxrave.logger.Logger
import com.maxrave.simpmusic.library.link.SourcePages
import com.maxrave.simpmusic.library.link.at
import com.maxrave.simpmusic.library.link.list
import com.maxrave.simpmusic.library.link.text
import com.maxrave.simpmusic.recommendation.RecommenderFiles
import com.maxrave.simpmusic.recommendation.SpotifyCatalog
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
import kotlinx.serialization.json.JsonElement

@Serializable
data class FarsiChartSong(
    val title: String,
    val artist: String,
    /** Its id on Spotify and its video on YouTube, where FarsiChart knows them. */
    val spotify: String? = null,
    val youtube: String? = null,
)

/** One of FarsiChart's playlists: refilled every day from its charts, and kept on YouTube too. */
@Serializable
data class FarsiChartPlaylist(
    val id: String,
    val name: String,
    val persianName: String = "",
    val spotify: String? = null,
    val youtube: String,
    val songs: List<FarsiChartSong> = emptyList(),
    val image: String? = null,
)

/**
 * FarsiChart's playlists (farsichart.com): Persian charts ranked by real plays, offered by the site as open
 * data. Kept on the device, so they show at once and without a network, and asked for again every few hours:
 * the site refills them once a day. Their pictures come from the site's own Spotify profile.
 */
object FarsiChart {
    @Serializable
    private data class Saved(
        val readAt: Long = 0,
        val playlists: List<FarsiChartPlaylist> = emptyList(),
    )

    private const val DATA = "https://farsichart.com/api/playlists.json"
    private const val PROFILE = "31xtmpfhpw4qo2fvz36tjq3oktzm"
    private const val FILE = "farsichart.json"
    private const val FRESH_MS = 3 * 3_600_000L

    /** A failed try is not repeated for every shelf that asks. */
    private const val RETRY_MS = 60_000L

    private val files = RecommenderFiles()
    private val turn = Mutex()
    private var saved: Saved? = null
    private var triedAt = 0L

    /** What was read last, without asking; empty when it never was. */
    suspend fun last(): List<FarsiChartPlaylist> = turn.withLock { withContext(Dispatchers.IO) { kept().playlists } }

    /** The playlists as they are now, or as they were when the site cannot be reached. */
    suspend fun get(): List<FarsiChartPlaylist> =
        turn.withLock {
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val old = kept()
                if (old.playlists.isNotEmpty() && now - old.readAt < FRESH_MS || now - triedAt < RETRY_MS) return@withContext old.playlists
                triedAt = now
                try {
                    val response = recommenderHttp.get(DATA) { header("User-Agent", "ListenApp/1.0 (music player)") }
                    val fresh = if (response.status.value == 200) parse(SourcePages.parse(response.bodyAsText())) else emptyList()
                    if (fresh.isEmpty()) {
                        Logger.w(TAG, "The charts answered ${response.status.value} with nothing to show")
                    } else {
                        val pictures = pictures() ?: old.playlists.mapNotNull { list -> list.spotify?.let { id -> list.image?.let { id to it } } }.toMap()
                        saved = Saved(now, fresh.map { it.copy(image = it.spotify?.let(pictures::get)) }).also { files.write(FILE, Saved.serializer(), it) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "The charts could not be read: ${e.message}")
                }
                kept().playlists
            }
        }

    /** For a Spotify playlist of FarsiChart's own: which video each of its songs is. Empty for any other. */
    suspend fun videosOf(spotifyPlaylist: String): Map<String, String> {
        if (last().none { it.spotify == spotifyPlaylist }) return emptyMap()
        return get().firstOrNull { it.spotify == spotifyPlaylist }?.songs.orEmpty()
            .mapNotNull { song -> song.spotify?.let { id -> song.youtube?.let { id to it } } }
            .toMap()
    }

    private fun kept(): Saved = saved ?: (files.read(FILE, Saved.serializer()) ?: Saved()).also { saved = it }

    private suspend fun pictures(): Map<String, String>? =
        try {
            SpotifyCatalog.profile(PROFILE)?.playlists?.mapNotNull { list -> list.imageUrl?.let { list.id to it } }?.toMap()?.takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "No pictures for the charts: ${e.message}")
            null
        }

    fun parse(body: JsonElement?): List<FarsiChartPlaylist> =
        body.at("playlists").list().mapNotNull { row ->
            val names = listOfNotNull(row.at("name").text(), row.at("name_fa").text()).filter { it.isNotBlank() }
            // The artists' own playlists have the two names the other way round.
            val latin = names.firstOrNull { name -> name.none(::isPersian) } ?: names.firstOrNull { name -> !isPersian(name.first()) } ?: return@mapNotNull null
            FarsiChartPlaylist(
                id = row.at("id").text() ?: return@mapNotNull null,
                name = latin.substringBefore(" | ").trim(),
                persianName = names.firstOrNull { it != latin }?.substringBefore(" | ")?.trim().orEmpty(),
                spotify = row.at("spotify").text()?.let(SpotifyCatalog::playlistId),
                youtube = row.at("youtube").text()?.substringAfter("list=", "")?.substringBefore('&')?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null,
                songs =
                    row.at("songs").list().mapNotNull songs@{ song ->
                        FarsiChartSong(
                            title = song.at("title").text() ?: return@songs null,
                            artist = song.at("artist").text().orEmpty(),
                            spotify = song.at("spotify").text()?.substringAfterLast('/')?.substringBefore('?'),
                            youtube = song.at("youtube").text()?.substringAfter("v=", "")?.substringBefore('&')?.takeIf { it.length == VIDEO_ID },
                        )
                    },
            )
        }

    private fun isPersian(letter: Char): Boolean = letter in '\u0600'..'\u06FF'

    private const val VIDEO_ID = 11
    private const val TAG = "FarsiChart"
}

/** Its own picture, or that of its first song. */
val FarsiChartPlaylist.cover: String?
    get() = image ?: songs.firstNotNullOfOrNull { it.youtube }?.let { "https://i.ytimg.com/vi/$it/mqdefault.jpg" }
