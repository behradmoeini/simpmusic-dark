package com.maxrave.simpmusic.podcast

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PodcastSignalsTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun show(name: String) = OpenPodcastShow(feedUrl = "https://feed/$name", title = name)

    private fun play(
        showName: String,
        title: String,
        ageDays: Long = 1,
    ) = PodcastPlay(show(showName), episodeId = "$showName/$title", episodeTitle = title, at = now - ageDays * day)

    private fun pooled(
        name: String,
        score: Double,
        source: PodcastSource,
        because: String = name,
    ) = PoolShow(PodcastSuggestion(show(name), because, source = source), score, source)

    @Test
    fun topicsComeFromEpisodeTitlesNotShowNames() {
        val plays =
            listOf(
                play("رادیو مرز", "انقلاب مشروطه و رادیو"),
                play("بی‌پلاس", "انقلاب مشروطه از نگاه دیگر"),
                play("بی‌پلاس", "قسمت دوم: انقلاب مشروطه"),
            )
        val topics = PodcastSignals.topics(plays, now).map { it.first }
        assertEquals("انقلاب مشروطه", topics.first())
        assertTrue("رادیو" !in topics, "a show's own name is not a topic")
        assertTrue("قسمت" !in topics, "stopwords are dropped")
    }

    @Test
    fun seenPenaltyFadesButNeverZeroes() {
        assertEquals(1.0, PodcastSignals.seenPenalty(null, now))
        val fresh = PodcastSignals.seenPenalty(PodcastImpression(3, now), now)
        val old = PodcastSignals.seenPenalty(PodcastImpression(3, now - 30 * day), now)
        assertTrue(fresh < old)
        assertTrue(PodcastSignals.seenPenalty(PodcastImpression(100, now), now) >= 0.05)
    }

    @Test
    fun pickShowsCapsOneSource() {
        val pool = (1..30).map { pooled("like$it", 10.0, PodcastSource.LIKE) } + (1..30).map { pooled("ai$it", 1.0, PodcastSource.AI) }
        val picked = PodcastSignals.pickShows(pool, emptyMap(), now, Random(1), count = 20)
        assertEquals(20, picked.size)
        assertTrue(picked.count { it.source == PodcastSource.LIKE } <= 10)
    }

    @Test
    fun pickShowsCapsOneReason() {
        val pool = (1..10).map { pooled("a$it", 5.0, PodcastSource.LIKE, because = "same") } + (1..10).map { pooled("b$it", 1.0, PodcastSource.LIKE, because = "b$it") }
        val picked = PodcastSignals.pickShows(pool, emptyMap(), now, Random(2), count = 10, perReason = 4)
        assertTrue(picked.count { it.becauseOf == "same" } <= 4)
    }

    @Test
    fun differentOpensDrawDifferentRows() {
        val pool = (1..60).map { pooled("s$it", 1.0 + it % 5, PodcastSource.LIKE) }
        val a = PodcastSignals.pickShows(pool, emptyMap(), now, Random(10)).map { it.show.feedUrl }
        val b = PodcastSignals.pickShows(pool, emptyMap(), now, Random(11)).map { it.show.feedUrl }
        assertNotEquals(a, b)
    }

    @Test
    fun aiRepliesAreReadFromTheirJson() {
        val reply = "Sure!\n```json\n{\"searches\": [\"تاریخ ایران\", \"x\", \"history of science\", \"تاریخ ایران\"]}\n```"
        assertEquals(listOf("تاریخ ایران", "history of science"), PodcastAi.parseSearches(reply))
        assertEquals(emptyList<String>(), PodcastAi.parseSearches("no json here"))
        assertNull(PodcastAi.baseUrl("unknown", ""))
        assertEquals("https://example.com/v1", PodcastAi.baseUrl("custom_openai", " https://example.com/v1 "))
    }
}
