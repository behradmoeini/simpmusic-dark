package com.maxrave.simpmusic.audiobook

import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.compat.urlEncode
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.podcast.OpenPodcastDirectory
import com.maxrave.simpmusic.podcast.SpokenLanguage
import kotlin.concurrent.Volatile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/*
 * Audiobooks from open sources. None of this talks to YouTube.
 *
 * The catalogue (data/audiobooks.json on main, rebuilt weekly by the audiobooks workflow from
 * scripts/audiobooks/build_catalog.py) lists the books: Persian ones and LibriVox's most downloaded
 * English ones from archive.org, Persian audiobooks published as podcast feeds, and classical
 * Persian poetry and prose recited on Ganjoor. A book's chapters are read when it is opened: from
 * archive.org's metadata API, from the feed, or from a chapter list the same script writes beside
 * the catalogue (Ganjoor: one recitation per poem, in the book's order).
 */

const val AUDIOBOOK_CATALOG_URL = "https://raw.githubusercontent.com/behradmoeini/simpmusic-dark/main/data/audiobooks.json"

@Serializable
data class AudiobookCatalog(
    val updated: String = "",
    val shelves: List<AudiobookShelf> = emptyList(),
    val books: List<Audiobook> = emptyList(),
)

@Serializable
data class AudiobookShelf(
    val id: String = "",
    val title: String = "",
    /** Book ids, best first. */
    val books: List<String> = emptyList(),
)

@Serializable
data class Audiobook(
    val id: String,
    /**
     * "ia": an archive.org item, [ref] its identifier. "rss": a podcast feed, [ref] its URL.
     * "list": a chapter list file (`{"chapters":[{"t": title, "u": audio URL}]}`), [ref] its URL.
     * "yt": a YouTube playlist or a single video, [ref] its id ("VL…" for a playlist); its videos, or the
     * parts of a long one, are the chapters. [parts] names the file that lists them, when there is one.
     */
    val source: String = SOURCE_ARCHIVE,
    val ref: String = "",
    val title: String = "",
    val author: String = "",
    val narrator: String = "",
    val lang: String = "",
    val cover: String = "",
    val description: String = "",
    val chapters: Int = 0,
    val seconds: Long = 0,
    /** archive.org's download count: all time, and the last 30 days. */
    val downloads: Long = 0,
    val month: Long = 0,
    /** A chapter list like that of "list", written by the weekly job for YouTube books with long videos. */
    val parts: String = "",
) {
    /** The video a YouTube book is, when it is one video and no playlist. */
    val singleVideo: String? get() = ref.takeIf { source == SOURCE_YOUTUBE && !it.startsWith("VL") && !it.startsWith("PL") && it.length == 11 }

    companion object {
        const val SOURCE_ARCHIVE = "ia"
        const val SOURCE_FEED = "rss"
        const val SOURCE_LIST = "list"
        const val SOURCE_YOUTUBE = "yt"
    }
}

/** This copy of a book under the name, writer and language that [listed], the catalogue's copy, has now. */
internal fun Audiobook.namedAs(listed: Audiobook?): Audiobook =
    if (listed == null || listed.title.isBlank()) {
        this
    } else {
        copy(
            title = listed.title,
            author = listed.author,
            narrator = listed.narrator,
            lang = listed.lang,
            cover = listed.cover.ifBlank { cover },
            description = if (description.isEmpty()) description else listed.description,
        )
    }

data class AudiobookChapter(
    val title: String,
    val audioUrl: String,
    val durationSeconds: Long?,
    /** Stays the same when the file moves; see [DirectAudio]. */
    val key: String? = null,
    /** Set for a chapter that is a YouTube video, which has no [audioUrl]. */
    val videoId: String? = null,
    /** Where the chapter begins in its video, when that video holds several. */
    val startSeconds: Long? = null,
) {
    /** The chapter's own id. The player knows a part of a video by the video's id alone. */
    val audioId: String get() = videoId?.let { if (startSeconds == null) it else "$it#$startSeconds" } ?: DirectAudio.idFor(audioUrl, key)

    /** What a download of it is kept under: the parts of one video are one file. */
    val downloadId: String get() = videoId ?: audioId

    val startMs: Long get() = (startSeconds ?: 0L) * 1000
}

object AudiobookLibrary {
    private const val TAG = "Audiobook"
    private val json = Json { ignoreUnknownKeys = true }

    // Best for speech first: 64 kbit/s is half the data of the usual upload, and MP3 seeks cleanly.
    private val AUDIO_TYPES = listOf("mp3", "m4b", "m4a", "aac", "opus", "ogg", "oga", "flac", "wav")
    private const val CATALOG_FRESH_MS = 5 * 60_000L
    private const val CHAPTERS_FRESH_MS = 24 * 60 * 60_000L

    private val _current = MutableStateFlow<AudiobookCatalog?>(null)

    /** The catalogue as last read, for whatever keeps copies of its books: the player, the downloads. */
    val current: StateFlow<AudiobookCatalog?> = _current.asStateFlow()

    /** One reader at a time: the page of books and the page of a book ask at once. */
    private val reading = Mutex()

    @Volatile
    private var askedAt = 0L
    private var readBody = 0

    /**
     * The catalogue, asked about again when the last answer is five minutes old. An hour, as it was, kept a
     * corrected title («چادر خالی» for The Empty Tent) on screen that long after the correction. Asking costs
     * next to nothing while it has not changed (300 kB when it has).
     */
    suspend fun catalog(force: Boolean = false): AudiobookCatalog =
        reading.withLock {
            current.value?.takeIf { !force && currentTimeMillisNow() - askedAt in 0 until CATALOG_FRESH_MS }
                ?: read(if (force) 0L else CATALOG_FRESH_MS).also { askedAt = currentTimeMillisNow() }
        }

    /** The copy on this device, whatever its age, to have something on screen at once; the server's when there is none. */
    suspend fun held(): AudiobookCatalog = current.value ?: reading.withLock { current.value ?: read(Long.MAX_VALUE) }

    private suspend fun read(maxAgeMs: Long): AudiobookCatalog {
        val bytes = OpenPodcastDirectory.getStored(AUDIOBOOK_CATALOG_URL, maxAgeMs)
        return withContext(Dispatchers.Default) {
            val body = bytes.contentHashCode()
            current.value?.takeIf { body == readBody }?.let { return@withContext it }
            val catalog = json.decodeFromString(AudiobookCatalog.serializer(), bytes.decodeToString())
            Logger.i(TAG, "Catalogue ${catalog.updated}: ${catalog.books.size} books, ${catalog.shelves.size} shelves")
            readBody = body
            _current.value = catalog
            catalog
        }
    }

    /** The catalogue's copy of a book, as last read. */
    fun listed(bookId: String): Audiobook? = current.value?.books?.firstOrNull { it.id == bookId }

    /** The parts of a book that is one YouTube video: the ones written down for it, else equal pieces. */
    suspend fun partsOfVideo(
        book: Audiobook,
        video: String,
    ): List<AudiobookChapter> {
        val whole = AudiobookChapter(title = book.title, audioUrl = "", durationSeconds = book.seconds.takeIf { it > 0 }, videoId = video)
        return cutLongVideos(listedParts(book).ifEmpty { listOf(whole) }, persian = book.lang == "fa")
    }

    /** A book's chapters in reading order: the feed's oldest episode first, a list file's own order, archive.org by file name. */
    suspend fun chapters(book: Audiobook): List<AudiobookChapter> =
        when (book.source) {
            Audiobook.SOURCE_FEED -> feedChapters(book)
            Audiobook.SOURCE_LIST -> parseChapterList(OpenPodcastDirectory.getStored(book.ref, CHAPTERS_FRESH_MS).decodeToString())
            else -> archiveChapters(book.ref, persian = book.lang == "fa")
        }

    /** The parts of a YouTube book the weekly job wrote down; empty when it has none or they cannot be read. */
    suspend fun listedParts(book: Audiobook): List<AudiobookChapter> =
        try {
            // A book opened from a card, a shelf of saved ones or "Continue listening" comes without them: the catalogue knows.
            val parts = book.parts.ifEmpty { catalog().books.firstOrNull { it.id == book.id }?.parts.orEmpty() }
            if (parts.isEmpty()) emptyList() else parseChapterList(OpenPodcastDirectory.getStored(parts, CHAPTERS_FRESH_MS).decodeToString())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "Parts of ${book.id} could not be read: ${e.message}")
            emptyList()
        }

    /** The chapters of a "list" book, in the file's order. Entries without a title or a link are skipped. */
    internal fun parseChapterList(text: String): List<AudiobookChapter> {
        val chapters = (json.parseToJsonElement(text).jsonObject["chapters"] as? JsonArray).orEmpty()
        return chapters.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val title = o.str("t") ?: return@mapNotNull null
            val seconds = o.str("s")?.toLongOrNull()?.takeIf { it > 0 }
            // A YouTube video, or the part of it that begins at "at".
            o.str("v")?.let { video ->
                return@mapNotNull AudiobookChapter(title, "", seconds, videoId = video, startSeconds = o.str("at")?.toLongOrNull())
            }
            val url = o.str("u")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            AudiobookChapter(title, url, seconds)
        }
    }

    private suspend fun feedChapters(book: Audiobook): List<AudiobookChapter> {
        val feed = OpenPodcastDirectory.feed(book.ref, maxAgeMs = OpenPodcastDirectory.FEED_FRESH_MS, maxEpisodes = OpenPodcastDirectory.MAX_BOOK_EPISODES)
        // A feed lists its newest episode first; a book is read from its oldest.
        return feed.episodes
            .asReversed()
            .sortedBy { it.pubDateMillis ?: 0L }
            .map { AudiobookChapter(it.title, it.audioUrl, it.durationSeconds, it.key) }
    }

    private suspend fun archiveChapters(
        identifier: String,
        persian: Boolean,
    ): List<AudiobookChapter> {
        val text = OpenPodcastDirectory.getStored("https://archive.org/metadata/${encode(identifier)}", CHAPTERS_FRESH_MS).decodeToString()
        return parseArchiveChapters(identifier, json.parseToJsonElement(text).jsonObject, persian)
    }

    /**
     * The item's own recordings in file-name order with a natural sort, so "Part 2" comes before
     * "Part 10". Track numbers are not used: uploads restart them on every disc. archive.org keeps
     * several files of each recording (the upload and the copies it makes); one is played.
     */
    internal fun parseArchiveChapters(
        identifier: String,
        item: JsonObject,
        persian: Boolean = false,
    ): List<AudiobookChapter> {
        val files = (item["files"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val recordings =
            files
                .filter { typeOf(it) in AUDIO_TYPES && "sample" !in it.str("format").orEmpty().lowercase() }
                .groupBy { recordingName(it.str("original")?.takeIf { source -> source.substringAfterLast('.').lowercase() in AUDIO_TYPES } ?: it.str("name").orEmpty()) }
                .values
        // The whole book as one M4B often lies beside its MP3 chapters; and copies of nothing uploaded
        // are only used when that is all there is.
        val withMp3 = recordings.filter { group -> group.any { typeOf(it) == "mp3" } }.ifEmpty { recordings.toList() }
        val chosen = withMp3.filter { group -> group.any { it.str("source") == "original" } }.ifEmpty { withMp3 }
        // What the uploader wrote (title, length) is on the original; the copy that plays may lack it.
        val sorted =
            chosen
                .map { group -> (group.firstOrNull { it.str("source") == "original" } ?: group.first()) to group.minBy(::playRank) }
                .sortedWith(compareBy(NaturalOrder) { it.first.str("name").orEmpty() })
        val base = "https://archive.org/download/${encode(identifier)}/"
        val named = sorted.mapNotNull { it.first.str("title")?.trim() }.filter { it.isNotEmpty() }
        // Uploads often give every file the book's name as its title; then the title says nothing.
        val titlesUseful = named.size == sorted.size && named.toSet().size > sorted.size / 2
        return sorted.mapIndexedNotNull { index, (original, played) ->
            val name = played.str("name") ?: return@mapIndexedNotNull null
            AudiobookChapter(
                title = if (titlesUseful) original.str("title")!!.trim() else chapterNumberTitle(index + 1, persian),
                audioUrl = base + name.split('/').joinToString("/") { encode(it) },
                durationSeconds = (original.str("length") ?: played.str("length"))?.let(::parseLength),
                // The place in a chapter outlives the copy: archive.org replaces and renames those.
                key = DirectAudio.stableKey("$identifier/${original.str("name")}"),
            )
        }
    }

    private fun typeOf(file: JsonObject): String = file.str("name").orEmpty().substringAfterLast('.', "").lowercase()

    /** Copies carry the upload's name with an ending of their own: "part 1_64kb.mp3", "part 1.ogg". */
    private fun recordingName(name: String): String =
        name.substringBeforeLast('.').removeSuffix("_64kb").removeSuffix("_128kb").removeSuffix("_vbr")

    private fun playRank(file: JsonObject): Int {
        val format = file.str("format").orEmpty()
        return when {
            format.startsWith("64Kbps") && typeOf(file) == "mp3" -> 0
            typeOf(file) == "mp3" -> 1
            else -> 1 + AUDIO_TYPES.indexOf(typeOf(file))
        }
    }

    private fun chapterNumberTitle(
        number: Int,
        persian: Boolean,
    ): String = if (persian) "بخش $number" else "Part $number"

    /** archive.org writes a length as seconds ("1075.7") or as "17:55". */
    internal fun parseLength(value: String): Long? {
        val parts = value.trim().split(':')
        var total = 0.0
        for (part in parts) total = total * 60 + (part.toDoubleOrNull() ?: return null)
        return total.toLong().takeIf { it > 0 }
    }

    /**
     * Books on archive.org matching [query] that the catalogue may not list: anything in the
     * audiobook collections, tagged as an audiobook, or in Persian. Most downloaded first.
     */
    suspend fun searchArchive(query: String): List<Audiobook> {
        val words = query.trim().replace(Regex("[\"():\\[\\]{}^~*?\\\\/]"), " ").trim()
        if (words.isEmpty()) return emptyList()
        val q =
            "mediatype:audio AND (title:($words) OR creator:($words) OR subject:($words)) AND " +
                "(collection:(librivoxaudio OR audio_bookspoetry) OR subject:(audiobook OR \"audio book\" OR \"کتاب صوتی\") " +
                "OR language:(per OR fas OR Persian OR Farsi))"
        val url =
            "https://archive.org/advancedsearch.php?q=${formEncode(q)}" +
                "&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=downloads&fl[]=month&fl[]=language&fl[]=description" +
                "&sort[]=${formEncode("downloads desc")}&rows=40&output=json"
        val text = OpenPodcastDirectory.get(url).decodeToString()
        val docs =
            ((json.parseToJsonElement(text).jsonObject["response"] as? JsonObject)?.get("docs") as? JsonArray).orEmpty()
        return docs.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val identifier = o.str("identifier") ?: return@mapNotNull null
            val language = o.str("language").orEmpty().lowercase()
            Audiobook(
                id = "ia:$identifier",
                source = Audiobook.SOURCE_ARCHIVE,
                ref = identifier,
                title = o.str("title") ?: return@mapNotNull null,
                author = o.str("creator").orEmpty(),
                lang = if (language.startsWith("per") || language.startsWith("fas") || language.startsWith("far")) "fa" else "en",
                cover = "https://archive.org/services/img/$identifier",
                description = o.str("description").orEmpty().replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim().take(600),
                downloads = o.str("downloads")?.toLongOrNull() ?: 0,
                month = o.str("month")?.toLongOrNull() ?: 0,
            )
        }
    }

    /** Catalogue books whose title, writer or narrator contains every word of [query]. */
    fun filter(
        catalog: AudiobookCatalog,
        query: String,
    ): List<Audiobook> {
        val words = normalize(query).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return catalog.books
            .filter { book ->
                val text = normalize(book.title + " " + book.author + " " + book.narrator)
                words.all { text.contains(it) }
            }.sortedByDescending { it.downloads }
    }

    /** Persian text is typed with either of two k's and y's and with or without the half space. */
    internal fun normalize(text: String): String =
        text
            .lowercase()
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .replace('‌', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun encode(value: String): String = formEncode(value).replace("+", "%20")

    /** A query value as these addresses have always been written: a space is "+", "*" stays, "~" is encoded. */
    private fun formEncode(value: String): String = urlEncode(value).replace("%2A", "*").replace("~", "%7E")

    // A field is a string, or a list of strings when the uploader gave several: the first is taken.
    private fun JsonObject.str(key: String): String? =
        when (val value: JsonElement? = this[key]) {
            is JsonPrimitive -> value.contentOrNull
            is JsonArray -> (value.firstOrNull() as? JsonPrimitive)?.contentOrNull
            else -> null
        }?.takeIf { it.isNotBlank() }
}

/** Compares text with the numbers in it read as numbers. */
internal object NaturalOrder : Comparator<String> {
    private val chunk = Regex("\\d+|\\D+")

    override fun compare(
        a: String,
        b: String,
    ): Int {
        val x = chunk.findAll(a.lowercase()).map { it.value }.toList()
        val y = chunk.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(x.size, y.size)) {
            val p = x[i]
            val q = y[i]
            val result =
                if (p[0].isDigit() && q[0].isDigit()) {
                    val n = p.trimStart('0').ifEmpty { "0" }
                    val m = q.trimStart('0').ifEmpty { "0" }
                    if (n.length != m.length) n.length.compareTo(m.length) else n.compareTo(m)
                } else {
                    p.compareTo(q)
                }
            if (result != 0) return result
        }
        return x.size.compareTo(y.size)
    }
}

/**
 * Whether a YouTube playlist's title says which book it is, in a language the listener asked for.
 * "کتاب صوتی کامل" names none, and an Arabic book is only wanted when the search itself is Arabic.
 */
fun namesABook(
    title: String,
    query: String,
): Boolean {
    val language = SpokenLanguage.of(title)
    if (language != SpokenLanguage.PERSIAN && language != null && language != SpokenLanguage.LATIN && language != SpokenLanguage.of(query)) return false
    return title
        .lowercase()
        .replace('ي', 'ی')
        .replace('ك', 'ک')
        .replace('\u200c', ' ')
        .split(Regex("[^\\p{L}]+"))
        .any { it.length > 1 && it !in SAYS_NOTHING }
}

/**
 * Whether a playlist YouTube answered a search with is the audiobook that was asked for: called a book, and with
 * at least half of the words of [query] in its [title]. YouTube fills its answer up with whatever it has, music included.
 */
fun isTheBook(
    title: String,
    query: String,
): Boolean {
    if (!namesABook(title, query) || !CALLED_A_BOOK.containsMatchIn(title)) return false
    val asked = AudiobookLibrary.normalize(query).split(' ').filter { it.length > 1 && it !in SAYS_NOTHING }.distinct()
    val said = AudiobookLibrary.normalize(title).replace(" ", "")
    return asked.isEmpty() || asked.count { it in said } * 2 >= asked.size
}

private val CALLED_A_BOOK = Regex("کتاب|رمان|داستان|صوتی|صوتي|گویا|audio ?-?book|ketab", RegexOption.IGNORE_CASE)

/** Words of a title that do not tell one book from another. */
private val SAYS_NOTHING =
    setOf(
        "کتاب", "کتابهای", "های", "ها", "صوتی", "گویا", "کامل", "رایگان", "فارسی", "رمان", "داستان", "قسمت", "فصل", "بخش", "جلد", "پلی", "لیست",
        "بهترین", "مجموعه", "دانلود", "با", "صدای", "از", "و", "به", "در", "شنیدن", "شنیدنی", "خلاصه", "جدید", "قدیمی", "همه",
        "audio", "book", "books", "audiobook", "audiobooks", "full", "complete", "free", "persian", "farsi", "iranian", "iran", "novel", "novels",
        "playlist", "part", "chapter", "best", "the", "of", "in", "my", "all", "new", "story", "stories", "ketab", "soti", "sooti", "ketabe",
    )

/** Where the listener is in a book, for the "Continue listening" shelf and the Resume button. */
@Serializable
data class AudiobookProgress(
    val book: Audiobook,
    val chapterIndex: Int = 0,
    val chapterCount: Int = 0,
    val chapterTitle: String = "",
    val updatedAt: Long = 0,
    /** Chapters heard to their end, counted once each: the book's local "times listened". */
    val chaptersHeard: Int = 0,
    /** [AudiobookChapter.audioId] of the chapter: a feed that gains or loses one moves every index. */
    val chapterId: String = "",
    /** The whole book, and what of it lies before this chapter; 0 while some part's length is unknown. */
    val secondsTotal: Long = 0,
    val secondsBefore: Long = 0,
    /** The place in the chapter, for YouTube chapters only: the others' is in SpokenWord. */
    val positionMs: Long = 0,
    val finished: Boolean = false,
    /** Taken off "Continue listening". The place is kept; listening on brings the book back. */
    val dropped: Boolean = false,
) {
    /** The place in the video for a book whose parts are places in one; its parts may be cut anew. */
    private val inVideoMs: Long get() = (chapterId.substringAfter('#', "0").toLongOrNull() ?: 0L) * 1000 + positionMs

    /** The place in [chapter] that was reached, or null when it was not reached there. */
    fun placeIn(
        chapter: AudiobookChapter,
        chapters: List<AudiobookChapter>,
    ): Long? {
        if (finished) return null
        if (chapterId == chapter.audioId) return positionMs
        if (chapter.videoId == null || chapter.videoId != chapterId.substringBefore('#')) return null
        return if (partAt(chapters, chapter.videoId, inVideoMs)?.audioId == chapter.audioId) inVideoMs - chapter.startMs else null
    }

    /** The reached chapter's place in [chapters] as they are now, or null when it is gone. */
    fun indexIn(chapters: List<AudiobookChapter>): Int? {
        val key = DirectAudio.progressKeyOf(chapterId)
        val same =
            if (chapterId.isEmpty()) {
                -1
            } else {
                chapters.indexOfFirst { DirectAudio.progressKeyOf(it.audioId) == key }.takeIf { it >= 0 }
                    ?: partAt(chapters, chapterId.substringBefore('#'), inVideoMs).let { chapters.indexOf(it) }
            }
        return (if (same >= 0) same else chapterIndex).takeIf { it in chapters.indices }
    }

    /** What is left to hear with [chapterPositionMs] of the chapter behind, or null when lengths are unknown. */
    fun secondsLeft(chapterPositionMs: Long): Long? =
        if (secondsTotal <= 0L) null else (secondsTotal - secondsBefore - chapterPositionMs / 1000).coerceAtLeast(0L)

    /** 0..1 of the whole book, by time when it is known and by parts when it is not. */
    fun fraction(chapterPositionMs: Long): Float =
        when {
            finished -> 1f
            secondsTotal > 0L -> ((secondsBefore + chapterPositionMs / 1000).toFloat() / secondsTotal).coerceIn(0f, 1f)
            chapterCount > 0 -> (chapterIndex.toFloat() / chapterCount).coerceIn(0f, 1f)
            else -> 0f
        }
}

/** A place in a book the listener marked. */
@Serializable
data class AudiobookBookmark(
    val bookId: String,
    val chapterId: String,
    val chapterTitle: String,
    val positionMs: Long,
    val at: Long,
)

/** Saved books and listening progress, kept on this device only. */
class AudiobookStore(
    private val dataStoreManager: DataStoreManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val saved: Flow<List<Audiobook>> = dataStoreManager.getString(SAVED_KEY).map { decode(it, SAVED) }

    /** Most recently listened first. */
    val progress: Flow<List<AudiobookProgress>> = dataStoreManager.getString(PROGRESS_KEY).map { decode(it, PROGRESS) }

    val bookmarks: Flow<List<AudiobookBookmark>> = dataStoreManager.getString(BOOKMARKS_KEY).map { decode(it, BOOKMARKS) }

    suspend fun toggleSaved(book: Audiobook) =
        change(SAVED_KEY, SAVED) { list ->
            if (list.any { it.id == book.id }) list.filterNot { it.id == book.id } else listOf(book) + list
        }

    suspend fun progressOf(bookId: String): AudiobookProgress? =
        decode(dataStoreManager.getString(PROGRESS_KEY).first(), PROGRESS).firstOrNull { it.book.id == bookId }

    /** The listener is at chapter [index] of [chapters]. */
    suspend fun record(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
        index: Int,
        now: Long,
        positionMs: Long = 0,
        finished: Boolean = false,
    ) = change(PROGRESS_KEY, PROGRESS) { list ->
        val chapter = chapters.getOrNull(index) ?: return@change list
        val before = list.firstOrNull { it.book.id == book.id }
        // Moving on to the next chapter means the one before it was heard out.
        val movedOn = before != null && !before.finished && (index == before.chapterIndex + 1 || finished)
        val lengths = chapters.map { it.durationSeconds ?: 0L }
        val known = lengths.all { it > 0L }
        val entry =
            AudiobookProgress(
                // The player may still hold the name the book had when it was started.
                book = book.namedAs(AudiobookLibrary.listed(book.id)).copy(description = ""),
                chapterIndex = index,
                chapterCount = chapters.size,
                chapterTitle = chapter.title,
                updatedAt = now,
                chaptersHeard = (before?.chaptersHeard ?: 0) + if (movedOn) 1 else 0,
                chapterId = chapter.audioId,
                secondsTotal = if (known) lengths.sum() else 0L,
                secondsBefore = if (known) lengths.take(index).sum() else 0L,
                positionMs = positionMs,
                finished = finished,
            )
        (listOf(entry) + list.filterNot { it.book.id == book.id }).take(MAX_PROGRESS)
    }

    /** Saved and started books are copies: a name the catalogue has corrected since is taken over, the listener's place stays. The started ones it lists. */
    suspend fun refreshFrom(catalog: AudiobookCatalog): List<Audiobook> {
        val listed = catalog.books.associateBy { it.id }
        change(SAVED_KEY, SAVED) { list -> list.map { it.namedAs(listed[it.id]) } }
        change(PROGRESS_KEY, PROGRESS) { list -> list.map { it.copy(book = it.book.namedAs(listed[it.book.id])) } }
        return progress.first().mapNotNull { listed[it.book.id] }
    }

    suspend fun forget(bookId: String) = change(PROGRESS_KEY, PROGRESS) { list -> list.filterNot { it.book.id == bookId } }

    /** Takes the book off "Continue listening" without losing the listener's place in it. */
    suspend fun dropFromContinue(bookId: String) =
        change(PROGRESS_KEY, PROGRESS) { list -> list.map { if (it.book.id == bookId) it.copy(dropped = true) else it } }

    suspend fun addBookmark(bookmark: AudiobookBookmark) =
        change(BOOKMARKS_KEY, BOOKMARKS) { list ->
            // Pressed twice at the same place is one bookmark.
            val twice = list.any { it.chapterId == bookmark.chapterId && kotlin.math.abs(it.positionMs - bookmark.positionMs) < 5_000 }
            if (twice) list else (listOf(bookmark) + list).take(MAX_BOOKMARKS)
        }

    suspend fun removeBookmark(bookmark: AudiobookBookmark) = change(BOOKMARKS_KEY, BOOKMARKS) { list -> list - bookmark }

    private suspend fun <T> change(
        key: String,
        serializer: kotlinx.serialization.KSerializer<List<T>>,
        edit: (List<T>) -> List<T>,
    ) = LOCK.withLock {
        val list = decode(dataStoreManager.getString(key).first(), serializer)
        val next = edit(list)
        if (next != list) dataStoreManager.putString(key, json.encodeToString(serializer, next))
    }

    private fun <T> decode(
        raw: String?,
        serializer: kotlinx.serialization.KSerializer<List<T>>,
    ): List<T> = raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyList()

    private companion object {
        const val SAVED_KEY = "audiobook_saved"
        const val PROGRESS_KEY = "audiobook_progress"
        const val BOOKMARKS_KEY = "audiobook_bookmarks"
        const val MAX_PROGRESS = 60
        const val MAX_BOOKMARKS = 300

        /** Each change reads a list and writes it back; two at once would lose one. */
        val LOCK = Mutex()
        val SAVED = ListSerializer(Audiobook.serializer())
        val PROGRESS = ListSerializer(AudiobookProgress.serializer())
        val BOOKMARKS = ListSerializer(AudiobookBookmark.serializer())
    }
}
