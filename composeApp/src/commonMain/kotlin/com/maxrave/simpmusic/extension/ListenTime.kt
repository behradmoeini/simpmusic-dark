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

package com.maxrave.simpmusic.extension

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

// Fork: dates for Listen's own code, on every platform. java.time does not exist on iOS, so the
// recommender, the picks and the podcast reader ask here instead.

/** Today's date where the listener is. */
@OptIn(ExperimentalTime::class)
fun today(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/** Today as days since 1970-01-01, the number the recommender keeps its history by. */
fun todayEpochDay(): Long = today().toEpochDays()

fun localDateOfEpochDay(day: Long): LocalDate = LocalDate.fromEpochDays(day)

/** The Monday of the week [day] falls in, as days since 1970-01-01. */
fun mondayOfEpochDay(day: Long): Long = day - (localDateOfEpochDay(day).dayOfWeek.isoDayNumber - DayOfWeek.MONDAY.isoDayNumber)

fun LocalDate.minusDays(days: Long): LocalDate = minus(DatePeriod(days = days.toInt()))

/** An ISO-8601 instant ("2026-12-24T10:00:00Z") as milliseconds since 1970, or null when it is not one. */
@OptIn(ExperimentalTime::class)
fun isoInstantMillis(text: String): Long? = runCatching { Instant.parse(text).toEpochMilliseconds() }.getOrNull()

/** Seconds since 1970 as an ISO-8601 instant, the form playlist rows keep their "added at" in. */
@OptIn(ExperimentalTime::class)
fun isoInstantOfEpochSecond(seconds: Long): String = Instant.fromEpochSeconds(seconds).toString()

private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

// Hours from UTC for the zone names feeds still write (RFC 822 and a few European ones).
private val ZONES =
    mapOf(
        "gmt" to 0, "ut" to 0, "utc" to 0, "z" to 0, "est" to -5, "edt" to -4, "cst" to -6, "cdt" to -5,
        "mst" to -7, "mdt" to -6, "pst" to -8, "pdt" to -7, "cet" to 1, "cest" to 2, "bst" to 1, "ist" to 1,
        "eet" to 2, "eest" to 3, "aest" to 10, "aedt" to 11, "jst" to 9,
    )

private val FEED_DATE =
    Regex(
        """^(?:[A-Za-z]{3,9},?\s+)?(\d{1,2})\s+([A-Za-z]{3,9})\.?,?\s+(\d{2,4})""" +
            """(?:\s+(\d{1,2}):(\d{2})(?::(\d{2}))?)?(?:\s*([+-]\d{2}:?\d{2}|[A-Za-z]{1,5}))?""",
    )

private val ISO_DATE =
    Regex("""^(\d{4})-(\d{2})-(\d{2})(?:[T\s](\d{2}):(\d{2})(?::(\d{2}))?(?:[.,]\d+)?)?\s*(Z|z|[+-]\d{2}(?::?\d{2})?)?""")

/** Minutes from UTC that [zone] ("+0200", "-05:00", "GMT", "EST") stands for, or null when it is not a zone we know. */
private fun zoneMinutes(zone: String): Int? {
    val z = zone.trim()
    ZONES[z.lowercase()]?.let { return it * 60 }
    val m = Regex("""^([+-])(\d{2}):?(\d{2})?$""").find(z) ?: return null
    val minutes = m.groupValues[2].toInt() * 60 + (m.groupValues[3].toIntOrNull() ?: 0)
    return if (m.groupValues[1] == "-") -minutes else minutes
}

/**
 * A feed's date as milliseconds since 1970: RFC 822 ("Tue, 24 Dec 2026 10:00:00 +0000", with or
 * without the weekday, the seconds or the zone) or ISO 8601 ("2026-12-24T10:00:00Z", "2026-12-24").
 * A date with no zone is read as local time. Null when it is neither.
 */
@OptIn(ExperimentalTime::class)
fun parseFeedDate(value: String): Long? {
    val text = value.trim()
    val year: Int
    val month: Int
    val day: Int
    val hour: Int
    val minute: Int
    val second: Int
    val zone: String
    val rfc = FEED_DATE.find(text)
    val iso = if (rfc == null) ISO_DATE.find(text) else null
    when {
        rfc != null -> {
            val g = rfc.groupValues
            day = g[1].toInt()
            month = MONTHS.indexOf(g[2].take(3).lowercase()) + 1
            year = g[3].toInt().let { if (it < 70) it + 2000 else if (it < 100) it + 1900 else it }
            hour = g[4].toIntOrNull() ?: 0
            minute = g[5].toIntOrNull() ?: 0
            second = g[6].toIntOrNull() ?: 0
            zone = g[7]
        }

        iso != null -> {
            val g = iso.groupValues
            year = g[1].toInt()
            month = g[2].toInt()
            day = g[3].toInt()
            hour = g[4].toIntOrNull() ?: 0
            minute = g[5].toIntOrNull() ?: 0
            second = g[6].toIntOrNull() ?: 0
            zone = g[7]
        }

        else -> return null
    }
    if (month !in 1..12 || hour > 24 || minute > 59 || second > 60) return null
    val date = runCatching { LocalDate(year, month, day) }.getOrNull() ?: return null
    val wallSeconds = date.toEpochDays() * 86_400L + hour * 3600L + minute * 60L + second
    val offset = if (zone.isBlank()) null else zoneMinutes(zone)
    if (offset != null) return (wallSeconds - offset * 60L) * 1000L
    // No zone, or a name we do not know: the listener's own time, as the old reader took it.
    return runCatching {
        kotlinx.datetime
            .LocalDateTime(year, month, day, minOf(hour, 23), minute, minOf(second, 59))
            .toInstant(TimeZone.currentSystemDefault())
            .toEpochMilliseconds()
    }.getOrNull() ?: (wallSeconds * 1000L)
}
