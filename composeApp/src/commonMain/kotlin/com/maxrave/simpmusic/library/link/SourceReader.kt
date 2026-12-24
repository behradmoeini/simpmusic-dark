package com.maxrave.simpmusic.library.link

import com.maxrave.domain.data.model.browse.playlist.PlaylistBrowse
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.simpmusic.chart.FarsiChart
import com.maxrave.simpmusic.chart.FarsiChartFull
import com.maxrave.simpmusic.chart.cover
import com.maxrave.simpmusic.compat.locked
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.recommendation.CatalogueUnavailable
import com.maxrave.simpmusic.recommendation.DeezerCatalog
import com.maxrave.simpmusic.recommendation.SpotifyCatalog
import com.maxrave.simpmusic.recommendation.recommenderHttp
import com.maxrave.simpmusic.soundcloud.SoundCloud
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Reads a playlist, or the playlists of a profile, from the service it is kept on, as any visitor sees it:
 * no account and no key. Null means there is no such thing for a visitor (deleted, or private); a service
 * that could not be asked throws.
 */
class SourceReader(
    private val playlistRepository: PlaylistRepository,
) {
    /** The link in [text] with a Share button's short address followed to its end; null when there is none we know. */
    suspend fun find(text: String): PastedLink? {
        val link = PastedLink.of(text)
        if (link !is PastedLink.Short) return link
        val response = recommenderHttp.get(link.url) { header("User-Agent", UA) }
        // Followed redirects first; Spotify's page instead names the address in itself.
        return PastedLink.of(response.call.request.url.toString()).takeIf { it is PastedLink.Playlist || it is PastedLink.Profile }
            ?: LINK_IN_PAGE.findAll(response.bodyAsText()).firstNotNullOfOrNull { match ->
                PastedLink.of(match.value).takeIf { it is PastedLink.Playlist || it is PastedLink.Profile }
            }
    }

    private val seen = LinkedHashMap<Pair<LinkService, String>, Pair<Long, SourcePlaylist>>()

    /** [playlist] for its page: coming back to it within minutes does not read it again. */
    suspend fun seen(
        service: LinkService,
        id: String,
    ): SourcePlaylist? {
        val now = currentTimeMillisNow()
        locked(seen) { seen[service to id]?.takeIf { now - it.first < SEEN_MS } }?.let { return it.second }
        return playlist(service, id)?.also { read ->
            locked(seen) {
                seen.remove(service to id)
                seen[service to id] = now to read
                while (seen.size > SEEN) seen.remove(seen.keys.first())
            }
        }
    }

    suspend fun playlist(
        service: LinkService,
        id: String,
    ): SourcePlaylist? =
        when (service) {
            LinkService.SPOTIFY -> spotify(id)
            LinkService.YOUTUBE -> youTube(id)
            LinkService.SOUNDCLOUD -> soundCloud(id)
            LinkService.APPLE_MUSIC -> page("https://music.apple.com/${id.substringBefore('/')}/playlist/x/${id.substringAfter('/')}")?.let { SourcePages.appleMusic(id, it) }
            LinkService.DEEZER -> deezer(id)
            LinkService.TIDAL -> tidal(id)
        }

    suspend fun profile(
        service: LinkService,
        id: String,
    ): SourceProfile? =
        when (service) {
            LinkService.SPOTIFY ->
                SpotifyCatalog.profile(id)?.let { profile ->
                    SourceProfile(service, profile.name, profile.imageUrl, profile.playlists.map { SourceListing(service, it.id, it.name, it.imageUrl) })
                }
            LinkService.SOUNDCLOUD ->
                SoundCloud.profile("https://soundcloud.com/$id")?.let { profile ->
                    SourceProfile(
                        service,
                        profile.name,
                        profile.image,
                        profile.playlists.map { SourceListing(service, it.url.substringAfter("soundcloud.com/"), it.name, it.image, it.songs) },
                    )
                }
            LinkService.YOUTUBE -> channel(id)
            LinkService.DEEZER -> {
                val person = DeezerCatalog.read("/user/$id")
                val name = person.at("name").text()
                if (name == null) null else SourceProfile(service, name, person.at("picture_big").text(), SourcePages.deezerPlaylists(DeezerCatalog.read("/user/$id/playlists", "limit" to "300")))
            }
            LinkService.APPLE_MUSIC, LinkService.TIDAL -> null
        }

    private suspend fun spotify(id: String): SourcePlaylist? {
        FarsiChart.full(id)?.let { return farsiChart(id, it) }
        val playlist = SpotifyCatalog.playlist(id) ?: return null
        return SourcePlaylist(
            service = LinkService.SPOTIFY,
            id = id,
            name = playlist.name,
            image = playlist.imageUrl,
            songs = playlist.songs.map { SourceSong(it.title, it.artists, (it.durationMs / 1000).toInt().takeIf { s -> s > 0 }, it.image, addedAt = it.addedAt) },
            complete = playlist.complete,
        )
    }

    /**
     * FarsiChart's own playlists come from the site, with the songs its Spotify copies cannot have and the video of
     * most songs. Spotify is only asked for the covers and lengths, and is done without when it does not answer.
     */
    private suspend fun farsiChart(
        id: String,
        chart: FarsiChartFull,
    ): SourcePlaylist {
        val copy =
            try {
                SpotifyCatalog.playlist(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        val known = copy?.songs.orEmpty().associateBy { it.id }
        return SourcePlaylist(
            service = LinkService.SPOTIFY,
            id = id,
            name = copy?.name ?: chart.playlist.name,
            image = copy?.imageUrl ?: chart.playlist.cover,
            songs =
                chart.songs.map { song ->
                    val there = song.spotify?.let(known::get)
                    SourceSong(
                        title = there?.title ?: song.title,
                        artists = there?.artists ?: song.artist.split(", ").filter { it.isNotBlank() },
                        seconds = there?.let { (it.durationMs / 1000).toInt() }?.takeIf { it > 0 },
                        image = there?.image ?: song.image,
                        videoId = song.youtube,
                        addedAt = there?.addedAt,
                    )
                },
            complete = chart.complete,
        )
    }

    private suspend fun youTube(id: String): SourcePlaylist? {
        val answer: Resource<PlaylistBrowse>? = playlistRepository.getFullPlaylistData(id, "").lastOrNull()
        val playlist = (answer as? Resource.Success)?.data ?: throw CatalogueUnavailable("YouTube: ${answer?.message}")
        if (playlist.tracks.isEmpty()) return null
        return SourcePlaylist(
            service = LinkService.YOUTUBE,
            id = id,
            name = playlist.title,
            image = playlist.thumbnails.lastOrNull()?.url,
            songs = playlist.tracks.map { t -> SourceSong(t.title, t.artists.orEmpty().map { it.name }, t.durationSeconds, t.thumbnails?.lastOrNull()?.url, videoId = t.videoId) },
            complete = playlist.complete,
            tracks = playlist.tracks.associateBy { it.videoId },
        )
    }

    private suspend fun soundCloud(id: String): SourcePlaylist? {
        val playlist = SoundCloud.playlist("https://soundcloud.com/$id") ?: return null
        return SourcePlaylist(
            service = LinkService.SOUNDCLOUD,
            id = id,
            name = playlist.name,
            image = playlist.image,
            songs =
                playlist.songs.map { song ->
                    SourceSong(song.title, listOf(song.artist), (song.durationMs / 1000).toInt(), song.artwork, soundCloudId = song.id.takeIf { song.stream != null })
                },
            complete = playlist.songs.size >= playlist.total,
        )
    }

    private suspend fun deezer(id: String): SourcePlaylist? {
        val head = DeezerCatalog.read("/playlist/$id")
        val name = head.at("title").text() ?: return null
        val total = head.at("nb_tracks").text()?.toIntOrNull() ?: 0
        val songs = ArrayList<SourceSong>()
        var index = 0
        while (index < total) {
            val page = DeezerCatalog.read("/playlist/$id/tracks", "index" to index.toString(), "limit" to DEEZER_PAGE.toString())
            val rows = page.at("data").list().size
            if (rows == 0) break
            songs += SourcePages.deezerSongs(page)
            index += rows
        }
        return SourcePlaylist(LinkService.DEEZER, id, name, head.at("picture_xl").text(), songs, complete = index >= total)
    }

    private suspend fun tidal(id: String): SourcePlaylist? {
        val songs = SourcePages.tidalSongs(page("https://embed.tidal.com/playlists/$id") ?: return null)
        if (songs.isEmpty()) return null
        val about = page("https://tidal.com/playlist/$id").orEmpty()
        val name = OG_TITLE.find(about)?.groupValues?.get(1)?.let(SourcePages::plain).orEmpty()
        val image = OG_IMAGE.find(about)?.groupValues?.get(1)?.let(SourcePages::plain)
        // The embed page shows a part of a long playlist and does not say so.
        return SourcePlaylist(LinkService.TIDAL, id, name.ifBlank { LinkService.TIDAL.label }, image, songs, complete = songs.size % TIDAL_PAGE != 0)
    }

    private suspend fun channel(id: String): SourceProfile? {
        val html = page("https://www.youtube.com/$id/playlists?hl=en") ?: return null
        val first = SourcePages.channel(SourcePages.parse(html.substringAfter("var ytInitialData = ", "").substringBefore(";</script>")))
        val name = first.name ?: return null
        val playlists = first.playlists.toMutableList()
        val version = CLIENT_VERSION.find(html)?.groupValues?.get(1)
        var next = first.next
        var pages = 0
        while (next != null && version != null && pages < MAX_CHANNEL_PAGES) {
            val body =
                buildJsonObject {
                    putJsonObject("context") { putJsonObject("client") { put("clientName", "WEB"); put("clientVersion", version); put("hl", "en") } }
                    put("continuation", next)
                }.toString()
            val answer =
                answered(
                    recommenderHttp.post("https://www.youtube.com/youtubei/v1/browse?prettyPrint=false") {
                        header("User-Agent", UA)
                        contentType(ContentType.Application.Json)
                        setBody(body)
                    },
                )
            val page = SourcePages.channel(answer?.let(SourcePages::parse))
            playlists += page.playlists
            next = page.next.takeIf { page.playlists.isNotEmpty() }
            pages++
        }
        return SourceProfile(LinkService.YOUTUBE, name, first.image, playlists.distinctBy { it.id })
    }

    private suspend fun page(url: String): String? =
        answered(
            recommenderHttp.get(url) {
                header("User-Agent", UA)
                header("Accept-Language", "en-US,en;q=0.9")
                // Without it a visitor from Europe gets the consent page instead of the channel.
                if (url.startsWith("https://www.youtube.com/")) header("Cookie", "SOCS=CAI")
            },
        )

    private suspend fun answered(response: HttpResponse): String? =
        when (val status = response.status.value) {
            200 -> response.bodyAsText()
            404, 410 -> null
            else -> throw CatalogueUnavailable("${response.call.request.url.host} answered $status")
        }

    private companion object {
        const val SEEN = 8
        const val SEEN_MS = 10 * 60_000L
        const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
        const val DEEZER_PAGE = 100
        const val TIDAL_PAGE = 50
        const val MAX_CHANNEL_PAGES = 20
        val LINK_IN_PAGE = Regex("https://(?:open\\.spotify\\.com|soundcloud\\.com|www\\.deezer\\.com)/[^\"'\\s<>\\\\]+")
        val OG_TITLE = Regex("<meta[^>]*property=\"og:title\"[^>]*content=\"([^\"]*)\"")
        val OG_IMAGE = Regex("<meta[^>]*property=\"og:image\"[^>]*content=\"([^\"]*)\"")
        val CLIENT_VERSION = Regex("\"INNERTUBE_CLIENT_VERSION\":\"([^\"]+)\"")
    }
}
