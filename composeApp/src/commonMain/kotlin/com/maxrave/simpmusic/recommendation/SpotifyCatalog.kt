package com.maxrave.simpmusic.recommendation

import com.maxrave.logger.Logger
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** An artist as Spotify's profile shows them. */
data class SpotifyArtist(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val monthlyListeners: Long?,
) {
    val profileUrl: String get() = "https://open.spotify.com/artist/$id"
}

/** Spotify could not be asked (as opposed to: it had nothing). */
class SpotifyUnavailable(
    message: String,
) : Exception(message)

/** A song as Spotify names it. Played from YouTube: only the names are used. */
@Serializable
data class SpotifySong(
    val id: String,
    val title: String,
    val artists: List<String>,
    val durationMs: Long = 0,
    /** Spotify ids of [artists], same order; empty for songs read off an embed page. */
    val artistIds: List<String> = emptyList(),
    /** Its album's cover; only for songs read off a playlist. */
    val image: String? = null,
    /** The day it was put in the playlist it was read off, as "2026-12-06T…". */
    val addedAt: String? = null,
) {
    val artist: String get() = artists.firstOrNull().orEmpty()
}

/** A public playlist, read whole. */
data class SpotifyPlaylist(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val songs: List<SpotifySong>,
    /** False when only the first songs could be read, off the embed page. */
    val complete: Boolean,
)

/** A public playlist as a profile or an artist's page lists it: named, not read. */
data class SpotifyListing(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val owner: String?,
    val about: String? = null,
)

/** One row of a page behind a Search tile, such as "Weekly Song Charts". */
data class SpotifyShelf(
    val title: String,
    val playlists: List<SpotifyListing>,
)

/** A person's profile, with the playlists anyone may see. */
data class SpotifyProfile(
    val name: String,
    val imageUrl: String?,
    val playlists: List<SpotifyListing>,
)

/** Up to a hundred rows of a playlist. */
data class SpotifyPlaylistPage(
    val name: String,
    val imageUrl: String?,
    /** How many rows the whole playlist has, episodes and local files counted. */
    val total: Int,
    /** How many rows this page had, those that are not songs counted. */
    val rows: Int,
    val songs: List<SpotifySong>,
)

/**
 * Spotify's song radio, read the way its web player reads it, with the anonymous token it hands
 * any visitor: no account, no key. This is what "Go to song radio" plays, learned from what
 * Spotify's listeners play together, which is the strongest "this song goes with that one" signal
 * the recommender can get.
 *
 * Three steps, each tested live on 2026-12-07: a song's Spotify id from the web player's search
 * (`pathfinder`, `searchTracks`), the id of its radio playlist from `inspiredby-mix`, and that
 * playlist's 50 songs from its public embed page. The Web API's own playlist route is not used:
 * the anonymous client is shared by every web visitor and answers it with 429.
 *
 * Unofficial: Spotify may change any of it. A failed request throws ([SpotifyUnavailable]) and an
 * answer with nothing in it is null, so the engine can keep "not on Spotify" and still ask again
 * after a failure; either way it then builds from Deezer and ListenBrainz as before.
 */
object SpotifyCatalog {
    private const val TAG = "Recommender"
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private const val SECRETS = "https://raw.githubusercontent.com/xyloflake/spot-secrets-go/refs/heads/main/secrets/secretDict.json"

    /**
     * What Spotify may change at any time, kept in the app's own repository (data/spotify_web.json)
     * and read from there, so a change needs an edit of that file and not a new build. The defaults
     * are the values checked on 2026-12-07 and serve until the file has been read.
     */
    @Serializable
    data class WebValues(
        /** `searchTracks`, the same persisted query the app's lyrics search uses. */
        val searchHash: String = "bc1ca2fcd0ba1013a0fc88e6cc4f190af501851e3dafd3e1ef85840297694428",
        /** `queryArtistOverview`, the web player's artist page query. */
        val artistHash: String = "35648a112beb1794e39ab931365f6ae4a8d45e65396d641eeda94e4003d41497",
        /** `fetchPlaylist`, the web player's playlist page query; checked on 2026-12-24. */
        val playlistHash: String = "5c94045b048151be305a86df3e5c339309cbe07082e2f7975dbf14b055b06e6b",
        /** `browsePage`, the pages behind Search's tiles, and the id of the Charts one; checked on 2026-12-24. */
        val browseHash: String = "b59fec47e2f28e739e0932e3213132c4feea2d7b0c931872d7d636e83f9d4796",
        val chartsPage: String = "0JQ5DAudkNjCgYMM0TZXDw",
        /** `searchDesktop`, everything Search finds; checked on 2026-12-24. */
        val findHash: String = "d9f785900f0710b31c07818d617f4f7600c1e21217e80f5b043d1e78d74e6026",
        val clientVersion: String = "1.2.61.20.g3b4cd5b2",
        val secretsUrl: String = SECRETS,
        /** The secret itself (version to its numbers), used when [secretsUrl] does not answer. */
        val secrets: Map<String, List<Int>> = emptyMap(),
    )

    private const val WEB_VALUES = "https://raw.githubusercontent.com/behradmoeini/simpmusic-dark/main/data/spotify_web.json"
    private const val WEB_VALUES_MS = 12 * 3_600_000L
    private var webValues = WebValues()
    private var webValuesAt = 0L

    private suspend fun web(): WebValues {
        val now = currentTimeMillisNow()
        if (now - webValuesAt > WEB_VALUES_MS) {
            webValuesAt = now
            try {
                val response = client.get(WEB_VALUES)
                if (response.status.value == 200) webValues = json.decodeFromString(WebValues.serializer(), response.bodyAsText())
            } catch (e: CancellationException) {
                webValuesAt = 0
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Spotify values: ${e.message}")
            }
        }
        return webValues
    }

    /** Whether Spotify answered the last time it was asked, for "Recommender status" in Settings. */
    data class Status(
        val answeredAt: Long = 0,
        val failedAt: Long = 0,
        val failure: String? = null,
    )

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status

    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy { recommenderHttp }
    private val lock = Mutex()
    private var token: String? = null
    private var tokenExpiresAt = 0L
    private var clientToken: String? = null
    private var clientTokenExpiresAt = 0L

    /** The best Spotify match for (artist, title), or null. [durationSec] breaks ties between takes. */
    suspend fun findSong(
        artist: String,
        title: String,
        durationSec: Int = 0,
    ): SpotifySong? {
        val query = "${SimilarMix.stripVersion(title)} $artist".trim()
        if (query.isBlank()) return null
        val variables =
            buildJsonObject {
                put("searchTerm", query)
                put("offset", 0)
                put("limit", 5)
                put("numberOfTopResults", 5)
                put("includeAudiobooks", false)
                put("includePreReleases", false)
            }.toString()
        val extensions = buildJsonObject { putJsonObject("persistedQuery") { put("version", 1); put("sha256Hash", web().searchHash) } }.toString()
        val body =
            authorized { access, ct ->
                client.get("https://api-partner.spotify.com/pathfinder/v1/query") {
                    parameter("operationName", "searchTracks")
                    parameter("variables", variables)
                    parameter("extensions", extensions)
                    header("Authorization", "Bearer $access")
                    header("Client-Token", ct)
                    header("App-Platform", "WebPlayer")
                    header("User-Agent", UA)
                }
            }
        val items =
            body.path("data", "searchV2", "tracksV2", "items").array().mapNotNull { row ->
                val data = (row as? JsonObject).path("item", "data") as? JsonObject ?: return@mapNotNull null
                val id = data.str("uri")?.substringAfterLast(':') ?: return@mapNotNull null
                val name = data.str("name") ?: return@mapNotNull null
                val credits = data.path("artists", "items").array().mapNotNull { it as? JsonObject }
                val artists = credits.mapNotNull { it.path("profile", "name").string() }
                val artistIds = credits.mapNotNull { it.str("uri")?.substringAfterLast(':') }.takeIf { it.size == artists.size }.orEmpty()
                SpotifySong(id, name, artists, (data.path("duration", "totalMilliseconds") as? JsonPrimitive)?.content?.toLongOrNull() ?: 0, artistIds)
            }
        if (items.isEmpty()) return null
        return items.getOrNull(pickMatch(artist, title, durationSec, items))
    }

    /**
     * The main artist of (artist, title) as Spotify credits that song: name, photo, monthly listeners.
     * Found through the song rather than by artist name, because names are shared (YouTube files
     * "Salamati" by Nassim & Sijal under an unrelated 644-subscriber "Nassim"); the song is what
     * pins down which Nassim. Null when Spotify has no match.
     */
    suspend fun findArtist(
        artist: String,
        title: String,
        durationSec: Int = 0,
    ): SpotifyArtist? {
        val song = findSong(artist, title, durationSec) ?: return null
        // The search always ranks something first; only trust it when the song is the one asked
        // for and its credits name this artist, then take that credited artist's profile.
        if (SimilarMix.key(SimilarMix.stripVersion(song.title)) != SimilarMix.key(SimilarMix.stripVersion(title))) return null
        val wanted = SimilarMix.key(artist)
        val index = song.artists.indexOfFirst { SimilarMix.key(it) == wanted }.takeIf { it >= 0 } ?: return null
        val id = song.artistIds.getOrNull(index) ?: return null
        val overview =
            runCatching {
                val variables = buildJsonObject { put("uri", "spotify:artist:$id"); put("locale", ""); put("includePrerelease", false) }.toString()
                val extensions = buildJsonObject { putJsonObject("persistedQuery") { put("version", 1); put("sha256Hash", web().artistHash) } }.toString()
                authorized { access, ct ->
                    client.get("https://api-partner.spotify.com/pathfinder/v1/query") {
                        parameter("operationName", "queryArtistOverview")
                        parameter("variables", variables)
                        parameter("extensions", extensions)
                        header("Authorization", "Bearer $access")
                        header("Client-Token", ct)
                        header("App-Platform", "WebPlayer")
                        header("User-Agent", UA)
                    }
                }.path("data", "artistUnion") as? JsonObject
            }.onFailure { Logger.w(TAG, "Spotify artist overview: ${it.message}") }.getOrNull()
        val name = overview.path("profile", "name").string() ?: song.artists[index]
        val image =
            overview.path("visuals", "avatarImage", "sources").array()
                .mapNotNull { it as? JsonObject }
                .maxByOrNull { it.str("width")?.toIntOrNull() ?: 0 }
                ?.str("url")
                ?: embedArtistImage(id)
        val listeners = overview.path("stats", "monthlyListeners").string()?.toLongOrNull()
        return SpotifyArtist(id, name, image, listeners)
    }

    /** The artist's photo from the public embed page: no token, used when the overview query fails. */
    private suspend fun embedArtistImage(id: String): String? =
        runCatching {
            val page = client.get("https://open.spotify.com/embed/artist/$id") { header("User-Agent", UA) }.bodyAsText()
            val start = page.indexOf("<script id=\"__NEXT_DATA__\"").takeIf { it >= 0 } ?: return null
            val open = page.indexOf('>', start) + 1
            val close = page.indexOf("</script>", open).takeIf { it > open } ?: return null
            (json.parseToJsonElement(page.substring(open, close)) as? JsonObject)
                .path("props", "pageProps", "state", "data", "entity", "visualIdentity", "image")
                .array()
                .mapNotNull { it as? JsonObject }
                .maxByOrNull { it.str("maxWidth")?.toIntOrNull() ?: 0 }
                ?.str("url")
        }.getOrNull()

    /** Spotify's radio of [songId]: up to 50 songs, the seed first, in Spotify's own order. */
    suspend fun radio(songId: String): List<SpotifySong>? {
        val seed =
            authorized { access, _ ->
                client.get("https://spclient.wg.spotify.com/inspiredby-mix/v2/seed_to_playlist/spotify:track:$songId") {
                    parameter("response-format", "json")
                    header("Authorization", "Bearer $access")
                    header("User-Agent", UA)
                }
            }
        val playlist =
            (seed["mediaItems"] as? JsonArray)
                ?.firstOrNull()
                .let { it as? JsonObject }
                ?.str("uri")
                ?.substringAfterLast(':')
                ?: return null
        val response = client.get("https://open.spotify.com/embed/playlist/$playlist") { header("User-Agent", UA) }
        if (response.status.value != 200) throw SpotifyUnavailable("embed page answered ${response.status.value}")
        return parseEmbed(response.bodyAsText())
    }

    /**
     * The public playlist [id] with every song in it, or null when there is none (deleted, or private).
     * [onProgress] hears how many of its rows have been read. When the web player's query does not
     * answer, the embed page serves the first hundred songs.
     */
    suspend fun playlist(
        id: String,
        onProgress: (read: Int, total: Int) -> Unit = { _, _ -> },
    ): SpotifyPlaylist? {
        val first =
            try {
                playlistPage(id, 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Spotify playlist: ${e.message}; reading the embed page")
                return embedPlaylist(id)
            } ?: return null
        val songs = first.songs.toMutableList()
        var read = first.rows
        onProgress(read, first.total)
        while (read < first.total) {
            val page = playlistPage(id, read) ?: break
            if (page.rows == 0) break
            songs += page.songs
            read += page.rows
            onProgress(read, first.total)
        }
        return SpotifyPlaylist(id, first.name, first.imageUrl, songs, complete = read >= first.total)
    }

    /** The first hundred rows of the playlist [id]: enough to tell what it is. */
    suspend fun playlistStart(id: String): SpotifyPlaylistPage? = playlistPage(id, 0)

    /** Null when Spotify has no such playlist for a visitor. Asked up to three times: a long list is many calls. */
    private suspend fun playlistPage(
        id: String,
        offset: Int,
    ): SpotifyPlaylistPage? {
        val variables =
            buildJsonObject {
                put("uri", "spotify:playlist:$id")
                put("offset", offset)
                put("limit", PLAYLIST_PAGE)
                put("enableWatchFeedEntrypoint", false)
                put("includeEpisodeContentRatingsV2", false)
            }.toString()
        val extensions = buildJsonObject { putJsonObject("persistedQuery") { put("version", 1); put("sha256Hash", web().playlistHash) } }.toString()
        var attempt = 0
        while (true) {
            try {
                return parsePlaylistPage(
                    authorized { access, ct ->
                        client.get("https://api-partner.spotify.com/pathfinder/v1/query") {
                            parameter("operationName", "fetchPlaylist")
                            parameter("variables", variables)
                            parameter("extensions", extensions)
                            header("Authorization", "Bearer $access")
                            header("Client-Token", ct)
                            header("App-Platform", "WebPlayer")
                            header("User-Agent", UA)
                        }
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (++attempt >= 3) throw e
                delay(2_000L * attempt)
            }
        }
    }

    /** One answer of `fetchPlaylist`; null for a playlist a visitor cannot see. */
    fun parsePlaylistPage(body: JsonElement): SpotifyPlaylistPage? {
        val playlist = body.path("data", "playlistV2") as? JsonObject ?: throw SpotifyUnavailable("no playlist in the answer")
        if (playlist.str("__typename") == "NotFound") return null
        val rows = playlist.path("content", "items") as? JsonArray ?: throw SpotifyUnavailable("no songs in the answer")
        val songs =
            rows.mapNotNull { row ->
                val data = row.path("itemV2", "data") as? JsonObject ?: return@mapNotNull null
                val id = data.str("uri")?.takeIf { it.startsWith("spotify:track:") }?.substringAfterLast(':') ?: return@mapNotNull null
                val name = data.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val credits = data.path("artists", "items").array().mapNotNull { it as? JsonObject }
                val artists = credits.mapNotNull { it.path("profile", "name").string() }
                val artistIds = credits.mapNotNull { it.str("uri")?.substringAfterLast(':') }.takeIf { it.size == artists.size }.orEmpty()
                SpotifySong(
                    id = id,
                    title = name,
                    artists = artists,
                    durationMs = data.path("trackDuration", "totalMilliseconds").string()?.toLongOrNull() ?: 0,
                    artistIds = artistIds,
                    image = data.path("albumOfTrack", "coverArt", "sources").array().firstNotNullOfOrNull { (it as? JsonObject)?.str("url") },
                    addedAt = row.path("addedAt", "isoString").string(),
                )
            }
        return SpotifyPlaylistPage(
            name = playlist.str("name").orEmpty(),
            imageUrl =
                playlist
                    .path("images", "items")
                    .array()
                    .firstOrNull()
                    .path("sources")
                    .array()
                    .firstNotNullOfOrNull { (it as? JsonObject)?.str("url") },
            total = playlist.path("content", "totalCount").string()?.toIntOrNull() ?: rows.size,
            rows = rows.size,
            songs = songs,
        )
    }

    /** The profile [id] and its public playlists, or null when there is none. */
    suspend fun profile(id: String): SpotifyProfile? {
        val user = id.encodeURLPathPart()
        val head =
            authorizedOrMissing { access, _ ->
                client.get("$PROFILES/$user") {
                    parameter("playlist_limit", 10)
                    parameter("artist_limit", 0)
                    parameter("episode_limit", 0)
                    parameter("market", "from_token")
                    header("Authorization", "Bearer $access")
                    header("User-Agent", UA)
                }
            } ?: return null
        val playlists = LinkedHashMap<String, SpotifyListing>()
        var offset = 0
        while (offset < MAX_PROFILE_PLAYLISTS) {
            val page =
                authorizedOrMissing { access, _ ->
                    client.get("$PROFILES/$user/playlists") {
                        parameter("offset", offset)
                        parameter("limit", PROFILE_PAGE)
                        parameter("market", "from_token")
                        header("Authorization", "Bearer $access")
                        header("User-Agent", UA)
                    }
                } ?: break
            val rows = parseProfilePlaylists(page)
            rows.forEach { playlists.getOrPut(it.id) { it } }
            offset += PROFILE_PAGE
            if ((page["public_playlists"].array()).size < PROFILE_PAGE) break
        }
        return SpotifyProfile(head.str("name") ?: id, head.str("image_url")?.takeIf { it.startsWith("http") }, playlists.values.toList())
    }

    /** The playlists in one answer of a profile's list. */
    fun parseProfilePlaylists(body: JsonObject): List<SpotifyListing> =
        body["public_playlists"].array().mapNotNull { row ->
            val o = row as? JsonObject ?: return@mapNotNull null
            val id = o.str("uri")?.let(::playlistId) ?: return@mapNotNull null
            SpotifyListing(id, o.str("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null, o.str("image_url")?.let(::pictureOf), o.str("owner_name"))
        }

    /** Spotify's apps name some pictures as `spotify:image:…` or `spotify:mosaic:…`; only the first is one address. */
    private fun pictureOf(image: String): String? =
        when {
            image.startsWith("http") -> image
            image.startsWith("spotify:image:") -> "https://i.scdn.co/image/" + image.substringAfterLast(':')
            else -> null
        }

    /**
     * The public playlists people find the artist [id] on, and the ones made around them, best first:
     * "Discovered on" and "Featuring" of the artist's page.
     */
    suspend fun playlistsAround(id: String): List<SpotifyListing> {
        val variables = buildJsonObject { put("uri", "spotify:artist:$id"); put("locale", ""); put("includePrerelease", false) }.toString()
        val extensions = buildJsonObject { putJsonObject("persistedQuery") { put("version", 1); put("sha256Hash", web().artistHash) } }.toString()
        return parsePlaylistsAround(
            authorized { access, ct ->
                client.get("https://api-partner.spotify.com/pathfinder/v1/query") {
                    parameter("operationName", "queryArtistOverview")
                    parameter("variables", variables)
                    parameter("extensions", extensions)
                    header("Authorization", "Bearer $access")
                    header("Client-Token", ct)
                    header("App-Platform", "WebPlayer")
                    header("User-Agent", UA)
                }
            },
        )
    }

    fun parsePlaylistsAround(body: JsonObject): List<SpotifyListing> {
        val related = body.path("data", "artistUnion", "relatedContent")
        return listOf("discoveredOnV2", "featuringV2").flatMap { related.path(it, "items").array() }.mapNotNull { row ->
            (row.path("data") as? JsonObject)?.let(::listing)
        }.distinctBy { it.id }
    }

    /** The playlists Search finds for [words], best first. It reads names and descriptions in any alphabet. */
    suspend fun searchPlaylists(
        words: String,
        limit: Int,
    ): List<SpotifyListing> {
        val variables =
            buildJsonObject {
                put("searchTerm", words)
                put("offset", 0)
                put("limit", limit)
                put("numberOfTopResults", 5)
                put("includeAudiobooks", true)
                put("includeArtistHasConcertsField", false)
                put("includePreReleases", false)
                put("includeLocalConcertsField", false)
                put("includeAuthors", true)
            }.toString()
        val extensions = buildJsonObject { putJsonObject("persistedQuery") { put("version", 1); put("sha256Hash", web().findHash) } }.toString()
        return parsePlaylistSearch(
            authorized { access, ct ->
                client.get("https://api-partner.spotify.com/pathfinder/v1/query") {
                    parameter("operationName", "searchDesktop")
                    parameter("variables", variables)
                    parameter("extensions", extensions)
                    header("Authorization", "Bearer $access")
                    header("Client-Token", ct)
                    header("App-Platform", "WebPlayer")
                    header("User-Agent", UA)
                }
            },
        )
    }

    fun parsePlaylistSearch(body: JsonObject): List<SpotifyListing> =
        body.path("data", "searchV2", "playlists", "items").array().mapNotNull { row -> (row.path("data") as? JsonObject)?.let(::listing) }.distinctBy { it.id }

    private fun listing(data: JsonObject): SpotifyListing? =
        SpotifyListing(
            id = data.str("uri")?.let(::playlistId) ?: return null,
            name = data.str("name")?.takeIf { it.isNotBlank() } ?: return null,
            imageUrl =
                data.path("images", "items").array().firstOrNull().path("sources").array()
                    .firstNotNullOfOrNull { (it as? JsonObject)?.str("url") },
            owner = data.path("ownerV2", "data", "name").string(),
            about = data.str("description")?.takeIf { it.isNotBlank() },
        )

    /** The id of the playlist behind "<artist> Radio", or null when Spotify has none. */
    suspend fun artistRadio(artistId: String): String? =
        (
            authorized { access, _ ->
                client.get("https://spclient.wg.spotify.com/inspiredby-mix/v2/seed_to_playlist/spotify:artist:$artistId") {
                    parameter("response-format", "json")
                    header("Authorization", "Bearer $access")
                    header("User-Agent", UA)
                }
            }["mediaItems"] as? JsonArray
        )?.firstOrNull().let { it as? JsonObject }?.str("uri")?.substringAfterLast(':')

    /** Spotify's Charts page, row by row: the world's, and every country's. */
    suspend fun charts(): List<SpotifyShelf> = browse(web().chartsPage)

    private suspend fun browse(page: String): List<SpotifyShelf> {
        val variables =
            buildJsonObject {
                put("uri", "spotify:page:$page")
                putJsonObject("pagePagination") { put("offset", 0); put("limit", BROWSE_SHELVES) }
                putJsonObject("sectionPagination") { put("offset", 0); put("limit", BROWSE_CARDS) }
                put("browseEndUserIntegration", "INTEGRATION_WEB_PLAYER")
                put("includeEpisodeContentRatingsV2", false)
            }.toString()
        val extensions = buildJsonObject { putJsonObject("persistedQuery") { put("version", 1); put("sha256Hash", web().browseHash) } }.toString()
        return parseBrowse(
            authorized { access, ct ->
                client.get("https://api-partner.spotify.com/pathfinder/v1/query") {
                    parameter("operationName", "browsePage")
                    parameter("variables", variables)
                    parameter("extensions", extensions)
                    header("Authorization", "Bearer $access")
                    header("Client-Token", ct)
                    header("App-Platform", "WebPlayer")
                    header("User-Agent", UA)
                }
            },
        )
    }

    /** The rows of one answer of `browsePage` that have playlists in them. */
    fun parseBrowse(body: JsonObject): List<SpotifyShelf> =
        body.path("data", "browse", "sections", "items").array().mapNotNull { row ->
            val playlists =
                row.path("sectionItems", "items").array().mapNotNull { item -> (item.path("content", "data") as? JsonObject)?.let(::listing) }
            SpotifyShelf(row.path("data", "title", "transformedLabel").string().orEmpty(), playlists.distinctBy { it.id }).takeIf { playlists.isNotEmpty() }
        }

    private const val BROWSE_SHELVES = 10
    private const val BROWSE_CARDS = 100

    /** [authorized], with "there is no such thing" as null. */
    private suspend fun authorizedOrMissing(call: suspend (access: String, clientToken: String) -> HttpResponse): JsonObject? {
        var missing = false
        return try {
            authorized { access, ct -> call(access, ct).also { missing = it.status.value == 404 } }
        } catch (e: SpotifyUnavailable) {
            if (missing) null else throw e
        }
    }

    private suspend fun embedPlaylist(id: String): SpotifyPlaylist? {
        val response = client.get("https://open.spotify.com/embed/playlist/$id") { header("User-Agent", UA) }
        if (response.status.value == 404) return null
        if (response.status.value != 200) throw SpotifyUnavailable("embed page answered ${response.status.value}")
        val page = response.bodyAsText()
        val songs = parseEmbed(page) ?: return null
        val entity = embedData(page).path("props", "pageProps", "state", "data", "entity") as? JsonObject
        return SpotifyPlaylist(
            id = id,
            name = entity?.let { it.str("name") ?: it.str("title") }.orEmpty(),
            imageUrl = null,
            songs = songs,
            // The page stops at a hundred without saying so.
            complete = songs.size < EMBED_SONGS,
        )
    }

    /**
     * The playlist a shared link names: the id in `open.spotify.com/playlist/…` or `spotify:playlist:…`,
     * and for the short `spotify.link/…` of the phone app's Share button, the one it leads to.
     */
    suspend fun playlistIdOf(link: String): String? {
        playlistId(link)?.let { return it }
        val short = SHORT_LINK.find(link)?.value ?: return null
        val response = client.get("https://$short") { header("User-Agent", UA) }
        return playlistId(response.call.request.url.toString()) ?: playlistId(response.bodyAsText())
    }

    /** The playlist id written in [text], if any. */
    fun playlistId(text: String): String? = PLAYLIST_ID.find(text)?.groupValues?.get(1)

    private val PLAYLIST_ID = Regex("playlist[/:]([A-Za-z0-9]{22})(?![A-Za-z0-9])")
    private val SHORT_LINK = Regex("(?:spotify\\.link|spotify\\.app\\.link)/[A-Za-z0-9]+")
    private const val PLAYLIST_PAGE = 100
    private const val PROFILES = "https://spclient.wg.spotify.com/user-profile-view/v3/profile"
    private const val PROFILE_PAGE = 200
    private const val MAX_PROFILE_PLAYLISTS = 1_000
    private const val EMBED_SONGS = 100

    /**
     * The artists of an embed row. Spotify joins them with a comma and a no-break space, while a comma
     * inside a name ("Tyler, The Creator", "Earth, Wind & Fire") is followed by a plain one.
     */
    fun splitArtists(subtitle: String): List<String> = subtitle.split(",\u00A0").map { it.replace('\u00A0', ' ').trim() }.filter { it.isNotEmpty() }

    /** The songs of an embed page's `__NEXT_DATA__`. */
    fun parseEmbed(page: String): List<SpotifySong>? {
        val data = embedData(page) ?: return null
        return data
            .path("props", "pageProps", "state", "data", "entity", "trackList")
            .array()
            .mapNotNull { row ->
                val o = row as? JsonObject ?: return@mapNotNull null
                val id = o.str("uri")?.takeIf { it.startsWith("spotify:track:") }?.substringAfterLast(':') ?: return@mapNotNull null
                val title = o.str("title") ?: return@mapNotNull null
                val artists = splitArtists(o.str("subtitle").orEmpty())
                SpotifySong(id, title, artists, (o["duration"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0)
            }.takeIf { it.isNotEmpty() }
    }

    private fun embedData(page: String): JsonObject? {
        val start = page.indexOf("<script id=\"__NEXT_DATA__\"").takeIf { it >= 0 } ?: return null
        val open = page.indexOf('>', start) + 1
        val close = page.indexOf("</script>", open).takeIf { it > open } ?: return null
        return runCatching { json.parseToJsonElement(page.substring(open, close)) }.getOrNull() as? JsonObject
    }

    /**
     * Which search result is (artist, title), or -1 ([SimilarMix.confidentMatch]). Among results that
     * agree as well as the best one, the closest running time: a live take and a studio take can share
     * a name and not a length.
     */
    fun pickMatch(
        artist: String,
        title: String,
        durationSec: Int,
        results: List<SpotifySong>,
    ): Int {
        val named = results.map { SimilarMix.NamedResult(it.title, it.artists.joinToString(" "), (it.durationMs / 1000).toInt()) }
        val seconds = durationSec.takeIf { it > 0 }
        val best = SimilarMix.confidentMatch(listOf(artist), title, seconds, named)
        if (seconds == null || best < 0) return best
        return named.indices
            .filter { (named[it].durationSeconds ?: 0) > 0 && SimilarMix.confidentMatch(listOf(artist), title, seconds, listOf(named[it])) == 0 }
            .filter { SimilarMix.titleScore(title, named[it].title) == SimilarMix.titleScore(title, named[best].title) }
            .minByOrNull { kotlin.math.abs((named[it].durationSeconds ?: 0) - seconds) } ?: best
    }

    /* ------------------------------------------------------------- tokens */

    /** Runs [call] with fresh tokens; asks once more with new ones when Spotify refuses them. */
    private suspend fun authorized(call: suspend (access: String, clientToken: String) -> HttpResponse): JsonObject =
        try {
            authorizedCall(call).also { _status.update { it.copy(answeredAt = currentTimeMillisNow()) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _status.update { it.copy(failedAt = currentTimeMillisNow(), failure = e.message) }
            throw e
        }

    private suspend fun authorizedCall(call: suspend (access: String, clientToken: String) -> HttpResponse): JsonObject {
        repeat(2) { attempt ->
            val (access, ct) = tokens(forceNew = attempt > 0) ?: throw SpotifyUnavailable("no token")
            val response = call(access, ct)
            when (response.status.value) {
                200 -> return json.parseToJsonElement(response.bodyAsText()) as? JsonObject ?: throw SpotifyUnavailable("answer is not an object")
                401 -> Logger.w(TAG, "Spotify: token refused, getting a new one")
                else -> throw SpotifyUnavailable("${response.call.request.url.host} answered ${response.status.value}")
            }
        }
        throw SpotifyUnavailable("token refused twice")
    }

    private suspend fun tokens(forceNew: Boolean): Pair<String, String>? =
        lock.withLock {
            val now = currentTimeMillisNow()
            if (forceNew || token == null || now > tokenExpiresAt - 60_000) {
                val fresh = anonymousToken() ?: return@withLock null
                token = fresh.first
                tokenExpiresAt = fresh.second
            }
            if (clientToken == null || now > clientTokenExpiresAt - 60_000) {
                val fresh = newClientToken() ?: return@withLock null
                clientToken = fresh.first
                clientTokenExpiresAt = fresh.second
            }
            token!! to clientToken!!
        }

    /** The web player's anonymous token. It wants a TOTP from a secret Spotify rotates; the community list tracks it. */
    private suspend fun anonymousToken(): Pair<String, Long>? {
        val web = web()
        val listed =
            try {
                (json.parseToJsonElement(client.get(web.secretsUrl) { header("User-Agent", UA) }.bodyAsText()) as? JsonObject)
                    ?.mapValues { (_, numbers) -> numbers.array().mapNotNull { (it as? JsonPrimitive)?.content?.toIntOrNull() } }
                    ?.filterValues { it.isNotEmpty() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Spotify secrets: ${e.message}")
                null
            }
        val secrets = listed?.takeIf { it.isNotEmpty() } ?: web.secrets
        val version = secrets.keys.maxByOrNull { it.toIntOrNull() ?: -1 } ?: return null
        val bytes = secrets.getValue(version)
        val serverTime =
            (
                json.parseToJsonElement(
                    client.get("https://open.spotify.com/api/server-time") {
                        header("User-Agent", UA)
                        header("Origin", "https://open.spotify.com")
                        header("Referer", "https://open.spotify.com/")
                    }.bodyAsText(),
                ) as? JsonObject
            )?.str("serverTime")?.toLongOrNull() ?: return null
        val otp = totp(secretKey(bytes), serverTime)
        val body =
            json.parseToJsonElement(
                client.get("https://open.spotify.com/api/token") {
                    parameter("reason", "init")
                    parameter("productType", "web-player")
                    parameter("totp", otp)
                    parameter("totpServer", otp)
                    parameter("totpVer", version)
                    header("User-Agent", UA)
                    header("Origin", "https://open.spotify.com")
                    header("Referer", "https://open.spotify.com/")
                }.bodyAsText(),
            ) as? JsonObject ?: return null
        val access = body.str("accessToken") ?: return null
        val expires = body.str("accessTokenExpirationTimestampMs")?.toLongOrNull() ?: (currentTimeMillisNow() + 30 * 60_000)
        return access to expires
    }

    private suspend fun newClientToken(): Pair<String, Long>? {
        val request =
            buildJsonObject {
                putJsonObject("client_data") {
                    put("client_version", web().clientVersion)
                    put("client_id", "d8a5ed958d274c2e8ee717e6a4b0971d")
                    putJsonObject("js_sdk_data") {
                        put("device_brand", "unknown")
                        put("device_model", "unknown")
                        put("os", "windows")
                        put("os_version", "NT 10.0")
                        put("device_id", "0".repeat(32))
                        put("device_type", "computer")
                    }
                }
            }.toString()
        val body =
            json.parseToJsonElement(
                client.post("https://clienttoken.spotify.com/v1/clienttoken") {
                    header("Accept", "application/json")
                    header("User-Agent", UA)
                    contentType(ContentType.Application.Json)
                    setBody(request)
                }.bodyAsText(),
            ) as? JsonObject ?: return null
        val granted = body["granted_token"] as? JsonObject ?: return null
        val value = granted.str("token") ?: return null
        val seconds = granted.str("expires_after_seconds")?.toLongOrNull() ?: 3_600
        return value to currentTimeMillisNow() + seconds * 1_000
    }

    /** The key the TOTP is made with: each byte XORed with its position, the numbers written out as text. */
    fun secretKey(bytes: List<Int>): ByteArray = bytes.mapIndexed { i, b -> b xor ((i % 33) + 9) }.joinToString("").encodeToByteArray()

    /** RFC 6238, SHA-1, 30-second steps, six digits. [unixSeconds] is Spotify's server time. */
    fun totp(
        key: ByteArray,
        unixSeconds: Long,
    ): String {
        val counter = unixSeconds / 30
        val message = ByteArray(8) { i -> (counter ushr (56 - 8 * i)).toByte() }
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(key, "HmacSHA1")) }
        val digest = mac.doFinal(message)
        val offset = digest.last().toInt() and 0x0F
        val code =
            ((digest[offset].toInt() and 0x7F) shl 24) or
                ((digest[offset + 1].toInt() and 0xFF) shl 16) or
                ((digest[offset + 2].toInt() and 0xFF) shl 8) or
                (digest[offset + 3].toInt() and 0xFF)
        return (code % 1_000_000).toString().padStart(6, '0')
    }

    /* --------------------------------------------------------------- json */

    private fun JsonElement?.path(vararg keys: String): JsonElement? {
        var at: JsonElement? = this
        for (key in keys) at = (at as? JsonObject)?.get(key) ?: return null
        return at
    }

    private fun JsonElement?.array(): List<JsonElement> = (this as? JsonArray).orEmpty()

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.content

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content
}
