package com.maxrave.simpmusic.recommendation.picks

import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.library.link.SourceSong
import com.maxrave.simpmusic.podcast.SpokenLanguage
import com.maxrave.simpmusic.recommendation.SimilarMix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaylistPicksTest {
    private val pop = listOf("Shadmehr Aghili", "Ebi", "Sirvan Khosravi", "Googoosh", "Moein")
    private val rap = listOf("Hichkas", "Yas", "Bahram")
    private val popNear = listOf("Mohsen Yeganeh", "Xaniar Khosravi", "Dariush")
    private val turkish = listOf("Tarkan", "Sezen Aksu", "Mustafa Sandal")

    private fun links(names: List<String>) = names.flatMap { a -> names.filter { it != a }.map { b -> SimilarMix.key(a) to (SimilarMix.key(b) to 1.0) } }

    private val adjacency: Map<String, List<Pair<String, Double>>> =
        (links(pop + popNear) + links(rap + "Fadaei") + links(turkish)).groupBy({ it.first }, { it.second })

    private fun taste(refused: Set<String> = emptySet(), played: Set<String> = emptySet()) =
        ListenerTaste.of(
            liked = pop.mapIndexed { i, n -> LikedArtist(SimilarMix.key(n), n, 1.0 - i * 0.1) } + rap.mapIndexed { i, n -> LikedArtist(SimilarMix.key(n), n, 0.5 - i * 0.1) },
            adjacency = adjacency,
            refused = refused.map(SimilarMix::key).toSet(),
            playedKeys = played,
            titles = listOf("گل یخ", "تقدیر", "پوست شیر", "Khalij"),
        )

    private var number = 0

    private fun playlist(vararg artists: Pair<String, Int>, name: String = "list ${number++}", title: (Int) -> String = { "Song $it" }) =
        OpenedPlaylist(LinkService.SPOTIFY, "id${number++}", name, null, artists.flatMap { (artist, n) -> List(n) { artist } }.mapIndexed { i, a -> SourceSong(title(i), listOf(a)) })

    private fun judge(playlist: OpenedPlaylist, taste: ListenerTaste = taste()) = PickScoring.judge(taste, playlist, now = 0)

    @Test
    fun `a playlist of the listener's artists and those near them suits`() {
        val pick = assertNotNull(judge(playlist("Ebi" to 5, "Googoosh" to 4, "Mohsen Yeganeh" to 6, "Dariush" to 5)))
        assertEquals(setOf("Ebi", "Googoosh"), pick.because.toSet())
        assertEquals(20, pick.newSongs)
    }

    @Test
    fun `a title proves nothing`() {
        assertNull(judge(playlist("Nobody" to 15, "Unknown Band" to 15, name = "Best of Shadmehr Aghili and Ebi")))
        assertNotNull(judge(playlist("Ebi" to 8, "Shadmehr Aghili" to 8, "Moein" to 8, name = "🌙")))
    }

    @Test
    fun `strangers around one favourite are not enough`() {
        assertNull(judge(playlist("Ebi" to 4, "A" to 8, "B" to 8, "C" to 8)))
    }

    @Test
    fun `an artist's own list is left out, one already heard falls behind`() {
        val mixed = assertNotNull(judge(playlist("Ebi" to 7, "Googoosh" to 7, "Moein" to 7)))
        assertNull(judge(playlist("Ebi" to 19, "Googoosh" to 2)))
        val heard = List(21) { SimilarMix.trackKey("Ebi", "Song $it") + "" }.toSet() + List(21) { SimilarMix.trackKey("Googoosh", "Song $it") } + List(21) { SimilarMix.trackKey("Moein", "Song $it") }
        val known = assertNotNull(judge(playlist("Ebi" to 7, "Googoosh" to 7, "Moein" to 7), taste(played = heard)))
        assertEquals(0, known.newSongs)
        assertTrue(known.score < mixed.score / 2)
    }

    @Test
    fun `Arabic songs are not for someone who listens to Persian`() {
        assertNull(judge(playlist("Ebi" to 10, "Googoosh" to 8, "Moein" to 4, title = { if (it % 3 == 0) "أغنية الحب في الليل $it" else "گل یخ $it" })))
        assertNotNull(judge(playlist("Ebi" to 10, "Googoosh" to 8, "Moein" to 4, title = { "گل یخ $it" })))
        assertFalse(SpokenLanguage.ARABIC in taste().languages)
    }

    @Test
    fun `an artist who was turned down keeps their playlists away`() {
        assertNull(judge(playlist("Moein" to 10, "Ebi" to 12), taste(refused = setOf("Moein"))))
    }

    @Test
    fun `one name in two alphabets is one artist`() {
        assertEquals("Shadmehr Aghili", taste().likedArtist("شادمهر عقیلی")?.name)
    }

    @Test
    fun `each side of the taste gets its place and the same songs come once`() {
        val taste = taste()
        assertTrue(taste.groups.size >= 2, "${taste.groups}")
        val same = playlist("Ebi" to 8, "Googoosh" to 8, "Moein" to 8)
        val judged =
            listOf(
                same,
                same.copy(id = "copy", name = "The same again"),
                playlist("Shadmehr Aghili" to 8, "Sirvan Khosravi" to 8, "Mohsen Yeganeh" to 6, title = { "Other $it" }),
                playlist("Hichkas" to 7, "Yas" to 7, "Fadaei" to 6, title = { "Rap $it" }),
            ).map { assertNotNull(judge(it, taste)) }
        val chosen = PickScoring.choose(judged, taste, 3)
        assertEquals(3, chosen.size)
        assertEquals(1, chosen.count { it.songKeys == judged[0].songKeys })
        assertTrue(chosen.any { "Hichkas" in it.because })
    }

    @Test
    fun `a scene reached by one link stays far, one tied to the listener's own is near`() {
        val turkishScene = turkish + listOf("Ajda Pekkan", "Sertab Erener", "Kenan Dogulu", "Hadise", "Murat Boz")
        val bridge = SimilarMix.key("Moein") to (SimilarMix.key("Tarkan") to 0.3)
        val map = (links(pop + popNear) + links(turkishScene) + bridge).groupBy({ it.first }, { it.second })
        val taste =
            ListenerTaste.of(pop.map { LikedArtist(SimilarMix.key(it), it, 1.0) }, map, emptySet(), emptySet(), emptyList())
        assertTrue(taste.nearness("Dariush") > 0.6)
        assertTrue(taste.nearness("Tarkan") < 0.2)
    }

    @Test
    fun `a playlist nobody opens rests, and comes back after three weeks`() {
        val ignored = PickHistory(shownOn = setOf(1, 2, 3, 4))
        assertFalse(PickRest.rests(ignored, 4))
        assertTrue(PickRest.rests(ignored, 5))
        assertFalse(PickRest.rests(ignored, 26))
        assertFalse(PickRest.rests(ignored.copy(openedOn = 3), 5))
        assertEquals(emptyMap(), PickRest.pruned(mapOf("a" to ignored), 200))
    }

    @Test
    fun `playlists like one that was turned down lose most of their score`() {
        assertEquals(0.4, PickRest.likeness(setOf("a", "b"), listOf(setOf("a", "b", "c"))), 1e-9)
        assertEquals(1.0, PickRest.likeness(setOf("a"), emptyList()), 1e-9)
    }
}
