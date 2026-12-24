package com.maxrave.simpmusic.library.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PastedLinkTest {
    private fun playlist(service: LinkService, id: String) = PastedLink.Playlist(service, id)

    private fun profile(service: LinkService, id: String) = PastedLink.Profile(service, id)

    @Test
    fun `playlists of every service`() {
        val cases =
            mapOf(
                "https://open.spotify.com/playlist/5AY1n65pPMeTO6e7Bmo4zp?si=abc" to playlist(LinkService.SPOTIFY, "5AY1n65pPMeTO6e7Bmo4zp"),
                "https://open.spotify.com/intl-de/playlist/5AY1n65pPMeTO6e7Bmo4zp" to playlist(LinkService.SPOTIFY, "5AY1n65pPMeTO6e7Bmo4zp"),
                "spotify:playlist:5AY1n65pPMeTO6e7Bmo4zp" to playlist(LinkService.SPOTIFY, "5AY1n65pPMeTO6e7Bmo4zp"),
                "https://music.youtube.com/playlist?list=PLabc_-123&si=x" to playlist(LinkService.YOUTUBE, "PLabc_-123"),
                "youtube.com/watch?v=dQw4w9WgXcQ&list=PLabc" to playlist(LinkService.YOUTUBE, "PLabc"),
                "https://youtu.be/dQw4w9WgXcQ?list=PLabc" to playlist(LinkService.YOUTUBE, "PLabc"),
                "https://music.youtube.com/browse/VLPLabc" to playlist(LinkService.YOUTUBE, "PLabc"),
                "https://soundcloud.com/some-one/sets/night-drive?utm=1" to playlist(LinkService.SOUNDCLOUD, "some-one/sets/night-drive"),
                "https://soundcloud.com/some-one/sets/night-drive/s-AbC" to playlist(LinkService.SOUNDCLOUD, "some-one/sets/night-drive/s-AbC"),
                "https://music.apple.com/ca/playlist/todays-hits/pl.f4d106fed2bd41149aaacabb233eb5eb" to playlist(LinkService.APPLE_MUSIC, "ca/pl.f4d106fed2bd41149aaacabb233eb5eb"),
                "https://www.deezer.com/en/playlist/3155776842" to playlist(LinkService.DEEZER, "3155776842"),
                "https://tidal.com/browse/playlist/36EA71A8-445e-41a4-82ab-6628c581535d" to playlist(LinkService.TIDAL, "36ea71a8-445e-41a4-82ab-6628c581535d"),
            )
        cases.forEach { (text, expected) -> assertEquals(expected, PastedLink.of(text), text) }
    }

    @Test
    fun `profiles and channels`() {
        assertEquals(profile(LinkService.SPOTIFY, "31xtmpfhpw4qo2fvz36tjq3oktzm"), PastedLink.of("https://open.spotify.com/user/31xtmpfhpw4qo2fvz36tjq3oktzm"))
        assertEquals(profile(LinkService.YOUTUBE, "@someone"), PastedLink.of("https://www.youtube.com/@someone/playlists"))
        assertEquals(profile(LinkService.YOUTUBE, "channel/UCabc"), PastedLink.of("https://music.youtube.com/channel/UCabc"))
        assertEquals(profile(LinkService.SOUNDCLOUD, "some-one"), PastedLink.of("https://m.soundcloud.com/some-one"))
        assertEquals(profile(LinkService.SOUNDCLOUD, "some-one"), PastedLink.of("https://soundcloud.com/some-one/sets"))
        assertEquals(profile(LinkService.DEEZER, "42"), PastedLink.of("https://www.deezer.com/profile/42/playlists"))
    }

    @Test
    fun `words around the link do not matter`() {
        assertEquals(
            playlist(LinkService.SPOTIFY, "5AY1n65pPMeTO6e7Bmo4zp"),
            PastedLink.of("این رو گوش کن: https://open.spotify.com/playlist/5AY1n65pPMeTO6e7Bmo4zp، خیلی خوبه"),
        )
    }

    @Test
    fun `short links are followed and unreadable services are named`() {
        assertEquals(PastedLink.Short("https://on.soundcloud.com/AbC12"), PastedLink.of("on.soundcloud.com/AbC12"))
        assertEquals(PastedLink.Short("https://link.deezer.com/s/xyz"), PastedLink.of("https://link.deezer.com/s/xyz"))
        assertEquals(PastedLink.Unsupported("Radio Javan"), PastedLink.of("https://play.radiojavan.com/playlist/mp3/abc"))
    }

    @Test
    fun `what is not a playlist is nothing`() {
        listOf(
            "shadmehr aghili",
            "https://example.com/playlist/5AY1n65pPMeTO6e7Bmo4zp",
            "https://notspotify.example/open.spotify",
            "https://open.spotify.com/track/499sIf4uprawCQ89wbd14Y",
            "https://youtu.be/dQw4w9WgXcQ",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RDdQw4w9WgXcQ",
            "https://soundcloud.com/some-one/one-song",
            "https://soundcloud.com/discover",
        ).forEach { assertNull(PastedLink.of(it), it) }
    }

    @Test
    fun `the original's address leads back to the same playlist`() {
        listOf(
            playlist(LinkService.SPOTIFY, "5AY1n65pPMeTO6e7Bmo4zp"),
            playlist(LinkService.YOUTUBE, "PLabc"),
            playlist(LinkService.SOUNDCLOUD, "a/sets/b"),
            playlist(LinkService.APPLE_MUSIC, "ca/pl.abc"),
            playlist(LinkService.DEEZER, "1"),
            playlist(LinkService.TIDAL, "36ea71a8-445e-41a4-82ab-6628c581535d"),
        ).forEach { assertEquals(it, PastedLink.of(it.service.playlistUrl(it.id))) }
    }
}
