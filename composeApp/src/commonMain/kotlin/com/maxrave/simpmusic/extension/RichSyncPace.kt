package com.maxrave.simpmusic.extension

import com.maxrave.domain.data.model.metadata.Line

// Word times in the lyrics databases often run ahead of the singer: a line's words were all lit after
// two seconds of the three until the next line (every line of a Persian song, 2026-12-24). So a line's
// words are spread over the time the line really has. Done while drawing; the lyrics keep their own times.

/** The next line starting later than this many times the line's own length means a break in the singing. */
private const val BREAK_FROM = 2.0

/** Below this the song's word times fill its lines already, and are left as they are. */
private const val TIGHT_BELOW = 1.15

/**
 * How much longer the lines of this song last than their words say, normally: the middle one of its
 * lines, breaks left out. 1 when the words fill their lines.
 */
fun usualLineStretch(lines: List<Line>): Double {
    val ratios =
        lines
            .zipWithNext { line, next ->
                val start = line.startTimeMs.toLongOrNull() ?: return@zipWithNext null
                val end = line.endTimeMs.toLongOrNull() ?: return@zipWithNext null
                val nextStart = next.startTimeMs.toLongOrNull() ?: return@zipWithNext null
                if (end <= start || nextStart <= start) null else (nextStart - start).toDouble() / (end - start)
            }.filterNotNull()
            .filter { it < BREAK_FROM }
            .sorted()
    if (ratios.isEmpty()) return 1.0
    return ratios[ratios.size / 2].takeIf { it >= TIGHT_BELOW } ?: 1.0
}

/**
 * The line with its words slowed so the last one is full as the next line starts. Before a break, or
 * after the last line, they slow by the song's [usual] stretch instead of crawling through the music.
 */
fun ParsedRichSyncLine.stretchedTo(
    nextLineStartMs: Long?,
    usual: Double,
): ParsedRichSyncLine {
    if (usual <= 1.0 || lineEndTimeMs == Long.MAX_VALUE) return this
    val length = lineEndTimeMs - lineStartTimeMs
    if (length <= 0) return this
    val toNext = nextLineStartMs?.let { (it - lineStartTimeMs).toDouble() / length }
    val stretch = if (toNext == null || toNext >= BREAK_FROM) usual else toNext
    if (stretch <= 1.0) return this

    fun later(time: Long) = lineStartTimeMs + ((time - lineStartTimeMs) * stretch).toLong()
    return copy(words = words.map { it.copy(startTimeMs = later(it.startTimeMs)) }, lineEndTimeMs = later(lineEndTimeMs))
}
