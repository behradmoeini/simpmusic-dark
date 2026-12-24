package com.maxrave.simpmusic

import com.maxrave.simpmusic.recommendation.DeezerArtist
import com.maxrave.simpmusic.recommendation.HomeHistoryLoader
import com.maxrave.simpmusic.viewModel.ArtistPickerViewModel
import kotlin.test.Test
import kotlin.test.assertEquals

class HomeHistoryTest {
    @Test
    fun `tiles take one of each kind in turn after liked songs`() {
        val tiles = HomeHistoryLoader.interleaved(listOf("liked"), listOf(listOf("p1", "p2"), listOf("a1"), listOf("x1", "x2", "x3")), 8)
        assertEquals(listOf("liked", "p1", "a1", "x1", "p2", "x2"), tiles)
    }

    @Test
    fun `the grid never ends on a half row and never passes its limit`() {
        assertEquals(listOf("a", "b"), HomeHistoryLoader.interleaved(emptyList(), listOf(listOf("a", "b", "c")), 8))
        assertEquals(4, HomeHistoryLoader.interleaved(emptyList(), listOf(List(9) { "$it" }), 4).size)
    }

    @Test
    fun `the first screen alternates local and world artists without repeats`() {
        fun a(id: Long) = DeezerArtist(id, "n$id")
        assertEquals(listOf(1L, 2L, 3L), ArtistPickerViewModel.mixed(listOf(a(1), a(3)), listOf(a(2), a(1))).map { it.id })
    }
}
