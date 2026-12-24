package com.maxrave.simpmusic.podcast

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.math.pow

/*
 * "Popular with listeners of <show>": what the people who listen to one show listen to besides.
 *
 * Apple's search service does not say, but its own page of every show does, under "You Might Also
 * Like": some fifteen shows, best first, worked out from what Apple's listeners follow and play. The
 * page carries them as data (the "serialized-server-data" script), so nothing is read off the layout.
 * For Persian shows the list is Persian shows, which no search for a genre or a word gives so cleanly.
 */

/** The shows [of]'s listeners also listen to, best first. */
data class ListenersShelf(
    val of: OpenPodcastShow,
    val shows: List<PodcastInfo>,
)

/** What one show's listeners also listen to, as read [at] that time. */
@Serializable
internal data class ShowAudience(
    val shows: List<PodcastInfo> = emptyList(),
    val at: Long = 0,
)

internal object PodcastListeners {
    /** Fewer than this is not a shelf. */
    const val MIN_SHOWS = 4
    const val MAX_SHELVES = 3
    private const val SHELF_SHOWS = 15
    private const val DAY = 86_400_000.0
    private const val HALF_LIFE_DAYS = 21.0

    /** The title of the shelf on Apple's English pages. */
    private const val SHELF_TITLE = "You Might Also Like"
    private const val SHOWS = "largeLockup"
    private val json = Json { ignoreUnknownKeys = true }

    /** Apple's ids of the shows the listeners of the show on [page] also like, in Apple's order. */
    fun alsoLiked(page: String): List<String> {
        val opening = page.indexOf("id=\"serialized-server-data\"").takeIf { it >= 0 } ?: return emptyList()
        val start = page.indexOf('>', opening) + 1
        val end = page.indexOf("</script>", start).takeIf { it > start } ?: return emptyList()
        val root = runCatching { json.parseToJsonElement(page.substring(start, end)) }.getOrNull() ?: return emptyList()
        val shelves = shelvesIn(root).filter { it.text("contentType") == SHOWS }
        val shelf = shelves.firstOrNull { it.text("title") == SHELF_TITLE } ?: return emptyList()
        return (shelf["items"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.text("adamId") }.distinct()
    }

    /** Every list of shelves in the data, wherever Apple keeps it this season. */
    private fun shelvesIn(element: JsonElement): List<JsonObject> =
        when (element) {
            is JsonObject -> {
                val here = (element["shelves"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                here + element.filterKeys { it != "shelves" }.values.flatMap(::shelvesIn)
            }
            is JsonArray -> element.flatMap(::shelvesIn)
            else -> emptyList()
        }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /**
     * The shows the listener really listens to, the one most listened to lately first. One episode is a
     * try; two make a listener, and so does one of a show that is followed.
     */
    fun listenedTo(
        plays: List<PodcastPlay>,
        followed: List<OpenPodcastShow>,
        now: Long,
    ): List<OpenPodcastShow> {
        val followedFeeds = followed.mapTo(HashSet()) { it.feedUrl }
        return plays
            .groupBy { it.show.feedUrl }
            .filter { (feed, heard) -> heard.distinctBy { it.episodeId }.size >= if (feed in followedFeeds) 1 else 2 }
            .values
            .sortedByDescending { heard -> heard.sumOf { 0.5.pow((now - it.at).coerceAtLeast(0) / DAY / HALF_LIFE_DAYS) } }
            .map { it.first().show }
    }

    /**
     * The shelves for [audiences], the listener's shows with what their listeners also like. What the listener
     * already knows is left out, as is a language they do not listen in, and no show stands on two shelves.
     */
    fun shelves(
        audiences: List<Pair<OpenPodcastShow, List<PodcastInfo>>>,
        known: List<OpenPodcastShow>,
        languages: Set<SpokenLanguage>,
    ): List<ListenersShelf> {
        val used = known.toMutableList()
        val out = ArrayList<ListenersShelf>()
        for ((show, audience) in audiences) {
            if (out.size == MAX_SHELVES) break
            val fresh =
                audience
                    .filter { info -> PodcastTaste.languageOf(info).let { it == null || it in languages } }
                    .filter { info -> used.none { it.isSameAs(info.show) } }
                    .distinctBy { it.show.feedUrl }
                    .take(SHELF_SHOWS)
            if (fresh.size < MIN_SHOWS) continue
            used += fresh.map { it.show }
            out += ListenersShelf(show, fresh)
        }
        return out
    }
}
