/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.maxrave.simpmusic.ui.screen.other

import com.maxrave.domain.extension.epochMillisToLocalDateTime
import com.maxrave.domain.extension.now
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.expect.shareImage
import com.maxrave.simpmusic.getPlatform
import com.maxrave.simpmusic.utils.VersionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.datetime.number
import kotlin.time.Instant

// Reading back the files Logger.enableFileLogging writes: parsing, tailing and exporting.
// The screen that shows them is AppLogScreen.

/** One entry of the on-disk log: its head line, plus whatever followed it (a stack trace). */
internal data class LogLine(
    val id: Long,
    val epochMillis: Long,
    val level: Char,
    val tag: String,
    val message: String,
    val detail: String,
) {
    val isError get() = level == 'E' || level == 'A'

    fun matches(query: String): Boolean =
        query.isBlank() || tag.contains(query, ignoreCase = true) || message.contains(query, ignoreCase = true)

    fun render(): String =
        buildString {
            append(clockTime(epochMillis)).append(' ').append(level).append('/').append(tag).append(": ").append(message)
            if (detail.isNotEmpty()) append('\n').append(detail)
        }
}

internal fun levelRank(level: Char): Int = "VDIWEA".indexOf(level)

/**
 * Follows one rolling log ([Logger.logFiles]) the way `tail -f` follows a file: the first call
 * reads every file of it, later calls only what was appended to the live file since. Not
 * thread-safe; one caller at a time.
 */
internal class LogTail(
    private val name: String,
    private val keep: Int,
) {
    private var liveOffset = -1L
    private var nextId = 0L

    var lines: List<LogLine> = emptyList()
        private set

    /** Forgets what was read; the next [poll] takes every file again from the top. */
    fun reset() {
        liveOffset = -1L
        lines = emptyList()
    }

    /** True when [lines] changed. */
    fun poll(): Boolean {
        val files = Logger.logFiles(name)
        val live = files.lastOrNull() ?: return false
        val size = logFileLength(live)
        return when {
            // First read, or the live file rolled over and started again from empty.
            liveOffset < 0 || size < liveOffset -> {
                reload(files)
                true
            }

            size == liveOffset -> false

            else -> {
                val (text, end) = readCompleteLines(live, liveOffset)
                liveOffset = end
                if (text.isEmpty()) return false
                append(text)
                true
            }
        }
    }

    private fun reload(files: List<String>) {
        nextId = 0
        // Only the end of the log is read: the screen keeps [keep] lines, and the files together hold
        // several megabytes, which is a lot to allocate as one string.
        val (liveText, end) = tailOf(files.last(), LOG_TAIL_BYTES)
        liveOffset = end
        var text = liveText
        for (older in files.dropLast(1).asReversed()) {
            val room = LOG_TAIL_BYTES - text.length
            if (room <= 0) break
            text = tailOf(older, room).first + text
        }
        lines = emptyList()
        append(text)
    }

    private fun append(text: String) {
        val parsed = parseLog(text, nextId)
        nextId += parsed.lines.size
        var current = lines
        // A read can end between a head line and its stack trace; the rest belongs to the last entry.
        if (parsed.leading.isNotEmpty() && current.isNotEmpty()) {
            val last = current.last()
            val detail = listOf(last.detail, parsed.leading).filter(String::isNotEmpty).joinToString("\n")
            current = current.dropLast(1) + last.copy(detail = detail)
        }
        lines = (current + parsed.lines).takeLast(keep)
    }
}

/** How much of the end of the log is read at once. */
private const val LOG_TAIL_BYTES = 1_500_000

/**
 * The last [maxBytes] of the file at [path] as whole lines (a first line cut by the limit is dropped),
 * and the offset just past the last complete line.
 */
private fun tailOf(
    path: String,
    maxBytes: Int,
): Pair<String, Long> {
    if (!logFileExists(path)) return "" to 0L
    val start = (logFileLength(path) - maxBytes).coerceAtLeast(0)
    val (text, end) = readCompleteLines(path, start)
    return (if (start > 0) text.substringAfter('\n', "") else text) to end
}

/** The end of every file in [paths] (oldest first), at most [maxBytes] in all. */
private fun tailOfAll(
    paths: List<String>,
    maxBytes: Int,
): String {
    var text = ""
    for (path in paths.asReversed()) {
        val room = maxBytes - text.length
        if (room <= 0) break
        text = tailOf(path, room).first + text
    }
    return text
}

// File access: java.io on Android and Desktop (AppLogFiles.android.kt / AppLogFiles.jvm.kt), okio on iOS.
internal expect fun logFileExists(path: String): Boolean

internal expect fun logFileLength(path: String): Long

internal expect fun readLogFileText(path: String): String

/** Everything from [from] to the last complete line, and the offset just past it. */
internal expect fun readCompleteLines(
    path: String,
    from: Long,
): Pair<String, Long>

private class ParsedLog(
    val leading: String,
    val lines: List<LogLine>,
)

// "2026-10-06T07:02:31.802Z I/Tag: message" — RollingFileLogWriter's timestamp, then the
// "L/Tag: message" that Logger's LogLineFormatter writes.
private val HEAD_LINE = Regex("""^(\S+) ([VDIWEA])/([^:]*): (.*)$""")

private fun parseLog(
    text: String,
    firstId: Long,
): ParsedLog {
    val leading = StringBuilder()
    val lines = ArrayList<LogLine>()
    var head: MatchResult? = null
    var time = 0L
    val detail = StringBuilder()

    fun close() {
        val match = head ?: return
        lines +=
            LogLine(
                id = firstId + lines.size,
                epochMillis = time,
                level = match.groupValues[2].first(),
                tag = match.groupValues[3],
                message = match.groupValues[4],
                detail = detail.toString().trimEnd(),
            )
        detail.clear()
    }

    for (line in text.lineSequence()) {
        val raw = if (line.length > MAX_LOG_LINE_CHARS) line.take(MAX_LOG_LINE_CHARS) else line
        val match = HEAD_LINE.matchEntire(raw)
        val millis = match?.let { runCatching { Instant.parse(it.groupValues[1]).toEpochMilliseconds() }.getOrNull() }
        if (match != null && millis != null) {
            close()
            head = match
            time = millis
        } else if (raw.isNotBlank()) {
            (if (head == null) leading else detail).appendLine(raw)
        }
    }
    close()
    return ParsedLog(leading.toString().trimEnd(), lines)
}

/** `HH:mm:ss.SSS` for today, with the date in front for anything older. */
internal fun clockTime(epochMillis: Long): String {
    val time = epochMillisToLocalDateTime(epochMillis)
    val today = now().date
    val clock =
        "${time.hour.pad()}:${time.minute.pad()}:${time.second.pad()}.${(time.nanosecond / 1_000_000).toString().padStart(3, '0')}"
    return if (time.date == today) clock else "${time.day.pad()}/${time.month.number.pad()} $clock"
}

private fun Int.pad(): String = toString().padStart(2, '0')

// The short report: what is needed to see why a song did not play, and nothing else.
private val SHORT_REPORT_LINE = Regex("""^\S+ ([WEA]/|I/(SpotifyMatch|Stream|Audiobook|OpenPodcast|YouTubeMatch\w*|ForkUpdate)\b)""")
private const val SHORT_REPORT_LINES = 250

/** The most log an export reads: the files can hold far more than fits in memory as one string. */
private const val EXPORT_TAIL_BYTES = 4_000_000
private const val SHORT_REPORT_CRASH_CHARS = 24_000

/**
 * Every log file, oldest first, as one redacted text file handed to [shareImage]. [short] keeps
 * only the last [SHORT_REPORT_LINES] lines about finding and starting songs, plus warnings and
 * errors: small enough to paste into a chat.
 */
internal suspend fun exportLog(
    chooserTitle: String,
    short: Boolean = false,
): Boolean {
    if (short) {
        val bytes =
            withContext(Dispatchers.IO) {
                runCatching {
                    val lines =
                        tailOfAll(Logger.logFiles(Logger.APP_LOG), EXPORT_TAIL_BYTES)
                            .lineSequence()
                            .map { it.take(MAX_LOG_LINE_CHARS) }
                            .filter { SHORT_REPORT_LINE.containsMatchIn(it) }
                            .toList()
                            .takeLast(SHORT_REPORT_LINES)
                    // Stack traces of crashes, written by the Android app's CrashRecorder beside the logs.
                    val crashes =
                        Logger
                            .logFiles(Logger.APP_LOG)
                            .firstOrNull()
                            ?.let { it.substring(0, it.lastIndexOfAny(charArrayOf('/', '\\')) + 1) + "crash.log" }
                            ?.takeIf(::logFileExists)
                            ?.let(::readLogFileText)
                            ?.takeLast(SHORT_REPORT_CRASH_CHARS)
                    buildString {
                        appendLine("Listen ${VersionManager.getVersionName()} · ${getPlatform().osName()} · short report")
                        if (!crashes.isNullOrBlank()) {
                            appendLine("===== crashes =====")
                            appendLine(redactLog(crashes))
                            appendLine("===== log =====")
                        }
                        // Shortened after the check, so that no secret is cut into something unrecognisable.
                        lines.forEach { appendLine(redactLog(it).take(400)) }
                    }.encodeToByteArray()
                }.getOrNull()
            } ?: return false
        return shareImage(bytes, "listen-short-report.txt", chooserTitle, mimeType = "text/plain")
    }
    val bytes =
        withContext(Dispatchers.IO) {
            runCatching {
                buildString {
                    appendLine("Listen ${VersionManager.getVersionName()} · ${getPlatform().osName()}")
                    for (name in listOf(Logger.APP_LOG, Logger.ERROR_LOG)) {
                        appendLine()
                        appendLine("===== $name.log =====")
                        append(redactLog(tailOfAll(Logger.logFiles(name), EXPORT_TAIL_BYTES)))
                    }
                }.encodeToByteArray()
            }.getOrNull()
        } ?: return false
    val stamp = now()
    val fileName =
        "simpmusic-log-${stamp.year}${stamp.month.number.pad()}${stamp.day.pad()}-" +
            "${stamp.hour.pad()}${stamp.minute.pad()}${stamp.second.pad()}.txt"
    return shareImage(bytes, fileName, chooserTitle, mimeType = "text/plain")
}
