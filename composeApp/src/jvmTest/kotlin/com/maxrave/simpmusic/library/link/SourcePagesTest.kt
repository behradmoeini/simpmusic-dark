package com.maxrave.simpmusic.library.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourcePagesTest {
    @Test
    fun `an Apple Music page`() {
        val data =
            """{"data":[{"data":{"sections":[
            {"itemKind":"containerDetailHeaderLockup","items":[{"title":"Hits","artwork":{"dictionary":{"url":"https://a/{w}x{h}{c}.{f}"}}}]},
            {"itemKind":"trackLockup","items":[{"title":"One","artistName":"A, B & C","duration":61000,"artwork":{"dictionary":{"url":"https://s/{w}x{h}bb.{f}"}}},{"title":" "}]}
            ]}}]}"""
        val read = SourcePages.appleMusic("ca/pl.x", """<html><script type="application/json" id="serialized-server-data">$data</script></html>""")!!
        assertEquals("Hits", read.name)
        assertEquals("https://a/600x600bb.jpg", read.image)
        assertEquals(listOf(SourceSong("One", listOf("A", "B", "C"), 61, "https://s/544x544bb.jpg")), read.songs)
        assertTrue(read.complete)
        assertNull(SourcePages.appleMusic("ca/pl.x", "<html>changed</html>"))
    }

    @Test
    fun `Deezer's songs and playlists`() {
        val songs = SourcePages.deezerSongs(SourcePages.parse("""{"data":[{"title":"One","duration":200,"time_add":0,"artist":{"name":"A"},"album":{"cover_big":"c"}},{"title":""}]}"""))
        assertEquals(listOf(SourceSong("One", listOf("A"), 200, "c", addedAt = "1970-01-01T00:00:00Z")), songs)
        val lists = SourcePages.deezerPlaylists(SourcePages.parse("""{"data":[{"id":1,"title":"Loved","is_loved_track":true},{"id":2,"title":"Mix","nb_tracks":7,"picture_big":"p"}]}"""))
        assertEquals(listOf("2"), lists.map { it.id })
        assertEquals(7, lists.single().songs)
    }

    @Test
    fun `TIDAL's embed page`() {
        val row =
            """<list-item class="x" product-id="12" index="0" product-type="track"><span slot="title">Tom &amp; Jerry</span>
            <span slot="artist"><a href="/a">A</a>, <a href="/b">B</a></span><time slot="duration"> 3:05 </time></list-item>"""
        val song = SourcePages.tidalSongs("<script>tidalMediaSessionMetadata={\"12\":{\"artwork\":[{\"sizes\":\"640x640\",\"src\":\"pic\"}]}};</script>$row").single()
        assertEquals(SourceSong("Tom & Jerry", listOf("A", "B"), 185, "pic"), song)
    }

    @Test
    fun `a channel's playlists with the way to the next ones`() {
        val page =
            SourcePages.channel(
                SourcePages.parse(
                    """{"metadata":{"channelMetadataRenderer":{"title":"Chan","avatar":{"thumbnails":[{"url":"av"}]}}},
                    "contents":{"rows":[{"lockupViewModel":{"contentId":"PL1","metadata":{"lockupMetadataViewModel":{"title":{"content":"First"}}},
                    "contentImage":{"collectionThumbnailViewModel":{"primaryThumbnail":{"thumbnailViewModel":{"image":{"sources":[{"url":"s"},{"url":"l"}]},
                    "overlays":[{"thumbnailOverlayBadgeViewModel":{"thumbnailBadges":[{"thumbnailBadgeViewModel":{"text":"1,204 videos"}}]}}]}}}}}},
                    {"lockupViewModel":{"contentId":"dQw4w9WgXcQ"}},
                    {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"next"}}}}]}}""",
                ),
            )
        assertEquals("Chan", page.name)
        assertEquals("next", page.next)
        val list = page.playlists.single()
        assertEquals(listOf("PL1", "First", "l", 1204), listOf(list.id, list.name, list.image, list.songs))
    }

    @Test
    fun `a song keeps one key, and a SoundCloud title is taken apart`() {
        assertEquals("soundcloud:5", SourceSong("x", soundCloudId = 5).key)
        assertEquals("abc", SourceSong("x", videoId = "abc", soundCloudId = 5).key)
        val named = SourceSong("Ebi - Khalij", listOf("persianuploads"), soundCloudId = 5).named()
        assertEquals("Khalij", named.title)
        assertEquals("Ebi", named.artists.first())
        assertEquals(3725, SourcePages.seconds("1:02:05"))
        assertNull(SourcePages.seconds("live"))
    }
}
