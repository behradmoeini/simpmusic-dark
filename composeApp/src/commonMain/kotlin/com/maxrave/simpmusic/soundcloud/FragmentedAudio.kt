package com.maxrave.simpmusic.soundcloud

import com.maxrave.simpmusic.compat.resolveUrl
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.math.roundToLong

/** An HLS playlist of fragmented MP4: one opening piece and the pieces of the song. */
data class HlsList(
    val opening: String?,
    val segments: List<Segment>,
) {
    data class Segment(
        val url: String,
        val seconds: Double,
    )

    companion object {
        fun parse(
            text: String,
            address: String,
        ): HlsList {
            var seconds = 0.0
            val segments = mutableListOf<Segment>()
            var opening: String? = null
            text.lineSequence().map { it.trim() }.forEach { line ->
                when {
                    line.startsWith("#EXT-X-MAP:") -> opening = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1)?.let { resolved(address, it) }
                    // Locked: nothing here may be played.
                    line.startsWith("#EXT-X-KEY") && !line.contains("METHOD=NONE") -> return HlsList(null, emptyList())
                    line.startsWith("#EXTINF:") -> seconds = line.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: 0.0
                    line.isNotEmpty() && !line.startsWith("#") -> segments += Segment(resolved(address, line), seconds)
                }
            }
            return HlsList(opening, segments)
        }

        private fun resolved(
            address: String,
            uri: String,
        ): String = if (uri.startsWith("http")) uri else resolveUrl(address, uri) ?: uri
    }
}

/**
 * Joins the pieces of a fragmented MP4 into one file any player can open and seek in: the opening piece,
 * an index (`sidx`) of where each piece begins, then the pieces with nothing but their sound (`moof` and
 * `mdat`). Without the index a player sees a song as long as its first piece.
 */
object FragmentedAudio {
    private const val AT_ONCE = 6

    suspend fun join(
        list: HlsList,
        read: suspend (String) -> ByteArray,
    ): ByteArray? {
        val opening = read(list.opening ?: return null)
        val pieces =
            coroutineScope {
                val gate = Semaphore(AT_ONCE)
                list.segments.map { async { gate.withPermit { read(it.url) } } }.awaitAll()
            }
        return join(opening, pieces, list.segments.map { it.seconds })
    }

    fun join(
        opening: ByteArray,
        pieces: List<ByteArray>,
        seconds: List<Double>,
    ): ByteArray? {
        val timescale = timescaleOf(opening) ?: return null
        val sound = pieces.map { keepSound(it) }
        if (sound.any { it.isEmpty() }) return null
        val size = 32 + 12 * sound.size
        val out = ByteArray(opening.size + size + sound.sumOf { it.size })
        opening.copyInto(out)
        // Every number is written with its highest byte first, as MP4 has them.
        var at = opening.size
        at = putInt(out, at, size)
        "sidx".encodeToByteArray().copyInto(out, at)
        at += 4
        at = putInt(out, at, 0)
        // Which track, its clock, where it begins, and that the first piece follows right here.
        at = putInt(out, at, 1)
        at = putInt(out, at, timescale)
        at = putInt(out, at, 0)
        at = putInt(out, at, 0)
        at = putShort(out, at, 0)
        at = putShort(out, at, sound.size)
        sound.forEachIndexed { i, piece ->
            at = putInt(out, at, piece.size)
            at = putInt(out, at, ticks(seconds[i] * timescale))
            // Every piece starts with a point the player can begin at.
            at = putInt(out, at, 0x90000000.toInt())
        }
        sound.forEach { piece ->
            piece.copyInto(out, at)
            at += piece.size
        }
        return out
    }

    /** To the nearest whole number, a half going up; what is not a number counts as nothing. */
    private fun ticks(value: Double): Int = if (value.isNaN()) 0 else value.roundToLong().toInt()

    /** Writes [value] at [at] in four bytes and answers where the next thing goes. */
    private fun putInt(
        out: ByteArray,
        at: Int,
        value: Int,
    ): Int {
        out[at] = (value ushr 24).toByte()
        out[at + 1] = (value ushr 16).toByte()
        out[at + 2] = (value ushr 8).toByte()
        out[at + 3] = value.toByte()
        return at + 4
    }

    /** The lower two bytes of [value]. */
    private fun putShort(
        out: ByteArray,
        at: Int,
        value: Int,
    ): Int {
        out[at] = (value ushr 8).toByte()
        out[at + 1] = value.toByte()
        return at + 2
    }

    private fun intAt(
        bytes: ByteArray,
        at: Int,
    ): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or
            ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or
            (bytes[at + 3].toInt() and 0xFF)

    /** The boxes of [bytes] as (type, start, end); stops at one that does not fit. */
    private fun boxes(
        bytes: ByteArray,
        from: Int = 0,
        to: Int = bytes.size,
    ): List<Triple<String, Int, Int>> {
        val found = mutableListOf<Triple<String, Int, Int>>()
        var at = from
        while (at + 8 <= to) {
            val size = intAt(bytes, at)
            if (size < 8 || at + size > to) break
            found += Triple(bytes.decodeToString(at + 4, at + 8), at, at + size)
            at += size
        }
        return found
    }

    private fun keepSound(piece: ByteArray): ByteArray {
        val kept = boxes(piece).filter { it.first == "moof" || it.first == "mdat" }
        val out = ByteArray(kept.sumOf { it.third - it.second })
        var at = 0
        kept.forEach { (_, start, end) ->
            piece.copyInto(out, at, start, end)
            at += end - start
        }
        return out
    }

    /** Ticks per second of the sound track, from `moov/trak/mdia/mdhd`. */
    fun timescaleOf(opening: ByteArray): Int? {
        var inside = 0 to opening.size
        for (type in listOf("moov", "trak", "mdia", "mdhd")) {
            val box = boxes(opening, inside.first, inside.second).firstOrNull { it.first == type } ?: return null
            inside = box.second + 8 to box.third
        }
        val at = inside.first
        // Version 1 writes the two dates before it in eight bytes each.
        val clock = at + 4 + if (opening[at].toInt() == 1) 16 else 8
        return if (clock + 4 <= inside.second) intAt(opening, clock).takeIf { it > 0 } else null
    }
}
