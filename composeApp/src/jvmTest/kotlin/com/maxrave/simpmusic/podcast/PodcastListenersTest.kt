package com.maxrave.simpmusic.podcast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PodcastListenersTest {
    private val day = 86_400_000L
    private val now = 100 * day

    private fun show(name: String) = OpenPodcastShow(title = name, author = "a", feedUrl = "https://feeds.example/$name")

    private fun info(name: String, language: SpokenLanguage? = SpokenLanguage.PERSIAN) = PodcastInfo(show(name), language = language)

    private fun play(name: String, episode: String, daysAgo: Long) = PodcastPlay(show(name), episode, episode, now - daysAgo * day)

    @Test
    fun `the page's own shelf is read, in its order`() {
        fun shelf(title: String, vararg ids: String) =
            """{"contentType":"largeLockup","title":"$title","items":[${ids.joinToString { """{"adamId":"$it","title":"Society"}""" }}]}"""
        val page =
            """<html><script type="application/json" id="serialized-server-data">{"data":[{"data":{"shelves":[{"contentType":"episode","title":"Episodes","items":[{"adamId":"9"}]},""" +
                shelf("More From Channel", "7", "8") + "," + shelf("You Might Also Like", "3", "1", "2") + """]}}]}</script></html>"""
        assertEquals(listOf("3", "1", "2"), PodcastListeners.alsoLiked(page))
        assertEquals(emptyList(), PodcastListeners.alsoLiked("<html></html>"))
    }

    @Test
    fun `one episode is a try, two make a listener`() {
        val plays = listOf(play("tried", "1", 0), play("old", "1", 60), play("old", "2", 61), play("now", "1", 1), play("now", "2", 2), play("again", "1", 1), play("again", "1", 2), play("followed", "1", 30))
        assertEquals(listOf("now", "followed", "old"), PodcastListeners.listenedTo(plays, listOf(show("followed")), now).map { it.title })
    }

    @Test
    fun `known shows, other languages and doubles are left out`() {
        val first = listOf("k", "a", "b", "c", "d").map { info(it) } + info("arabic", SpokenLanguage.ARABIC)
        val second = listOf("a", "b", "c", "d", "e").map { info(it) }
        val shelves = PodcastListeners.shelves(listOf(show("s1") to first, show("s2") to second), listOf(show("k")), setOf(SpokenLanguage.PERSIAN))
        // What is left of the second is one show, and that is no shelf.
        assertEquals(1, shelves.size)
        assertEquals(listOf("a", "b", "c", "d"), shelves.single().shows.map { it.show.title })
        assertTrue(shelves.single().of.title == "s1")
    }
}
