package com.maxrave.simpmusic.library.link

import com.maxrave.simpmusic.compat.urlDecode
import kotlinx.serialization.Serializable

/** Where a pasted playlist can come from. [label] is the service's own name, the same in every language. */
@Serializable
enum class LinkService(
    val label: String,
) {
    SPOTIFY("Spotify"),
    YOUTUBE("YouTube"),
    SOUNDCLOUD("SoundCloud"),
    APPLE_MUSIC("Apple Music"),
    DEEZER("Deezer"),
    TIDAL("TIDAL"),
}

/** What a pasted text points at. */
sealed interface PastedLink {
    data class Playlist(
        val service: LinkService,
        val id: String,
    ) : PastedLink

    /** A person's or a channel's page, whose playlists are to be listed. */
    data class Profile(
        val service: LinkService,
        val id: String,
    ) : PastedLink

    /** A Share button's short address, which has to be followed to see where it leads. */
    data class Short(
        val url: String,
    ) : PastedLink

    /** A service the app cannot read, by name. */
    data class Unsupported(
        val name: String,
    ) : PastedLink

    companion object {
        /** The link in [text], which may have words around it ("Listen to … https://…"); null when there is none we know. */
        fun of(text: String): PastedLink? {
            SPOTIFY_URI.find(text)?.let { return Playlist(LinkService.SPOTIFY, it.groupValues[1]) }
            SPOTIFY_USER_URI.find(text)?.let { return Profile(LinkService.SPOTIFY, it.groupValues[1]) }
            val address = ADDRESS.find(text)?.value?.trimEnd('.', ',', ')', ']', '"', '\'', '»', '؛', '،') ?: return null
            val bare = address.substringAfter("://")
            val host = bare.substringBefore('/').substringBefore('?').lowercase().removePrefix("www.")
            val path = bare.substringAfter('/', "").substringBefore('?').substringBefore('#').split('/').filter { it.isNotEmpty() }
            val query =
                bare.substringAfter('?', "").substringBefore('#').split('&').mapNotNull { part ->
                    val name = part.substringBefore('=')
                    part.substringAfter('=', "").takeIf { it.isNotEmpty() }?.let { name to it }
                }.toMap()
            return when {
                host == "open.spotify.com" || host == "play.spotify.com" -> spotify(path)
                host == "spotify.link" || host == "spotify.app.link" -> Short("https://$bare")
                host == "youtube.com" || host == "m.youtube.com" || host == "music.youtube.com" || host == "youtu.be" -> youTube(host, path, query)
                host == "on.soundcloud.com" || host == "soundcloud.app.goo.gl" -> Short("https://$bare")
                host == "soundcloud.com" || host == "m.soundcloud.com" -> soundCloud(path)
                host == "music.apple.com" || host == "geo.music.apple.com" -> appleMusic(path)
                host == "deezer.com" -> deezer(path)
                host == "link.deezer.com" || host == "deezer.page.link" || host == "dzr.page.link" -> Short("https://$bare")
                host == "tidal.com" || host == "listen.tidal.com" || host == "embed.tidal.com" -> tidal(path)
                host.endsWith("radiojavan.com") || host == "rj.app" -> Unsupported("Radio Javan")
                host.startsWith("music.amazon.") -> Unsupported("Amazon Music")
                else -> null
            }
        }

        private fun spotify(path: List<String>): PastedLink? {
            val playlist = path.indexOf("playlist")
            if (playlist >= 0) return path.getOrNull(playlist + 1)?.takeIf { SPOTIFY_ID.matches(it) }?.let { Playlist(LinkService.SPOTIFY, it) }
            val user = path.indexOf("user")
            return path.getOrNull(user + 1)?.takeIf { user >= 0 }?.let { Profile(LinkService.SPOTIFY, decoded(it)) }
        }

        private fun youTube(
            host: String,
            path: List<String>,
            query: Map<String, String>,
        ): PastedLink? {
            val list = query["list"]?.removePrefix("VL") ?: path.getOrNull(1)?.takeIf { path.first() == "browse" && it.startsWith("VL") }?.removePrefix("VL")
            // "RD…" is a mix YouTube makes up for whoever opens it: there is no original to follow.
            if (list != null && !list.startsWith("RD") && list.all { it.isLetterOrDigit() || it == '-' || it == '_' }) return Playlist(LinkService.YOUTUBE, list)
            if (host == "youtu.be") return null
            val first = path.firstOrNull() ?: return null
            return when {
                first.startsWith("@") -> Profile(LinkService.YOUTUBE, decoded(first))
                first == "channel" || first == "browse" -> path.getOrNull(1)?.takeIf { it.startsWith("UC") }?.let { Profile(LinkService.YOUTUBE, "channel/$it") }
                first == "c" || first == "user" -> path.getOrNull(1)?.let { Profile(LinkService.YOUTUBE, "$first/${decoded(it)}") }
                else -> null
            }
        }

        private fun soundCloud(path: List<String>): PastedLink? {
            val person = path.firstOrNull()?.takeIf { it !in SOUNDCLOUD_PAGES } ?: return null
            if (path.getOrNull(1) == "sets" && path.size > 2) {
                // A private playlist's link carries its secret after the name.
                return Playlist(LinkService.SOUNDCLOUD, (listOf(person, "sets") + path.drop(2).take(2)).joinToString("/"))
            }
            return Profile(LinkService.SOUNDCLOUD, person).takeIf { path.size == 1 || path[1] in SOUNDCLOUD_TABS }
        }

        private fun appleMusic(path: List<String>): PastedLink? {
            if ("playlist" !in path) return null
            val id = path.last().takeIf { it.startsWith("pl.") } ?: return null
            return Playlist(LinkService.APPLE_MUSIC, (path.first().takeIf { it.length == 2 } ?: "us") + "/" + id)
        }

        private fun deezer(path: List<String>): PastedLink? {
            fun after(name: String) = path.getOrNull(path.indexOf(name).takeIf { it >= 0 }?.plus(1) ?: -1)?.takeIf { id -> id.all { it.isDigit() } }
            after("playlist")?.let { return Playlist(LinkService.DEEZER, it) }
            return after("profile")?.let { Profile(LinkService.DEEZER, it) }
        }

        private fun tidal(path: List<String>): PastedLink? {
            val at = path.indexOfFirst { it == "playlist" || it == "playlists" }
            return path.getOrNull(at + 1)?.takeIf { at >= 0 && TIDAL_ID.matches(it) }?.let { Playlist(LinkService.TIDAL, it.lowercase()) }
        }

        /** "%D8%A7" back to its letter; a text that is not encoded properly stays as it is. */
        private fun decoded(part: String): String {
            // A "+" is a plus here, not a space.
            val kept = part.replace("+", "%2B")
            // urlDecode hands a text that is not encoded properly back unchanged.
            return urlDecode(kept).takeIf { it != kept } ?: part
        }

        private val ADDRESS =
            Regex(
                "(?i)(?:https?://)?(?:[a-z0-9-]+\\.)*(?:spotify\\.com|spotify\\.link|spotify\\.app\\.link|youtube\\.com|youtu\\.be|soundcloud\\.com|" +
                    "soundcloud\\.app\\.goo\\.gl|music\\.apple\\.com|deezer\\.com|deezer\\.page\\.link|dzr\\.page\\.link|tidal\\.com|radiojavan\\.com|rj\\.app|" +
                    "music\\.amazon\\.[a-z.]+)/[^\\s<>]+",
            )
        private val SPOTIFY_ID = Regex("[A-Za-z0-9]{22}")
        private val SPOTIFY_URI = Regex("spotify:(?:user:[^:\\s]+:)?playlist:([A-Za-z0-9]{22})")
        private val SPOTIFY_USER_URI = Regex("spotify:user:([^:\\s]+)")
        private val TIDAL_ID = Regex("(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")
        private val SOUNDCLOUD_PAGES = setOf("discover", "search", "stream", "you", "charts", "pages", "upload", "messages", "notifications", "settings", "terms-of-use", "jobs")
        private val SOUNDCLOUD_TABS = setOf("sets", "albums", "tracks", "popular-tracks", "reposts", "likes", "followers", "following")
    }
}

/** The address of a playlist at its own service, to open it there. */
fun LinkService.playlistUrl(id: String): String =
    when (this) {
        LinkService.SPOTIFY -> "https://open.spotify.com/playlist/$id"
        LinkService.YOUTUBE -> "https://www.youtube.com/playlist?list=$id"
        LinkService.SOUNDCLOUD -> "https://soundcloud.com/$id"
        LinkService.APPLE_MUSIC -> "https://music.apple.com/${id.substringBefore('/')}/playlist/${id.substringAfter('/')}"
        LinkService.DEEZER -> "https://www.deezer.com/playlist/$id"
        LinkService.TIDAL -> "https://tidal.com/playlist/$id"
    }
