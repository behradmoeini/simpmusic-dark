package com.maxrave.simpmusic.viewModel

import com.maxrave.domain.data.model.searchResult.SearchOverview
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchOverviewTest {
    private fun song(
        id: String,
        title: String,
        artist: String = "A",
    ) = SongsResult(null, listOf(Artist(null, artist)), null, null, null, null, false, null, null, title, id, null, "")

    private fun video(
        id: String,
        title: String,
        artist: String = "A",
    ) = VideosResult(listOf(Artist(null, artist)), null, null, null, null, null, title, id, null, null, "")

    @Test
    fun aVideoGoesWhenItsSongIsThereAndALiveTakeStays() {
        val overview =
            SearchOverview(
                top = song("1", "Tehran"),
                topMore = listOf(song("1", "Tehran"), song("2", "Shiraz")),
                items = listOf(song("2", "Shiraz"), video("3", "Tehran (Official Video)"), video("4", "Tehran (Live)"), video("5", "Tehran", "B")),
            ).withoutDoubles()
        assertEquals(listOf("2"), overview.topMore.map { it.resultId() })
        assertEquals(listOf("4", "5"), overview.items.map { it.resultId() })
    }

    @Test
    fun youTubesPodcastsAreLeftOut() {
        val show = PlaylistsResult("x", "MPSP1", "", "", "Podcast", emptyList(), "Show")
        assertEquals(0, SearchOverview(show, emptyList(), listOf(show)).withoutDoubles().let { listOfNotNull(it.top) + it.items }.size)
    }
}
