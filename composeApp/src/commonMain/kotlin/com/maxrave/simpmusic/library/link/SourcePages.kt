package com.maxrave.simpmusic.library.link

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.player.BackupAudio
import com.maxrave.domain.utils.videoCredit
import com.maxrave.simpmusic.recommendation.NamedSong
import com.maxrave.simpmusic.recommendation.SimilarMix
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A song as the service a playlist is kept on names it. */
@Serializable
data class SourceSong(
    val title: String,
    val artists: List<String> = emptyList(),
    val seconds: Int? = null,
    val image: String? = null,
    /** Its video, when the service says which it is: nothing has to be looked up then. */
    val videoId: String? = null,
    /** Its id on SoundCloud, set when SoundCloud lets anyone play it. */
    val soundCloudId: Long? = null,
    val addedAt: String? = null,
) {
    val artist: String get() = artists.firstOrNull().orEmpty()

    /** What tells it from the other songs of its playlist, the same at every reading. */
    val key: String get() = videoId ?: soundCloudId?.let { "soundcloud:$it" } ?: SimilarMix.matchKey(artist, title)

    /**
     * As the players and the matcher take it. A song somebody uploaded to SoundCloud is often titled
     * "Artist - Title": it is looked for by the two names, not by that line.
     */
    fun named(): NamedSong {
        if (soundCloudId == null || videoId != null) return NamedSong(title, artists, seconds, track = videoId?.let { asTrack(it) })
        val credit = videoCredit(title, artists.map { Artist(id = null, name = it) })
        return NamedSong(credit.title, credit.artists.map { it.name }, seconds)
    }

    /** As a row shows it: in the playlist's own words and picture, under [id]. */
    fun asTrack(id: String): Track =
        Track(
            album = null,
            artists = artists.map { Artist(id = null, name = it) },
            duration = seconds?.let { "${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
            durationSeconds = seconds,
            isAvailable = true,
            isExplicit = false,
            likeStatus = null,
            thumbnails =
                (image ?: "https://i.ytimg.com/vi/$id/mqdefault.jpg".takeUnless { BackupAudio.isOwn(id) })
                    ?.let { listOf(Thumbnail(height = 544, url = it, width = 544)) },
            title = title,
            videoId = id,
            videoType = null,
            category = null,
            feedbackTokens = null,
            resultType = null,
        )
}

/** A playlist as its own service has it now. */
data class SourcePlaylist(
    val service: LinkService,
    val id: String,
    val name: String,
    val image: String?,
    val songs: List<SourceSong>,
    /** False when only a part could be read: songs that are not in it may still be in the playlist. */
    val complete: Boolean = true,
    /** The songs as YouTube Music lists them, by video id, for a playlist read there. */
    val tracks: Map<String, Track> = emptyMap(),
    /** Who it was read from, when that is not [service] itself. */
    val from: String? = null,
)

/** One of the playlists a profile shows. */
data class SourceListing(
    val service: LinkService,
    val id: String,
    val name: String,
    val image: String?,
    /** How many songs it says it has, when it says. */
    val songs: Int? = null,
)

data class SourceProfile(
    val service: LinkService,
    val name: String,
    val image: String?,
    val playlists: List<SourceListing>,
)

/** The pages of the services that have no reader of their own elsewhere, taken apart. No network here. */
internal object SourcePages {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): JsonElement? = runCatching { json.parseToJsonElement(text) }.getOrNull()

    /** The text of the page's `<script>` that [opening] is part of the tag of. */
    fun script(
        page: String,
        opening: String,
    ): String? {
        val at = page.indexOf(opening).takeIf { it >= 0 } ?: return null
        val open = page.indexOf('>', at).takeIf { it >= 0 } ?: return null
        val close = page.indexOf("</script>", open).takeIf { it >= 0 } ?: return null
        return page.substring(open + 1, close)
    }

    /* ------------------------------------------------------------ Apple Music */

    fun appleMusic(
        id: String,
        page: String,
    ): SourcePlaylist? {
        val root = script(page, "id=\"serialized-server-data\"")?.let(::parse) ?: return null
        val pages = (root as? JsonArray) ?: root.at("data").list()
        val sections = pages.firstOrNull().at("data", "sections").list()
        val header = sections.firstOrNull { it.at("itemKind").text() == "containerDetailHeaderLockup" }.at("items").list().firstOrNull()
        val songs =
            sections.filter { it.at("itemKind").text() == "trackLockup" }.flatMap { it.at("items").list() }.mapNotNull { row ->
                SourceSong(
                    title = row.at("title").text()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                    artists = credits(row.at("artistName").text().orEmpty()),
                    seconds = row.at("duration").text()?.toLongOrNull()?.let { (it / 1000).toInt() },
                    image = applePicture(row.at("artwork", "dictionary", "url").text(), 544),
                )
            }
        if (songs.isEmpty()) return null
        return SourcePlaylist(
            service = LinkService.APPLE_MUSIC,
            id = id,
            name = header.at("title").text().orEmpty(),
            image = applePicture(header.at("artwork", "dictionary", "url").text(), 600),
            songs = songs,
            // The page holds the first hundred of a longer one, without saying so.
            complete = songs.size < APPLE_PAGE,
        )
    }

    private fun applePicture(
        template: String?,
        size: Int,
    ): String? = template?.replace("{w}", "$size")?.replace("{h}", "$size")?.replace("{f}", "jpg")?.replace("{c}", "bb")

    /** "A, B & C" as three names. "Earth, Wind & Fire" comes apart too, but its first name still finds the song. */
    fun credits(line: String): List<String> = line.split(", ", " & ").map { it.trim() }.filter { it.isNotEmpty() }

    /* ----------------------------------------------------------------- Deezer */

    fun deezerSongs(body: JsonElement?): List<SourceSong> =
        body.at("data").list().mapNotNull { row ->
            SourceSong(
                title = row.at("title").text()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                artists = listOfNotNull(row.at("artist", "name").text()),
                seconds = row.at("duration").text()?.toIntOrNull(),
                image = row.at("album", "cover_big").text() ?: row.at("album", "cover_medium").text(),
                addedAt = row.at("time_add").text()?.toLongOrNull()?.let { java.time.Instant.ofEpochSecond(it).toString() },
            )
        }

    fun deezerPlaylists(body: JsonElement?): List<SourceListing> =
        body.at("data").list().mapNotNull { row ->
            if (row.at("is_loved_track").text() == "true") return@mapNotNull null
            SourceListing(
                service = LinkService.DEEZER,
                id = row.at("id").text() ?: return@mapNotNull null,
                name = row.at("title").text()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                image = row.at("picture_big").text() ?: row.at("picture_medium").text(),
                songs = row.at("nb_tracks").text()?.toIntOrNull(),
            )
        }

    /* ------------------------------------------------------------------ TIDAL */

    private val TIDAL_ROW = Regex("<list-item[^>]*product-id=\"(\\d+)\"[^>]*product-type=\"track\"[^>]*>(.*?)</list-item>", RegexOption.DOT_MATCHES_ALL)
    private val TIDAL_TITLE = Regex("<span slot=\"title\">(.*?)</span>", RegexOption.DOT_MATCHES_ALL)
    private val TIDAL_ARTISTS = Regex("<span slot=\"artist\">(.*?)</span>", RegexOption.DOT_MATCHES_ALL)
    private val TIDAL_TIME = Regex("<time slot=\"duration\">\\s*([\\d:]+)\\s*</time>")
    private val LINK_TEXT = Regex("<a[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)

    /** The songs of TIDAL's own embed page. Its pictures sit in a list of their own, by song id. */
    fun tidalSongs(page: String): List<SourceSong> {
        val pictures =
            page.substringAfter("tidalMediaSessionMetadata=", "").substringBefore("</script>").trim().trimEnd(';').let(::parse) as? JsonObject
        return TIDAL_ROW.findAll(page).mapNotNull { row ->
            val (id, body) = row.destructured
            val title = TIDAL_TITLE.find(body)?.groupValues?.get(1)?.let(::plain)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            SourceSong(
                title = title,
                artists = LINK_TEXT.findAll(TIDAL_ARTISTS.find(body)?.groupValues?.get(1).orEmpty()).map { plain(it.groupValues[1]) }.filter { it.isNotEmpty() }.toList(),
                seconds = TIDAL_TIME.find(body)?.groupValues?.get(1)?.let(::seconds),
                image = pictures.at(id, "artwork").list().firstOrNull { it.at("sizes").text() == "640x640" }.at("src").text(),
            )
        }.toList()
    }

    /* ------------------------------------------------------- a YouTube channel */

    data class ChannelPage(
        val name: String?,
        val image: String?,
        val playlists: List<SourceListing>,
        /** Asks for the next ones. */
        val next: String?,
    )

    fun channel(data: JsonElement?): ChannelPage {
        val about = data.at("metadata", "channelMetadataRenderer")
        // Only the page itself: what floats over it has "more" buttons of its own.
        val body = data.at("contents") ?: data.at("onResponseReceivedActions")
        val playlists = ArrayList<SourceListing>()
        var next: String? = null

        fun walk(node: JsonElement?) {
            when (node) {
                is JsonArray -> node.forEach(::walk)
                is JsonObject -> {
                    (node["lockupViewModel"])?.let { row -> channelRow(row)?.let { playlists += it } }
                    (node["continuationItemRenderer"])?.let { next = it.at("continuationEndpoint", "continuationCommand", "token").text() ?: next }
                    node.forEach { (name, value) -> if (name != "lockupViewModel" && name != "continuationItemRenderer") walk(value) }
                }
                else -> Unit
            }
        }
        walk(body)
        return ChannelPage(
            name = about.at("title").text(),
            image = about.at("avatar", "thumbnails").list().lastOrNull().at("url").text(),
            playlists = playlists.distinctBy { it.id },
            next = next,
        )
    }

    private fun channelRow(row: JsonElement): SourceListing? {
        val id = row.at("contentId").text()?.takeIf { it.startsWith("PL") || it.startsWith("OLAK") || it.startsWith("UU") || it.startsWith("FL") } ?: return null
        val picture = row.at("contentImage", "collectionThumbnailViewModel", "primaryThumbnail", "thumbnailViewModel")
        val badge =
            picture.at("overlays").list().flatMap { it.at("thumbnailOverlayBadgeViewModel", "thumbnailBadges").list() }
                .firstNotNullOfOrNull { it.at("thumbnailBadgeViewModel", "text").text() }
        return SourceListing(
            service = LinkService.YOUTUBE,
            id = id,
            name = row.at("metadata", "lockupMetadataViewModel", "title", "content").text() ?: return null,
            image = picture.at("image", "sources").list().lastOrNull().at("url").text(),
            songs = badge?.filter { it.isDigit() }?.toIntOrNull(),
        )
    }

    /* ------------------------------------------------------------------ words */

    fun seconds(clock: String): Int? = clock.split(':').map { it.toIntOrNull() ?: return null }.fold(0) { all, part -> all * 60 + part }

    /** The words of a piece of HTML. */
    fun plain(html: String): String =
        html
            .replace(Regex("<[^>]*>"), "")
            .replace(Regex("&#x([0-9a-fA-F]+);")) { String(Character.toChars(it.groupValues[1].toInt(16))) }
            .replace(Regex("&#(\\d+);")) { String(Character.toChars(it.groupValues[1].toInt())) }
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace(Regex("\\s+"), " ")
            .trim()

    private const val APPLE_PAGE = 100
}

internal fun JsonElement?.at(vararg keys: String): JsonElement? {
    var here: JsonElement? = this
    for (key in keys) here = (here as? JsonObject)?.get(key) ?: return null
    return here
}

internal fun JsonElement?.list(): List<JsonElement> = (this as? JsonArray).orEmpty()

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content
