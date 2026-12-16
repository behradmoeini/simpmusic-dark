package com.maxrave.simpmusic.podcast

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/*
 * The parts of "For you" that need no network: what the listener's plays are about, what they
 * have already been shown, and how one open of the page picks from the day's pool.
 *
 * The pool (PodcastRecommender) is gathered once a day from four sources. Every open then draws
 * from it again: strong candidates stay likely, but nothing is fixed, and whatever was shown and
 * left alone sinks a little more each time, so the page keeps moving even when the listener's
 * shows do not.
 */

/** Where a suggestion came from. The page names it under the card. */
@Serializable
enum class PodcastSource {
    /** Same genres and language as a show the listener follows or plays. */
    LIKE,

    /** Its episodes are about words that recur in what the listener has played. */
    TOPIC,

    /** A search the AI provider in Settings proposed from the listener's shows. */
    AI,

    /** A genre the listener has not been listening to: room to find something new. */
    EXPLORE,
}

/** A show in the day's pool, with how strongly each source put it forward. */
@Serializable
data class PoolShow(
    val suggestion: PodcastSuggestion,
    val score: Double,
    val source: PodcastSource,
    val latestEpisodeMillis: Long? = null,
)

/** An episode in the day's pool. */
@Serializable
data class PoolEpisode(
    val suggestion: EpisodeSuggestion,
    val score: Double,
    val source: PodcastSource,
)

/** How often a show or episode has been on the page, and when last. */
@Serializable
data class PodcastImpression(
    val count: Int = 0,
    val lastShown: Long = 0,
)

object PodcastSignals {
    private const val DAY = 86_400_000L

    // Words that say nothing about a topic: grammar, and the words every episode title carries.
    private val STOP =
        setOf(
            // Persian
            "و", "در", "به", "از", "که", "این", "با", "را", "برای", "یک", "تا", "هم", "آن", "است", "های", "ها",
            "می", "بر", "اما", "یا", "چه", "چرا", "چگونه", "چطور", "کی", "کجا", "هر", "همه", "ما", "من", "تو",
            "او", "شما", "آنها", "بود", "شد", "شده", "کرد", "کردن", "کنیم", "کنید", "دارد", "داریم", "نیست",
            "باید", "بدون", "بین", "روی", "زیر", "پیش", "پس", "اگر", "ولی", "خود", "خودم", "دیگر", "چند",
            "قسمت", "اپیزود", "پادکست", "فصل", "بخش", "شماره", "جلسه", "ویژه", "برنامه", "گفتگو", "گفت‌وگو",
            "مهمان", "اول", "دوم", "سوم", "چهارم", "پنجم", "نهایی", "جدید",
            // English
            "the", "and", "for", "with", "from", "that", "this", "what", "why", "how", "who", "when", "your",
            "you", "are", "was", "were", "our", "out", "about", "into", "not", "but", "all", "can", "will",
            "its", "has", "have", "had", "his", "her", "they", "them", "their", "more", "most", "than",
            "episode", "episodes", "part", "podcast", "season", "show", "ep", "feat", "featuring", "live",
            "special", "bonus", "interview", "trailer", "new", "vs",
        )

    /**
     * Words and two-word phrases the listener's plays are about, strongest first. A play counts
     * for less the older it is (half after [halfLifeDays]); a word counts once per play; the words
     * of the shows' own names are left out, since searching them only finds the same shows again;
     * a word that only ever came from one show counts for less than one heard across shows.
     */
    fun topics(
        plays: List<PodcastPlay>,
        now: Long,
        halfLifeDays: Double = 21.0,
        limit: Int = 16,
    ): List<Pair<String, Double>> {
        if (plays.isEmpty()) return emptyList()
        val showWords = plays.flatMap { words(it.show.title) + words(it.show.author) }.toSet()
        val weight = HashMap<String, Double>()
        val shows = HashMap<String, MutableSet<String>>()
        for (play in plays) {
            val ageDays = ((now - play.at).coerceAtLeast(0) / DAY).toDouble()
            val w = 0.5.pow(ageDays / halfLifeDays)
            val tokens = words(play.episodeTitle).filter { it !in showWords }
            val terms = LinkedHashSet<String>()
            terms += tokens
            // Neighbouring words, so "انقلاب مشروطه" is searched as one idea and not as two.
            for (i in 0 until tokens.size - 1) terms += tokens[i] + " " + tokens[i + 1]
            for (term in terms) {
                val bonus = if (' ' in term) 1.5 else 1.0
                weight[term] = (weight[term] ?: 0.0) + w * bonus
                shows.getOrPut(term) { HashSet() } += play.show.feedUrl
            }
        }
        return weight.entries
            .map { (term, w) ->
                // Heard in one show only: half, so one show's running theme does not fill the list.
                val spread = if ((shows[term]?.size ?: 0) > 1) 1.0 else 0.5
                // A two-word phrase met once is noise; a single word met once is still a hint.
                term to w * spread
            }.filter { (term, w) -> w > 0.0 && (' ' !in term || (weight[term] ?: 0.0) >= 1.4) }
            .sortedByDescending { it.second }
            .take(limit)
    }

    /** The letters-only words of [text], Arabic ي/ك folded to Persian, three letters or more. */
    internal fun words(text: String): List<String> =
        text
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .replace('‌', ' ')
            .lowercase()
            .split(Regex("[^\\p{L}]+"))
            .filter { it.length >= 3 && it !in STOP }

    /**
     * [count] of [items] drawn with no repeat, weight-proportional: each item's chance follows
     * `weight^(1/temperature)`. Uses the Gumbel trick, so one pass over the list does it.
     */
    fun <T> drawWeighted(
        items: List<Pair<T, Double>>,
        count: Int,
        random: Random,
        temperature: Double = 1.0,
    ): List<T> =
        items
            .filter { it.second > 0.0 }
            .map { (item, w) -> item to ln(w) / temperature + gumbel(random) }
            .sortedByDescending { it.second }
            .take(count)
            .map { it.first }

    private fun gumbel(random: Random): Double {
        val u = random.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
        return -ln(-ln(u))
    }

    /**
     * What has already been shown costs a candidate: each showing that is still recent halves
     * some of its chance (×0.6 per showing, the showings fading with a 10-day half-life). Never
     * zero, so a good show that was skipped once can still come back.
     */
    fun seenPenalty(
        impression: PodcastImpression?,
        now: Long,
    ): Double {
        if (impression == null || impression.count <= 0) return 1.0
        val ageDays = ((now - impression.lastShown).coerceAtLeast(0) / DAY).toDouble()
        val effective = impression.count * 0.5.pow(ageDays / 10.0)
        return 0.6.pow(effective).coerceAtLeast(0.05)
    }

    /**
     * One open's shows: drawn from [pool] by score, after the seen penalty, with no source taking
     * more than [maxShare] of the list and no reason ([PodcastSuggestion.becauseOf]) more than
     * [perReason] times, so the list mixes sources and does not lean on one show.
     */
    fun pickShows(
        pool: List<PoolShow>,
        seen: Map<String, PodcastImpression>,
        now: Long,
        random: Random,
        count: Int = 20,
        maxShare: Double = 0.5,
        perReason: Int = 4,
        temperature: Double = 0.8,
    ): List<PodcastSuggestion> {
        val weighted = pool.map { it to it.score * seenPenalty(seen[it.suggestion.show.feedUrl], now) }
        val order = drawWeighted(weighted, weighted.size, random, temperature)
        val sources = order.map { it.source }.toSet()
        // With one source there is nothing to balance against.
        val sourceCap = if (sources.size <= 1) count else (count * maxShare).toInt().coerceAtLeast(1)
        val perSource = HashMap<PodcastSource, Int>()
        val perBecause = HashMap<String, Int>()
        val out = ArrayList<PodcastSuggestion>()
        val skipped = ArrayList<PoolShow>()
        for (item in order) {
            if (out.size >= count) break
            val s = perSource[item.source] ?: 0
            val b = perBecause[item.suggestion.becauseOf] ?: 0
            if (s >= sourceCap || b >= perReason) {
                skipped += item
                continue
            }
            perSource[item.source] = s + 1
            perBecause[item.suggestion.becauseOf] = b + 1
            out += item.suggestion
        }
        // A thin pool still fills the row with what the caps held back.
        for (item in skipped) {
            if (out.size >= count) break
            out += item.suggestion
        }
        return out
    }

    /** One open's episodes: drawn like the shows, at most [perShow] from one show, none already played. */
    fun pickEpisodes(
        pool: List<PoolEpisode>,
        seen: Map<String, PodcastImpression>,
        played: Set<String>,
        now: Long,
        random: Random,
        count: Int = 10,
        perShow: Int = 2,
        temperature: Double = 0.8,
    ): List<EpisodeSuggestion> {
        val weighted =
            pool
                .filter { it.suggestion.episode.id !in played }
                .map { it to it.score * seenPenalty(seen[it.suggestion.episode.id], now) * freshness(it.suggestion.episode.pubDateMillis, now) }
        val order = drawWeighted(weighted, weighted.size, random, temperature)
        val taken = HashMap<String, Int>()
        val out = ArrayList<EpisodeSuggestion>()
        for (item in order) {
            if (out.size >= count) break
            val key = item.suggestion.show.feedUrl
            if ((taken[key] ?: 0) >= perShow) continue
            taken[key] = (taken[key] ?: 0) + 1
            out += item.suggestion
        }
        return out
    }

    /** Newer episodes lean ahead: 1 this week, about half at two months, a floor of 0.25 for the old. */
    internal fun freshness(
        pubDate: Long?,
        now: Long,
    ): Double {
        pubDate ?: return 0.5
        val ageDays = ((now - pubDate).coerceAtLeast(0) / DAY).toDouble()
        return (exp(-ageDays / 90.0)).coerceAtLeast(0.25)
    }
}
