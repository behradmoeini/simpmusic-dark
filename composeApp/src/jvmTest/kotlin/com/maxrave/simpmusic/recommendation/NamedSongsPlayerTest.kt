package com.maxrave.simpmusic.recommendation

import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.simpmusic.library.link.SourceSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals

/** The two ways a chart's queue broke on 2026-12-24: songs went in twice, and it ended after 13. */
class NamedSongsPlayerTest {
    private val queue = MutableStateFlow<QueueData?>(QueueData())
    private val index = MutableStateFlow(0)

    /** What the player holds, which has to be the same list as the queue's. */
    private val inPlayer = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val background = CoroutineScope(Dispatchers.Default)

    /** Loads the queue the way the real handler does: in a job of its own, from the list as it is by then. */
    private val handler =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(MediaPlayerHandler::class.java)) { _, method, args ->
            when (method.name) {
                "getQueueData" -> queue
                "getCurrentSongIndex" -> index
                "currentSongIndex", "currentOrderIndex" -> index.value
                "reset" -> queue.value = QueueData()
                "setQueueData" -> queue.update { it!!.copy(data = args[0] as QueueData.Data) }
                "loadMediaItem" -> {
                    inPlayer.clear()
                    inPlayer += (args[0] as Track).videoId
                    background.launch {
                        delay(150)
                        queue.update { it!!.copy(queueState = QueueData.StateSource.STATE_INITIALIZING) }
                        val rest = queue.value!!.data.listTracks.drop(1).map { it.videoId }
                        delay(50)
                        inPlayer += rest
                        queue.update { it!!.copy(queueState = QueueData.StateSource.STATE_INITIALIZED) }
                    }
                    Unit
                }
                "loadMoreCatalog" -> {
                    @Suppress("UNCHECKED_CAST")
                    val tracks = args[0] as List<Track>
                    inPlayer += tracks.map { it.videoId }
                    queue.update { it!!.addTrackList(tracks) }
                }
                "loadMore" -> Unit
                else -> error("not expected: ${method.name}")
            }
        } as MediaPlayerHandler

    private val noSearch =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SearchRepository::class.java)) { _, method, _ -> error("not expected: ${method.name}") } as SearchRepository

    private val songs = (1..40).map { NamedSong("Song $it", listOf("Artist"), track = SourceSong("Song $it", listOf("Artist"), 200, null).asTrack("video-$it")) }

    @Test
    fun `every song of a chart is queued once, and the queue goes on to the last`() =
        runBlocking {
            assertEquals(NamedSongsPlayer.Started.PLAYING, NamedSongsPlayer(YouTubeMatcher(noSearch), handler).play(songs, "Chart"))
            for (playing in songs.indices) {
                index.value = playing
                val ahead = minOf(songs.size, playing + 13)
                withTimeout(3_000) { while (inPlayer.size < ahead) delay(5) }
            }
            delay(100)
            assertEquals(songs.map { it.track!!.videoId }, inPlayer.toList())
            assertEquals(inPlayer.toList(), queue.value!!.data.listTracks.map { it.videoId })
        }
}
