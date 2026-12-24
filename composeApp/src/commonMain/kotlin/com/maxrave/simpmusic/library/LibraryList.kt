package com.maxrave.simpmusic.library

import com.maxrave.simpmusic.utils.foldForSearch

/** What a thing kept in Your library is. */
enum class LibraryKind { PLAYLIST, ALBUM, ARTIST, PODCAST, AUDIOBOOK }

/** The chips that narrow the one list. */
enum class LibraryFilter { PLAYLISTS, ALBUMS, ARTISTS, PODCASTS, AUDIOBOOKS, DOWNLOADED }

/** The orders of the list. [key] is what is stored, so a renamed constant does not lose the choice. */
enum class LibrarySort(
    val key: String,
) {
    RECENTS("recents"),
    RECENTLY_ADDED("added"),
    ALPHABETICAL("alphabetical"),
    CREATOR("creator"),
    ;

    companion object {
        fun of(key: String?): LibrarySort = entries.firstOrNull { it.key == key } ?: RECENTS
    }
}

/** The collections the app fills by itself; the page draws their own pictures. */
enum class LibrarySpecial { LIKED, DOWNLOADED, MOST_PLAYED, REPLAY_MIX, FOLLOWED }

/** One row or tile of Your library. */
data class LibraryEntry(
    /** Unique over every kind; pins and dates are kept under it. */
    val key: String,
    val kind: LibraryKind,
    val title: String,
    /** The author, the artists, the host; blank for what the listener made. */
    val creator: String = "",
    val image: String? = null,
    /** The pictures of its first songs, one or four, for a playlist without an [image]. */
    val songImages: List<String> = emptyList(),
    /** How many songs it holds, when that is known. */
    val count: Int? = null,
    /** When it was saved, in epoch milliseconds; 0 when nobody wrote it down. */
    val addedAt: Long = 0,
    /** When it was last opened, in epoch milliseconds; 0 for never. */
    val openedAt: Long = 0,
    val downloaded: Boolean = false,
    val special: LibrarySpecial? = null,
    /** Set for a collection that belongs under one chip and would only repeat the list without it. */
    val onlyUnder: LibraryFilter? = null,
    /** Where a tap goes, a destination of the navigation graph. */
    val destination: Any,
)

private fun LibraryEntry.isUnder(filter: LibraryFilter?): Boolean {
    if (onlyUnder != null) return filter == onlyUnder
    return when (filter) {
        null -> true
        LibraryFilter.PLAYLISTS -> kind == LibraryKind.PLAYLIST
        LibraryFilter.ALBUMS -> kind == LibraryKind.ALBUM
        LibraryFilter.ARTISTS -> kind == LibraryKind.ARTIST
        LibraryFilter.PODCASTS -> kind == LibraryKind.PODCAST
        LibraryFilter.AUDIOBOOKS -> kind == LibraryKind.AUDIOBOOK
        LibraryFilter.DOWNLOADED -> downloaded || special == LibrarySpecial.DOWNLOADED
    }
}

/**
 * Whether [query] finds something called [title] by [by]: every word of it is in there, whichever
 * keyboard typed it. "می خوام" finds "می‌خوام" and "میخوام" too, so the words are also tried joined.
 */
fun matchesFolded(
    query: String,
    title: String,
    by: String = "",
): Boolean {
    val wanted = foldForSearch(query)
    if (wanted.isEmpty()) return true
    val text = foldForSearch("$title $by")
    return wanted.split(' ').all { it in text } || wanted.replace(" ", "") in text.replace(" ", "")
}

/**
 * The list as it is shown: what is under [filter] and answers [query], the pinned ones first in the
 * order they were pinned, then the rest in [sort].
 */
fun arrangeLibrary(
    entries: List<LibraryEntry>,
    filter: LibraryFilter?,
    sort: LibrarySort,
    query: String,
    pins: List<String>,
): List<LibraryEntry> {
    val shown = entries.filter { it.isUnder(filter) && matchesFolded(query, it.title, it.creator) }
    val byKey = shown.associateBy { it.key }
    val pinned = pins.mapNotNull { byKey[it] }.distinct()
    val pinnedKeys = pinned.mapTo(HashSet()) { it.key }
    return pinned + shown.filterNot { it.key in pinnedKeys }.sortedWith(order(sort))
}

private fun order(sort: LibrarySort): Comparator<LibraryEntry> =
    when (sort) {
        LibrarySort.RECENTS -> compareByDescending<LibraryEntry> { maxOf(it.openedAt, it.addedAt) }.then(byTitle)
        LibrarySort.RECENTLY_ADDED -> compareByDescending<LibraryEntry> { it.addedAt }.then(byTitle)
        LibrarySort.ALPHABETICAL -> byTitle
        LibrarySort.CREATOR -> compareBy<LibraryEntry> { it.creator.isBlank() }.thenBy { alphabeticalKey(it.creator) }.then(byTitle)
    }

private val byTitle: Comparator<LibraryEntry> = compareBy({ alphabeticalKey(it.title).isEmpty() }, { alphabeticalKey(it.title) }, { it.key })

/**
 * A text whose plain comparison is alphabetical order. Persian's own letters sit at the end of the
 * Arabic block, so sorted as they are, پ would come after ی; each is given its place in the alphabet.
 */
fun alphabeticalKey(text: String): String {
    val folded = foldForSearch(text)
    val out = StringBuilder(folded.length + 4)
    for (ch in folded) {
        when (ch) {
            'پ' -> out.append('ب').append(LAST)
            'چ' -> out.append('ج').append(LAST)
            'ژ' -> out.append('ز').append(LAST)
            'ک' -> out.append(ARABIC_KAF)
            'گ' -> out.append(ARABIC_KAF).append(LAST)
            // Persian ends in و, ه, ی.
            'ه' -> out.append('و').append(LAST)
            'ی' -> out.append(ARABIC_YEH)
            else -> out.append(ch)
        }
    }
    return out.toString()
}

private const val LAST = '\uFFFF'
private const val ARABIC_KAF = '\u0643'
private const val ARABIC_YEH = '\u064A'

/** [pins] with [key] added at the end, or without it when it was there. */
fun toggledPins(
    pins: List<String>,
    key: String,
): List<String> = if (key in pins) pins - key else pins + key

/**
 * Dates for things that carry none (a followed show, a saved book): what is new in [keys] gets [now],
 * the first of the list the newest, and what left is forgotten. On the very first look ([known] is null) nothing
 * is new: everything gets a date too old to matter, still in the list's order.
 */
fun datesAdded(
    known: Map<String, Long>?,
    keys: List<String>,
    now: Long,
): Map<String, Long> {
    val newest = if (known == null) keys.size.toLong() else now
    return keys.withIndex().associate { (index, key) -> key to (known?.get(key) ?: (newest - index)) }
}
