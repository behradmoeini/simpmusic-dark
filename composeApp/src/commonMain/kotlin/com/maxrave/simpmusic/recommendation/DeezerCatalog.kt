package com.maxrave.simpmusic.recommendation

import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.library.link.SourceListing
import com.maxrave.simpmusic.library.link.SourcePages
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Deezer's public catalogue: artist search, related artists and top tracks. No key is needed, and
 * its catalogue covers Persian music well (related artists of Hoomaan, Sogand and Koorosh are all
 * Persian and sensible).
 */
object DeezerCatalog {
    private const val API = "https://api.deezer.com"
    private const val LIMIT = 40
    private const val WINDOW_MS = 5_000L
    private const val QUOTA = "4"
    private const val NO_DATA = "800"
    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy { recommenderHttp }

    private val turn = Mutex()
    private val sent = ArrayDeque<Long>()

    /** Deezer allows 50 requests in 5 seconds, over the whole app: the [LIMIT]st waits until the first is that old. */
    private suspend fun waitTurn() =
        turn.withLock {
            while (sent.isNotEmpty() && currentTimeMillisNow() - sent.first() > WINDOW_MS) sent.removeFirst()
            if (sent.size >= LIMIT) {
                delay((WINDOW_MS - (currentTimeMillisNow() - sent.first())).coerceAtLeast(0))
                sent.removeFirst()
            }
            sent.addLast(currentTimeMillisNow())
        }

    /** Any other of Deezer's public answers, behind the same limit; empty when there is no such thing. */
    internal suspend fun read(
        path: String,
        vararg params: Pair<String, String>,
    ): JsonObject = getJson(path, *params)

    /** The playlists Deezer shows on the artist's page. */
    internal suspend fun artistPlaylists(
        id: Long,
        limit: Int = 12,
    ): List<SourceListing> = SourcePages.deezerPlaylists(getJson("/artist/$id/playlists", "limit" to limit.toString()))

    private suspend fun getJson(
        path: String,
        vararg params: Pair<String, String>,
        retry: Boolean = true,
    ): JsonObject {
        waitTurn()
        val response =
            client.get("$API$path") {
                header("User-Agent", "Listen/1.0 (recommendations)")
                params.forEach { parameter(it.first, it.second) }
            }
        val parsed =
            runCatching { json.parseToJsonElement(response.bodyAsText()) as? JsonObject }.getOrNull()
                ?: throw CatalogueUnavailable("Deezer answered ${response.status.value}")
        val error = parsed["error"] as? JsonObject ?: return parsed
        return when (val code = (error["code"] as? JsonPrimitive)?.content) {
            // Over the limit all the same (another device on this network): once more, after a wait.
            QUOTA -> {
                if (!retry) throw CatalogueUnavailable("Deezer's limit")
                delay(WINDOW_MS)
                getJson(path, *params, retry = false)
            }
            NO_DATA -> JsonObject(emptyMap())
            else -> throw CatalogueUnavailable("Deezer error $code")
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString || it.content.isNotEmpty() }?.content

    private fun rows(o: JsonObject): List<JsonObject> = (o["data"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    private fun JsonObject.toArtist(): DeezerArtist? {
        val id = str("id")?.toLongOrNull() ?: return null
        return DeezerArtist(id, str("name") ?: return null, str("picture_big") ?: str("picture_medium"))
    }

    private fun JsonObject.toTrack(): DeezerTrack? {
        val title = str("title") ?: return null
        val artist = (this["artist"] as? JsonObject)?.str("name") ?: return null
        val album = this["album"] as? JsonObject
        return DeezerTrack(artist, title, album?.str("cover_big") ?: album?.str("cover_medium"), str("duration")?.toIntOrNull())
    }

    /** The artist Deezer lists under [name]: the exact name match if there is one, else the first hit. */
    suspend fun artist(name: String): DeezerArtist? {
        val hits = rows(getJson("/search/artist", "q" to name, "limit" to "5"))
        val wanted = SimilarMix.key(name)
        return (hits.firstOrNull { SimilarMix.key(it.str("name").orEmpty()) == wanted } ?: hits.firstOrNull())?.toArtist()
    }

    /** Every artist answering to [query], most listened to first, for the first screen's search. */
    suspend fun searchArtists(
        query: String,
        limit: Int = 24,
    ): List<DeezerArtist> = rows(getJson("/search/artist", "q" to query, "limit" to limit.toString())).mapNotNull { it.toArtist() }

    /** The artists most played on Deezer right now. */
    suspend fun chartArtists(limit: Int = 40): List<DeezerArtist> =
        rows(getJson("/chart/0/artists", "limit" to limit.toString())).mapNotNull { it.toArtist() }

    suspend fun artistId(name: String): Long? = artist(name)?.id

    /** Related artists of an artist, Deezer's order. */
    suspend fun relatedArtists(
        id: Long,
        limit: Int = 4,
    ): List<DeezerArtist> = rows(getJson("/artist/$id/related", "limit" to limit.toString())).mapNotNull { it.toArtist() }

    /** The whole related list (Deezer gives 20), best first, for the recommender's artist map. */
    suspend fun relatedAll(id: Long): List<DeezerArtist> = relatedArtists(id, 20)

    /** The songs most played on Deezer right now, for a listener with no history yet. */
    suspend fun chart(limit: Int = 40): List<DeezerTrack> = rows(getJson("/chart/0/tracks", "limit" to limit.toString())).mapNotNull { it.toTrack() }

    /** An artist's top tracks. */
    suspend fun topTracks(
        id: Long,
        limit: Int = 3,
    ): List<DeezerTrack> = rows(getJson("/artist/$id/top", "limit" to limit.toString())).mapNotNull { it.toTrack() }

    /** The artist's station: songs by the artist and by artists close to them. */
    suspend fun radio(
        id: Long,
        limit: Int = 30,
    ): List<DeezerTrack> = rows(getJson("/artist/$id/radio", "limit" to limit.toString())).mapNotNull { it.toTrack() }

    /**
     * The artist's albums, singles and EPs. The rows do not name the artist, so [artistName] is passed
     * in. Deezer does not list them by date, so the default reads
     * the whole discography in one page.
     */
    suspend fun albums(
        id: Long,
        artistName: String,
        limit: Int = 300,
    ): List<DeezerAlbum> =
        rows(getJson("/artist/$id/albums", "limit" to limit.toString())).mapNotNull { o ->
            DeezerAlbum(
                title = o.str("title") ?: return@mapNotNull null,
                artist = artistName,
                cover = o.str("cover_big") ?: o.str("cover_medium"),
                releaseDate = o.str("release_date").orEmpty(),
                recordType = o.str("record_type").orEmpty(),
            )
        }
}

@Serializable
data class DeezerArtist(
    val id: Long,
    val name: String,
    val picture: String? = null,
)

@Serializable
data class DeezerTrack(
    val artist: String,
    val title: String,
    val cover: String? = null,
    /** Running time, for telling the studio take from the others. */
    val seconds: Int? = null,
)

@Serializable
data class DeezerAlbum(
    val title: String,
    val artist: String,
    val cover: String? = null,
    val releaseDate: String = "",
    val recordType: String = "",
)
