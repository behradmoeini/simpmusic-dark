package com.maxrave.simpmusic.soundcloud

import com.maxrave.logger.Logger
import com.maxrave.simpmusic.recommendation.CatalogueUnavailable
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.recommendation.recommenderHttp
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A song as SoundCloud has it. */
data class SoundCloudSong(
    val id: Long,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val artwork: String?,
    /** Where its open stream is asked for; null when SoundCloud keeps the song locked or plays only a piece of it. */
    val stream: String?,
    val authorization: String?,
)

data class SoundCloudPlaylist(
    val id: Long,
    val name: String,
    val image: String?,
    val songs: List<SoundCloudSong>,
    /** How many the playlist says it has. */
    val total: Int,
)

/** One of the playlists a profile shows. */
data class SoundCloudListing(
    val url: String,
    val name: String,
    val image: String?,
    val songs: Int,
)

data class SoundCloudProfile(
    val name: String,
    val image: String?,
    val playlists: List<SoundCloudListing>,
)

/**
 * SoundCloud as its own web page reads it, with the client id that page hands every visitor: no account.
 * Only streams SoundCloud serves openly are ever used; a song it keeps locked counts as not there.
 *
 * Unofficial, so any of it may change. A failed request throws [CatalogueUnavailable]; "no such thing" is null.
 */
object SoundCloud {
    private const val TAG = "SoundCloud"
    private const val API = "https://api-v2.soundcloud.com"
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    /** The most songs one request may name. */
    private const val IDS_AT_ONCE = 50
    private const val PROFILE_PAGE = 50
    private const val PROFILE_MAX = 500

    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    private var clientId: String? = null

    /** What a soundcloud.com address leads to: a playlist, a person or a song. Null when there is nothing (or it is private). */
    private suspend fun resolve(url: String): JsonObject? = ask("$API/resolve", "url" to url) as? JsonObject

    suspend fun playlist(url: String): SoundCloudPlaylist? {
        val found = resolve(url)?.takeIf { it.text("kind") == "playlist" } ?: return null
        val rows = (found["tracks"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        // Only the first few songs come whole; the others are ids to ask for.
        val whole = rows.filter { it.text("title") != null }.mapNotNull { parseSong(it) }.associateBy { it.id }.toMutableMap()
        val ids = rows.mapNotNull { it.text("id")?.toLongOrNull() }
        ids.filterNot { it in whole }.chunked(IDS_AT_ONCE).forEach { some -> songs(some).forEach { whole[it.id] = it } }
        return SoundCloudPlaylist(
            id = found.text("id")?.toLongOrNull() ?: return null,
            name = found.text("title").orEmpty(),
            image = picture(found.text("artwork_url") ?: rows.firstNotNullOfOrNull { it.text("artwork_url") }),
            songs = ids.mapNotNull { whole[it] },
            total = found.text("track_count")?.toIntOrNull() ?: ids.size,
        )
    }

    /** The public playlists of the person at [url]. */
    suspend fun profile(url: String): SoundCloudProfile? {
        val person = resolve(url)?.takeIf { it.text("kind") == "user" } ?: return null
        val id = person.text("id") ?: return null
        val playlists = mutableListOf<SoundCloudListing>()
        var next: String? = "$API/users/$id/playlists?limit=$PROFILE_PAGE&linked_partitioning=1"
        while (next != null && playlists.size < PROFILE_MAX) {
            val page = ask(next) as? JsonObject ?: break
            playlists +=
                (page["collection"] as? JsonArray).orEmpty().mapNotNull { row ->
                    val o = row as? JsonObject ?: return@mapNotNull null
                    SoundCloudListing(
                        url = o.text("permalink_url") ?: return@mapNotNull null,
                        name = o.text("title") ?: return@mapNotNull null,
                        image = picture(o.text("artwork_url") ?: (o["tracks"] as? JsonArray).orEmpty().firstNotNullOfOrNull { (it as? JsonObject)?.text("artwork_url") }),
                        songs = o.text("track_count")?.toIntOrNull() ?: 0,
                    )
                }
            next = page.text("next_href")
        }
        return SoundCloudProfile(person.text("username").orEmpty(), picture(person.text("avatar_url")), playlists.distinctBy { it.url })
    }

    suspend fun songs(ids: List<Long>): List<SoundCloudSong> =
        (ask("$API/tracks", "ids" to ids.joinToString(",")) as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseSong) }

    /** The same recording as the named song, openly playable, or null. */
    suspend fun find(
        title: String,
        artists: List<String>,
        durationSeconds: Int?,
    ): SoundCloudSong? {
        val query = "${artists.firstOrNull().orEmpty()} ${SimilarMix.stripVersion(title)}".trim()
        val answer = ask("$API/search/tracks", "q" to query, "limit" to "20") as? JsonObject ?: return null
        return pick(title, artists, durationSeconds, (answer["collection"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseSong) })
    }

    /** Anyone may upload anything here, so besides the names the length has to agree whenever it is known. */
    fun pick(
        title: String,
        artists: List<String>,
        durationSeconds: Int?,
        results: List<SoundCloudSong>,
    ): SoundCloudSong? {
        val wanted = durationSeconds?.takeIf { it > 0 }
        val usable =
            results.filter { song ->
                song.stream != null && (wanted == null || kotlin.math.abs(song.durationMs / 1000 - wanted) <= MAX_SECONDS_APART)
            }
        val index = SimilarMix.confidentMatch(artists, title, wanted, usable.map { SimilarMix.NamedResult(it.title, it.artist, (it.durationMs / 1000).toInt()) })
        return usable.getOrNull(index)
    }

    private const val MAX_SECONDS_APART = 8

    /** The song as one audio file, or null when SoundCloud will not serve it. */
    suspend fun audio(song: SoundCloudSong): ByteArray? {
        val stream = song.stream ?: return null
        val asked = listOfNotNull(song.authorization?.let { "track_authorization" to it }).toTypedArray()
        val address = (ask(stream, *asked) as? JsonObject)?.text("url") ?: return null
        val list = HlsList.parse(plain(address).decodeToString(), address)
        if (list.segments.isEmpty()) return null
        return FragmentedAudio.join(list, ::plain)
    }

    private suspend fun plain(url: String): ByteArray {
        val response = recommenderHttp.get(url) { header("User-Agent", UA) }
        if (response.status.value != 200) throw CatalogueUnavailable("SoundCloud's servers answered ${response.status.value}")
        return response.bodyAsBytes()
    }

    /** Null for "there is no such thing". A client id that is no longer taken is replaced once. */
    private suspend fun ask(
        url: String,
        vararg values: Pair<String, String>,
    ): JsonElement? {
        repeat(2) { attempt ->
            val id = clientId(fresh = attempt > 0)
            val response =
                recommenderHttp.get(url) {
                    values.forEach { (name, value) -> parameter(name, value) }
                    parameter("client_id", id)
                    header("User-Agent", UA)
                }
            when (response.status.value) {
                200 -> return json.parseToJsonElement(response.bodyAsText())
                404 -> return null
                401, 403 -> Logger.w(TAG, "Client id refused, reading a new one")
                else -> throw CatalogueUnavailable("SoundCloud answered ${response.status.value}")
            }
        }
        throw CatalogueUnavailable("SoundCloud refused twice")
    }

    private suspend fun clientId(fresh: Boolean): String =
        lock.withLock {
            clientId?.takeUnless { fresh }
                ?: (
                    clientIdIn(recommenderHttp.get("https://soundcloud.com/discover") { header("User-Agent", UA) }.bodyAsText())
                        ?: throw CatalogueUnavailable("no client id on SoundCloud's page")
                ).also { clientId = it }
        }

    /** The client id in a page's `__sc_hydration`. */
    fun clientIdIn(page: String): String? = CLIENT_ID.find(page)?.groupValues?.get(1)

    private val CLIENT_ID = Regex("\"hydratable\":\"apiClient\",\"data\":\\{\"id\":\"([A-Za-z0-9]+)\"")

    fun parseSong(o: JsonObject): SoundCloudSong? {
        val id = o.text("id")?.toLongOrNull() ?: return null
        val title = o.text("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val uploader = (o["user"] as? JsonObject)?.text("username").orEmpty()
        val credited = (o["publisher_metadata"] as? JsonObject)?.text("artist")?.takeIf { it.isNotBlank() }
        val open = o.text("policy") !in LOCKED && o.text("streamable") != "false"
        val streams =
            ((o["media"] as? JsonObject)?.get("transcodings") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter {
                (it["format"] as? JsonObject)?.text("protocol") == "hls" && it.text("snipped") != "true"
            }
        val best = PRESETS.firstNotNullOfOrNull { preset -> streams.firstOrNull { it.text("preset") == preset } }
        return SoundCloudSong(
            id = id,
            title = title,
            artist = credited ?: uploader,
            durationMs = o.text("full_duration")?.toLongOrNull() ?: o.text("duration")?.toLongOrNull() ?: 0,
            artwork = picture(o.text("artwork_url") ?: (o["user"] as? JsonObject)?.text("avatar_url")),
            stream = best?.text("url")?.takeIf { open },
            authorization = o.text("track_authorization"),
        )
    }

    private val LOCKED = setOf("BLOCK", "SNIP")

    /** AAC in fragments, which joins into one file; best first. */
    private val PRESETS = listOf("aac_160k", "aac_96k")

    /** The large copy of a picture ("-large" is a hundred pixels wide). */
    private fun picture(url: String?): String? = url?.replace("-large.", "-t500x500.")

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content
}
