package com.maxrave.simpmusic.audiobook

import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.podcast.OpenPodcastDirectory
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.net.URLEncoder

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
) {
    companion object {
        const val SOURCE_ARCHIVE = "ia"
        const val SOURCE_FEED = "rss"
        const val SOURCE_LIST = "list"
    }
}

data class AudiobookChapter(
    val title: String,
    val audioUrl: String,
    val durationSeconds: Long?,
)

object AudiobookLibrary {
    private const val TAG = "Audiobook"
    private val json = Json { ignoreUnknownKeys = true }
    private val AUDIO_FORMATS = setOf("VBR MP3", "MP3", "64Kbps MP3", "128Kbps MP3")

    @Volatile
    private var cached: AudiobookCatalog? = null

    /** The catalogue, fetched once per process. */
    suspend fun catalog(force: Boolean = false): AudiobookCatalog {
        cached?.takeIf { !force }?.let { return it }
        val text = String(OpenPodcastDirectory.get(AUDIOBOOK_CATALOG_URL), Charsets.UTF_8)
        val catalog = json.decodeFromString(AudiobookCatalog.serializer(), text)
        Logger.i(TAG, "Catalogue ${catalog.updated}: ${catalog.books.size} books, ${catalog.shelves.size} shelves")
        cached = catalog
        return catalog
    }

    /** A book's chapters in reading order: the feed's oldest episode first, a list file's own order, archive.org by file name. */
    suspend fun chapters(book: Audiobook): List<AudiobookChapter> =
        when (book.source) {
            Audiobook.SOURCE_FEED -> feedChapters(book)
            Audiobook.SOURCE_LIST -> parseChapterList(String(OpenPodcastDirectory.get(book.ref), Charsets.UTF_8))
            else -> archiveChapters(book.ref)
        }

    /** The chapters of a "list" book, in the file's order. Entries without a title or a link are skipped. */
    internal fun parseChapterList(text: String): List<AudiobookChapter> {
        val chapters = (json.parseToJsonElement(text).jsonObject["chapters"] as? JsonArray).orEmpty()
        return chapters.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val url = o.str("u")?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            AudiobookChapter(o.str("t") ?: return@mapNotNull null, url, o.str("s")?.toLongOrNull()?.takeIf { it > 0 })
        }
    }

    private suspend fun feedChapters(book: Audiobook): List<AudiobookChapter> {
        val feed = OpenPodcastDirectory.feed(book.ref)
        // A feed lists its newest episode first; a book is read from its oldest.
        return feed.episodes
            .sortedBy { it.pubDateMillis ?: 0L }
            .map { AudiobookChapter(it.title, it.audioUrl, it.durationSeconds) }
    }

    private suspend fun archiveChapters(identifier: String): List<AudiobookChapter> {
        val text = String(OpenPodcastDirectory.get("https://archive.org/metadata/${encode(identifier)}"), Charsets.UTF_8)
        return parseArchiveChapters(identifier, json.parseToJsonElement(text).jsonObject)
    }

    /**
     * The item's own audio files (not the Ogg copies archive.org derives from them), in file-name
     * order with a natural sort, so "Part 2" comes before "Part 10". Track numbers are not used:
     * uploads restart them on every disc.
     */
    internal fun parseArchiveChapters(
        identifier: String,
        item: JsonObject,
    ): List<AudiobookChapter> {
        val files = (item["files"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val audio = files.filter { it.str("format") in AUDIO_FORMATS }
        val originals = audio.filter { it.str("source") == "original" }.ifEmpty { audio }
        val sorted = originals.sortedWith(compareBy(NaturalOrder) { it.str("name").orEmpty() })
        val base = "https://archive.org/download/${encode(identifier)}/"
        val named = sorted.mapNotNull { it.str("title")?.trim() }.filter { it.isNotEmpty() }
        // Uploads often give every file the book's name as its title; then the title says nothing.
        val titlesUseful = named.size == sorted.size && named.toSet().size > sorted.size / 2
        return sorted.mapIndexedNotNull { index, file ->
            val name = file.str("name") ?: return@mapIndexedNotNull null
            val title =
                if (titlesUseful) {
                    file.str("title")!!.trim()
                } else {
                    chapterNumberTitle(index + 1)
                }
            AudiobookChapter(
                title = title,
                audioUrl = base + name.split('/').joinToString("/") { encode(it) },
                durationSeconds = file.str("length")?.let(::parseLength),
            )
        }
    }

    private fun chapterNumberTitle(number: Int): String = "Part $number"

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
            "https://archive.org/advancedsearch.php?q=${URLEncoder.encode(q, "UTF-8")}" +
                "&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=downloads&fl[]=month&fl[]=language&fl[]=description" +
                "&sort[]=${URLEncoder.encode("downloads desc", "UTF-8")}&rows=40&output=json"
        val text = String(OpenPodcastDirectory.get(url), Charsets.UTF_8)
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

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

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
)

/** Saved books and listening progress, kept on this device only. */
class AudiobookStore(
    private val dataStoreManager: DataStoreManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    val saved: Flow<List<Audiobook>> = dataStoreManager.getString(SAVED_KEY).map { decode(it, SAVED) }

    /** Most recently listened first. */
    val progress: Flow<List<AudiobookProgress>> = dataStoreManager.getString(PROGRESS_KEY).map { decode(it, PROGRESS) }

    suspend fun toggleSaved(book: Audiobook) {
        val list = decode(dataStoreManager.getString(SAVED_KEY).first(), SAVED)
        val next = if (list.any { it.id == book.id }) list.filterNot { it.id == book.id } else listOf(book) + list
        dataStoreManager.putString(SAVED_KEY, json.encodeToString(SAVED, next))
    }

    suspend fun progressOf(bookId: String): AudiobookProgress? =
        decode(dataStoreManager.getString(PROGRESS_KEY).first(), PROGRESS).firstOrNull { it.book.id == bookId }

    suspend fun record(
        book: Audiobook,
        chapterIndex: Int,
        chapterCount: Int,
        chapterTitle: String,
        now: Long,
    ) {
        val list = decode(dataStoreManager.getString(PROGRESS_KEY).first(), PROGRESS)
        val before = list.firstOrNull { it.book.id == book.id }
        // Moving on to the next chapter means the one before it was heard out.
        val heard = (before?.chaptersHeard ?: 0) + if (before != null && chapterIndex == before.chapterIndex + 1) 1 else 0
        val entry = AudiobookProgress(book.copy(description = ""), chapterIndex, chapterCount, chapterTitle, now, heard)
        val next = (listOf(entry) + list.filterNot { it.book.id == book.id }).take(MAX_PROGRESS)
        dataStoreManager.putString(PROGRESS_KEY, json.encodeToString(PROGRESS, next))
    }

    suspend fun forget(bookId: String) {
        val list = decode(dataStoreManager.getString(PROGRESS_KEY).first(), PROGRESS)
        dataStoreManager.putString(PROGRESS_KEY, json.encodeToString(PROGRESS, list.filterNot { it.book.id == bookId }))
    }

    private fun <T> decode(
        raw: String?,
        serializer: kotlinx.serialization.KSerializer<List<T>>,
    ): List<T> = raw?.takeIf { it.isNotBlank() }?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() } ?: emptyList()

    private companion object {
        const val SAVED_KEY = "audiobook_saved"
        const val PROGRESS_KEY = "audiobook_progress"
        const val MAX_PROGRESS = 60
        val SAVED = ListSerializer(Audiobook.serializer())
        val PROGRESS = ListSerializer(AudiobookProgress.serializer())
    }
}
