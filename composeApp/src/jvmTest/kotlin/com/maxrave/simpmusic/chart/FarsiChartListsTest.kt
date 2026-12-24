package com.maxrave.simpmusic.chart

import kotlin.test.Test
import kotlin.test.assertEquals

class FarsiChartListsTest {
    private fun song(
        name: String,
        artist: String = "A",
    ) = FarsiChartSong(name, artist, spotify = name, page = "p/$name", image = "i/$artist")

    private fun row(
        name: String,
        artist: String = "A",
    ) = FarsiChartSong(name, artist, page = "p/$name")

    @Test
    fun `what Spotify lacks goes where the chart has it`() {
        val playlist = FarsiChartPlaylist("sad", "Sad", youtube = "x", songs = listOf(song("two"), song("one"), song("three")))
        val other = FarsiChartPlaylist("love", "Love", youtube = "y", songs = listOf(song("elsewhere", "Sasy")))
        val chart = listOf(row("first"), row("one"), row("zakaria", "Sasy, B"), row("next"), row("elsewhere", "Sasy"), row("three"), row("last"), FarsiChartSong("ONE (Remix)", "A", page = "p/one-remix"))
        val whole = FarsiChartLists.whole(playlist, chart, listOf(playlist, other))
        assertEquals(listOf("first", "two", "one", "zakaria", "next", "three", "last"), whole.map { it.title })
        assertEquals("i/Sasy", whole[3].image)
        assertEquals(null, whole[3].spotify)
    }

    @Test
    fun `a top fifty stays as long as it was`() {
        val playlist = FarsiChartPlaylist("top50", "Top", youtube = "x", songs = listOf(song("one"), song("two")))
        assertEquals(listOf("one", "new"), FarsiChartLists.whole(playlist, listOf(row("one"), row("new")), listOf(playlist)).map { it.title })
    }

    @Test
    fun `songs in the order they came out go to the end`() {
        val playlist = FarsiChartPlaylist("new", "New", youtube = "x", songs = listOf(song("hit"), song("other")))
        val chart = listOf(row("today"), row("other"), row("yesterday"), row("hit"))
        assertEquals(listOf("hit", "other", "today", "yesterday"), FarsiChartLists.whole(playlist, chart, listOf(playlist), ranked = false).map { it.title })
    }

    @Test
    fun `a list of the site and a page of it are read alike`() {
        val list = """{"ok":true,"rows":[{"rank":1,"title":"Vali Man","artist":"Shervin Hajipour","url":"https://farsichart.com/songs/v","value":94},{"rank":2,"title":"no page"}]}"""
        assertEquals(listOf(FarsiChartSong("Vali Man", "Shervin Hajipour", page = "https://farsichart.com/songs/v")), FarsiChartLists.parse(FarsiChartLists.of("trending")!!, list, 0))
        val page =
            """<script type="application/ld+json">{"@type":"BreadcrumbList","itemListElement":[]}</script><script type="application/ld+json">{"@graph":[{"@type":"WebPage"},
            {"@type":"CollectionPage","mainEntity":{"@type":"ItemList","itemListElement":[
            {"position":1,"item":{"url":"u/1","name":"Coconut","byArtist":[{"name":"Tohi"},{"name":"Ferixo"}],"datePublished":"2026-12-22"}},
            {"position":2,"item":{"url":"u/2","name":"Old","byArtist":{"name":"X"},"datePublished":"2026-10-22"}}]}}]}</script>"""
        val now = kotlin.time.Instant.parse("2026-12-24T12:00:00Z").toEpochMilliseconds()
        assertEquals(listOf(FarsiChartSong("Coconut", "Tohi, Ferixo", page = "u/1")), FarsiChartLists.parse(FarsiChartLists.of("new")!!, page, now))
        assertEquals(emptyList(), FarsiChartLists.parse(FarsiChartLists.of("new")!!, "<html>", now))
    }
}
