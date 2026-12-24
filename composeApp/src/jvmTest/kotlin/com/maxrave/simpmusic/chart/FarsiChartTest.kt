package com.maxrave.simpmusic.chart

import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.library.link.SourcePages
import com.maxrave.simpmusic.recommendation.SpotifyCatalog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

class FarsiChartTest {
    private val body =
        """{"playlists":[
        {"id":"top50","name":"Top 50 Persian Songs: This Week’s Chart","name_fa":"۵۰ آهنگ برتر هفته","spotify":"https://open.spotify.com/playlist/5AY1n65pPMeTO6e7Bmo4zp",
         "youtube":"https://www.youtube.com/playlist?list=PLa&x=1","songs":[{"title":"To Baladi Mano","artist":"Sami Beigi",
         "spotify":"https://open.spotify.com/track/499sIf4uprawCQ89wbd14Y","youtube":"https://www.youtube.com/watch?v=dQw4w9WgXcQ"},{"artist":"no title"}]},
        {"id":"art_ebi","name":"بهترین‌های ابی","name_fa":"Best of Ebi | ابی","youtube":"https://www.youtube.com/playlist?list=PLb"},
        {"id":"wedding","name":"Wedding","youtube":"https://www.youtube.com/playlist?list=PLc"},
        {"id":"newrap","name":"New Rap"}]}"""

    @Test
    fun `names in either order, songs with both ids, none without a YouTube copy`() {
        val lists = FarsiChart.parse(SourcePages.parse(body))
        assertEquals(listOf("top50", "art_ebi", "wedding"), lists.map { it.id })
        assertEquals(listOf("PLa", "PLb", "PLc"), lists.map { it.youtube })
        assertEquals("Best of Ebi", lists[1].name)
        assertEquals("بهترین‌های ابی", lists[1].persianName)
        assertEquals(FarsiChartSong("To Baladi Mano", "Sami Beigi", "499sIf4uprawCQ89wbd14Y", "dQw4w9WgXcQ"), lists[0].songs.single())
        assertEquals("5AY1n65pPMeTO6e7Bmo4zp", lists[0].spotify)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg", lists[0].cover)
    }

    @Test
    fun `each goes on its shelf`() {
        assertEquals(listOf(FarsiChartGroup.CHART, FarsiChartGroup.SINGER, FarsiChartGroup.KIND), FarsiChart.parse(SourcePages.parse(body)).map { it.group })
        assertEquals(FarsiChartGroup.CHART, FarsiChartPlaylist("raptop50", "", youtube = "x").group)
    }

    @Test
    fun `the copy that is refilled daily is the one opened`() {
        val cards = FarsiChart.parse(SourcePages.parse(body)).map { it.asCard() }
        assertEquals("5AY1n65pPMeTO6e7Bmo4zp" to LinkService.SPOTIFY, cards[0].id to cards[0].service)
        assertEquals("PLb" to LinkService.YOUTUBE, cards[1].id to cards[1].service)
    }

    @Test
    fun `Iran's covers say what the other countries' say`() {
        fun title(
            id: String,
            name: String,
        ) = FarsiChartPlaylist(id, name, youtube = "x").asChart().cover!!.title
        assertEquals("Top Songs", title("top50", "Top 50 Persian Songs: This Week’s Chart"))
        assertEquals("Hits 2026", title("hits2026", "Persian Hits 2026"))
        assertEquals("New Songs", title("new", "New Persian Songs 2026"))
        assertEquals("Trending Pop", title("trendpop", "Trending Persian Pop 2026"))
        assertEquals("New Rap", title("newrap", "New Persian Rap 2026"))
        assertEquals("Rap Top 50", title("raptop50", "Rap Farsi Top 50"))
        assertEquals("Rap 2026", title("rapyear", "Rap Farsi 2026"))
        assertEquals("Trending", FarsiChartPlaylist("trending", "Trending Persian Songs 2026", youtube = "x").asChart(daily = true).cover!!.title)
    }

    @Test
    fun `an answer that changed shape is no playlists`() {
        assertEquals(emptyList(), FarsiChart.parse(SourcePages.parse("<html>")))
        assertEquals(emptyList(), FarsiChart.parse(SourcePages.parse("[]")))
    }

    @Test
    fun `Iran stands right after the world among the countries`() {
        val body =
            """{"data":{"browse":{"sections":{"items":[
            {"data":{"title":{"transformedLabel":"Weekly Song Charts"}},"sectionItems":{"items":[
             {"content":{"data":{"uri":"spotify:playlist:aaaaaaaaaaaaaaaaaaaaaa","name":"Top Songs - Global","description":"Weekly","images":{"items":[{"sources":[{"url":"https://i/a.jpg"}]}]}}}},
             {"content":{"data":{"uri":"spotify:playlist:bbbbbbbbbbbbbbbbbbbbbb","name":"Top Songs - Argentina"}}},{"content":{"data":{"__typename":"NotFound"}}}]}},
            {"data":{"title":{"transformedLabel":"Daily Song Charts"}},"sectionItems":{"items":[{"content":{"data":{"uri":"spotify:playlist:cccccccccccccccccccccc","name":"Top 50 - Global"}}}]}},
            {"data":{"title":{"transformedLabel":"Now available"}},"sectionItems":{"items":[{"content":{"data":{"uri":"spotify:playlist:dddddddddddddddddddddd","name":"Music Video Charts - Global"}}}]}},
            {"data":{"title":{"transformedLabel":"Daily Viral Charts"}},"sectionItems":{"items":[]}}]}}}}"""
        val spotify = SpotifyCatalog.parseBrowse(Json.parseToJsonElement(body).jsonObject)
        assertEquals(listOf("Weekly Song Charts", "Daily Song Charts", "Now available"), spotify.map { it.title })
        val iran = listOf(FarsiChartPlaylist("top50", "Week", youtube = "PLw"), FarsiChartPlaylist("trending", "Today", youtube = "PLt"))
        val shelves = shelvesWith(spotify, iran)
        assertEquals(listOf(listOf("aaaaaaaaaaaaaaaaaaaaaa", "PLw", "bbbbbbbbbbbbbbbbbbbbbb"), listOf("cccccccccccccccccccccc", "PLt"), listOf("dddddddddddddddddddddd")), shelves.map { shelf -> shelf.cards.map { it.id } })
        assertEquals(ChartCard("aaaaaaaaaaaaaaaaaaaaaa", "Top Songs - Global", "Weekly", "https://i/a.jpg", LinkService.SPOTIFY), shelves[0].cards[0])
        assertEquals(listOf(listOf("aaaaaaaaaaaaaaaaaaaaaa", "bbbbbbbbbbbbbbbbbbbbbb"), listOf("cccccccccccccccccccccc"), listOf("dddddddddddddddddddddd")), shelvesWith(spotify, emptyList()).map { shelf -> shelf.cards.map { it.id } })
    }
}
