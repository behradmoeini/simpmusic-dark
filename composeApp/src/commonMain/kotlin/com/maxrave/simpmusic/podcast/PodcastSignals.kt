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
 * The pool (PodcastRecommender) is gathered once a day from five sources. Every open then draws
 * from it again: strong candidates stay likely, but nothing is fixed, and whatever was shown and
 * left alone sinks a little more each time, so the page keeps moving even when the listener's
 * shows do not.
 */

/** Where a suggestion came from. The page names it under the card. */
@Serializable
enum class PodcastSource {
    /** The people who listen to a show of the listener's listen to it too. */
    AUDIENCE,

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

    // Words that say nothing about a topic: grammar, time, and the words every episode title carries.
    private val STOP =
        """
        و در به از که این با را برای یک تا هم آن است های ها می بر اما یا چه چرا چگونه چطور کی کجا هر همه ما من تو
        او شما آنها بود شد شده کرد کردن کنیم کنید دارد داریم نیست باید بدون بین روی زیر پیش پس اگر ولی خود خودم
        دیگر چند بعد قبل بعدی قبلی حالا الان امروز دیروز فردا امسال پارسال همیشه هنوز هیچ هیچوقت وقتی زمانی
        سال سالها ماه هفته روز روزها شب ساعت دقیقه لحظه بار دوباره باز همین همان همون اون اینجا آنجا جایی جا
        داشتن بودن شدن گفتن رفتن آمدن دادن گرفتن دیدن دانستن خواستن توانستن ساختن یافتن داشت دارند دارم داری
        بودند بودم هست هستند هستم هستیم هستید باشد باشه باشیم نباشد شود میشود شوند شدند شدیم کند کنند کنم کنی
        کردند کردم کردیم گفت گوید گفته رفت آمد داد دهد گرفت توان تواند خواهد یعنی یعنی خیلی بسیار کمی بیشتر
        کمتر بهتر بدتر بهترین بزرگ بزرگترین کوچک خوب چیز چیزی چیزها کسی کسانی یکی دیگری دیگه طور طوری مثل مانند
        درباره دربارهی مورد علیه ضد طرف میان کنار درون داخل خارج بالا پایین جلو عقب همراه توسط سوی غیر نیز فقط
        البته شاید حتی چون زیرا بلکه سپس آیا نه بله هایی هایش هاش مان تان شان ایم اند ای اش ام
        خودت خودش خودمان خودشان همدیگر یکدیگر
        قسمت اپیزود پادکست فصل بخش شماره جلسه ویژه برنامه گفتگو گفت‌وگو گفت گو مهمان معرفی مقدمه نسخه کامل صوتی
        منتخب خلاصه ادامه پایان آخر آخرین اولین اول دوم سوم چهارم پنجم ششم هفتم هشتم نهم دهم یازدهم دوازدهم
        نهایی جدید تازه رادیو دکتر استاد آقای خانم روایت داستان ماجرا نگاه نگاهی دیگران
        یک دو سه چهار پنج شش هفت هشت نه ده بیست سی چهل پنجاه شصت هفتاد هشتاد نود صد دویست هزار

        the and for with from that this what why how who when your you are was were our out about into not but all
        can will its has have had his her they them their more most than then there here where which while after
        before again still just only also even ever never always today tomorrow yesterday now one two three four
        five six seven eight nine ten first second third last next year years day days week month time times part
        episode episodes podcast season show ep feat featuring live special bonus interview trailer new vs best
        really very much many some any other another thing things way ways get got make made does did doing being
        been would could should may might let lets over under off per via your yours mine she him we us dr mr
        introduction intro conversation talk talks story stories big good great
        """.replace('\u200C', ' ').split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()

    /**
     * What the listener's plays are about, strongest first. Only what comes back counts: a word met in
     * one title says nothing about taste. So a two-word phrase needs two episodes, and a single word,
     * which is vaguer, two shows or three episodes. A play counts for less the older it is (half after
     * [halfLifeDays]); the words of the shows' own names are left out, since searching them only finds
     * the same shows again. A listener whose titles share nothing gets no topics, and the page fills
     * from the other sources.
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
        val episodes = HashMap<String, MutableSet<String>>()
        for (play in plays) {
            val ageDays = ((now - play.at).coerceAtLeast(0) / DAY).toDouble()
            val w = 0.5.pow(ageDays / halfLifeDays)
            val terms = LinkedHashSet<String>()
            for (run in runs(play.episodeTitle)) {
                // Words that really stand side by side, so "انقلاب مشروطه" is one idea, while the two
                // ends of "بازی و تاج" do not become a phrase nobody wrote.
                for (i in run.indices) {
                    if (run[i] in showWords) continue
                    terms += run[i]
                    if (i + 1 < run.size && run[i + 1] !in showWords) terms += run[i] + " " + run[i + 1]
                }
            }
            for (term in terms) {
                weight[term] = (weight[term] ?: 0.0) + w * (if (' ' in term) 1.5 else 1.0)
                shows.getOrPut(term) { HashSet() } += play.show.feedUrl
                episodes.getOrPut(term) { HashSet() } += play.episodeId
            }
        }

        fun heard(term: String) = episodes[term]?.size ?: 0

        fun spread(term: String) = shows[term]?.size ?: 0
        val phrases = weight.keys.filter { ' ' in it && heard(it) >= 2 }
        return weight.entries
            .filter { (term, _) ->
                if (' ' in term) {
                    heard(term) >= 2
                } else {
                    // A word that only ever comes inside a phrase is already covered by the phrase.
                    (spread(term) >= 2 || heard(term) >= 3) && phrases.none { term in it.split(' ') && heard(it) == heard(term) }
                }
            }.map { (term, w) ->
                // Heard in one show only: half, so one show's running theme does not fill the list.
                term to w * (if (spread(term) > 1) 1.0 else 0.5)
            }.sortedByDescending { it.second }
            .take(limit)
    }

    /** Whether every word of [term] is in [texts]: Apple also answers with episodes that only mention it in their notes. */
    fun isAbout(
        term: String,
        vararg texts: String,
    ): Boolean {
        val have = texts.flatMap { text -> letters(text) }.toSet()
        return letters(term).all { it in have }
    }

    /** The letters-only words of [text], Arabic ي/ك folded to Persian, three letters or more. */
    internal fun words(text: String): List<String> = letters(text).filter(::matters)

    private fun matters(word: String) = word.length >= 3 && word !in STOP

    private fun letters(text: String): List<String> = fold(text).split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }

    /** The words that matter in [text], in groups that stand next to each other: grammar, numbers and punctuation part them. */
    private fun runs(text: String): List<List<String>> {
        val out = ArrayList<List<String>>()
        for (piece in fold(text).split(Regex("[^\\p{L}\\s]+"))) {
            var run = ArrayList<String>()
            for (word in piece.split(Regex("\\s+"))) {
                if (matters(word)) {
                    run += word
                } else if (run.isNotEmpty()) {
                    out += run
                    run = ArrayList()
                }
            }
            if (run.isNotEmpty()) out += run
        }
        return out
    }

    private fun fold(text: String): String =
        text
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .replace('\u200C', ' ')
            .lowercase()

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
