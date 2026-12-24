package com.maxrave.simpmusic.podcast

import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.putIfMissing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.math.pow
import kotlin.random.Random

/*
 * "For you" on the Podcasts page: shows and episodes picked from what the listener follows and
 * plays, the way a music service suggests songs.
 *
 * Once a day (and whenever the listener's shows change, or they ask for new picks) a pool of
 * candidates is gathered from five sources, all read from Apple Podcasts without an account:
 *  - AUDIENCE: what the listeners of the listener's own shows also listen to (PodcastListeners);
 *  - LIKE: shows of the same genres and language as the listener's own (PodcastTaste ranks them);
 *    which genre searches and charts are asked rotates from day to day;
 *  - TOPIC: episodes about the words that recur in what the listener has played (PodcastSignals);
 *  - AI: searches the AI provider in Settings proposes from the listener's shows (PodcastAi);
 *  - EXPLORE: a couple of genres the listener has not been listening to.
 * Every open of the page then draws its rows from that pool afresh (PodcastSignals.pickShows), and
 * whatever was shown and left alone counts for a little less next time. So the rows change from
 * one open to the next, and the pool itself from one day to the next.
 *
 * AUDIENCE is the strongest: it knows which shows go together, where LIKE only knows which are of
 * one kind. It is also shown as it is, one shelf per show: "Popular with listeners of".
 */

/** One play of an episode, newest first in the stored list. */
@Serializable
data class PodcastPlay(
    val show: OpenPodcastShow,
    val episodeId: String,
    val episodeTitle: String,
    val at: Long,
    /** The episode itself, to go on with it from "Continue listening". Only the latest plays keep it. */
    val episode: OpenPodcastEpisode? = null,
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
    ) = change { list ->
        val entry = PodcastPlay(show.copy(description = null), episode.id, episode.title, now, episode.copy(description = null))
        (listOf(entry) + list.filterNot { it.episodeId == episode.id })
            .take(MAX)
            .mapIndexed { index, play -> if (index >= MAX_WITH_EPISODE && play.episode != null) play.copy(episode = null) else play }
    }

    /** Takes an episode off "Continue listening"; it still counts as played for the suggestions. */
    suspend fun dropFromContinue(episodeId: String) = change { list -> list.map { if (it.episodeId == episodeId) it.copy(episode = null) else it } }

    private suspend fun change(edit: (List<PodcastPlay>) -> List<PodcastPlay>) =
        LOCK.withLock {
            val next = edit(decode(dataStoreManager.getString(KEY).first()))
            dataStoreManager.putString(KEY, json.encodeToString(LIST, next))
        }

    private fun decode(raw: String?): List<PodcastPlay> =
        raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(LIST, it) }.getOrNull() } ?: emptyList()

    private companion object {
        const val KEY = "open_podcast_history"
        const val MAX = 200
        const val MAX_WITH_EPISODE = 40

        /** Each change reads the list and writes it back; two at once would lose one. */
        val LOCK = Mutex()
        val LIST = ListSerializer(PodcastPlay.serializer())
    }
}

@Serializable
data class EpisodeSuggestion(
    val show: OpenPodcastShow,
    val episode: OpenPodcastEpisode,
    /** What led here: the listener's show, the topic or search, or the genre explored; empty for a followed show. */
    val becauseOf: String = "",
    val source: PodcastSource = PodcastSource.LIKE,
)

/** The rows of one open of the page. */
data class PodcastForYou(
    val shows: List<PodcastSuggestion> = emptyList(),
    val episodes: List<EpisodeSuggestion> = emptyList(),
)

/** The day's candidates, kept in DataStore so each open draws without asking the network. */
@Serializable
data class PodcastPool(
    val shows: List<PoolShow> = emptyList(),
    val episodes: List<PoolEpisode> = emptyList(),
    /** The day and the listener's shows this was gathered for. */
    val day: Long = 0,
    val signature: String = "",
)

class PodcastRecommender(
    private val dataStoreManager: DataStoreManager,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val history = OpenPodcastHistory(dataStoreManager)
    private val subscriptions = OpenPodcastSubscriptions(dataStoreManager)
    private val ai = PodcastAi(dataStoreManager)
    private val seedCacheLock = Mutex()
    private val audienceLock = Mutex()

    /**
     * Rows for one open of the page, drawn from the day's pool. The pool is gathered again when it
     * is from another day, the listener's shows changed, or [refresh] asks for new picks. Empty
     * when the listener has no shows yet.
     */
    suspend fun forYou(
        now: Long,
        refresh: Boolean = false,
    ): PodcastForYou {
        val followed = subscriptions.shows.first()
        val plays = history.plays.first()
        val seeds = seedShows(followed, plays, now)
        if (seeds.isEmpty()) return PodcastForYou()
        // POOL_VERSION: a pool gathered by older rules is not drawn from until tomorrow, but thrown away.
        val signature = (seeds.map { it.first.feedUrl }.sorted() + POOL_VERSION).joinToString("|").hashCode().toString()
        val day = now / DAY
        val stored = if (refresh) null else readPool()?.takeIf { it.day == day && it.signature == signature && it.shows.isNotEmpty() }
        val pool =
            stored
                ?: gather(seeds, followed.map { it.feedUrl }.toSet(), plays, now, refreshCount = if (refresh) nextRefresh() else 0)
                    .copy(day = day, signature = signature)
                    .also { if (it.shows.isNotEmpty()) dataStoreManager.putString(POOL_KEY, json.encodeToString(PodcastPool.serializer(), it)) }
        val seen = readSeen(now)
        // Followed shows leave the pool at once, without waiting for tomorrow's gathering.
        val followedFeeds = followed.map { it.feedUrl }.toSet()
        val random = Random(now)
        val shows = PodcastSignals.pickShows(pool.shows.filter { it.suggestion.show.feedUrl !in followedFeeds }, seen, now, random)
        val episodes = PodcastSignals.pickEpisodes(pool.episodes, seen, plays.map { it.episodeId }.toSet(), now, random)
        remember(seen, shows.map { it.show.feedUrl } + episodes.map { it.episode.id }, now)
        Logger.i(TAG, "Drawn ${shows.size} shows, ${episodes.size} episodes from ${pool.shows.size} / ${pool.episodes.size}")
        return PodcastForYou(shows, episodes)
    }

    /** "Popular with listeners of": a shelf for each of the shows the listener listens to most. */
    suspend fun listenersShelves(now: Long): List<ListenersShelf> {
        val followed = subscriptions.shows.first()
        val plays = history.plays.first()
        val listened = PodcastListeners.listenedTo(plays, followed, now).take(AUDIENCE_SHOWS)
        if (listened.isEmpty()) return emptyList()
        val gate = Semaphore(2)
        val seeds =
            coroutineScope {
                listened.map { show -> async { seedInfo(show, gate, now)?.let { it.copy(show = show, language = languageOf(show, plays.filter { p -> p.show.feedUrl == show.feedUrl }.map { p -> p.episodeTitle })) } } }.awaitAll()
            }.filterNotNull()
        val languages = PodcastTaste.languages(seeds.map { PodcastSeed(it) }).ifEmpty { setOf(SpokenLanguage.PERSIAN) }
        val audiences = coroutineScope { seeds.map { seed -> async { seed.show to audienceOf(seed, gate, now) } }.awaitAll() }
        return PodcastListeners.shelves(audiences, followed + plays.map { it.show }.distinctBy { it.feedUrl }, languages)
    }

    /**
     * What [seed]'s listeners also listen to, asked for once a week and kept. Shows whose names do not tell
     * their language have it read from their episodes, and are left out when those do not tell it either.
     */
    private suspend fun audienceOf(
        seed: PodcastInfo,
        gate: Semaphore,
        now: Long,
    ): List<PodcastInfo> {
        if (seed.appleId.isBlank()) return emptyList()
        val held = audienceLock.withLock { AUDIENCES.read().orEmpty()[seed.appleId] }
        if (held != null && now - held.at < 7 * DAY) return held.shows
        val found = gate.withPermit { attempt("listeners of ${seed.show.title}") { OpenPodcastDirectory.appleAlsoLiked(seed.appleId) } } ?: return held?.shows.orEmpty()
        val told = languagesFromFeeds(found.filter { PodcastTaste.languageOf(it) == null }.map { it.show })
        val shows = found.map { info -> if (PodcastTaste.languageOf(info) == null) info.copy(language = told[info.show.feedUrl]) else info }.filter { PodcastTaste.languageOf(it) != null }
        audienceLock.withLock {
            val all = AUDIENCES.read().orEmpty() + (seed.appleId to ShowAudience(shows, now))
            AUDIENCES.write(all.entries.sortedByDescending { it.value.at }.take(MAX_SEED_CACHE).associate { it.key to it.value })
        }
        return shows
    }

    /** The latest episodes of every followed show, published in the last month, newest first. */
    suspend fun newFromFollowed(now: Long): List<EpisodeSuggestion> {
        val followed = subscriptions.shows.first()
        return newestEpisodes(followed.map { it to "" }, now, NEW_WITHIN_DAYS, perShow = NEW_PER_SHOW).sortedByDescending { it.episode.pubDateMillis ?: 0L }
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
            shows.putIfMissing(play.show.feedUrl, play.show)
            val ageDays = ((now - play.at).coerceAtLeast(0) / DAY).toDouble()
            weights[play.show.feedUrl] = (weights[play.show.feedUrl] ?: 0.0) + 0.5.pow(ageDays / 30.0)
        }
        return weights.entries
            .sortedByDescending { it.value }
            .take(MAX_SEEDS)
            .map { shows.getValue(it.key) to it.value.coerceAtMost(4.0) }
    }

    private suspend fun gather(
        seedShows: List<Pair<OpenPodcastShow, Double>>,
        followedFeeds: Set<String>,
        plays: List<PodcastPlay>,
        now: Long,
        refreshCount: Int,
    ): PodcastPool =
        coroutineScope {
            // Apple allows about twenty catalogue calls a minute, so one gathering stays near that
            // and runs two at a time.
            val gate = Semaphore(2)
            // Today's draws: the same all day, other ones tomorrow or after "new picks".
            val random = Random(now / DAY * 31 + refreshCount)
            val seeds =
                seedShows
                    .map { (show, weight) -> async {
                            seedInfo(show, gate, now)?.let {
                                val titles = plays.filter { play -> play.show.feedUrl == show.feedUrl }.map { play -> play.episodeTitle }
                                PodcastSeed(it.copy(show = show, language = languageOf(show, titles)), weight)
                            }
                        }
                    }
                    .awaitAll()
                    .filterNotNull()
            if (seeds.isEmpty()) {
                Logger.w(TAG, "None of ${seedShows.size} shows was found in the catalogue")
                return@coroutineScope PodcastPool()
            }
            val listenerGenres = seeds.flatMap { it.info.genres }.toSet()
            // Only what the listener listens in is suggested. Names that tell nothing count as Persian, this app's main audience.
            val languages = PodcastTaste.languages(seeds).ifEmpty { setOf(SpokenLanguage.PERSIAN) }
            val persianListener = SpokenLanguage.PERSIAN in languages
            val known = followedFeeds + seeds.map { it.info.show.feedUrl }
            val playedEpisodes = plays.map { it.episodeId }.toSet()

            // LIKE: a rotating few of the genre searches and charts the listener's shows point to.
            val persianTerms = LinkedHashSet<String>()
            // Genre id and the country whose chart to read: null for the listener's own.
            val charts = LinkedHashSet<Pair<String, String?>>()
            for (seed in seeds) {
                val language = PodcastTaste.languageOf(seed.info)
                if (language == SpokenLanguage.PERSIAN || language == null) {
                    seed.info.genres.take(3).forEach { persianTerms += PodcastTaste.persianTerms(it) }
                } else {
                    val country = ARABIC_CHART.takeIf { language == SpokenLanguage.ARABIC }
                    seed.info.genreIds.take(3).filter { it.isNotBlank() }.forEach { charts += it to country }
                }
            }
            val likeCalls =
                persianTerms.shuffled(random).take(LIKE_TERMS).map { term -> async { gate.withPermit { attempt("search $term") { OpenPodcastDirectory.appleCatalog(term, 50) } } } } +
                    charts.shuffled(random).take(LIKE_CHARTS).map { (id, country) -> async { gate.withPermit { attempt("chart $id") { OpenPodcastDirectory.appleGenreChart(id, of = country) } } } }

            // AUDIENCE: the people who listen to these shows know best what goes with them.
            val audienceCalls = seeds.map { seed -> seed to async { audienceOf(seed.info, gate, now) } }

            // TOPIC: words from the played episodes, drawn by weight so the same few do not win every day.
            val topicTerms = PodcastSignals.drawWeighted(PodcastSignals.topics(plays, now), TOPIC_TERMS, random)
            val topicCalls = topicTerms.map { term -> term to async { gate.withPermit { attempt("episodes $term") { OpenPodcastDirectory.appleEpisodes(term) } } } }

            // EXPLORE: genres beside the listener's, never theirs.
            val exploreGenres = EXPLORE_GENRES.filter { it.first !in listenerGenres }.shuffled(random).take(EXPLORE_COUNT)
            val exploreCalls =
                exploreGenres.map { (name, id) ->
                    name to
                        async {
                            gate.withPermit {
                                attempt("explore $name") {
                                    val term = PodcastTaste.persianTerms(name).firstOrNull()
                                    if (persianListener && term != null) OpenPodcastDirectory.appleCatalog(term, 30) else OpenPodcastDirectory.appleGenreChart(id, 30)
                                }
                            }
                        }
                }

            // AI: searches proposed from the listener's shows, once a day.
            val aiTerms = aiSearches(seeds, plays, now, refreshCount)
            val aiCalls = aiTerms.map { term -> term to async { gate.withPermit { attempt("ai $term") { OpenPodcastDirectory.appleEpisodes(term, 20) } } } }

            val shows = HashMap<String, PoolShow>()
            // Shows whose names do not tell their language: looked into below, before the pool is made.
            val untold = HashSet<String>()

            /** Whether a candidate is in a language the listener listens in; one that does not tell passes for now. */
            fun fits(info: PodcastInfo): Boolean {
                val language = PodcastTaste.languageOf(info)
                if (language == null) untold += info.show.feedUrl
                return language == null || language in languages
            }

            fun offer(
                info: PodcastInfo,
                score: Double,
                source: PodcastSource,
                because: String,
            ) {
                val feed = info.show.feedUrl
                if (feed in known || score <= 0.0 || !fits(info)) return
                val entry = PoolShow(PodcastSuggestion(info.show, because, info.genres, source), score, source, info.latestEpisodeMillis)
                val current = shows[feed]
                // Put forward by more than one source: stronger, and named after the stronger one.
                shows[feed] = if (current == null) entry else (if (score > current.score) entry else current).copy(score = current.score + score)
            }
            val episodes = ArrayList<PoolEpisode>()

            fun offerEpisode(
                info: PodcastInfo,
                episode: OpenPodcastEpisode,
                score: Double,
                source: PodcastSource,
                because: String,
            ) {
                if (episode.id in playedEpisodes || info.show.feedUrl in followedFeeds || !fits(info)) return
                episodes += PoolEpisode(EpisodeSuggestion(info.show, episode, because, source), score, source)
            }

            val heaviest = seeds.maxOf { it.weight }
            for ((seed, call) in audienceCalls) {
                call.await().forEachIndexed { rank, info ->
                    offer(info, rankScore(rank) * WEIGHT_AUDIENCE * (0.5 + 0.5 * seed.weight / heaviest) * PodcastTaste.liveliness(info, now), PodcastSource.AUDIENCE, seed.info.show.title)
                }
            }
            val likeCandidates = likeCalls.awaitAll().filterNotNull().flatten()
            val likeByFeed = likeCandidates.associateBy { it.show.feedUrl }
            PodcastTaste.rank(seeds, likeCandidates, followedFeeds, now, limit = 60, perSeed = 20).forEachIndexed { rank, s ->
                val info = likeByFeed[s.show.feedUrl] ?: PodcastInfo(s.show, s.genres)
                offer(info, rankScore(rank) * WEIGHT_LIKE * PodcastTaste.liveliness(info, now), PodcastSource.LIKE, s.becauseOf)
            }
            for ((term, call) in topicCalls) {
                val about = call.await().orEmpty().map { (info, episode) -> info.toldBy(episode) to episode }.filter { (info, episode) -> PodcastSignals.isAbout(term, episode.title, info.show.title) }
                about.forEachIndexed { rank, (info, episode) ->
                    // The same word in a kind of show the listener never plays is more likely another subject.
                    val kind = if (info.genres.any { it in listenerGenres }) 1.0 else OTHER_KIND
                    val score = rankScore(rank) * WEIGHT_TOPIC * kind
                    offer(info, score * 0.6, PodcastSource.TOPIC, term)
                    offerEpisode(info, episode, score, PodcastSource.TOPIC, term)
                }
            }
            for ((term, call) in aiCalls) {
                call.await().orEmpty().map { (info, episode) -> info.toldBy(episode) to episode }.forEachIndexed { rank, (info, episode) ->
                    val score = rankScore(rank) * WEIGHT_AI
                    offer(info, score * 0.6, PodcastSource.AI, term)
                    offerEpisode(info, episode, score, PodcastSource.AI, term)
                }
            }
            for ((name, call) in exploreCalls) {
                call.await().orEmpty()
                    .filter { PodcastTaste.languageOf(it).let { l -> l == null || l in languages } }
                    .forEachIndexed { rank, info -> offer(info, rankScore(rank) * WEIGHT_EXPLORE * PodcastTaste.liveliness(info, now), PodcastSource.EXPLORE, name) }
            }

            // An unclear name is settled by the show's own episodes; what stays unclear is left out.
            val unclear = shows.values.filter { it.suggestion.show.feedUrl in untold }.sortedByDescending { it.score }.map { it.suggestion.show }
            val settled = languagesFromFeeds(unclear.take(MAX_UNCLEAR))
            val out = untold.filter { settled[it] !in languages }.toSet()
            shows.keys.removeAll(out)
            episodes.removeAll { it.suggestion.show.feedUrl in out }

            // The newest episode of the strongest shows, so a show suggested by kind alone has an episode to try too.
            val strongest = shows.values.sortedByDescending { it.score }.take(EPISODE_SHOWS)
            newestEpisodes(strongest.map { it.suggestion.show to it.suggestion.becauseOf }, now, TRY_WITHIN_DAYS).forEach { e ->
                val from = shows[e.show.feedUrl] ?: return@forEach
                offerEpisode(PodcastInfo(e.show, language = settled[e.show.feedUrl]).toldBy(e.episode), e.episode, from.score * 0.8, from.source, e.becauseOf)
            }
            val pool =
                PodcastPool(
                    shows = shows.values.sortedByDescending { it.score }.take(MAX_POOL_SHOWS),
                    episodes = episodes.distinctBy { it.suggestion.episode.id }.sortedByDescending { it.score }.take(MAX_POOL_EPISODES),
                )
            Logger.i(
                TAG,
                "Pool: ${seeds.size} seeds, ${likeCandidates.size} like, ${topicTerms.size} topics, ${aiTerms.size} ai, " +
                    "${exploreGenres.size} explore -> ${pool.shows.size} shows, ${pool.episodes.size} episodes",
            )
            pool
        }

    private fun languageOf(
        show: OpenPodcastShow,
        episodeTitles: List<String>,
    ): SpokenLanguage? = SpokenLanguage.of(listOf(show.title, show.author) + episodeTitles)

    /** This show with its language read from [episode]'s title too. */
    private fun PodcastInfo.toldBy(episode: OpenPodcastEpisode): PodcastInfo = if (language != null) this else copy(language = languageOf(show, listOf(episode.title)))

    /** The languages of [shows] told by the titles of their episodes, by feed address. */
    private suspend fun languagesFromFeeds(shows: List<OpenPodcastShow>): Map<String, SpokenLanguage> =
        coroutineScope {
            val gate = Semaphore(4)
            shows
                .map { show ->
                    async {
                        gate.withPermit {
                            val feed = attempt("language ${show.title}") { withTimeoutOrNull(FEED_TIMEOUT_MS) { OpenPodcastDirectory.feed(show.feedUrl, show, maxAgeMs = FEED_MAX_AGE_MS) } }
                            feed?.let { languageOf(show, it.episodes.take(20).map { e -> e.title }) }?.let { show.feedUrl to it }
                        }
                    }
                }.awaitAll()
                .filterNotNull()
                .toMap()
        }

    /** 1 for the first result of a search or chart, falling off with rank. */
    private fun rankScore(rank: Int): Double = 1.0 / (1.0 + rank * 0.12)

    /** A seed's catalogue entry, kept for a week so a gathering does not spend calls on it. */
    private suspend fun seedInfo(
        show: OpenPodcastShow,
        gate: Semaphore,
        now: Long,
    ): PodcastInfo? {
        val cached = readSeedCache()[show.feedUrl]
        if (cached != null && now - cached.at < 7 * DAY) return cached.info
        val info = gate.withPermit { attempt("seed ${show.title}") { OpenPodcastDirectory.appleInfo(show) } } ?: return cached?.info
        seedCacheLock.withLock {
            val next = readSeedCache() + (show.feedUrl to SeedEntry(info, now))
            val kept = next.entries.sortedByDescending { it.value.at }.take(MAX_SEED_CACHE).associate { it.key to it.value }
            dataStoreManager.putString(SEED_KEY, json.encodeToString(SEED_MAP, kept))
        }
        return info
    }

    private suspend fun readSeedCache(): Map<String, SeedEntry> =
        dataStoreManager.getString(SEED_KEY).first()?.let { runCatching { json.decodeFromString(SEED_MAP, it) }.getOrNull() } ?: emptyMap()

    /** Today's AI searches: asked once a day (and again after "new picks"), kept in DataStore. */
    private suspend fun aiSearches(
        seeds: List<PodcastSeed>,
        plays: List<PodcastPlay>,
        now: Long,
        refreshCount: Int,
    ): List<String> {
        val day = now / DAY
        val stored = dataStoreManager.getString(AI_KEY).first()?.let { runCatching { json.decodeFromString(AiTerms.serializer(), it) }.getOrNull() }
        if (stored != null && stored.day == day && stored.refresh == refreshCount) return stored.terms.take(AI_TERMS)
        val terms = ai.searches(seeds.map { it.info }, plays.map { it.episodeTitle }.distinct(), languages = PodcastTaste.languages(seeds))
        if (terms.isNotEmpty()) dataStoreManager.putString(AI_KEY, json.encodeToString(AiTerms.serializer(), AiTerms(day, refreshCount, terms)))
        return terms.take(AI_TERMS)
    }

    /** "New picks" pressed: each press gathers with other draws. */
    private suspend fun nextRefresh(): Int {
        val n = (dataStoreManager.getString(REFRESH_KEY).first()?.toIntOrNull() ?: 0) + 1
        dataStoreManager.putString(REFRESH_KEY, n.toString())
        return n
    }

    private suspend fun readPool(): PodcastPool? =
        dataStoreManager.getString(POOL_KEY).first()?.let { runCatching { json.decodeFromString(PodcastPool.serializer(), it) }.getOrNull() }

    private suspend fun readSeen(now: Long): Map<String, PodcastImpression> =
        dataStoreManager
            .getString(SEEN_KEY)
            .first()
            ?.let { runCatching { json.decodeFromString(SEEN_MAP, it) }.getOrNull() }
            ?.filterValues { now - it.lastShown < 30 * DAY }
            ?: emptyMap()

    /** Counts this open's rows as shown once more. */
    private suspend fun remember(
        seen: Map<String, PodcastImpression>,
        keys: List<String>,
        now: Long,
    ) {
        val next = HashMap(seen)
        for (key in keys) next[key] = PodcastImpression((next[key]?.count ?: 0) + 1, now)
        val kept = next.entries.sortedByDescending { it.value.lastShown }.take(MAX_SEEN).associate { it.key to it.value }
        dataStoreManager.putString(SEEN_KEY, json.encodeToString(SEEN_MAP, kept))
    }

    /** Each show's newest [perShow] episodes no older than [withinDays], in the order of [shows]. */
    private suspend fun newestEpisodes(
        shows: List<Pair<OpenPodcastShow, String>>,
        now: Long,
        withinDays: Long,
        perShow: Int = 1,
    ): List<EpisodeSuggestion> =
        coroutineScope {
            val gate = Semaphore(4)
            shows
                .map { (show, because) ->
                    async {
                        gate.withPermit {
                            val feed = attempt("feed ${show.title}") { withTimeoutOrNull(FEED_TIMEOUT_MS) { OpenPodcastDirectory.feed(show.feedUrl, show, maxAgeMs = FEED_MAX_AGE_MS) } } ?: return@withPermit emptyList()
                            feed.episodes
                                .take(perShow)
                                .filter { now - (it.pubDateMillis ?: 0L) <= withinDays * DAY }
                                .map { EpisodeSuggestion(show.copy(imageUrl = show.imageUrl ?: feed.show.imageUrl), it.copy(description = null), because) }
                        }
                    }
                }.awaitAll()
                .flatten()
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

    @Serializable
    private data class SeedEntry(
        val info: PodcastInfo,
        val at: Long,
    )

    @Serializable
    private data class AiTerms(
        val day: Long,
        val refresh: Int,
        val terms: List<String>,
    )

    private companion object {
        const val TAG = "PodcastRec"
        const val POOL_KEY = "podcast_for_you_pool"
        const val SEEN_KEY = "podcast_seen"
        const val SEED_KEY = "podcast_seed_info"
        const val AI_KEY = "podcast_ai_searches"
        const val REFRESH_KEY = "podcast_refresh_count"
        const val DAY = 86_400_000L
        const val MAX_SEEDS = 6
        const val LIKE_TERMS = 4
        const val LIKE_CHARTS = 3
        const val TOPIC_TERMS = 4
        const val AI_TERMS = 5
        const val EXPLORE_COUNT = 2
        // Topics are fewer now that they have to recur, so more shows bring an episode of their own.
        const val EPISODE_SHOWS = 16
        const val MAX_UNCLEAR = 20
        const val POOL_VERSION = "3"

        /** Shows asked about for "Popular with listeners of"; some lead to too little. */
        const val AUDIENCE_SHOWS = 6
        const val OTHER_KIND = 0.4

        /** Whose chart stands for Arabic shows: the largest Arabic one Apple keeps. */
        const val ARABIC_CHART = "sa"
        const val MAX_POOL_SHOWS = 120
        const val MAX_POOL_EPISODES = 80
        const val MAX_SEEN = 600
        const val MAX_SEED_CACHE = 40
        const val NEW_PER_SHOW = 5
        const val FEED_MAX_AGE_MS = 30 * 60_000L
        const val NEW_WITHIN_DAYS = 30L
        const val TRY_WITHIN_DAYS = 90L
        const val FEED_TIMEOUT_MS = 20_000L
        const val WEIGHT_AUDIENCE = 1.4
        const val WEIGHT_LIKE = 1.0
        const val WEIGHT_TOPIC = 1.1
        const val WEIGHT_AI = 1.0
        const val WEIGHT_EXPLORE = 0.45
        val SEEN_MAP = MapSerializer(String.serializer(), PodcastImpression.serializer())
        val AUDIENCES = JsonFile("podcast_audiences.json", MapSerializer(String.serializer(), ShowAudience.serializer()))
        val SEED_MAP = MapSerializer(String.serializer(), SeedEntry.serializer())

        // Apple's genres with their ids, for EXPLORE.
        val EXPLORE_GENRES =
            listOf(
                "History" to "1487",
                "Science" to "1533",
                "Philosophy" to "1443",
                "Books" to "1482",
                "Documentary" to "1543",
                "Fiction" to "1483",
                "Comedy" to "1303",
                "Technology" to "1318",
                "Business" to "1321",
                "Self-Improvement" to "1500",
                "Mental Health" to "1517",
                "Society & Culture" to "1324",
                "Arts" to "1301",
                "Music" to "1310",
                "Places & Travel" to "1320",
                "True Crime" to "1488",
                "Film History" to "1564",
                "Sports" to "1545",
                "Relationships" to "1544",
                "Politics" to "1527",
            )
    }
}
