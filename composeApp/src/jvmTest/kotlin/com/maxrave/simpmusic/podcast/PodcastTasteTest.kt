package com.maxrave.simpmusic.podcast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PodcastTasteTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun info(
        title: String,
        vararg genres: String,
        ageDays: Long = 5,
        episodes: Int = 40,
    ) = PodcastInfo(OpenPodcastShow(feedUrl = "https://feed/$title", title = title), genres.toList(), now - ageDays * day, episodes)

    @Test
    fun sharedGenresInTheSameLanguageComeFirst() {
        val seed = PodcastSeed(info("رادیو مرز", "Documentary", "Society & Culture"))
        val ranked =
            PodcastTaste.rank(
                seeds = listOf(seed),
                candidates =
                    listOf(
                        info("English documentary", "Documentary", "Society & Culture"),
                        info("پادکست جنایی", "True Crime"),
                        info("مستند فارسی", "Documentary", "Society & Culture"),
                        info("فرهنگ ایران", "Society & Culture"),
                    ),
                known = emptySet(),
                now = now,
            )
        assertEquals(listOf("مستند فارسی", "فرهنگ ایران", "English documentary"), ranked.map { it.show.title })
        assertEquals("رادیو مرز", ranked.first().becauseOf)
    }

    @Test
    fun followedShowsAndTheSeedItselfAreNeverSuggested() {
        val seed = PodcastSeed(info("Seed", "History"))
        val ranked =
            PodcastTaste.rank(
                seeds = listOf(seed),
                candidates = listOf(info("Seed", "History"), info("Followed", "History"), info("New", "History")),
                known = setOf("https://feed/Followed"),
                now = now,
            )
        assertEquals(listOf("New"), ranked.map { it.show.title })
    }

    @Test
    fun aSilentShowRanksUnderALiveOne() {
        val seed = PodcastSeed(info("Seed", "Technology", "Science"))
        val ranked =
            PodcastTaste.rank(
                seeds = listOf(seed),
                candidates =
                    listOf(
                        info("Gone quiet", "Technology", "Science", ageDays = 900),
                        info("Half a match, alive", "Technology"),
                        info("Two episodes", "Technology", "Science", episodes = 2),
                    ),
                known = emptySet(),
                now = now,
            )
        assertEquals("Half a match, alive", ranked.first().show.title)
    }

    @Test
    fun oneSeedDoesNotFillTheWholeList() {
        val seeds = listOf(PodcastSeed(info("A", "History"), weight = 5.0), PodcastSeed(info("B", "Comedy")))
        val candidates = (1..10).map { info("History $it", "History") } + (1..3).map { info("Comedy $it", "Comedy") }
        val ranked = PodcastTaste.rank(seeds, candidates, emptySet(), now, limit = 8, perSeed = 5)
        assertEquals(5, ranked.count { it.becauseOf == "A" })
        assertTrue(ranked.count { it.becauseOf == "B" } == 3)
    }
}
