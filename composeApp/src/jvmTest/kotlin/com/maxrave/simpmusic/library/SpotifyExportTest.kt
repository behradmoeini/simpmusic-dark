package com.maxrave.simpmusic.library

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpotifyExportTest {
    private val csv =
        "\uFEFF\"Track URI\",\"Track Name\",\"Album Name\",\"Artist Name(s)\",\"Duration (ms)\",\"Added At\"\r\n" +
            "\"spotify:track:a\",\"Say \"\"Hi\"\", now\",\"Album\",\"Tyler\\, The Creator, Kali Uchis\",\"200000\",\"2021-03-05T12:00:00Z\"\r\n" +
            "\"spotify:track:b\",\"تقدیر\",\"Album\",\"Shadmehr Aghili\",\"284746\",\"2022-01-01T00:00:00Z\"\r\n"

    @Test
    fun anExportifyFileIsThePlaylistItIsNamedAfter() {
        val list = SpotifyExport.read(csv.encodeToByteArray(), "road_trip (1).csv").single()
        assertEquals("road trip", list.name)
        assertEquals(listOf("Say \"Hi\", now", "تقدیر"), list.songs.map { it.title })
        assertEquals(listOf("Tyler, The Creator", "Kali Uchis"), list.songs[0].artists)
        assertEquals(200_000, list.songs[0].durationMs)
        assertEquals(1_614_945_600_000, list.songs[0].addedAt)
        assertEquals(false, list.liked)
    }

    @Test
    fun theLikedSongsFileIsLiked() {
        val list = SpotifyExport.read(csv.encodeToByteArray(), "Liked_Songs.csv").single()
        assertTrue(list.liked)
        assertEquals(SpotifyExport.LIKED_KEY, list.key)
    }

    @Test
    fun newerFilesSeparateArtistsWithSemicolons() {
        assertEquals(listOf("Tyler, The Creator", "Kali Uchis"), SpotifyExport.splitArtists("Tyler, The Creator;Kali Uchis"))
        assertEquals(listOf("Googoosh"), SpotifyExport.splitArtists("Googoosh"))
    }

    @Test
    fun theSameListKeepsItsKeyWhenItGrows() {
        val shorter = csv.lines().take(2).joinToString("\n")
        val before = SpotifyExport.read(shorter.encodeToByteArray(), null).single()
        val after = SpotifyExport.read(csv.encodeToByteArray(), null).single()
        assertEquals(before.key, after.key)
    }

    @Test
    fun downloadedDataGivesLikedSongsAndPlaylists() {
        val library = """{"tracks":[{"artist":"Ebi","album":"A","track":"Khalij","uri":"spotify:track:x"}],"albums":[]}"""
        val playlists =
            """{"playlists":[{"name":"Persian","lastModifiedDate":"2023-01-01","items":[""" +
                """{"track":{"trackName":"Pol","artistName":"Googoosh","albumName":"Pol","trackUri":"spotify:track:y"},"episode":null,"localTrack":null,"addedDate":"2020-10-01"},""" +
                """{"track":null,"episode":{"episodeName":"Talk"},"localTrack":null,"addedDate":"2020-10-02"}]}]}"""
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            listOf("Spotify Account Data/YourLibrary.json" to library, "Spotify Account Data/Playlist1.json" to playlists, "Spotify Account Data/Userdata.json" to "{}")
                .forEach { (name, text) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.encodeToByteArray())
                    zip.closeEntry()
                }
        }
        val lists = SpotifyExport.read(bytes.toByteArray(), "my_spotify_data.zip")
        assertEquals(listOf(true, false), lists.map { it.liked })
        assertEquals("Khalij", lists[0].songs.single().title)
        assertEquals("Persian", lists[1].name)
        assertEquals(listOf("Googoosh"), lists[1].songs.single().artists)
    }

    @Test
    fun anythingElseIsNoList() {
        assertEquals(emptyList(), SpotifyExport.read("hello".encodeToByteArray(), "a.csv"))
        assertEquals(emptyList(), SpotifyExport.read("{\"a\":1}".encodeToByteArray(), "a.json"))
        assertEquals(emptyList(), SpotifyExport.read(ByteArray(0), null))
    }

    @Test
    fun likedSongsKeepTheirOrder() {
        val songs = listOf(ImportedSong("a", listOf("x")), ImportedSong("b", listOf("x")))
        assertEquals(listOf(10_000L, 9_000L), likedDates(songs, 10_000))
        val dated = songs.mapIndexed { i, song -> song.copy(addedAt = 1_000L + i * 200_000_000L) }
        assertEquals(listOf(1_000L, 200_001_000L), likedDates(dated, 1_000_000_000))
    }
}
