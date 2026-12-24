package com.maxrave.simpmusic.recommendation.picks

import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.recommendation.RecommenderFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** A playlist of another service that was opened, and when last. */
@Serializable
data class PlaylistVisit(
    val service: LinkService,
    val id: String,
    val name: String,
    val image: String? = null,
    val at: Long = 0,
    val times: Int = 1,
    /** Something in it was played, not only looked at. */
    val played: Boolean = false,
)

/** The playlists the listener opened without adding them to the library: Home goes back to them and finds others like them. */
class PlaylistVisits(
    private val files: RecommenderFiles = RecommenderFiles(),
) {
    private val lock = Mutex()

    /** The last opened first. */
    suspend fun all(): List<PlaylistVisit> = withContext(Dispatchers.IO) { lock.withLock { read() } }

    suspend fun note(visit: PlaylistVisit) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val held = read()
                val before = held.firstOrNull { it.service == visit.service && it.id == visit.id }
                val next =
                    visit.copy(
                        // Playing in a page that was just opened is the same visit.
                        times = (before?.times ?: 0) + if (visit.played) 0 else 1,
                        played = visit.played || before?.played == true,
                    )
                files.write(FILE, ListSerializer(PlaylistVisit.serializer()), (listOf(next) + (held - listOfNotNull(before).toSet())).take(MAX))
            }
        }

    private fun read(): List<PlaylistVisit> = files.read(FILE, ListSerializer(PlaylistVisit.serializer())).orEmpty()

    private companion object {
        const val FILE = "playlist-visits.json"
        const val MAX = 60
    }
}
