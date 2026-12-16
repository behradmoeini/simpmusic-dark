package com.maxrave.simpmusic.podcast

import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/*
 * Podcasts that do not come from YouTube Music.
 *
 * Discovery is fyyd (https://fyyd.de): an open podcast directory with a free, keyless API, the one
 * AntennaPod also searches without a key. Episodes come from each show's own RSS feed, the open
 * standard every podcast publishes, so the audio is the publisher's file and not a YouTube video.
 *
 * Plain JDK networking and XML: composeApp only targets Android and the JVM.
 */

@Serializable
data class OpenPodcastShow(
    /** The RSS feed: the show's identity everywhere in this package. */
    val feedUrl: String,
    val title: String,
    val author: String = "",
    val imageUrl: String? = null,
    val description: String? = null,
)

@Serializable
data class OpenPodcastEpisode(
    /** guid when the feed has one, else the audio URL. Key for saved positions. */
    val id: String,
    val title: String,
    val audioUrl: String,
    val pubDateMillis: Long?,
    val durationSeconds: Long?,
    val description: String?,
    val imageUrl: String?,
)

data class OpenPodcastFeed(
    val show: OpenPodcastShow,
    val episodes: List<OpenPodcastEpisode>,
)

object OpenPodcastDirectory {
    private const val TAG = "OpenPodcast"
    private const val FYYD = "https://api.fyyd.de/0.2"
    private const val USER_AGENT = "SimpMusicDark/1.0 (podcasts)"
    private const val MAX_EPISODES = 300
    private val json = Json { ignoreUnknownKeys = true }

    private const val APPLE_SEARCH = "https://itunes.apple.com/search"
    private const val APPLE_LOOKUP = "https://itunes.apple.com/lookup"
    private const val APPLE_CHART = "https://rss.marketingtools.apple.com/api/v2/us/podcasts/top/50/podcasts.json"

    /**
     * Shows whose title matches [query]. Apple's podcast catalogue comes first (it has most shows,
     * Persian ones included); fyyd's directory fills in what Apple does not list.
     */
    suspend fun search(query: String): List<OpenPodcastShow> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val apple = runCatching { appleSearch(q) }.getOrElse { emptyList() }
        val fyyd = runCatching { fyydShows("$FYYD/search/podcast?title=$q&count=30") }.getOrElse { emptyList() }
        return (apple + fyyd).distinctBy { it.feedUrl }
    }

    /** Apple's top podcasts, with their feeds looked up. Falls back to fyyd's hot list if Apple fails. */
    suspend fun trending(language: String? = null): List<OpenPodcastShow> {
        val apple = runCatching { appleTrending() }.getOrElse { emptyList() }
        if (apple.isNotEmpty()) return apple
        val lang = language?.takeIf { it.isNotBlank() }?.let { "&language=$it" }.orEmpty()
        return fyydShows("$FYYD/feature/podcast/hot?count=40$lang")
    }

    private suspend fun appleSearch(encodedQuery: String): List<OpenPodcastShow> {
        val body = String(get("$APPLE_SEARCH?media=podcast&limit=30&term=$encodedQuery"), Charsets.UTF_8)
        return appleShows(body)
    }

    private suspend fun appleTrending(): List<OpenPodcastShow> {
        val chart = String(get(APPLE_CHART), Charsets.UTF_8)
        val ids =
            (json.parseToJsonElement(chart).jsonObject["feed"] as? JsonObject)
                ?.get("results")?.let { it as? JsonArray }
                ?.mapNotNull { (it as? JsonObject)?.str("id") }
                .orEmpty()
        if (ids.isEmpty()) return emptyList()
        val body = String(get("$APPLE_LOOKUP?id=${ids.take(50).joinToString(",")}"), Charsets.UTF_8)
        // Lookup answers in no particular order, so the chart's order is restored by collection id.
        val byId = appleShowsById(body)
        return ids.mapNotNull { byId[it] }
    }

    /** Shows Apple's catalogue finds for [term], with their genres, last episode date and episode count. */
    suspend fun appleCatalog(
        term: String,
        limit: Int = 50,
    ): List<PodcastInfo> {
        val q = URLEncoder.encode(term.trim(), "UTF-8")
        return appleInfos(String(get("$APPLE_SEARCH?media=podcast&entity=podcast&limit=$limit&term=$q"), Charsets.UTF_8))
    }

    /**
     * Episodes whose title or notes match [term] in Apple's catalogue, each with its show. Apple
     * answers with the episode's own audio file and guid, so nothing else needs fetching to play it.
     */
    suspend fun appleEpisodes(
        term: String,
        limit: Int = 25,
    ): List<Pair<PodcastInfo, OpenPodcastEpisode>> {
        val q = URLEncoder.encode(term.trim(), "UTF-8")
        return appleEpisodeResults(String(get("$APPLE_SEARCH?media=podcast&entity=podcastEpisode&limit=$limit&term=$q"), Charsets.UTF_8))
    }

    internal fun appleEpisodeResults(body: String): List<Pair<PodcastInfo, OpenPodcastEpisode>> {
        val results = json.parseToJsonElement(body).jsonObject["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val feed = o.str("feedUrl")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val audio = o.str("episodeUrl")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val title = o.str("trackName") ?: return@mapNotNull null
            // Episode results carry their genres as objects, not as two parallel lists.
            val genres =
                (o["genres"] as? JsonArray).orEmpty().mapNotNull { g ->
                    val go = g as? JsonObject ?: return@mapNotNull null
                    val name = go.str("name")?.takeIf { it != "Podcasts" } ?: return@mapNotNull null
                    name to go.str("id").orEmpty()
                }
            val art = o.str("artworkUrl600") ?: o.str("artworkUrl160") ?: o.str("artworkUrl60")
            val released = o.str("releaseDate")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
            val show =
                OpenPodcastShow(
                    feedUrl = feed,
                    title = o.str("collectionName") ?: return@mapNotNull null,
                    author = o.str("artistName").orEmpty(),
                    imageUrl = art,
                )
            PodcastInfo(
                show = show,
                genres = genres.map { it.first },
                genreIds = genres.map { it.second },
                appleId = o.str("collectionId").orEmpty(),
            ) to
                OpenPodcastEpisode(
                    id = o.str("episodeGuid") ?: audio,
                    title = title,
                    audioUrl = audio,
                    pubDateMillis = released,
                    durationSeconds = (o["trackTimeMillis"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.let { it / 1000 },
                    description = null,
                    imageUrl = art,
                )
        }
    }

    /** Apple's most listened shows of one genre (its numeric id), best first. */
    suspend fun appleGenreChart(
        genreId: String,
        limit: Int = 50,
    ): List<PodcastInfo> {
        val chart = String(get("https://itunes.apple.com/us/rss/toppodcasts/limit=$limit/genre=$genreId/json"), Charsets.UTF_8)
        // "entry" is a list, or the one entry itself when the chart holds a single show.
        val entries =
            when (val entry = (json.parseToJsonElement(chart).jsonObject["feed"] as? JsonObject)?.get("entry")) {
                is JsonArray -> entry.toList()
                is JsonObject -> listOf(entry)
                else -> emptyList()
            }
        val ids =
            entries.mapNotNull { e ->
                (((e as? JsonObject)?.get("id") as? JsonObject)?.get("attributes") as? JsonObject)?.str("im:id")
            }
        if (ids.isEmpty()) return emptyList()
        val byId = appleInfos(String(get("$APPLE_LOOKUP?id=${ids.joinToString(",")}"), Charsets.UTF_8)).associateBy { it.appleId }
        return ids.mapNotNull { byId[it] }
    }

    /** What Apple's catalogue knows about [show], found by its name and matched by feed, then by name. */
    suspend fun appleInfo(show: OpenPodcastShow): PodcastInfo? {
        val found = appleCatalog(show.title, limit = 15)
        val key = show.title.lowercase().filter { it.isLetterOrDigit() }
        return found.firstOrNull { it.show.feedUrl == show.feedUrl }
            ?: found.firstOrNull { it.show.title.lowercase().filter { c -> c.isLetterOrDigit() } == key }
    }

    internal fun appleInfos(body: String): List<PodcastInfo> {
        val results = json.parseToJsonElement(body).jsonObject["results"] as? JsonArray ?: return emptyList()
        return results.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val feed = o.str("feedUrl")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val names = (o["genres"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val ids = (o["genreIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val genres = names.mapIndexedNotNull { i, name -> if (name == "Podcasts") null else name to ids.getOrNull(i).orEmpty() }
            PodcastInfo(
                show =
                    OpenPodcastShow(
                        feedUrl = feed,
                        title = o.str("collectionName") ?: o.str("trackName") ?: return@mapNotNull null,
                        author = o.str("artistName").orEmpty(),
                        imageUrl = o.str("artworkUrl600") ?: o.str("artworkUrl100"),
                    ),
                genres = genres.map { it.first },
                genreIds = genres.map { it.second },
                latestEpisodeMillis = o.str("releaseDate")?.let(::parseRfc822),
                episodeCount = o.str("trackCount")?.toIntOrNull() ?: 0,
                appleId = o.str("collectionId").orEmpty(),
            )
        }
    }

    /** Shows from an iTunes Search or Lookup answer; each carries the RSS feed Apple lists for it. */
    private fun appleShows(body: String): List<OpenPodcastShow> = appleShowsById(body).values.toList()

    private fun appleShowsById(body: String): Map<String, OpenPodcastShow> {
        val results = json.parseToJsonElement(body).jsonObject["results"] as? JsonArray ?: return emptyMap()
        val out = LinkedHashMap<String, OpenPodcastShow>()
        for (element in results) {
            val o = element as? JsonObject ?: continue
            val feed = o.str("feedUrl")?.takeIf { it.startsWith("http") } ?: continue
            val id = o.str("collectionId") ?: o.str("trackId") ?: continue
            val title = o.str("collectionName") ?: o.str("trackName") ?: continue
            out.putIfAbsent(
                id,
                OpenPodcastShow(
                    feedUrl = feed,
                    title = title,
                    author = o.str("artistName").orEmpty(),
                    imageUrl = o.str("artworkUrl600") ?: o.str("artworkUrl100"),
                ),
            )
        }
        return out
    }

    private suspend fun fyydShows(url: String): List<OpenPodcastShow> {
        val body = String(get(url), Charsets.UTF_8)
        val data = json.parseToJsonElement(body).jsonObject["data"] as? JsonArray ?: return emptyList()
        return data.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val feed = o.str("xmlURL")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            OpenPodcastShow(
                feedUrl = feed,
                title = o.str("title") ?: return@mapNotNull null,
                author = o.str("author").orEmpty(),
                imageUrl = o.str("imgURL") ?: o.str("layoutImageURL") ?: o.str("thumbImageURL"),
                description = o.str("description")?.stripHtml(),
            )
        }.distinctBy { it.feedUrl }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    /** Downloads and parses a show's RSS feed. [known] fills gaps the feed leaves. */
    suspend fun feed(
        feedUrl: String,
        known: OpenPodcastShow? = null,
    ): OpenPodcastFeed = parseFeed(feedUrl, get(feedUrl), known)

    internal suspend fun get(url: String): ByteArray =
        withContext(Dispatchers.IO) {
            var current = url
            // HttpURLConnection does not follow http <-> https redirects, which feeds do often.
            repeat(5) {
                val conn = URI(current).toURL().openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("User-Agent", USER_AGENT)
                try {
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val location = conn.getHeaderField("Location") ?: error("Redirect without Location")
                        current = URI(current).resolve(location.replace(" ", "%20")).toString()
                        return@repeat
                    }
                    if (code != HttpURLConnection.HTTP_OK) error("HTTP $code for $current")
                    return@withContext conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
            }
            error("Too many redirects for $url")
        }

    internal fun parseFeed(
        feedUrl: String,
        bytes: ByteArray,
        known: OpenPodcastShow?,
    ): OpenPodcastFeed {
        val factory =
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
            }
        // No DTDs or external entities in a document fetched from the internet.
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        val channel =
            doc.getElementsByTagName("channel").item(0) as? Element
                ?: error("Not an RSS feed")

        val showImage =
            channel.child(ITUNES, "image")?.getAttribute("href")?.takeIf { it.isNotBlank() }
                ?: channel.child(null, "image")?.child(null, "url")?.text()
        val show =
            OpenPodcastShow(
                feedUrl = feedUrl,
                title = channel.child(null, "title")?.text() ?: known?.title ?: feedUrl,
                author = channel.child(ITUNES, "author")?.text() ?: known?.author.orEmpty(),
                imageUrl = showImage ?: known?.imageUrl,
                description =
                    (channel.child(null, "description")?.text() ?: channel.child(ITUNES, "summary")?.text())
                        ?.stripHtml() ?: known?.description,
            )

        val episodes =
            channel
                .children(null, "item")
                .mapNotNull { item ->
                    val enclosure = item.child(null, "enclosure") ?: return@mapNotNull null
                    val audio = enclosure.getAttribute("url").takeIf { it.startsWith("http") } ?: return@mapNotNull null
                    val type = enclosure.getAttribute("type")
                    // Video enclosures are exactly what this is meant to keep out.
                    if (type.startsWith("video/")) return@mapNotNull null
                    OpenPodcastEpisode(
                        id = item.child(null, "guid")?.text() ?: audio,
                        title = item.child(null, "title")?.text() ?: item.child(ITUNES, "title")?.text() ?: "",
                        audioUrl = audio,
                        pubDateMillis = item.child(null, "pubDate")?.text()?.let(::parseRfc822),
                        durationSeconds = item.child(ITUNES, "duration")?.text()?.let(::parseDuration),
                        description =
                            (item.child(ITUNES, "summary")?.text() ?: item.child(null, "description")?.text())
                                ?.stripHtml(),
                        imageUrl = item.child(ITUNES, "image")?.getAttribute("href")?.takeIf { it.isNotBlank() } ?: show.imageUrl,
                    )
                }.sortedByDescending { it.pubDateMillis ?: 0L }
                .take(MAX_EPISODES)
        Logger.i(TAG, "Feed ${show.title}: ${episodes.size} episodes")
        return OpenPodcastFeed(show, episodes)
    }

    private const val ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"

    /** Direct children only, so an item's <title> is never taken for the channel's. */
    private fun Element.children(
        ns: String?,
        local: String,
    ): List<Element> {
        val out = ArrayList<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType != Node.ELEMENT_NODE) continue
            val name = n.localName ?: n.nodeName.substringAfter(':')
            if (name != local) continue
            val matches = if (ns == null) n.namespaceURI.isNullOrEmpty() else n.namespaceURI == ns || n.nodeName.startsWith("itunes:")
            if (matches) out += n as Element
        }
        return out
    }

    private fun Element.child(
        ns: String?,
        local: String,
    ): Element? = children(ns, local).firstOrNull()

    private fun Element.text(): String? = textContent?.trim()?.takeIf { it.isNotEmpty() }

    private val RFC822 =
        listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
        )

    internal fun parseRfc822(value: String): Long? {
        for (pattern in RFC822) {
            val parsed = runCatching { SimpleDateFormat(pattern, Locale.US).apply { isLenient = true }.parse(value.trim()) }.getOrNull()
            if (parsed != null) return parsed.time
        }
        return null
    }

    /** itunes:duration is seconds, MM:SS or HH:MM:SS. */
    internal fun parseDuration(value: String): Long? {
        val parts = value.trim().split(':').map { it.trim().substringBefore('.').toLongOrNull() ?: return null }
        return when (parts.size) {
            1 -> parts[0]
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> null
        }?.takeIf { it > 0 }
    }
}

internal fun String.stripHtml(): String =
    replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        .replace(Regex("</p>", RegexOption.IGNORE_CASE), "\n\n")
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

/** The shows the listener follows, kept on this device only. */
class OpenPodcastSubscriptions(
    private val dataStoreManager: DataStoreManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val shows: Flow<List<OpenPodcastShow>> =
        dataStoreManager.getString(KEY).map { decode(it) }

    suspend fun isSubscribed(feedUrl: String): Boolean = current().any { it.feedUrl == feedUrl }

    suspend fun toggle(show: OpenPodcastShow): Boolean {
        val list = current()
        val subscribed = list.any { it.feedUrl == show.feedUrl }
        val next = if (subscribed) list.filterNot { it.feedUrl == show.feedUrl } else listOf(show) + list
        dataStoreManager.putString(KEY, json.encodeToString(LIST, next))
        return !subscribed
    }

    private suspend fun current(): List<OpenPodcastShow> = decode(dataStoreManager.getString(KEY).first())

    private fun decode(raw: String?): List<OpenPodcastShow> =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(LIST, it) }.getOrNull() }
            ?: emptyList()

    private companion object {
        const val KEY = "open_podcast_subscriptions"
        val LIST = ListSerializer(OpenPodcastShow.serializer())
    }
}
