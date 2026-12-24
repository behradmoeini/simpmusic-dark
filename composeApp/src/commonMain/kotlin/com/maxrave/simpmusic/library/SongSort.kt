package com.maxrave.simpmusic.library

import com.maxrave.domain.data.entities.SongEntity
import kotlinx.datetime.LocalDateTime

/** The orders of the Liked songs, Downloaded and Most played pages. [key] is what is stored. */
enum class SongSort(
    val key: String,
) {
    RECENTLY_ADDED("added"),
    TITLE("title"),
    ARTIST("artist"),
    MOST_PLAYED("plays"),
    ;

    companion object {
        fun of(key: String?): SongSort? = entries.firstOrNull { it.key == key }
    }
}

/** [songs] in the order of [sort]; [addedAt] is the date the page goes by (liked, downloaded). */
fun sortSongs(
    songs: List<SongEntity>,
    sort: SongSort,
    addedAt: (SongEntity) -> LocalDateTime,
): List<SongEntity> =
    when (sort) {
        SongSort.RECENTLY_ADDED -> songs.sortedByDescending(addedAt)
        SongSort.MOST_PLAYED -> songs.sortedByDescending { it.totalPlayTime }
        SongSort.TITLE -> songs.sortedByKey { alphabeticalKey(it.title) }
        // One artist's songs stay together, by title.
        SongSort.ARTIST ->
            songs
                .sortedByKey { alphabeticalKey(it.title) }
                .sortedByKey { alphabeticalKey(it.artistName?.firstOrNull().orEmpty()) }
    }

/** By [key], what has none last; each key is made once, however many songs there are. */
private fun List<SongEntity>.sortedByKey(key: (SongEntity) -> String): List<SongEntity> =
    map { key(it) to it }
        .sortedWith(compareBy<Pair<String, SongEntity>>({ it.first.isEmpty() }, { it.first }))
        .map { it.second }
