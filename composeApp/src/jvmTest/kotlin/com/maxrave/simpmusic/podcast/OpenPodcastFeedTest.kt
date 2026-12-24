package com.maxrave.simpmusic.podcast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class OpenPodcastFeedTest {
    private val rss =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
          <channel>
            <title>Show &amp; Tell</title>
            <itunes:author>Some Host</itunes:author>
            <itunes:image href="https://example.com/show.jpg"/>
            <description><![CDATA[<p>About the <b>show</b></p>]]></description>
            <item>
              <title>Older</title>
              <guid>ep-1</guid>
              <pubDate>Mon, 02 Mar 2026 08:00:00 +0000</pubDate>
              <itunes:duration>45:30</itunes:duration>
              <enclosure url="https://example.com/1.mp3" type="audio/mpeg" length="1"/>
            </item>
            <item>
              <title>Newer</title>
              <guid>ep-2</guid>
              <pubDate>Mon, 09 Mar 2026 08:00:00 GMT</pubDate>
              <itunes:duration>3725</itunes:duration>
              <itunes:image href="https://example.com/ep2.jpg"/>
              <enclosure url="https://example.com/2.mp3" type="audio/mpeg" length="1"/>
            </item>
            <item>
              <title>Video only</title>
              <enclosure url="https://example.com/3.mp4" type="video/mp4" length="1"/>
            </item>
            <item><title>No audio</title></item>
          </channel>
        </rss>
        """.trimIndent()

    @Test
    fun parsesShowAndAudioEpisodesNewestFirst() {
        val feed = OpenPodcastDirectory.parseFeed("https://example.com/feed", rss.toByteArray(), null)
        assertEquals("Show & Tell", feed.show.title)
        assertEquals("Some Host", feed.show.author)
        assertEquals("https://example.com/show.jpg", feed.show.imageUrl)
        assertEquals("About the show", feed.show.description)
        assertEquals(listOf("Newer", "Older"), feed.episodes.map { it.title })
        val newer = feed.episodes.first()
        assertEquals("ep-2", newer.id)
        assertEquals(3725L, newer.durationSeconds)
        assertEquals("https://example.com/ep2.jpg", newer.imageUrl)
        assertEquals(45L * 60 + 30, feed.episodes[1].durationSeconds)
        assertEquals("https://example.com/show.jpg", feed.episodes[1].imageUrl)
        assertNotNull(newer.pubDateMillis)
    }

    @Test
    fun durations() {
        assertEquals(90L, OpenPodcastDirectory.parseDuration("90"))
        assertEquals(90L, OpenPodcastDirectory.parseDuration("1:30"))
        assertEquals(3661L, OpenPodcastDirectory.parseDuration("01:01:01"))
        assertEquals(null, OpenPodcastDirectory.parseDuration("soon"))
    }

    private fun parse(xml: String) = OpenPodcastDirectory.parseFeed("https://example.com/shows/feed.xml", xml.trimIndent().toByteArray(), null)

    private fun item(
        guid: String,
        audio: String,
        day: Int = 1,
    ) = """<item><title>$guid</title><guid>$guid</guid><pubDate>${"%02d".format(day)} Mar 2026 08:00:00 GMT</pubDate><enclosure url="$audio" type="audio/mpeg"/></item>"""

    @Test
    fun parsesSerialFeedOldestFirst() {
        val feed =
            parse(
                """
                <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd"><channel><title>S</title>
                <itunes:type>Serial</itunes:type>${item("a", "https://e.com/1.mp3")}</channel></rss>
                """,
            )
        assertEquals(true, feed.isSerial)
    }

    @Test
    fun toleratesDoctypeDefaultNamespaceAndRelativeLinks() {
        val feed =
            parse(
                """
                <?xml version="1.0"?>
                <!DOCTYPE rss PUBLIC "-//Netscape//DTD RSS 0.91//EN" "http://example.com/rss.dtd">
                <rss version="2.0" xmlns="http://example.com/ns"><channel><title>T</title>${item("a", "../audio/1 one.mp3")}</channel></rss>
                """,
            )
        assertEquals("T", feed.show.title)
        assertEquals("https://example.com/audio/1%20one.mp3", feed.episodes.single().audioUrl)
    }

    @Test
    fun repairsBareAmpersands() {
        assertEquals("Q & A", parse("<rss><channel><title>Q & A</title>${item("a", "https://e.com/1.mp3")}</channel></rss>").show.title)
    }

    @Test
    fun repeatedGuidsDoNotRepeatIds() {
        val feed =
            parse(
                "<rss><channel><title>T</title>${item("same", "https://e.com/1.mp3", 1)}${item("same", "https://e.com/2.mp3", 2)}" +
                    "${item("other", "https://e.com/3.mp3", 3)}</channel></rss>",
            )
        assertEquals(3, feed.episodes.size)
        assertEquals(3, feed.episodes.map { it.id }.toSet().size)
        assertEquals(3, feed.episodes.map { it.audioId }.toSet().size)
    }

    @Test
    fun anEpisodeKeepsItsPlaceWhenItsFileMoves() {
        val before = parse("<rss><channel><title>T</title>${item("a", "https://old.com/1.mp3")}</channel></rss>").episodes.single()
        val after = parse("<rss><channel><title>T</title>${item("a", "https://new.com/1.mp3")}</channel></rss>").episodes.single()
        assertEquals(true, before.audioId != after.audioId)
        assertEquals(true, sameAudio(before.audioId, after.audioId))
    }

    @Test
    fun parsesAtom() {
        val feed =
            parse(
                """
                <feed xmlns="http://www.w3.org/2005/Atom"><title>Atom show</title><author><name>Host</name></author>
                <entry><id>urn:1</id><title>One</title><published>2026-03-02T08:00:00Z</published>
                <link rel="alternate" href="https://e.com/one"/><link rel="enclosure" type="audio/mpeg" href="https://e.com/1.mp3"/></entry></feed>
                """,
            )
        assertEquals("Atom show" to "Host", feed.show.title to feed.show.author)
        assertEquals("https://e.com/one", feed.episodes.single().link)
        assertNotNull(feed.episodes.single().pubDateMillis)
    }

    @Test
    fun chaptersComeFromTimesInTheNotes() {
        val chapters = OpenPodcastDirectory.chaptersInNotes("Hello\n00:00 Intro\n(12:30) - The guest\n1:02:03 End")
        assertEquals(listOf(0L, 750_000L, 3_723_000L), chapters.map { it.startMs })
        assertEquals(listOf("Intro", "The guest", "End"), chapters.map { it.title })
        assertEquals(emptyList(), OpenPodcastDirectory.chaptersInNotes("We start at\n10:30 sharp"))
    }

    @Test
    fun opmlSurvivesTheRoundTrip() {
        val shows = listOf(OpenPodcastShow("https://e.com/f?a=1&b=2", "Q & \"A\" <1>", "", null))
        assertEquals(shows, Opml.read(Opml.write(shows).toByteArray()))
        assertEquals(emptyList(), Opml.read("not xml".toByteArray()))
    }

    @Test
    fun theSameShowUnderTwoFeeds() {
        val apple = OpenPodcastShow("https://www.e.com/feed/", "The Show", "Some Host", null)
        assertEquals(true, apple.isSameAs(OpenPodcastShow("http://e.com/feed", "x", "", null)))
        assertEquals(true, apple.isSameAs(OpenPodcastShow("https://other.host/1", "The show!", "some host", null)))
        assertEquals(false, apple.isSameAs(OpenPodcastShow("https://other.host/1", "The Show", "", null)))
    }

    @Test
    fun aLongListIsQueuedAroundTheChosenItem() {
        val items = (0 until 1000).toList()
        assertEquals((450..650).toList(), windowAround(items, 500, 50, 150))
        assertEquals((0..152).toList(), windowAround(items, 2, 50, 150))
        assertEquals(listOf(5), windowAround(listOf(5), 0, 50, 150))
    }

    @Test
    fun onlyEpisodesAfterTheLastKnownOneAreNew() {
        val show = OpenPodcastShow("f", "T", "", null)

        fun at(date: Long) = EpisodeSuggestion(show, OpenPodcastEpisode("$date", "", "https://e.com/$date", date, null, null, null))
        assertEquals(listOf(3L), NewEpisodes.unseen(listOf(at(3), at(2)), mapOf("f" to 2L)).map { it.episode.pubDateMillis })
        assertEquals(emptyList(), NewEpisodes.unseen(listOf(at(3)), emptyMap()))
    }
}
