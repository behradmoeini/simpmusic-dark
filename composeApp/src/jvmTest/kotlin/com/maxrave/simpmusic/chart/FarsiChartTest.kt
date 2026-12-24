package com.maxrave.simpmusic.chart

import com.maxrave.simpmusic.library.link.SourcePages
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
    fun `an answer that changed shape is no playlists`() {
        assertEquals(emptyList(), FarsiChart.parse(SourcePages.parse("<html>")))
        assertEquals(emptyList(), FarsiChart.parse(SourcePages.parse("[]")))
    }
}
