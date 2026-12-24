package com.maxrave.simpmusic.library

import com.maxrave.simpmusic.utils.foldForSearch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okio.Buffer
import okio.Inflater
import okio.inflate
import okio.use
import kotlin.time.Instant

/** A song to bring across, by name: Spotify's own ids mean nothing to YouTube Music. */
@Serializable
data class ImportedSong(
    val title: String,
    /** The main artist first. */
    val artists: List<String>,
    val durationMs: Long = 0,
    /** When it was added on Spotify, in epoch milliseconds; null when the source does not say. */
    val addedAt: Long? = null,
)

/** One list to bring across: a playlist, or the liked songs. */
@Serializable
data class ImportedList(
    /** The same list has the same key next time, which is how a second import updates the first. */
    val key: String,
    /** Blank when the source does not say. */
    val name: String,
    val songs: List<ImportedSong>,
    val image: String? = null,
    /** These songs get a heart instead of a playlist. */
    val liked: Boolean = false,
)

/**
 * Reads the files a listener can get their Spotify library in: Exportify's CSV (one playlist a file, or
 * a zip of them), and the "Download your data" JSON (YourLibrary.json, Playlist1.json, or the whole zip).
 */
object SpotifyExport {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_BYTES = 64L * 1024 * 1024

    /** The lists in [bytes]; empty when it is none of the files above. [fileName] names a CSV's playlist. */
    fun read(
        bytes: ByteArray,
        fileName: String? = null,
    ): List<ImportedList> {
        val lists = if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) readZip(bytes) else readText(bytes.decodeToString(), fileName)
        // Playlist1.json and Playlist2.json may each hold a part, and two playlists may share a name.
        return lists
            .groupBy { it.key }
            .map { (_, same) -> same.first().copy(songs = same.flatMap { it.songs }) }
            .filter { it.songs.isNotEmpty() }
    }

    private fun readZip(bytes: ByteArray): List<ImportedList> {
        val lists = mutableListOf<ImportedList>()
        var left = MAX_BYTES
        for (entry in zipEntries(bytes)) {
            val name = entry.name.substringAfterLast('/')
            val wanted = name.endsWith(".csv", true) || (name.endsWith(".json", true) && (name.startsWith("YourLibrary", true) || name.startsWith("Playlist", true)))
            if (entry.name.endsWith('/') || !wanted) continue
            val text = unpacked(bytes, entry, left) ?: break
            left -= text.size
            lists += readText(text.decodeToString(), name)
        }
        return lists
    }

    private class ZipEntry(
        val name: String,
        /** 0 is stored as it is, 8 is deflated. */
        val method: Int,
        val packedSize: Long,
        /** Where the entry's own header starts in the zip. */
        val headerAt: Long,
    )

    /**
     * The files of a zip in the order they were written, read from the directory at its end.
     * Empty when the directory is missing; a broken one throws, as a broken zip always did.
     */
    private fun zipEntries(zip: ByteArray): List<ZipEntry> {
        // The directory's closing record is the last "PK\5\6"; only a comment of at most 65535 bytes follows it.
        var end = zip.size - 22
        val first = maxOf(0, end - 0xFFFF)
        while (end >= first && zip.u32(end) != 0x06054b50L) end--
        if (end < first) return emptyList()
        var count = zip.u16(end + 10).toLong()
        var at = zip.u32(end + 16)
        if (count == 0xFFFFL || at == 0xFFFFFFFFL) {
            // Zip64: the real numbers are in a longer record, pointed to from just before this one.
            val pointer = end - 20
            if (pointer < 0 || zip.u32(pointer) != 0x07064b50L) return emptyList()
            val record = zip.u64(pointer + 8).toInt()
            if (zip.u32(record) != 0x06064b50L) return emptyList()
            count = zip.u64(record + 32)
            at = zip.u64(record + 48)
        }
        val entries = mutableListOf<ZipEntry>()
        var p = at.toInt()
        while (entries.size < count && zip.u32(p) == 0x02014b50L) {
            val flags = zip.u16(p + 8)
            var packedSize = zip.u32(p + 20)
            val size = zip.u32(p + 24)
            val nameLength = zip.u16(p + 28)
            val extraLength = zip.u16(p + 30)
            var headerAt = zip.u32(p + 42)
            val name = zip.decodeToString(p + 46, p + 46 + nameLength)
            // Zip64 again: a number that did not fit is in the extra field 1, in this order.
            var extra = p + 46 + nameLength
            val extraEnd = extra + extraLength
            while (extra + 4 <= extraEnd) {
                val id = zip.u16(extra)
                val length = zip.u16(extra + 2)
                if (id == 1) {
                    var q = extra + 4
                    if (size == 0xFFFFFFFFL) q += 8
                    if (packedSize == 0xFFFFFFFFL) {
                        packedSize = zip.u64(q)
                        q += 8
                    }
                    if (headerAt == 0xFFFFFFFFL) headerAt = zip.u64(q)
                }
                extra += 4 + length
            }
            // Bit 0 marks an encrypted entry, which was never readable.
            if (flags and 1 == 0) entries += ZipEntry(name, zip.u16(p + 10), packedSize, headerAt)
            p = extraEnd + zip.u16(p + 32)
        }
        return entries.sortedBy { it.headerAt }
    }

    /** The entry's bytes, or null when it is larger than [limit]: a zip can unpack to anything. */
    private fun unpacked(
        zip: ByteArray,
        entry: ZipEntry,
        limit: Long,
    ): ByteArray? {
        val header = entry.headerAt.toInt()
        if (zip.u32(header) != 0x04034b50L) error("not a zip entry")
        val start = header + 30 + zip.u16(header + 26) + zip.u16(header + 28)
        val packed = Buffer().write(zip, start, entry.packedSize.toInt())
        if (entry.method == 0) return if (packed.size > limit) null else packed.readByteArray()
        if (entry.method != 8) error("zip method ${entry.method}")
        val out = Buffer()
        packed.inflate(Inflater(true)).use { source ->
            while (source.read(out, 16L * 1024) != -1L) {
                if (out.size > limit) return null
            }
        }
        return out.readByteArray()
    }

    private fun ByteArray.u16(at: Int): Int = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)

    private fun ByteArray.u32(at: Int): Long = u16(at).toLong() or (u16(at + 2).toLong() shl 16)

    private fun ByteArray.u64(at: Int): Long = u32(at) or (u32(at + 4) shl 32)

    private fun readText(
        text: String,
        fileName: String?,
    ): List<ImportedList> {
        val clean = text.removePrefix("\uFEFF").trimStart()
        return if (clean.startsWith("{")) readJson(clean) else readCsv(clean, fileName)
    }

    /* --------------------------------------------------- Download your data */

    fun readJson(text: String): List<ImportedList> {
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return emptyList()
        val liked =
            root["tracks"].rows().mapNotNull { row ->
                val title = row.text("track") ?: return@mapNotNull null
                ImportedSong(title, listOfNotNull(row.text("artist")))
            }
        val playlists =
            root["playlists"].rows().map { playlist ->
                val name = playlist.text("name").orEmpty()
                val songs =
                    playlist["items"].rows().mapNotNull { item ->
                        val track = (item["track"] ?: item["localTrack"]) as? JsonObject ?: return@mapNotNull null
                        val title = track.text("trackName") ?: return@mapNotNull null
                        ImportedSong(title, listOfNotNull(track.text("artistName")), addedAt = millis(item.text("addedDate")))
                    }
                ImportedList(keyOf(name, songs), name, songs)
            }
        return (if (liked.isEmpty()) emptyList() else listOf(likedList(liked))) + playlists
    }

    fun likedList(songs: List<ImportedSong>) = ImportedList(key = LIKED_KEY, name = "", songs = songs, liked = true)

    private fun JsonElement?.rows(): List<JsonObject> = (this as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    /* ------------------------------------------------------------ Exportify */

    /** A CSV with a header row naming at least a title and an artist column, in any order. */
    fun readCsv(
        text: String,
        fileName: String? = null,
    ): List<ImportedList> {
        val firstLine = text.lineSequence().firstOrNull().orEmpty()
        val rows = csvRows(text, if (',' !in firstLine && ';' in firstLine) ';' else ',')
        val header = rows.firstOrNull()?.map { it.trim().lowercase() } ?: return emptyList()
        val title = header.column("track name", "title", "song", "name") ?: return emptyList()
        val artist = header.column("artist name(s)", "artist name", "artist names", "artists", "artist") ?: return emptyList()
        val duration = header.column("duration (ms)", "track duration (ms)", "duration_ms")
        val added = header.column("added at", "added date")
        val playlist = header.column("playlist name", "playlist")
        val fileTitle = playlistNameOf(fileName)
        return rows
            .drop(1)
            .mapNotNull { row ->
                val name = row.getOrNull(title)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val song =
                    ImportedSong(
                        title = name,
                        artists = splitArtists(row.getOrNull(artist).orEmpty()),
                        durationMs = duration?.let { row.getOrNull(it) }?.trim()?.toLongOrNull() ?: 0,
                        addedAt = added?.let { millis(row.getOrNull(it)?.trim()) },
                    )
                (playlist?.let { row.getOrNull(it) }?.trim()?.takeIf { it.isNotEmpty() } ?: fileTitle) to song
            }.groupBy({ it.first }, { it.second })
            .map { (name, songs) ->
                if (foldForSearch(name) == "liked songs") likedList(songs) else ImportedList(keyOf(name, songs), name, songs)
            }
    }

    private fun List<String>.column(vararg names: String): Int? = names.firstNotNullOfOrNull { name -> indexOf(name).takeIf { it >= 0 } }

    /**
     * Exportify writes several artists as "A;B", and older versions as "A, B" with a comma inside a name
     * written "\,".
     */
    fun splitArtists(cell: String): List<String> {
        val parts = if (';' in cell) cell.split(';') else cell.split(Regex("(?<!\\\\),"))
        return parts.map { it.replace("\\,", ",").trim() }.filter { it.isNotEmpty() }
    }

    /** RFC 4180: cells may be quoted, and a quoted one may hold separators, line breaks and doubled quotes. */
    fun csvRows(
        text: String,
        separator: Char = ',',
    ): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0

        fun endRow() {
            row += cell.toString()
            cell.clear()
            if (row.any { it.isNotEmpty() }) rows += row
            row = mutableListOf()
        }
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && text.getOrNull(i + 1) == '"' -> {
                    cell.append('"')
                    i++
                }
                quoted && ch == '"' -> quoted = false
                quoted -> cell.append(ch)
                ch == '"' -> quoted = true
                ch == separator -> {
                    row += cell.toString()
                    cell.clear()
                }
                ch == '\n' -> endRow()
                ch == '\r' -> Unit
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    /** "my_mix.csv" is the playlist "my mix"; Exportify writes spaces as underscores. */
    fun playlistNameOf(fileName: String?): String =
        fileName
            ?.takeIf { it.endsWith(".csv", ignoreCase = true) }
            ?.dropLast(4)
            // A second download of the same file is "my_mix (1).csv".
            ?.replace(Regex("\\s*\\(\\d+\\)$"), "")
            ?.replace('_', ' ')
            ?.trim()
            .orEmpty()

    /** By name; a list without one is known by its first song, which stays put when songs are added after it. */
    private fun keyOf(
        name: String,
        songs: List<ImportedSong>,
    ): String = "file:" + foldForSearch(name.ifBlank { songs.firstOrNull()?.let { "${it.title} ${it.artists.firstOrNull().orEmpty()}" }.orEmpty() })

    private fun millis(date: String?): Long? {
        if (date.isNullOrBlank()) return null
        val full = if ('T' in date) date else "${date}T00:00:00Z"
        return runCatching { Instant.parse(full).toEpochMilliseconds() }.getOrNull()?.takeIf { it > 0 }
    }

    const val LIKED_KEY = "liked"
}

/**
 * When each song of a liked list was liked, in epoch milliseconds, so Liked songs keeps the list's order:
 * the dates of the source when every song has one, else a second apart, the first song the newest.
 */
fun likedDates(
    songs: List<ImportedSong>,
    now: Long,
): List<Long> {
    val dates = songs.mapNotNull { it.addedAt }
    // A list copied into a new playlist carries the one day of the copying, which says nothing.
    val telling = dates.size == songs.size && (songs.size < 2 || dates.max() - dates.min() > 86_400_000L)
    return if (telling) dates.map { minOf(it, now) } else songs.indices.map { now - it * 1_000L }
}
