package com.maxrave.simpmusic.recommendation

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpotifyCatalogTest {
    @Test
    fun totpMatchesRfc6238() {
        // RFC 6238 appendix B, SHA-1: 94287082 at T = 59, of which six digits are kept.
        assertEquals("287082", SpotifyCatalog.totp("12345678901234567890".encodeToByteArray(), 59))
        assertEquals("081804", SpotifyCatalog.totp("12345678901234567890".encodeToByteArray(), 1111111109))
    }

    @Test
    fun secretBytesAreXoredWithTheirPositionAndWrittenOut() {
        // 9 xor 9 = 0, 10 xor 10 = 0, 20 xor 11 = 31
        assertEquals("0031", SpotifyCatalog.secretKey(listOf(9, 10, 20)).decodeToString())
    }

    @Test
    fun anEmbedPageGivesItsSongsInOrder() {
        val page =
            """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"trackList":[""" +
                """{"uri":"spotify:track:aaa","title":"Taghdir","subtitle":"Shadmehr Aghili","duration":284746},""" +
                """{"uri":"spotify:track:bbb","title":"Moth To A Flame","subtitle":"Swedish House Mafia, The Weeknd","duration":234000},""" +
                """{"uri":"spotify:episode:ccc","title":"Not a song","subtitle":"Show"}""" +
                """]}}}}}}</script></html>"""
        val songs = SpotifyCatalog.parseEmbed(page)!!
        assertEquals(listOf("aaa", "bbb"), songs.map { it.id })
        assertEquals(listOf("Swedish House Mafia", "The Weeknd"), songs[1].artists)
        assertEquals(234000, songs[1].durationMs)
        assertNull(SpotifyCatalog.parseEmbed("<html></html>"))
    }

    @Test
    fun theTakeOfTheRightLengthWinsAmongSameNames() {
        val results =
            listOf(
                SpotifySong("live", "Khoshgel - Live", listOf("Artist"), 330_000),
                SpotifySong("studio", "Khoshgel", listOf("Artist"), 228_000),
                SpotifySong("band", "Khoshgel", listOf("Artist"), 188_000),
            )
        assertEquals(1, SpotifyCatalog.pickMatch("Artist", "Khoshgel", 229, results))
        assertEquals(2, SpotifyCatalog.pickMatch("Artist", "Khoshgel", 190, results))
    }

    @Test
    fun aPlaylistPageGivesItsSongsAndCountsWhatIsNotOne() {
        val page =
            SpotifyCatalog.parsePlaylistPage(
                Json.parseToJsonElement(
                    """{"data":{"playlistV2":{"__typename":"Playlist","name":"Mix","images":{"items":[{"sources":[{"url":"https://i.scdn.co/image/1"}]}]},""" +
                        """"content":{"totalCount":212,"items":[""" +
                        """{"itemV2":{"data":{"__typename":"Track","uri":"spotify:track:aaa","name":"Taghdir","artists":{"items":[{"uri":"spotify:artist:s","profile":{"name":"Shadmehr"}}]},"trackDuration":{"totalMilliseconds":284746}}}},""" +
                        """{"itemV2":{"data":{"__typename":"Episode","uri":"spotify:episode:e","name":"Talk"}}},""" +
                        """{"itemV2":{"data":null}}]}}}}""",
                ),
            )!!
        assertEquals("Mix", page.name)
        assertEquals("https://i.scdn.co/image/1", page.imageUrl)
        assertEquals(212, page.total)
        assertEquals(3, page.rows)
        assertEquals(SpotifySong("aaa", "Taghdir", listOf("Shadmehr"), 284746, listOf("s")), page.songs.single())
        assertNull(SpotifyCatalog.parsePlaylistPage(Json.parseToJsonElement("""{"data":{"playlistV2":{"__typename":"NotFound","message":"x"}}}""")))
    }

    @Test
    fun aSharedLinkNamesItsPlaylist() {
        val id = "37i9dQZF1DXcBWIGoYBM5M"
        assertEquals(id, SpotifyCatalog.playlistId("Listen: https://open.spotify.com/intl-de/playlist/$id?si=abc"))
        assertEquals(id, SpotifyCatalog.playlistId("spotify:playlist:$id"))
        assertNull(SpotifyCatalog.playlistId("https://open.spotify.com/album/$id"))
    }
}
