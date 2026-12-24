package com.maxrave.simpmusic.library

import com.maxrave.domain.data.entities.SongEntity
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaylistAdderTest {
    private fun song(
        id: String,
        title: String,
        artist: String,
        plays: Long = 0,
        likedOn: Int = 1,
    ) = SongEntity(
        videoId = id,
        artistName = listOf(artist),
        duration = "3:00",
        durationSeconds = 180,
        isAvailable = true,
        isExplicit = false,
        likeStatus = "",
        title = title,
        videoType = "",
        category = null,
        resultType = null,
        totalPlayTime = plays,
        favoriteAt = LocalDateTime(2026, 1, likedOn, 12, 0),
    )

    @Test
    fun `a song, its music video and its live take are told apart`() {
        val playlist = listOf(song("a", "Hello", "Adele"))
        assertEquals(PlaylistAdd.SAME_SONG, playlistAdd(song("a", "Hello", "Adele"), playlist))
        assertEquals(PlaylistAdd.OTHER_VERSION, playlistAdd(song("b", "Hello (Official Video)", "Adele"), playlist))
        assertEquals(PlaylistAdd.NEW, playlistAdd(song("c", "Hello (Live)", "Adele"), playlist))
        assertEquals(PlaylistAdd.NEW, playlistAdd(song("d", "Hello", "Lionel Richie"), playlist))
        assertEquals(PlaylistAdd.NEW, playlistAdd(song("a", "Hello", "Adele"), emptyList()))
    }

    @Test
    fun `songs are put in the order picked`() {
        val songs =
            listOf(
                song("1", "پرواز", "Moein", plays = 5, likedOn = 1),
                song("2", "بهار", "Ebi", plays = 9, likedOn = 3),
                song("3", "Alone", "moein", plays = 1, likedOn = 2),
            )
        fun order(sort: SongSort) = sortSongs(songs, sort) { it.favoriteAt!! }.map { it.videoId }
        assertEquals(listOf("2", "3", "1"), order(SongSort.RECENTLY_ADDED))
        assertEquals(listOf("2", "1", "3"), order(SongSort.MOST_PLAYED))
        assertEquals(listOf("3", "2", "1"), order(SongSort.TITLE))
        assertEquals(listOf("2", "3", "1"), order(SongSort.ARTIST))
    }
}
