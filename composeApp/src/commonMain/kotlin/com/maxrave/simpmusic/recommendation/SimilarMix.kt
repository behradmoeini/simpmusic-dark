package com.maxrave.simpmusic.recommendation

import com.maxrave.domain.utils.trackVersionTags

/**
 * Pure parts of "Like what you play" (I/O is in engine/RecommendationEngine). Seeds, candidate ranking,
 * diversity and interleaving are shared with [DiscoverMix]; this adds what is specific to a
 * catalogue that only knows names: name keys, and choosing the YouTube result for a named song.
 */
object SimilarMix {
    /** Score multiplier for a related artist the listener already plays: allowed, but behind new ones. */
    const val KNOWN_ARTIST_PENALTY = 0.5

    /** Comparison key of a name: lower case, letters and digits only, Arabic ي/ك folded to Persian. */
    fun key(text: String): String =
        text
            .lowercase()
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .filter { it.isLetterOrDigit() }

    fun trackKey(
        artist: String,
        title: String,
    ): String = key(artist) + "|" + key(stripVersion(title))

    private val BRACKETS = Regex("\\s*[(\\[][^)\\]]*[)\\]]")

    /** Spotify writes the edition after a dash: "Song - 2011 Remaster", "Song - Live at Wembley". */
    private val DASH_EDITION =
        Regex("(?i)\\s+[-–]\\s+[^-–]*\\b(remaster(ed)?|live|version|edit|mix|remix|mono|stereo|single|acoustic|instrumental|from|bonus|demo|sped up|slowed)\\b.*$")
    private val GUEST = Regex("(?i)\\s+(feat\\.?|ft\\.?|featuring)\\s.*$")

    /** "Song (feat. X) [Remastered]" → "Song": the same recording is listed under many suffixes. */
    fun stripVersion(title: String): String =
        title
            .replace(BRACKETS, "")
            .replace(DASH_EDITION, "")
            .replace(GUEST, "")
            .trim()
            .ifEmpty { title }

    /** Plays per artist name (the first credited artist), most played first. */
    fun artistPlays(songs: List<Pair<String, Int>>): List<ArtistPlays> =
        songs
            .filter { it.first.isNotBlank() }
            .groupBy({ it.first.trim() }, { it.second })
            .map { (name, plays) -> ArtistPlays(name, plays.sum()) }
            .sortedByDescending { it.plays }

    /** Known artists stay in the ranking at a discount, seed artists themselves are dropped. */
    fun discountKnown(
        candidates: List<Candidate>,
        knownArtistKeys: Set<String>,
        seedKeys: Set<String>,
    ): List<Candidate> =
        candidates
            .filter { key(it.name) !in seedKeys }
            .map { if (key(it.name) in knownArtistKeys) it.copy(score = it.score * KNOWN_ARTIST_PENALTY) else it }
            .sortedByDescending { it.score }

    /**
     * What a named song is remembered under. Unlike [trackKey] the recording is part of it: the live
     * take and the studio take of one song are two answers.
     */
    fun matchKey(
        artist: String,
        title: String,
    ): String = trackKey(artist, title) + versionTags(title).sorted().joinToString("") { "+$it" }

    /**
     * Index of the search result that is the named (artist, title), or -1 when none is. Names written
     * in two scripts still agree ([skeleton]); with no agreement at all nothing is returned, because
     * the first result of a search that found nothing is some other song.
     */
    fun bestMatch(
        artist: String,
        title: String,
        results: List<Pair<String, String>>,
    ): Int = confidentMatch(listOf(artist), title, null, results.map { (resultTitle, resultArtists) -> NamedResult(resultTitle, resultArtists, null) })

    private val PERSIAN_VERSIONS =
        listOf(
            Regex("ریمیکس") to "remix",
            Regex("کاور") to "cover",
            Regex("اجرای? زنده|کنسرت") to "live",
            Regex("بی[ \u200c]?کلام") to "instrumental",
            Regex("(?i)\\breaction\\b|ری ?[اآ]کشن") to "reaction",
            Regex("(?i)\\bteaser\\b|تیزر") to "teaser",
            Regex("(?i)\\bmashup\\b") to "mashup",
            Regex("(?i)\\b8d\\b") to "8d",
            Regex("(?i)\\bspeed ?up\\b") to "sped",
        )

    /** The words that say which recording a title names, in either language. "Original mix" and "radio edit" say nothing. */
    fun versionTags(title: String): Set<String> {
        val plain = title.replace(SAME_RECORDING, " ")
        val tags =
            trackVersionTags(plain).map { if (it == "remixed") "remix" else it }.toSet() +
                PERSIAN_VERSIONS.filter { it.first.containsMatchIn(plain) }.map { it.second }
        // "(Mwon Version)": someone's own version, said by no other word. "(Live Version)" is just live.
        return if (tags.isEmpty() && OTHER_VERSION.containsMatchIn(plain)) setOf("version") else tags
    }

    private val SAME_RECORDING =
        Regex("(?i)original mix|radio edit|\\b(original|album|single|studio|official|full|explicit|clean|stereo|mono|remaster(ed)?) version")
    private val OTHER_VERSION = Regex("(?i)[(\\[][^)\\]]*\\bversion\\b[^)\\]]*[)\\]]")

    /** One search result, as far as choosing between results needs it. */
    data class NamedResult(
        val title: String,
        val artists: String,
        val durationSeconds: Int?,
    )

    /** Below this a result is not trusted to be the named song. */
    const val CONFIDENT = 4

    /**
     * Consonants of a name in Latin letters, so one Persian name written in Persian and in Latin
     * script compares equal: "تو همیشه بخند" and "To Hamishe Bekhand" are both "tmsbknd". Vowels and
     * the letters that are written in one script and silent or optional in the other (h, v, w, y)
     * are dropped, digraphs fall out with them (sh → s, kh → k, ch → c, gh → g).
     */
    fun skeleton(text: String): String {
        val out = StringBuilder()
        for (ch in text.lowercase()) {
            val mapped =
                when (ch) {
                    'ب' -> 'b'
                    'پ' -> 'p'
                    'ت', 'ط' -> 't'
                    'ث', 'س', 'ص', 'ش' -> 's'
                    'ج' -> 'j'
                    'چ' -> 'c'
                    'خ', 'ک', 'ك' -> 'k'
                    'د' -> 'd'
                    'ذ', 'ز', 'ض', 'ظ', 'ژ' -> 'z'
                    'ر' -> 'r'
                    'غ', 'ق', 'گ', 'q' -> 'g'
                    'ف' -> 'f'
                    'ل' -> 'l'
                    'م' -> 'm'
                    'ن' -> 'n'
                    'a', 'e', 'i', 'o', 'u', 'y', 'h', 'w', 'v' -> null
                    in 'a'..'z', in '0'..'9' -> ch
                    else -> null
                } ?: continue
            if (out.isEmpty() || out.last() != mapped) out.append(mapped)
        }
        return out.toString()
    }

    /** Two skeletons of the same name: equal, or one slip apart per five letters. */
    private fun skeletonsAgree(
        a: String,
        b: String,
    ): Boolean {
        if (a.length < 3 || b.length < 3) return false
        if (a == b) return true
        val allowed = minOf(a.length, b.length) / 5
        return allowed > 0 && editDistance(a, b) <= allowed
    }

    private fun editDistance(
        a: String,
        b: String,
    ): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            previous = current
        }
        return previous[b.length]
    }

    /**
     * How well a result answers a named song: title (4 equal, 3 the same name across scripts or
     * spellings, 2 one inside the other), artist (3 named in the result, 2 across scripts) and
     * running time (3 within two seconds, 1 within five). The running time is the one sign that does
     * not depend on how a name is written.
     */
    fun matchScore(
        artists: List<String>,
        title: String,
        durationSeconds: Int?,
        result: NamedResult,
    ): Int {
        val titleScore = titleScore(title, result.title)
        val artistScore = artistScore(artists, result)
        val resultSeconds = result.durationSeconds?.takeIf { it > 0 }
        val apart = if (durationSeconds != null && resultSeconds != null) kotlin.math.abs(durationSeconds - resultSeconds) else null
        val durationScore =
            when {
                apart == null -> 0
                apart <= 2 -> 3
                apart <= 5 -> 1
                else -> 0
            }
        return titleScore + artistScore + durationScore
    }

    /** Whether one of [artists] made [result]: 3 named in it, 2 named across scripts, 0 not named. */
    private fun artistScore(
        artists: List<String>,
        result: NamedResult,
    ): Int {
        // A label's or fan's upload names the artist in its title: "Sogand - Tehran".
        val credited = key(result.artists) + "|" + key(result.title.substringBefore(" - ", ""))
        val creditedSkeleton = skeleton(result.artists) + "|" + skeleton(result.title.substringBefore(" - ", ""))
        return when {
            artists.any { key(it).length >= 2 && credited.contains(key(it)) } -> 3
            artists.any { skeleton(it).length >= 3 && creditedSkeleton.contains(skeleton(it)) } -> 2
            else -> 0
        }
    }

    /** How far two titles name the same song: 4 equal, 3 the same name across scripts, 2 one inside the other, 0 not at all. */
    fun titleScore(
        title: String,
        resultTitle: String,
    ): Int {
        val wanted = key(stripVersion(title))
        val found = key(stripVersion(resultTitle))
        return when {
            wanted.isEmpty() || found.isEmpty() -> 0
            found == wanted -> 4
            skeletonsAgree(skeleton(stripVersion(title)), skeleton(stripVersion(resultTitle))) -> 3
            sharesWords(stripVersion(title), stripVersion(resultTitle)) -> 2
            else -> 0
        }
    }

    /** One title is a run of whole words of the other: "Bekhand" in "To Hamishe Bekhand", but not "Mah" in "Mahi". */
    private fun sharesWords(
        a: String,
        b: String,
    ): Boolean {
        fun words(text: String) =
            text
                .split(Regex("[^\\p{L}\\p{N}\\p{M}']+"))
                .map { key(it) }
                .filter { it.isNotEmpty() }
        val (short, long) = listOf(words(a), words(b)).sortedBy { it.size }
        return short.isNotEmpty() && long.windowed(short.size).any { it == short }
    }

    /**
     * Index of the result that is the named song, or -1 when none can be trusted to be it: playing a
     * different song is worse than playing nothing. A result has to agree
     *
     * - in its title. The same artist and the same running time are not enough ("Refighe Man" runs as
     *   long as "To Hamishe Bekhand" and is by the same artist);
     * - in who made it, or failing that in length to within three seconds: many songs share a title;
     * - in which recording it is ([versionTags]): a live take, a remix or a cover is another song,
     *   and so is the studio take when the live one was asked for.
     *
     * A title that only agrees loosely (across scripts, or one inside the other) must not also be of
     * a clearly different length.
     */
    fun confidentMatch(
        artists: List<String>,
        title: String,
        durationSeconds: Int?,
        results: List<NamedResult>,
    ): Int {
        val wantedSeconds = durationSeconds?.takeIf { it > 0 }
        val wantedTags = versionTags(title)
        var best = -1
        var bestScore = CONFIDENT - 1
        results.forEachIndexed { index, result ->
            // An upload is often named "Artist - Title".
            val named = result.copy(title = result.title.takeIf { titleScore(title, it) >= 3 } ?: result.title.substringAfter(" - ").takeIf { titleScore(title, it) >= 3 } ?: result.title)
            val titleScore = titleScore(title, named.title)
            if (titleScore == 0) return@forEachIndexed
            if (versionTags(result.title) != wantedTags) return@forEachIndexed
            val apart = wantedSeconds?.let { wanted -> result.durationSeconds?.takeIf { it > 0 }?.let { kotlin.math.abs(wanted - it) } }
            val sameArtist = artistScore(artists, result) > 0
            if (!sameArtist && (apart == null || apart > 3 || titleScore < 3)) return@forEachIndexed
            if (titleScore < 4 && apart != null && apart > LOOSE_TITLE_SECONDS) return@forEachIndexed
            var score = matchScore(artists, title, wantedSeconds, result) - titleScore(title, result.title) + titleScore
            // Same name, same artist, half a minute longer: a video with an intro, or another cut.
            if (apart != null && apart > 20) score -= 2
            if (score > bestScore) {
                bestScore = score
                best = index
            }
        }
        return best
    }

    private const val LOOSE_TITLE_SECONDS = 10
}
