package com.maxrave.simpmusic.soundcloud

import com.maxrave.domain.data.player.BackupAudio
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SoundCloudTest {
    private fun song(policy: String = "ALLOW", snipped: Boolean = false, protocol: String = "hls") =
        SoundCloud.parseSong(
            Json.parseToJsonElement(
                """{"id":7,"title":" Khalij ","full_duration":240000,"duration":30000,"policy":"$policy","artwork_url":"https://i/x-large.jpg",
                "user":{"username":"uploader"},"publisher_metadata":{"artist":"Ebi"},"track_authorization":"t",
                "media":{"transcodings":[{"url":"u96","preset":"aac_96k","snipped":$snipped,"format":{"protocol":"$protocol"}},
                {"url":"u160","preset":"aac_160k","snipped":$snipped,"format":{"protocol":"$protocol"}}]}}""",
            ).jsonObject,
        )!!

    @Test
    fun `an open song has the best stream, a locked one has none`() {
        val open = song()
        assertEquals("u160", open.stream)
        assertEquals(listOf("Khalij", "Ebi", "https://i/x-t500x500.jpg"), listOf(open.title, open.artist, open.artwork))
        assertEquals(240000, open.durationMs)
        assertNull(song(policy = "BLOCK").stream)
        assertNull(song(policy = "SNIP").stream)
        assertNull(song(snipped = true).stream)
        assertNull(song(protocol = "ctr-encrypted-hls").stream)
    }

    @Test
    fun `only the same recording is taken`() {
        fun result(id: Long, title: String, artist: String, seconds: Int, stream: String? = "s") = SoundCloudSong(id, title, artist, seconds * 1000L, null, stream, null)
        val results =
            listOf(
                result(1, "Khalij", "Ebi", 238, stream = null),
                result(2, "Khalij", "Ebi", 400),
                result(3, "Pooste Shir", "Ebi", 240),
                result(4, "Khalij", "Ebi", 241),
            )
        assertEquals(4, SoundCloud.pick("Khalij", listOf("Ebi"), 240, results)?.id)
        assertNull(SoundCloud.pick("Khalij", listOf("Ebi"), 240, results.dropLast(1)))
    }

    @Test
    fun `the page's client id`() {
        assertEquals("AbC123", SoundCloud.clientIdIn("""[{"hydratable":"apiClient","data":{"id":"AbC123","isExpiring":false}}]"""))
        assertNull(SoundCloud.clientIdIn("<html></html>"))
    }

    @Test
    fun `an HLS list, and a locked one that is left alone`() {
        val text = "#EXTM3U\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXTINF:10.5,\ndata0.m4s?x=1\n#EXTINF:2,\nhttps://other/data1.m4s\n#EXT-X-ENDLIST"
        val list = HlsList.parse(text, "https://cdn/a/list.m3u8")
        assertEquals("https://cdn/a/init.mp4", list.opening)
        assertEquals(listOf("https://cdn/a/data0.m4s?x=1" to 10.5, "https://other/data1.m4s" to 2.0), list.segments.map { it.url to it.seconds })
        assertEquals(HlsList(null, emptyList()), HlsList.parse("#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"k\"\n$text", "https://cdn/a/list.m3u8"))
    }

    private fun box(type: String, body: ByteArray = ByteArray(0)): ByteArray =
        ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.encodeToByteArray()).put(body).array()

    @Test
    fun `pieces become one file with an index in the track's own clock`() {
        val mdhd = box("mdhd", ByteBuffer.allocate(24).putInt(0).putInt(0).putInt(0).putInt(44_100).array())
        val opening = box("ftyp") + box("moov", box("mvhd", ByteArray(16)) + box("trak", box("mdia", mdhd)))
        val sound = box("moof", ByteArray(4)) + box("mdat", ByteArray(20) { 1 })
        val joined = assertNotNull(FragmentedAudio.join(opening, listOf(box("styp") + sound, sound), listOf(10.0, 2.5)))
        assertContentEquals(opening, joined.copyOf(opening.size))
        val index = ByteBuffer.wrap(joined, opening.size, 56)
        assertEquals(56, index.int)
        assertEquals("sidx", ByteArray(4).also { index.get(it) }.decodeToString())
        index.int
        index.int
        assertEquals(44_100, index.int)
        index.long
        assertEquals(0 to 2, index.short.toInt() to index.short.toInt())
        assertEquals(sound.size to 441_000, index.int to index.int)
        index.int
        assertEquals(sound.size to 110_250, index.int to index.int)
        assertEquals(opening.size + 56 + 2 * sound.size, joined.size)
        assertNull(FragmentedAudio.join(opening, listOf(box("styp")), listOf(1.0)))
        assertNull(FragmentedAudio.join(box("ftyp"), listOf(sound), listOf(1.0)))
    }

    @Test
    fun `YouTube is passed over only after it refused twice within ten minutes`() {
        val id = "refused0001"
        assertFalse(BackupAudio.comesFirst(id, at = 0))
        BackupAudio.turnedDown(id, at = 0)
        assertFalse(BackupAudio.comesFirst(id, at = 1))
        BackupAudio.turnedDown(id, at = 1_000)
        assertTrue(BackupAudio.comesFirst(id, at = 2_000))
        assertFalse(BackupAudio.comesFirst(id, at = 11 * 60_000L))
        assertTrue(BackupAudio.comesFirst(BackupAudio.idFor(5)))
        assertEquals(5, BackupAudio.trackIdOf(BackupAudio.idFor(5)))
    }
}
