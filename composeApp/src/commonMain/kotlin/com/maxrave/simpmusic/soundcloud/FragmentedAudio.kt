package com.maxrave.simpmusic.soundcloud

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer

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
        ): String = if (uri.startsWith("http")) uri else URI(address).resolve(uri).toString()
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
        val out = ByteArrayOutputStream(opening.size + sound.sumOf { it.size } + 12 * sound.size + 64)
        out.write(opening)
        val size = 32 + 12 * sound.size
        val index = ByteBuffer.allocate(size)
        index.putInt(size).put("sidx".encodeToByteArray()).putInt(0)
        // Which track, its clock, where it begins, and that the first piece follows right here.
        index.putInt(1).putInt(timescale).putInt(0).putInt(0)
        index.putShort(0).putShort(sound.size.toShort())
        sound.forEachIndexed { i, piece ->
            index.putInt(piece.size).putInt(Math.round(seconds[i] * timescale).toInt())
            // Every piece starts with a point the player can begin at.
            index.putInt(0x90000000.toInt())
        }
        out.write(index.array())
        sound.forEach { out.write(it) }
        return out.toByteArray()
    }

    /** The boxes of [bytes] as (type, start, end); stops at one that does not fit. */
    private fun boxes(
        bytes: ByteArray,
        from: Int = 0,
        to: Int = bytes.size,
    ): List<Triple<String, Int, Int>> {
        val found = mutableListOf<Triple<String, Int, Int>>()
        var at = from
        while (at + 8 <= to) {
            val size = ByteBuffer.wrap(bytes, at, 4).int
            if (size < 8 || at + size > to) break
            found += Triple(bytes.decodeToString(at + 4, at + 8), at, at + size)
            at += size
        }
        return found
    }

    private fun keepSound(piece: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(piece.size)
        boxes(piece).forEach { (type, start, end) -> if (type == "moof" || type == "mdat") out.write(piece, start, end - start) }
        return out.toByteArray()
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
        return if (clock + 4 <= inside.second) ByteBuffer.wrap(opening, clock, 4).int.takeIf { it > 0 } else null
    }
}
