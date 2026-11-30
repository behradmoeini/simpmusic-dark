package com.maxrave.simpmusic.podcast

import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.math.pow

/*
 * "For you" on the Podcasts page: shows and episodes picked from what the listener follows and
 * plays, the way a music service suggests songs.
 *
 * The listener's shows are looked up in Apple's podcast catalogue (keyless) for their genres.
 * Candidates are other shows of those genres: for Persian shows, catalogue searches for the words
 * such shows carry in their names; for the rest, Apple's chart of each genre. PodcastTaste ranks
 * them. The newest episode of each of the best few becomes an episode to try. Built once a day
 * and whenever the listener's shows change, and kept in DataStore.
 *
 * Apple publishes no "listeners also follow" data to outside apps, so this is closeness of kind,
 * not of audience.
 */

/** One play of an episode, newest first in the stored list. */
@Serializable
data class PodcastPlay(
    val show: OpenPodcastShow,
    val episodeId: String,
    val episodeTitle: String,
    val at: Long,
)

/** What the listener has played, kept on this device only. */
class OpenPodcastHistory(
    private val dataStoreManager: DataStoreManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val plays: Flow<List<PodcastPlay>> = dataStoreManager.getString(KEY).map { decode(it) }

    suspend fun record(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
        now: Long,
    ) {
        val list = decode(dataStoreManager.getString(KEY).first())
        val entry = PodcastPlay(show.copy(description = null), episode.id, episode.title, now)
        val next = (listOf(entry) + list.filterNot { it.episodeId == episode.id }).take(MAX)
        dataStoreManager.putString(KEY, json.encodeToString(LIST, next))
    }

    private fun decode(raw: String?): List<PodcastPlay> =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(LIST, it) }.getOrNull() } ?: emptyList()

    private companion object {
        const val KEY = "open_podcast_history"
        const val MAX = 200
        val LIST = ListSerializer(PodcastPlay.serializer())
    }
}

@Serializable
data class EpisodeSuggestion(
    val show: OpenPodcastShow,
    val episode: OpenPodcastEpisode,
    /** Title of the listener's own show that led here; empty for a show they follow. */
    val becauseOf: String = "",
)

@Serializable
data class PodcastForYou(
    val shows: List<PodcastSuggestion> = emptyList(),
    val episodes: List<EpisodeSuggestion> = emptyList(),
    /** The day and the listener's shows this was built for. */
    val day: Long = 0,
    val signature: String = "",
)

class PodcastRecommender(
    private val dataStoreManager: DataStoreManager,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val history = OpenPodcastHistory(dataStoreManager)
    private val subscriptions = OpenPodcastSubscriptions(dataStoreManager)

    /**
     * Suggestions for the listener's shows as they are now: the stored ones when they were built
     * today for the same shows, fresh ones otherwise. Empty when the listener has no shows yet.
     */
    suspend fun forYou(
        now: Long,
        force: Boolean = false,
    ): PodcastForYou {
        val followed = subscriptions.shows.first()
        val plays = history.plays.first()
        val seeds = seedShows(followed, plays, now)
        if (seeds.isEmpty()) return PodcastForYou()
        val signature = seeds.map { it.first.feedUrl }.sorted().joinToString("|").hashCode().toString()
        val day = now / DAY
        if (!force) {
            val stored = dataStoreManager.getString(CACHE_KEY).first()?.let { runCatching { json.decodeFromString(PodcastForYou.serializer(), it) }.getOrNull() }
            if (stored != null && stored.day == day && stored.signature == signature && stored.shows.isNotEmpty()) return stored
        }
        val built = build(seeds, followed.map { it.feedUrl }.toSet(), now).copy(day = day, signature = signature)
        if (built.shows.isNotEmpty()) dataStoreManager.putString(CACHE_KEY, json.encodeToString(PodcastForYou.serializer(), built))
        return built
    }

    /** The newest episode of each followed show, published in the last month, newest first. */
    suspend fun newFromFollowed(now: Long): List<EpisodeSuggestion> {
        val followed = subscriptions.shows.first().take(MAX_FOLLOWED_FEEDS)
        return newestEpisodes(followed.map { it to "" }, now, NEW_WITHIN_DAYS).sortedByDescending { it.episode.pubDateMillis ?: 0L }
    }

    /** The listener's shows with their weights, heaviest first: played ones count for more, recent plays most. */
    private fun seedShows(
        followed: List<OpenPodcastShow>,
        plays: List<PodcastPlay>,
        now: Long,
    ): List<Pair<OpenPodcastShow, Double>> {
        val weights = LinkedHashMap<String, Double>()
        val shows = LinkedHashMap<String, OpenPodcastShow>()
        for (show in followed) {
            shows[show.feedUrl] = show
            weights[show.feedUrl] = 1.0
        }
        for (play in plays) {
            shows.putIfAbsent(play.show.feedUrl, play.show)
            val ageDays = ((now - play.at).coerceAtLeast(0) / DAY).toDouble()
            weights[play.show.feedUrl] = (weights[play.show.feedUrl] ?: 0.0) + 0.5.pow(ageDays / 30.0)
        }
        return weights.entries
            .sortedByDescending { it.value }
            .take(MAX_SEEDS)
            .map { shows.getValue(it.key) to it.value.coerceAtMost(4.0) }
    }

    private suspend fun build(
        seedShows: List<Pair<OpenPodcastShow, Double>>,
        followedFeeds: Set<String>,
        now: Long,
    ): PodcastForYou =
        coroutineScope {
            val gate = Semaphore(4)
            val seeds =
                seedShows
                    .map { (show, weight) ->
                        async { gate.withPermit { attempt("seed ${show.title}") { OpenPodcastDirectory.appleInfo(show) } }?.let { PodcastSeed(it.copy(show = show), weight) } }
                    }.awaitAll()
                    .filterNotNull()
            if (seeds.isEmpty()) {
                Logger.w(TAG, "None of ${seedShows.size} shows was found in the catalogue")
                return@coroutineScope PodcastForYou()
            }
            val persianTerms = LinkedHashSet<String>()
            val chartIds = LinkedHashSet<String>()
            for (seed in seeds) {
                if (PodcastTaste.isPersian(seed.info.show)) {
                    seed.info.genres.take(3).forEach { persianTerms += PodcastTaste.persianTerms(it) }
                } else {
                    chartIds += seed.info.genreIds.take(3).filter { it.isNotBlank() }
                }
            }
            val searches =
                persianTerms.take(MAX_TERMS).map { term -> async { gate.withPermit { attempt("search $term") { OpenPodcastDirectory.appleCatalog(term, 50) } } } } +
                    // The widest net over Persian shows: whatever the genre words above miss.
                    (if (persianTerms.isNotEmpty()) listOf(async { gate.withPermit { attempt("search wide") { OpenPodcastDirectory.appleCatalog("پادکست فارسی", 200) } } }) else emptyList()) +
                    chartIds.take(MAX_CHARTS).map { id -> async { gate.withPermit { attempt("chart $id") { OpenPodcastDirectory.appleGenreChart(id) } } } }
            val candidates = searches.awaitAll().filterNotNull().flatten()
            val shows = PodcastTaste.rank(seeds, candidates, followedFeeds, now)
            val episodes = newestEpisodes(shows.take(EPISODE_SHOWS).map { it.show to it.becauseOf }, now, TRY_WITHIN_DAYS)
            Logger.i(TAG, "For you: ${seeds.size} seeds, ${candidates.size} candidates, ${shows.size} shows, ${episodes.size} episodes")
            PodcastForYou(shows, episodes)
        }

    /** Each show's newest episode when it is no older than [withinDays], in the order of [shows]. */
    private suspend fun newestEpisodes(
        shows: List<Pair<OpenPodcastShow, String>>,
        now: Long,
        withinDays: Long,
    ): List<EpisodeSuggestion> =
        coroutineScope {
            val gate = Semaphore(4)
            shows
                .map { (show, because) ->
                    async {
                        gate.withPermit {
                            val feed = attempt("feed ${show.title}") { withTimeoutOrNull(FEED_TIMEOUT_MS) { OpenPodcastDirectory.feed(show.feedUrl, show) } }
                            val newest = feed?.episodes?.firstOrNull() ?: return@withPermit null
                            val age = now - (newest.pubDateMillis ?: return@withPermit null)
                            if (age > withinDays * DAY) return@withPermit null
                            EpisodeSuggestion(show.copy(imageUrl = show.imageUrl ?: feed.show.imageUrl), newest.copy(description = null), because)
                        }
                    }
                }.awaitAll()
                .filterNotNull()
        }

    private suspend fun <T> attempt(
        what: String,
        block: suspend () -> T,
    ): T? =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "$what failed: ${e.message}")
            null
        }

    private companion object {
        const val TAG = "PodcastRec"
        const val CACHE_KEY = "podcast_for_you_cache"
        const val DAY = 86_400_000L
        const val MAX_SEEDS = 6
        const val MAX_TERMS = 8
        const val MAX_CHARTS = 5
        const val EPISODE_SHOWS = 10
        const val MAX_FOLLOWED_FEEDS = 15
        const val NEW_WITHIN_DAYS = 30L
        const val TRY_WITHIN_DAYS = 90L
        const val FEED_TIMEOUT_MS = 20_000L
    }
}
