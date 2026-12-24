package com.maxrave.simpmusic.recommendation.picks

import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.library.link.SourceSong
import com.maxrave.simpmusic.recommendation.SimilarMix
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaylistKinshipTest {
    private val mine = listOf("Shadmehr Aghili", "Ebi", "Moein")
    private val nearby = listOf("Dariush", "Siavash Ghomayshi")

    private fun links(names: List<String>) = names.flatMap { a -> names.filter { it != a }.map { b -> SimilarMix.key(a) to (SimilarMix.key(b) to 1.0) } }

    private val near =
        ListenerTaste.of(
            liked = mine.map { LikedArtist(SimilarMix.key(it), it, 1.0) },
            adjacency = links(mine + nearby).groupBy({ it.first }, { it.second }),
            refused = emptySet(),
            playedKeys = emptySet(),
            titles = listOf("گل یخ", "تقدیر", "پوست شیر"),
        )

    private fun list(name: String, vararg artists: Pair<String, Int>, title: (Int) -> String = { "Song $it" }) =
        OpenedPlaylist(LinkService.SPOTIFY, name, name, null, artists.flatMap { (artist, n) -> List(n) { artist } }.mapIndexed { i, a -> SourceSong(title(i), listOf(a)) })

    private val source = list("Persian Sad Songs", "Shadmehr Aghili" to 8, "Ebi" to 6, "Moein" to 6, title = { "Mine $it" })

    private fun judge(other: OpenedPlaylist) = PlaylistKinship.judge(near, source, other)

    @Test
    fun `what a name says is read in Persian and English alike`() {
        assertEquals(setOf(PlaylistMeaning.SAD), PlaylistMeaning.of("آهنگ‌های غمگین 💔"))
        assertTrue(PlaylistMeaning.WORKOUT in PlaylistMeaning.of("Persian Workout | باشگاه"))
        assertTrue(PlaylistMeaning.RAP in PlaylistMeaning.of("Persian Hip-Hop"))
        // Whole words only: "Unwind" is no "wind", "Trapped" no trap.
        assertFalse(PlaylistMeaning.RAP in PlaylistMeaning.of("Trapped"))
        assertEquals(emptySet(), PlaylistMeaning.of("Gooshyar"))
    }

    @Test
    fun `a sad and a party playlist clash, a sad and a love one do not`() {
        assertTrue(PlaylistMeaning.clash(setOf(PlaylistMeaning.SAD), setOf(PlaylistMeaning.PARTY)))
        assertTrue(PlaylistMeaning.clash(setOf(PlaylistMeaning.PARTY), setOf(PlaylistMeaning.SAD)))
        assertFalse(PlaylistMeaning.clash(setOf(PlaylistMeaning.SAD), setOf(PlaylistMeaning.LOVE)))
        assertFalse(PlaylistMeaning.clash(setOf(PlaylistMeaning.OLD, PlaylistMeaning.NEW), setOf(PlaylistMeaning.NEW)))
    }

    @Test
    fun `a search is made of the name's own words`() {
        assertEquals("persian sad songs", PlaylistMeaning.query("Persian Sad Songs 2026 😢 | غمگین"))
        assertEquals("آهنگ های ورزشی", PlaylistMeaning.query("آهنگ های ورزشی | دویدن"))
        assertEquals("", PlaylistMeaning.query("🌙"))
    }

    @Test
    fun `a scene is called what the playlists around its artists call it`() {
        val around =
            listOf(
                listOf("Persian Party 2026", "Best of Ebi", "آهنگ های ایرانی"),
                listOf("Persian hits 🇮🇷", "Ebi & Friends", "ایرانی قدیمی"),
                listOf("Persian Sad Songs", "My car"),
            )
        assertEquals(listOf("persian", "ایرانی"), PlaylistMeaning.sceneWords(around, listOf("Ebi")))
        assertEquals(emptyList(), PlaylistMeaning.sceneWords(emptyList(), emptyList()))
    }

    @Test
    fun `of the same singers the one that means the same is closer`() {
        val sad = assertNotNull(judge(list("غمگین", "Ebi" to 8, "Moein" to 6, "Dariush" to 6)))
        val party = assertNotNull(judge(list("Dance Party", "Ebi" to 8, "Moein" to 6, "Dariush" to 6)))
        assertTrue(sad.score > party.score)
    }

    @Test
    fun `the same name with strangers in it is not close`() {
        assertNull(judge(list("Persian Sad Songs", "A" to 10, "B" to 10)))
    }

    @Test
    fun `the same songs under another name are no discovery`() {
        assertNull(judge(source.copy(id = "x", name = "Copy")))
        assertNull(judge(list("Best of Ebi", "Ebi" to 20)))
    }

    @Test
    fun `twins are shown once`() {
        val a = assertNotNull(judge(list("One", "Ebi" to 10, "Moein" to 10)))
        val twin = assertNotNull(judge(list("Two", "Ebi" to 10, "Moein" to 10)))
        val other = assertNotNull(judge(list("Three", "Dariush" to 10, "Moein" to 10, title = { "Other $it" })))
        assertEquals(2, PlaylistKinship.choose(listOf(a, twin, other), 5).size)
    }
}
