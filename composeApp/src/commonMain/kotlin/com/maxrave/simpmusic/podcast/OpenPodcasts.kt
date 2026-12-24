package com.maxrave.simpmusic.podcast

import com.maxrave.data.io.deviceCountry
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
) {
    /**
     * The same show, though its feed may be listed under another address: Apple and fyyd often name
     * different ones (http or https, an old host that redirects).
     */
    fun isSameAs(other: OpenPodcastShow): Boolean {
        if (feedUrl == other.feedUrl || feedKey(feedUrl) == feedKey(other.feedUrl)) return true
        val name = nameKey(title)
        return name.isNotEmpty() && author.isNotBlank() && name == nameKey(other.title) && nameKey(author) == nameKey(other.author)
    }

    private fun feedKey(url: String) =
        url
            .substringAfter("://")
            .removePrefix("www.")
            .trimEnd('/')
            .lowercase()

    private fun nameKey(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
}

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
    /** Made from the guid: what the listener's place is kept under when the audio file moves. */
    val key: String? = null,
    /** The episode's page on the web, for sharing. */
    val link: String? = null,
    /** A chapter list in the podcast namespace's JSON format. */
    val chaptersUrl: String? = null,
) {
    /** The id the player knows the episode by. */
    val audioId: String get() = DirectAudio.idFor(audioUrl, key)
}

data class OpenPodcastFeed(
    val show: OpenPodcastShow,
    /** Newest first. */
    val episodes: List<OpenPodcastEpisode>,
    /** The publisher says it is one story told in order, so it is read from its first episode. */
    val isSerial: Boolean = false,
)

/** A named moment in an episode. */
data class EpisodeChapter(
    val startMs: Long,
    val title: String,
)

object OpenPodcastDirectory {
    private const val TAG = "OpenPodcast"
    private const val FYYD = "https://api.fyyd.de/0.2"
    private const val USER_AGENT = "SimpMusicDark/1.0 (podcasts)"
    private const val MAX_EPISODES = 1_000

    /** An audiobook's feed is read whole: its first chapters are its oldest episodes. */
    const val MAX_BOOK_EPISODES = 5_000

    /** How long a show's page trusts its stored feed before asking the server whether it changed. */
    const val FEED_FRESH_MS = 10 * 60_000L
    private val json = Json { ignoreUnknownKeys = true }

    private const val APPLE_SEARCH = "https://itunes.apple.com/search"
    private const val APPLE_LOOKUP = "https://itunes.apple.com/lookup"
    private const val DEFAULT_COUNTRY = "us"

    /** The listener's country, for charts. Apple has none for some countries: then the US one is used. */
    private val country: String get() = deviceCountry()?.lowercase() ?: DEFAULT_COUNTRY

    /** [call] for the listener's country, and for the US when that gives nothing. */
    private suspend fun <T> inCountry(call: suspend (String) -> List<T>): List<T> {
        val own = country
        val local =
            try {
                call(own)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (own == DEFAULT_COUNTRY) throw e
                Logger.i(TAG, "No chart for $own: ${e.message}")
                emptyList()
            }
        return if (local.isEmpty() && own != DEFAULT_COUNTRY) call(DEFAULT_COUNTRY) else local
    }

    /**
     * Shows whose title matches [query]. Apple's podcast catalogue comes first (it has most shows,
     * Persian ones included); fyyd's directory fills in what Apple does not list.
     */
    suspend fun search(query: String): List<OpenPodcastShow> {
        linkedShow(query.trim())?.let { return listOf(it) }
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val apple = runCatching { appleSearch(q) }.getOrElse { emptyList() }
        val fyyd = runCatching { fyydShows("$FYYD/search/podcast?title=$q&count=30") }.getOrElse { emptyList() }
        val found = ArrayList<OpenPodcastShow>()
        // Both list the same shows, often under different feed addresses.
        for (show in apple + fyyd) if (found.none { it.isSameAs(show) }) found += show
        return found
    }

    /** The show behind a pasted address: its feed, or its page on Apple Podcasts. Null for plain words. */
    private suspend fun linkedShow(text: String): OpenPodcastShow? {
        if (text.any { it.isWhitespace() } || '.' !in text || ('/' !in text)) return null
        val url = if ("://" in text) text.replace(Regex("^(feed|podcast|itpc|pcast)://"), "https://") else "https://$text"
        if (!url.startsWith("http")) return null
        return try {
            if ("podcasts.apple.com" in url) {
                val id = Regex("/id(\\d+)").find(url)?.groupValues?.get(1) ?: return null
                appleShows(String(get("$APPLE_LOOKUP?id=$id"), Charsets.UTF_8)).firstOrNull()
            } else {
                feed(url).show
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.i(TAG, "Not a feed: ${e.message}")
            null
        }
    }

    /** Apple's top podcasts, with their feeds looked up. Falls back to fyyd's hot list if Apple fails. */
    suspend fun trending(language: String? = null): List<OpenPodcastShow> {
        val apple = runCatching { inCountry { appleTrending(it) } }.getOrElse { emptyList() }
        if (apple.isNotEmpty()) return apple
        val lang = language?.takeIf { it.isNotBlank() }?.let { "&language=$it" }.orEmpty()
        return fyydShows("$FYYD/feature/podcast/hot?count=40$lang")
    }

    private suspend fun appleSearch(encodedQuery: String): List<OpenPodcastShow> {
        val body = String(get("$APPLE_SEARCH?media=podcast&limit=30&term=$encodedQuery"), Charsets.UTF_8)
        return appleShows(body)
    }

    private suspend fun appleTrending(country: String): List<OpenPodcastShow> {
        val chart =
            String(get("https://rss.marketingtools.apple.com/api/v2/$country/podcasts/top/50/podcasts.json"), Charsets.UTF_8)
        val ids =
            (json.parseToJsonElement(chart).jsonObject["feed"] as? JsonObject)
                ?.get("results")?.let { it as? JsonArray }
                ?.mapNotNull { (it as? JsonObject)?.str("id") }
                .orEmpty()
        if (ids.isEmpty()) return emptyList()
        val body = String(get("$APPLE_LOOKUP?id=${ids.take(50).joinToString(",")}&country=$country"), Charsets.UTF_8)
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
                    key = o.str("episodeGuid")?.let { keyOf(feed, it) },
                    link = o.str("trackViewUrl"),
                    title = title,
                    audioUrl = audio,
                    pubDateMillis = released,
                    durationSeconds = (o["trackTimeMillis"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.let { it / 1000 },
                    description = o.str("description")?.stripHtml(),
                    imageUrl = art,
                )
        }
    }

    /** Apple's most listened shows of one genre (its numeric id), best first. */
    suspend fun appleGenreChart(
        genreId: String,
        limit: Int = 50,
        /** Another country's chart than the listener's own. */
        of: String? = null,
    ): List<PodcastInfo> = if (of != null) appleGenreChart(of, genreId, limit) else inCountry { appleGenreChart(it, genreId, limit) }

    private suspend fun appleGenreChart(
        country: String,
        genreId: String,
        limit: Int,
    ): List<PodcastInfo> {
        val chart = String(get("https://itunes.apple.com/$country/rss/toppodcasts/limit=$limit/genre=$genreId/json"), Charsets.UTF_8)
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
        val byId = appleInfos(String(get("$APPLE_LOOKUP?id=${ids.joinToString(",")}&country=$country"), Charsets.UTF_8)).associateBy { it.appleId }
        return ids.mapNotNull { byId[it] }
    }

    /** What Apple's catalogue knows about [show], found by its name and matched by feed, then by name. */
    suspend fun appleInfo(show: OpenPodcastShow): PodcastInfo? {
        val found = appleCatalog(show.title, limit = 15)
        val key = show.title.lowercase().filter { it.isLetterOrDigit() }
        return found.firstOrNull { it.show.feedUrl == show.feedUrl }
            ?: found.firstOrNull { it.show.title.lowercase().filter { c -> c.isLetterOrDigit() } == key }
    }

    /** What the listeners of the show with Apple's id [appleId] also listen to, best first; see [PodcastListeners]. */
    suspend fun appleAlsoLiked(appleId: String): List<PodcastInfo> {
        // The American page names its shelves in English, and lists shows from everywhere.
        val ids = PodcastListeners.alsoLiked(String(get("https://podcasts.apple.com/$DEFAULT_COUNTRY/podcast/id$appleId"), Charsets.UTF_8))
        if (ids.isEmpty()) return emptyList()
        val byId = appleInfos(String(get("$APPLE_LOOKUP?id=${ids.joinToString(",")}&country=$DEFAULT_COUNTRY"), Charsets.UTF_8)).associateBy { it.appleId }
        return ids.mapNotNull { byId[it] }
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

    /**
     * A show's feed, from the copy on disk while it is younger than [maxAgeMs] or the network is
     * away. [known] fills gaps the feed leaves.
     */
    suspend fun feed(
        feedUrl: String,
        known: OpenPodcastShow? = null,
        maxAgeMs: Long = 0L,
        maxEpisodes: Int = MAX_EPISODES,
    ): OpenPodcastFeed {
        val bytes = WebCache.get(feedUrl, maxAgeMs, USER_AGENT)
        // Thousands of episodes take a moment to read, and this is called from the screen's thread.
        return withContext(Dispatchers.Default) { parseFeed(feedUrl, bytes, known, maxEpisodes) }
    }

    internal suspend fun get(url: String): ByteArray =
        withContext(Dispatchers.IO) { WebCache.fetch(url, USER_AGENT).bytes ?: error("Empty answer from $url") }

    /** The same, kept on disk: for catalogues that change rarely. */
    internal suspend fun getStored(
        url: String,
        maxAgeMs: Long,
    ): ByteArray = WebCache.get(url, maxAgeMs, USER_AGENT)

    /** An episode's chapters: the list its publisher links to, else the times written in its notes. */
    suspend fun chapters(episode: OpenPodcastEpisode): List<EpisodeChapter> {
        val listed =
            episode.chaptersUrl?.let { url ->
                try {
                    parseChapters(String(getStored(url, 24 * 60 * 60_000L), Charsets.UTF_8))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.i(TAG, "Chapters failed: ${e.message}")
                    null
                }
            }
        return listed?.takeIf { it.isNotEmpty() } ?: chaptersInNotes(episode.description.orEmpty())
    }

    internal fun parseChapters(body: String): List<EpisodeChapter> =
        (json.parseToJsonElement(body).jsonObject["chapters"] as? JsonArray)
            .orEmpty()
            .mapNotNull { element ->
                val o = element as? JsonObject ?: return@mapNotNull null
                val start = o.str("startTime")?.toDoubleOrNull() ?: return@mapNotNull null
                if (o.str("toc") == "false") return@mapNotNull null
                EpisodeChapter((start * 1000).toLong(), o.str("title") ?: return@mapNotNull null)
            }.sortedBy { it.startMs }

    private val NOTE_TIME = Regex("""^[\s\-•*(\[]*((?:\d{1,2}:)?\d{1,3}:\d{2})[)\]]?[\s\-–—:|]+(\S.*)$""")

    /** Lines of the notes that open with a time ("12:30 The second guest"). One alone is not a chapter list. */
    internal fun chaptersInNotes(notes: String): List<EpisodeChapter> {
        val found =
            notes.lineSequence().mapNotNull { line ->
                val (time, title) = NOTE_TIME.find(line)?.destructured ?: return@mapNotNull null
                val start = time.split(':').fold(0L) { total, part -> total * 60 + part.toLong() }
                EpisodeChapter(start * 1000, title.trim())
            }.toList()
        val rising = found.zipWithNext().all { (a, b) -> a.startMs < b.startMs }
        return if (found.size >= 2 && rising) found else emptyList()
    }

    /** Many feeds number their episodes 1, 2, 3: a short guid only names an episode within its feed. */
    internal fun keyOf(
        feedUrl: String,
        guid: String,
    ): String = DirectAudio.stableKey(if (guid.length >= 16) guid else "$feedUrl\n$guid")

    internal fun parseFeed(
        feedUrl: String,
        bytes: ByteArray,
        known: OpenPodcastShow?,
        maxEpisodes: Int = MAX_EPISODES,
    ): OpenPodcastFeed {
        val cleaned = clean(bytes)
        val root =
            try {
                parseXml(cleaned)
            } catch (e: Exception) {
                // Written by hand or by an old CMS: bare "&", HTML's &nbsp;, stray control characters.
                Logger.i(TAG, "Repairing $feedUrl: ${e.message}")
                parseXml(repair(cleaned))
            }
        if ((root.localName ?: root.nodeName) == "feed") return parseAtom(feedUrl, root, known, maxEpisodes)
        val channel = root.child(null, "channel") ?: error("Not an RSS feed")

        val showImage =
            channel.child(ITUNES, "image")?.getAttribute("href")?.takeIf { it.isNotBlank() }
                ?: channel.child(null, "image")?.child(null, "url")?.text()
        val show =
            OpenPodcastShow(
                feedUrl = feedUrl,
                title = channel.child(null, "title")?.text() ?: known?.title ?: feedUrl,
                author = channel.child(ITUNES, "author")?.text() ?: known?.author.orEmpty(),
                imageUrl = showImage?.let { absolute(feedUrl, it) } ?: known?.imageUrl,
                description =
                    (channel.child(null, "description")?.text() ?: channel.child(ITUNES, "summary")?.text())
                        ?.stripHtml() ?: known?.description,
            )

        val episodes =
            // RSS 1.0 puts its items beside the channel, not in it.
            channel.children(null, "item").ifEmpty { root.children(null, "item") }.mapNotNull { item ->
                val audio =
                    item.children(null, "enclosure").firstNotNullOfOrNull { audioUrl(feedUrl, it.getAttribute("url"), it.getAttribute("type")) }
                        ?: item.prefixed("media:content").firstNotNullOfOrNull {
                            it.getAttribute("type").takeIf { type -> type.startsWith("audio/") }?.let { type -> audioUrl(feedUrl, it.getAttribute("url"), type) }
                        } ?: return@mapNotNull null
                val guid = item.child(null, "guid")?.text()
                val notes =
                    listOfNotNull(
                        item.child(ITUNES, "summary")?.text(),
                        item.child(null, "description")?.text(),
                        item.prefixed("content:encoded").firstOrNull()?.text(),
                    ).maxByOrNull { it.length }
                OpenPodcastEpisode(
                    id = guid ?: audio,
                    title = item.child(null, "title")?.text() ?: item.child(ITUNES, "title")?.text() ?: "",
                    audioUrl = audio,
                    pubDateMillis = (item.child(null, "pubDate") ?: item.prefixed("dc:date").firstOrNull())?.text()?.let(::parseRfc822),
                    durationSeconds = item.child(ITUNES, "duration")?.text()?.let(::parseDuration),
                    description = notes?.stripHtml()?.take(MAX_NOTES),
                    imageUrl =
                        item.child(ITUNES, "image")?.getAttribute("href")?.takeIf { it.isNotBlank() }?.let { absolute(feedUrl, it) }
                            ?: show.imageUrl,
                    key = guid?.let { keyOf(feedUrl, it) },
                    link = item.child(null, "link")?.text()?.takeIf { it.startsWith("http") },
                    chaptersUrl = item.prefixed("podcast:chapters").firstOrNull()?.getAttribute("url")?.takeIf { it.startsWith("http") },
                )
            }
        val serial = channel.child(ITUNES, "type")?.text().equals("serial", ignoreCase = true)
        Logger.i(TAG, "Feed ${show.title}: ${episodes.size} episodes")
        return OpenPodcastFeed(show, inOrder(episodes, maxEpisodes), serial)
    }

    private fun parseAtom(
        feedUrl: String,
        root: Element,
        known: OpenPodcastShow?,
        maxEpisodes: Int,
    ): OpenPodcastFeed {
        val show =
            OpenPodcastShow(
                feedUrl = feedUrl,
                title = root.child(null, "title")?.text() ?: known?.title ?: feedUrl,
                author = root.child(null, "author")?.child(null, "name")?.text() ?: known?.author.orEmpty(),
                imageUrl = (root.child(null, "logo") ?: root.child(null, "icon"))?.text()?.let { absolute(feedUrl, it) } ?: known?.imageUrl,
                description = root.child(null, "subtitle")?.text()?.stripHtml() ?: known?.description,
            )
        val episodes =
            root.children(null, "entry").mapNotNull { entry ->
                val links = entry.children(null, "link")
                val audio =
                    links
                        .filter { it.getAttribute("rel") == "enclosure" }
                        .firstNotNullOfOrNull { audioUrl(feedUrl, it.getAttribute("href"), it.getAttribute("type")) }
                        ?: return@mapNotNull null
                val guid = entry.child(null, "id")?.text()
                OpenPodcastEpisode(
                    id = guid ?: audio,
                    title = entry.child(null, "title")?.text().orEmpty(),
                    audioUrl = audio,
                    pubDateMillis = (entry.child(null, "published") ?: entry.child(null, "updated"))?.text()?.let(::parseRfc822),
                    durationSeconds = entry.child(ITUNES, "duration")?.text()?.let(::parseDuration),
                    description = (entry.child(null, "content") ?: entry.child(null, "summary"))?.text()?.stripHtml()?.take(MAX_NOTES),
                    imageUrl = show.imageUrl,
                    key = guid?.let { keyOf(feedUrl, it) },
                    link = links.firstOrNull { it.getAttribute("rel").let { rel -> rel.isEmpty() || rel == "alternate" } }?.getAttribute("href")?.takeIf { it.startsWith("http") },
                )
            }
        return OpenPodcastFeed(show, inOrder(episodes, maxEpisodes))
    }

    /** Newest first, each once. */
    private fun inOrder(
        episodes: List<OpenPodcastEpisode>,
        limit: Int,
    ): List<OpenPodcastEpisode> {
        // Some feeds give every item the same guid; it then names nothing, and the audio file does.
        val repeated = episodes.groupingBy { it.id }.eachCount().filterValues { it > 1 }.keys
        return episodes
            .map { if (it.id in repeated) it.copy(id = it.audioUrl, key = null) else it }
            .distinctBy { it.id }
            .distinctBy { it.audioUrl }
            .sortedByDescending { it.pubDateMillis ?: 0L }
            .take(limit)
    }

    /** An enclosure's audio address, or null for a video, a picture or a document. */
    private fun audioUrl(
        feedUrl: String,
        value: String,
        type: String,
    ): String? {
        if (type.startsWith("video/") || type.startsWith("image/") || type.startsWith("text/") || type == "application/pdf") return null
        return value.trim().takeIf { it.isNotEmpty() }?.let { absolute(feedUrl, it) }
    }

    /** [value] as a full address: feeds may write one relative to their own. */
    private fun absolute(
        base: String,
        value: String,
    ): String? {
        val text = value.trim().replace(" ", "%20")
        if (text.startsWith("http://") || text.startsWith("https://")) return text
        return runCatching { URI(base).resolve(text).toString() }.getOrNull()?.takeIf { it.startsWith("http") }
    }

    private fun parseXml(bytes: ByteArray): Element {
        val factory =
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences = false
            }
        // No DTDs or external entities in a document fetched from the internet; clean() took a plain one out.
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement ?: error("Empty document")
    }

    private val DOCTYPE = Regex("""<!DOCTYPE[^>\[]*(\[[\s\S]*?\])?\s*>""", RegexOption.IGNORE_CASE)

    /** Bytes as text one to one, so the document's own encoding is left for the parser to read. */
    private fun ByteArray.raw() = String(this, Charsets.ISO_8859_1)

    /** Without a DOCTYPE or anything before the first tag, and closed again when it was cut at the size limit. */
    private fun clean(bytes: ByteArray): ByteArray {
        // UTF-16 has zero bytes all through; it is left as it is.
        if (bytes.size < 2 || bytes[0] == 0.toByte() || bytes[1] == 0.toByte() || bytes[0] == 0xFE.toByte() || bytes[0] == 0xFF.toByte()) return bytes
        val head = bytes.copyOf(minOf(bytes.size, 8 * 1024)).raw()
        val start = head.indexOf('<').coerceAtLeast(0)
        val trimmed = DOCTYPE.replaceFirst(head.substring(start), "").toByteArray(Charsets.ISO_8859_1)
        val whole = if (trimmed.size == head.length) bytes else trimmed + bytes.copyOfRange(head.length, bytes.size)
        if (bytes.size < WebCache.MAX_BYTES) return whole
        val text = whole.raw()
        val end = text.lastIndexOf("</item>")
        return if (end < 0) whole else (text.substring(0, end) + "</item></channel></rss>").toByteArray(Charsets.ISO_8859_1)
    }

    private fun repair(bytes: ByteArray): ByteArray =
        bytes
            .raw()
            .replace(Regex("&(?!(amp|lt|gt|quot|apos|#\\d+|#x[0-9a-fA-F]+);)"), "&amp;")
            .replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]"), "")
            .toByteArray(Charsets.ISO_8859_1)

    /** Longer notes than this are transcripts pasted in. */
    private const val MAX_NOTES = 12_000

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
            // No prefix is the format's own element, whatever default namespace the feed declares.
            val matches = if (ns == null) ':' !in n.nodeName else n.namespaceURI == ns || n.nodeName.startsWith("itunes:")
            if (matches) out += n as Element
        }
        return out
    }

    private fun Element.child(
        ns: String?,
        local: String,
    ): Element? = children(ns, local).firstOrNull()

    /** Direct children by their name as written, prefix included. */
    private fun Element.prefixed(name: String): List<Element> {
        val out = ArrayList<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.takeIf { it.nodeName == name }?.let { out += it }
        return out
    }

    private fun Element.text(): String? = textContent?.trim()?.takeIf { it.isNotEmpty() }

    private val RFC822 =
        listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "EEE, dd MMM yyyy HH:mm:ss",
            "dd MMM yyyy HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "EEE, dd MMM yyyy",
            "yyyy-MM-dd",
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

private val HTML_BREAK = Regex("<br\\s*/?>|</li>|</div>|</h\\d>", RegexOption.IGNORE_CASE)
private val HTML_PARAGRAPH = Regex("</p>", RegexOption.IGNORE_CASE)
private val HTML_TAG = Regex("<[^>]+>")
private val HTML_CODE = Regex("&#(x?)([0-9a-fA-F]{1,6});")
private val BLANK_LINES = Regex("\n\\s*\n\\s*\n+")

internal fun String.stripHtml(): String =
    replace(HTML_BREAK, "\n")
        .replace(HTML_PARAGRAPH, "\n\n")
        .replace(HTML_TAG, "")
        .replace("&nbsp;", " ")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace(HTML_CODE) { match ->
            val code = match.groupValues[2].toIntOrNull(if (match.groupValues[1].isEmpty()) 10 else 16)
            if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
        }.replace("&amp;", "&")
        .replace(BLANK_LINES, "\n\n")
        .trim()

/** The shows the listener follows, kept on this device only. */
class OpenPodcastSubscriptions(
    private val dataStoreManager: DataStoreManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val shows: Flow<List<OpenPodcastShow>> =
        dataStoreManager.getString(KEY).map { decode(it) }

    suspend fun toggle(show: OpenPodcastShow): Boolean =
        LOCK.withLock {
            val list = current()
            val subscribed = list.any { it.isSameAs(show) }
            save(if (subscribed) list.filterNot { it.isSameAs(show) } else listOf(show) + list)
            !subscribed
        }

    /** Follows every one of [shows] not followed yet. Returns how many that was. */
    suspend fun addAll(shows: List<OpenPodcastShow>): Int =
        LOCK.withLock {
            val list = current().toMutableList()
            val before = list.size
            for (show in shows) if (list.none { it.isSameAs(show) }) list += show
            if (list.size > before) save(list)
            list.size - before
        }

    /** Replaces the stored copy of a followed show, for one that came without cover or author. */
    suspend fun update(show: OpenPodcastShow) =
        LOCK.withLock {
            val list = current()
            val next = list.map { if (it.feedUrl == show.feedUrl) show.copy(description = null) else it }
            if (next != list) save(next)
        }

    private suspend fun save(shows: List<OpenPodcastShow>) = dataStoreManager.putString(KEY, json.encodeToString(LIST, shows))

    private suspend fun current(): List<OpenPodcastShow> = decode(dataStoreManager.getString(KEY).first())

    private fun decode(raw: String?): List<OpenPodcastShow> =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(LIST, it) }.getOrNull() }
            ?: emptyList()

    private companion object {
        const val KEY = "open_podcast_subscriptions"

        /** Each change reads the list and writes it back; two at once would lose one. */
        val LOCK = Mutex()
        val LIST = ListSerializer(OpenPodcastShow.serializer())
    }
}
