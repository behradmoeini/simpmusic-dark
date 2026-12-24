package com.maxrave.simpmusic.podcast

import kotlinx.serialization.Serializable

/*
 * Which shows to suggest to a listener, worked out from the shows they follow and play.
 *
 * Nothing here talks to the network: PodcastRecommender gathers the seeds and the candidates
 * (Apple's podcast catalogue: genres, last episode date, episode count) and this file ranks them.
 * A candidate is close to a seed when they share genres and are in the same language; a show that
 * has stopped publishing, or barely started, is ranked far down.
 */

/** A show with what Apple's catalogue says about it. */
@Serializable
data class PodcastInfo(
    val show: OpenPodcastShow,
    /** Apple's genre names, without the catch-all "Podcasts". */
    val genres: List<String> = emptyList(),
    val latestEpisodeMillis: Long? = null,
    val episodeCount: Int = 0,
    /** The language, when more than the show's own name was looked at to tell it. */
    val language: SpokenLanguage? = null,
    /** Apple's numeric ids of [genres], in the same order, and of the show itself. */
    val genreIds: List<String> = emptyList(),
    val appleId: String = "",
)

/** A show the listener follows or plays, and how much it counts. */
data class PodcastSeed(
    val info: PodcastInfo,
    val weight: Double = 1.0,
)

@Serializable
data class PodcastSuggestion(
    val show: OpenPodcastShow,
    /** What led here: the listener's show it is closest to, a topic or search, or a genre explored. */
    val becauseOf: String,
    val genres: List<String> = emptyList(),
    val source: PodcastSource = PodcastSource.LIKE,
)

object PodcastTaste {
    private const val DAY = 86_400_000L
    private const val MIN_LANGUAGE_SHARE = 0.2

    /** The language of a show; null when its name does not tell. */
    fun languageOf(info: PodcastInfo): SpokenLanguage? = info.language ?: SpokenLanguage.of(info.show.title, info.show.author)

    /**
     * The languages the listener listens in: those that make up at least [MIN_LANGUAGE_SHARE] of what
     * they follow and play, so one stray episode does not open the page to a whole language.
     */
    fun languages(seeds: List<PodcastSeed>): Set<SpokenLanguage> {
        val weight = HashMap<SpokenLanguage, Double>()
        for (seed in seeds) languageOf(seed.info)?.let { weight[it] = (weight[it] ?: 0.0) + seed.weight }
        val total = weight.values.sum()
        return weight.filterValues { it >= total * MIN_LANGUAGE_SHARE }.keys
    }

    /** What to type into a catalogue search to find Persian shows of [genre]. */
    fun persianTerms(genre: String): List<String> = PERSIAN_TERMS[genre].orEmpty()

    /**
     * [candidates] best first, each with the seed it is closest to. Shows the listener already has
     * ([seeds], [known] feeds) are left out, a show listed twice is kept once, and no more than
     * [perSeed] suggestions lean on the same seed, so one show does not decide the whole list.
     */
    fun rank(
        seeds: List<PodcastSeed>,
        candidates: List<PodcastInfo>,
        known: Set<String>,
        now: Long,
        limit: Int = 24,
        perSeed: Int = 8,
    ): List<PodcastSuggestion> {
        if (seeds.isEmpty()) return emptyList()
        val skipFeeds = known + seeds.map { it.info.show.feedUrl }
        val skipTitles = seeds.map { titleKey(it.info.show) }.toSet()
        val scored =
            candidates
                .asSequence()
                .filter { it.show.feedUrl !in skipFeeds && titleKey(it.show) !in skipTitles }
                .distinctBy { it.show.feedUrl }
                .distinctBy { titleKey(it.show) }
                .mapNotNull { candidate ->
                    var total = 0.0
                    var best: PodcastSeed? = null
                    var bestScore = 0.0
                    for (seed in seeds) {
                        val s = closeness(seed.info, candidate) * seed.weight
                        total += s
                        if (s > bestScore) {
                            bestScore = s
                            best = seed
                        }
                    }
                    val seed = best ?: return@mapNotNull null
                    Triple(candidate, seed, total * liveliness(candidate, now))
                }.filter { it.third > 0.0 }
                .sortedByDescending { it.third }
                .toList()
        val taken = HashMap<String, Int>()
        val out = ArrayList<PodcastSuggestion>()
        for ((candidate, seed, _) in scored) {
            val key = seed.info.show.feedUrl
            if ((taken[key] ?: 0) >= perSeed) continue
            taken[key] = (taken[key] ?: 0) + 1
            out += PodcastSuggestion(candidate.show, seed.info.show.title, candidate.genres)
            if (out.size >= limit) break
        }
        return out
    }

    /** 0..1: the share of genres two shows have in common, a tenth of it across languages. */
    internal fun closeness(
        seed: PodcastInfo,
        candidate: PodcastInfo,
    ): Double {
        val a = seed.genres.toSet()
        val b = candidate.genres.toSet()
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val shared = a.intersect(b).size.toDouble() / a.union(b).size
        return if (languageOf(seed) == languageOf(candidate)) shared else shared * 0.1
    }

    /** 1 for a show that publishes; less for one silent for months or with only a few episodes. */
    internal fun liveliness(
        candidate: PodcastInfo,
        now: Long,
    ): Double {
        val latest = candidate.latestEpisodeMillis
        val fresh =
            when {
                latest == null -> 0.5
                now - latest <= 120 * DAY -> 1.0
                now - latest <= 365 * DAY -> 0.5
                else -> 0.2
            }
        val grown = if (candidate.episodeCount >= 5) 1.0 else 0.3
        return fresh * grown
    }

    private fun titleKey(show: OpenPodcastShow): String = show.title.lowercase().filter { it.isLetterOrDigit() }

    // Apple's genre names -> the words Persian shows of that kind carry in their own names.
    private val PERSIAN_TERMS =
        mapOf(
            "Arts" to listOf("هنر"),
            "Books" to listOf("کتاب"),
            "Business" to listOf("کسب و کار", "اقتصاد"),
            "Careers" to listOf("شغل"),
            "Comedy" to listOf("طنز", "کمدی"),
            "Daily News" to listOf("خبر"),
            "Documentary" to listOf("مستند", "روایت"),
            "Education" to listOf("آموزش"),
            "Entrepreneurship" to listOf("کارآفرینی", "استارتاپ"),
            "Fiction" to listOf("داستان"),
            "Film History" to listOf("سینما"),
            "Film Reviews" to listOf("فیلم"),
            "Health & Fitness" to listOf("سلامت"),
            "History" to listOf("تاریخ"),
            "Investing" to listOf("سرمایه گذاری", "بورس"),
            "Kids & Family" to listOf("کودک"),
            "Language Learning" to listOf("زبان"),
            "Leisure" to listOf("سرگرمی"),
            "Management" to listOf("مدیریت"),
            "Marketing" to listOf("بازاریابی"),
            "Mental Health" to listOf("روانشناسی"),
            "Music" to listOf("موسیقی"),
            "Music Commentary" to listOf("موسیقی"),
            "Music History" to listOf("موسیقی"),
            "News" to listOf("خبر", "تحلیل"),
            "Performing Arts" to listOf("تئاتر"),
            "Personal Journals" to listOf("روایت", "زندگی"),
            "Philosophy" to listOf("فلسفه"),
            "Places & Travel" to listOf("سفر"),
            "Politics" to listOf("سیاست"),
            "Relationships" to listOf("رابطه"),
            "Religion & Spirituality" to listOf("معنویت"),
            "Science" to listOf("علم"),
            "Self-Improvement" to listOf("توسعه فردی", "موفقیت"),
            "Social Sciences" to listOf("جامعه شناسی"),
            "Society & Culture" to listOf("فرهنگ", "جامعه"),
            "Sports" to listOf("ورزش", "فوتبال"),
            "Stories for Kids" to listOf("قصه"),
            "TV & Film" to listOf("فیلم", "سینما"),
            "Technology" to listOf("تکنولوژی", "فناوری"),
            "True Crime" to listOf("جنایی"),
        )
}
