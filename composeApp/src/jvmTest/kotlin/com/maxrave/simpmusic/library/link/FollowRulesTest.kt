package com.maxrave.simpmusic.library.link

import kotlin.test.Test
import kotlin.test.assertEquals

class FollowRulesTest {
    private fun song(id: String) = SourceSong(title = id, videoId = id)

    @Test
    fun `a whole reading replaces what was known`() {
        assertEquals(listOf("b", "c"), FollowRules.merge(listOf(song("a"), song("b")), listOf(song("b"), song("c")), complete = true).map { it.key })
    }

    @Test
    fun `half a reading never takes songs away`() {
        val known = listOf(song("a"), song("b"), song("c"))
        assertEquals(listOf("n", "a", "b", "c"), FollowRules.merge(known, listOf(song("n"), song("a")), complete = false).map { it.key })
        assertEquals(known, FollowRules.merge(known, emptyList(), complete = true))
    }

    @Test
    fun `a song taken out by hand stays out, and one put back is forgiven`() {
        val removed = FollowRules.removedByHand(emptySet(), written = listOf("a", "b"), current = listOf("a"))
        assertEquals(setOf("b"), removed)
        assertEquals(listOf("c", "a"), FollowRules.order(listOf("c", "a", "b"), removed, listOf("a", "b"), listOf("a")))
        assertEquals(emptySet(), FollowRules.removedByHand(removed, listOf("a"), listOf("a", "b")))
    }

    @Test
    fun `songs added here by hand stay after the original's`() {
        assertEquals(listOf("b", "a", "mine"), FollowRules.order(listOf("b", "a"), emptySet(), listOf("a"), listOf("mine", "a")))
    }

    @Test
    fun `a song the original dropped goes`() {
        assertEquals(listOf("a"), FollowRules.order(listOf("a"), emptySet(), listOf("a", "gone"), listOf("a", "gone")))
    }
}
