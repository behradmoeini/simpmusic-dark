package com.maxrave.simpmusic.recommendation.picks

/**
 * What a playlist's name says it is for. People name playlists after a moment, a mood, a kind of music or
 * an age, in whatever language they speak, so "باشگاه" and "Gym" are one meaning. What it cannot read it
 * leaves alone: the songs decide then.
 */
enum class PlaylistMeaning(
    words: String,
) {
    WORKOUT("workout|gym|running|run|fitness|training|cardio|motivation|pump|exercise|ورزش|ورزشی|باشگاه|دویدن|تمرین|بدنسازی|انگیزشی"),
    PARTY("party|dance|dancing|club|wedding|birthday|bangers|gheri|happy|upbeat|پارتی|مهمونی|مهمانی|رقص|رقصی|قری|عروسی|تولد|شاد|بزن برقص"),
    SAD("sad|heartbreak|breakup|broken heart|crying|cry|depressed|depressing|melancholy|lonely|غمگین|غم|دپ|دپرس|گریه|جدایی|دلتنگی|شکست عشقی"),
    LOVE("love|romantic|romance|lovers|valentine|عاشقانه|عشق|عاشق|عاشقی|رمانتیک"),
    CHILL("chill|chilled|chillout|relax|relaxing|calm|calming|mellow|soft|lofi|lo fi|lo-fi|coffee|cafe|unwind|peaceful|آرام|آروم|آرامش|آرامبخش|ملایم|کافه|لایت|ریلکس|چیل"),
    SLEEP("sleep|sleeping|bedtime|lullaby|lullabies|خواب|لالایی"),
    FOCUS("focus|study|studying|concentration|deep work|reading|تمرکز|مطالعه|درس"),
    DRIVE("drive|driving|road|roadtrip|road trip|car|جاده|رانندگی|ماشین|سفر|توی راه"),
    RAP("rap|hip hop|hiphop|hip-hop|trap|drill|رپ|هیپ هاپ|ترپ|گنگ"),
    ROCK("rock|metal|punk|grunge|راک|متال"),
    ELECTRONIC("electronic|edm|house|deep house|techno|trance|remix|remixes|الکترونیک|ریمیکس"),
    TRADITIONAL("traditional|sonnati|سنتی|اصیل|محلی"),
    INDIE("indie|alternative|folk|ایندی|فولک"),
    SOUL("r&b|rnb|soul|blues|jazz|جز|بلوز"),
    INSTRUMENTAL("instrumental|instrumentals|piano|classical|orchestral|بی کلام|بیکلام|پیانو|ارکسترال"),
    OLD("old|oldies|classics|nostalgia|nostalgic|throwback|retro|60s|70s|80s|90s|2000s|قدیمی|قدیم|نوستالژی|خاطره انگیز|خاطرات|دهه"),
    NEW("new|fresh|latest|trending|viral|hits|hit|top|chart|جدید|جدیدترین|ترند|داغ|برترین"),
    WINTER("christmas|xmas|holiday|holidays|winter|yalda|کریسمس|زمستان|یلدا"),
    ;

    /** As they are typed, for a search. */
    val words: List<String> = words.split('|')
    private val keys = this.words.map { " ${plainWords(it)} " }

    companion object {
        private val OPPOSITES =
            listOf(
                SAD to PARTY, SAD to WORKOUT,
                SLEEP to PARTY, SLEEP to WORKOUT, SLEEP to RAP, SLEEP to ROCK,
                CHILL to WORKOUT, CHILL to PARTY,
                FOCUS to PARTY,
                OLD to NEW,
            )

        /** See [plainWords]. */
        fun plain(text: String): String = plainWords(text)

        fun of(vararg texts: String?): Set<PlaylistMeaning> {
            val all = texts.joinToString(" . ") { it.orEmpty() }.let { " ${plain(it)} " }
            return entries.filterTo(LinkedHashSet()) { meaning -> meaning.keys.any { it in all } }
        }

        fun clash(
            a: Set<PlaylistMeaning>,
            b: Set<PlaylistMeaning>,
        ): Boolean = OPPOSITES.any { (x, y) -> (x in a && y !in a && y in b && x !in b) || (y in a && x !in a && x in b && y !in b) }

        /** How much of what [a] says [b] says too, 0..1; half when [a] says nothing. */
        fun closeness(
            a: Set<PlaylistMeaning>,
            b: Set<PlaylistMeaning>,
        ): Double =
            when {
                clash(a, b) -> 0.0
                a.isEmpty() -> 0.5
                b.isEmpty() -> 0.3
                else -> a.count { it in b }.toDouble() / a.size
            }

        /** What to search other playlists like one called [name] with: its first words, without years, emoji and the rest of a long list. */
        fun query(name: String): String =
            name
                .split('|', '/', '(', '[', ':', '،', ',', '-', '–')
                .map { part -> plain(part).split(' ').filterNot { it.matches(Regex("(19|20|13|14)\\d\\d|\\d+")) || it == "&" }.take(QUERY_WORDS).joinToString(" ") }
                .firstOrNull { it.length >= 3 }
                .orEmpty()

        /**
         * The words a scene goes by: those in the names of playlists around several of the listener's artists
         * ([around], one list of names for each), such as "persian" and "ایرانی", most widespread first. What
         * says a mood, a year or nothing at all is no scene, and neither is an artist's name.
         */
        fun sceneWords(
            around: List<List<String>>,
            artists: List<String>,
            count: Int = 3,
        ): List<String> {
            val named = artists.flatMap { plain(it).split(' ') }.toSet()
            val said = entries.filter { it !in KINDS }.flatMap { it.words }.flatMap { plain(it).split(' ') }.toSet()
            val spread = HashMap<String, Int>()
            for (names in around) {
                names.flatMap { plain(it).split(' ') }.toSet().filter { it.length >= 3 && it.none(Char::isDigit) && it !in EMPTY_WORDS && it !in said && it !in named }.forEach { spread[it] = (spread[it] ?: 0) + 1 }
            }
            return spread.entries
                .filter { it.value >= 2 && it.value >= around.size * SCENE_SHARE }
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(count)
                .map { it.key }
        }

        /** Kinds of music are what a scene can be called by; moods, moments and ages are not. */
        private val KINDS = setOf(RAP, ROCK, ELECTRONIC, TRADITIONAL, INDIE, SOUL)
        private val EMPTY_WORDS =
            ("the and for with you your all our from this that are not music musics musik song songs playlist playlists mix mixes mixtape best greatest ultimate " +
                "favorite favorites favourite favourites favs collection vol volume part radio daily weekly week month year ever time various artist artists feat " +
                "spotify deezer apple youtube tiktok instagram official full album albums list vibe vibes good great " +
                "آهنگ اهنگ آهنگها آهنگهای اهنگهای های ها موزیک موسیقی پلی لیست بهترین بهترینهای گلچین برای همه من تو میکس آلبوم رادیو و از به با")
                .split(' ')
                .toSet()
        private const val SCENE_SHARE = 0.4
        private const val QUERY_WORDS = 5
    }
}

/** Letters and digits of any alphabet, one space between words, Arabic ي and ك as Persian writes them. */
private fun plainWords(text: String): String =
    text.lowercase().replace('ي', 'ی').replace('ك', 'ک').replace(Regex("[^\\p{L}\\p{N}&]+"), " ").trim()
