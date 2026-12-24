package com.maxrave.simpmusic.library

import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.repository.ImportRepository
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.recommendation.NamedSong
import com.maxrave.simpmusic.recommendation.RecommenderFiles
import com.maxrave.simpmusic.recommendation.SongMatch
import com.maxrave.simpmusic.recommendation.SpotifyCatalog
import com.maxrave.simpmusic.recommendation.YouTubeMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.getString
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.spotify_import_unnamed
import kotlin.time.Instant

/** What an import from Spotify is doing. */
data class SpotifyImportState(
    val step: Step = Step.IDLE,
    /** The playlist's name; blank for several at once and for liked songs. */
    val name: String = "",
    val liked: Boolean = false,
    /** Songs looked up so far, of [total]. */
    val done: Int = 0,
    val total: Int = 0,
    val found: Int = 0,
    val notFound: List<ImportedSong> = emptyList(),
    /** Only the first hundred songs of the playlist could be read. */
    val partial: Boolean = false,
    val failure: Failure? = null,
) {
    enum class Step { IDLE, READING, MATCHING, WAITING_FOR_YOUTUBE, WAITING_FOR_NETWORK, STOPPED, DONE, FAILED }

    enum class Failure { BAD_LINK, LIKED_LINK, NOT_PUBLIC, UNREACHABLE, BAD_FILE, OTHER }

    val running: Boolean
        get() = step == Step.READING || step == Step.MATCHING || step == Step.WAITING_FOR_YOUTUBE || step == Step.WAITING_FOR_NETWORK
}

/**
 * Brings Spotify playlists across: reads the names of their songs (a public link, or the listener's own
 * export file), finds each on YouTube Music and keeps them as a local playlist, or as liked songs.
 *
 * One for the whole app, with a scope of its own, so leaving the screen does not end an import; what is
 * done is written down as it goes, so an app that was closed half way can carry on. The searches go
 * through [YouTubeMatcher], whose gate sends them one at a time and stops them when YouTube refuses:
 * the import then waits and carries on by itself.
 */
class SpotifyImporter(
    private val matcher: YouTubeMatcher,
    private val importRepository: ImportRepository,
    private val files: RecommenderFiles = RecommenderFiles(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    /** What is being brought across. Written once: it can hold thousands of songs. */
    @Serializable
    private data class Work(
        val lists: List<ImportedList> = emptyList(),
        val partial: Boolean = false,
        /** Songs that were not there last time, being looked for again. */
        val again: Boolean = false,
        val startedAt: Long = 0,
    )

    /** How far it is. Written after every few songs. */
    @Serializable
    private data class Progress(
        /** Null when nothing is under way. */
        val startedAt: Long? = null,
        val done: Int = 0,
        val found: Int = 0,
        /** Songs not found, as (list, song) positions in the work. */
        val missing: List<Pair<Int, Int>> = emptyList(),
        /** The local playlist each list was kept as, by the list's key: the next import adds to it. */
        val playlists: Map<String, Long> = emptyMap(),
    )

    private val _state = MutableStateFlow(SpotifyImportState())
    val state: StateFlow<SpotifyImportState> = _state.asStateFlow()

    private var work = Work()
    private var progress = Progress()
    private var job: Job? = null

    /** An import the app was closed on is offered again, not started by itself. */
    private val restored =
        scope.launch {
            progress = files.read(PROGRESS_FILE, Progress.serializer()) ?: return@launch
            val startedAt = progress.startedAt ?: return@launch
            val saved = files.read(WORK_FILE, Work.serializer())?.takeIf { it.startedAt == startedAt } ?: return@launch
            work = saved
            show(if (progress.done < total()) SpotifyImportState.Step.STOPPED else SpotifyImportState.Step.DONE)
        }

    /** Imports the public playlist [link] names; as liked songs when [liked]. */
    fun importLink(
        link: String,
        liked: Boolean,
    ) = begin {
        if (LIKED_LINK.containsMatchIn(link)) fail(SpotifyImportState.Failure.LIKED_LINK)
        val id = SpotifyCatalog.playlistIdOf(link) ?: fail(SpotifyImportState.Failure.BAD_LINK)
        val playlist =
            SpotifyCatalog.playlist(id) { read, total -> _state.update { it.copy(done = read, total = total) } }
                ?: fail(SpotifyImportState.Failure.NOT_PUBLIC)
        val songs = playlist.songs.map { ImportedSong(it.title, it.artists, it.durationMs) }
        val list = if (liked) SpotifyExport.likedList(songs) else ImportedList("spotify:$id", playlist.name, songs, playlist.imageUrl)
        listOf(list) to !playlist.complete
    }

    /** Imports an export file; [liked] says that a single list in it is the liked songs. */
    fun importFile(
        fileName: String?,
        liked: Boolean,
        read: suspend () -> ByteArray,
    ) = begin {
        val lists = SpotifyExport.read(read(), fileName)
        if (lists.isEmpty()) fail(SpotifyImportState.Failure.BAD_FILE)
        (if (liked && lists.size == 1) listOf(SpotifyExport.likedList(lists[0].songs)) else lists) to false
    }

    /** Keeps the songs of a playlist the app already knows by name, such as a ready-made one. */
    fun importSongs(list: ImportedList) = begin { listOf(list) to false }

    /** Looks again for the songs that were not found. */
    fun retryNotFound() {
        if (_state.value.running) return
        val missing = progress.missing.groupBy({ it.first }, { it.second })
        val lists = missing.mapNotNull { (list, songs) -> work.lists.getOrNull(list)?.let { all -> all.copy(songs = songs.mapNotNull { all.songs.getOrNull(it) }) } }
        if (lists.isEmpty()) return
        start(Work(lists, again = true, startedAt = System.currentTimeMillis()))
    }

    fun stop() {
        val running = job ?: return
        scope.launch {
            // Joined first: a song that was just being stored would otherwise write its own step after this one.
            running.cancelAndJoin()
            show(if (work.lists.isEmpty()) SpotifyImportState.Step.IDLE else SpotifyImportState.Step.STOPPED)
        }
    }

    /** Carries on where [stop], a failure or a closed app left it. */
    fun resume() {
        if (_state.value.running || work.lists.isEmpty()) return
        job = scope.launch { bringAcross() }
    }

    /** Puts a finished or stopped import away. What it brought stays. */
    fun dismiss() {
        if (_state.value.running) return
        work = Work()
        progress = Progress(playlists = progress.playlists)
        _state.value = SpotifyImportState()
        scope.launch {
            save()
            files.write(WORK_FILE, Work.serializer(), Work())
        }
    }

    private class Failed(
        val failure: SpotifyImportState.Failure,
    ) : Exception(failure.name)

    private fun fail(failure: SpotifyImportState.Failure): Nothing = throw Failed(failure)

    /** Reads the lists with [read] (and whether only a part could be read), then brings them across. */
    private fun begin(read: suspend () -> Pair<List<ImportedList>, Boolean>) {
        if (_state.value.running) return
        _state.value = SpotifyImportState(SpotifyImportState.Step.READING)
        job =
            scope.launch {
                restored.join()
                // Nothing of an older import is left to carry on with once a new one has begun.
                work = Work()
                _state.value = SpotifyImportState(SpotifyImportState.Step.READING)
                try {
                    val (lists, partial) = read()
                    if (lists.sumOf { it.songs.size } == 0) fail(SpotifyImportState.Failure.NOT_PUBLIC)
                    val unnamed = getString(Res.string.spotify_import_unnamed)
                    start(
                        Work(
                            lists = lists.map { if (it.name.isBlank() && !it.liked) it.copy(name = unnamed) else it },
                            partial = partial,
                            startedAt = System.currentTimeMillis(),
                        ),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Import: ${e.message}")
                    _state.value =
                        SpotifyImportState(
                            SpotifyImportState.Step.FAILED,
                            failure = (e as? Failed)?.failure ?: SpotifyImportState.Failure.UNREACHABLE,
                        )
                }
            }
    }

    private fun start(next: Work) {
        work = next
        progress = Progress(startedAt = next.startedAt, playlists = progress.playlists)
        show(SpotifyImportState.Step.MATCHING)
        job =
            scope.launch {
                files.write(WORK_FILE, Work.serializer(), next)
                save()
                bringAcross()
            }
    }

    private suspend fun bringAcross() {
        show(SpotifyImportState.Step.MATCHING)
        try {
            var first = 0
            work.lists.forEachIndexed { listIndex, list ->
                val likedAt = if (list.liked) likedDates(list.songs, work.startedAt) else emptyList()
                list.songs.indices.chunked(CHUNK).forEach { chunk ->
                    val position = first + chunk.first()
                    if (position < progress.done) return@forEach
                    val found = lookUp(chunk.map { list.songs[it] })
                    val songs = chunk.zip(found).mapNotNull { (index, song) -> song?.let { index to it } }
                    if (songs.isNotEmpty()) keep(list, songs.map { it.second }, songs.map { likedAt.getOrNull(it.first) })
                    progress =
                        progress.copy(
                            done = position + chunk.size,
                            found = progress.found + songs.size,
                            missing = progress.missing + chunk.filterIndexed { i, _ -> found[i] == null }.map { listIndex to it },
                        )
                    save()
                    show(SpotifyImportState.Step.MATCHING)
                }
                first += list.songs.size
            }
            show(SpotifyImportState.Step.DONE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e(TAG, "Import stopped: ${e.message}")
            show(SpotifyImportState.Step.STOPPED)
            _state.update { it.copy(failure = SpotifyImportState.Failure.OTHER) }
        }
    }

    /** Each song as YouTube Music has it, or null, a few at a time; the count on screen moves with each. */
    private suspend fun lookUp(songs: List<ImportedSong>): List<SongEntity?> =
        coroutineScope {
            val atOnce = Semaphore(PARALLEL)
            songs
                .map { song ->
                    async {
                        atOnce.withPermit { find(song) }.also {
                            _state.update { it.copy(step = SpotifyImportState.Step.MATCHING, done = it.done + 1) }
                        }
                    }
                }.awaitAll()
        }

    private suspend fun find(song: ImportedSong): SongEntity? {
        if (song.artists.isEmpty()) return null
        val named = NamedSong(song.title, song.artists, (song.durationMs / 1000).toInt().takeIf { it > 0 })
        while (true) {
            when (val match = matcher.find(named, again = work.again)) {
                is SongMatch.Found -> return match.track.takeIf { it.thumbnails?.isEmpty() != true }?.toSongEntity()
                is SongMatch.NotThere -> return null
                // Asking while YouTube refuses sends nothing: the gate answers until its pause is over.
                is SongMatch.Unavailable -> {
                    _state.update {
                        it.copy(step = if (match.refused) SpotifyImportState.Step.WAITING_FOR_YOUTUBE else SpotifyImportState.Step.WAITING_FOR_NETWORK)
                    }
                    delay(if (match.refused) REFUSED_WAIT_MS else NETWORK_WAIT_MS)
                }
            }
        }
    }

    private suspend fun keep(
        list: ImportedList,
        songs: List<SongEntity>,
        likedAt: List<Long?>,
    ) {
        if (list.liked) {
            importRepository.likeImportedSongs(
                songs.zip(likedAt).map { (song, at) ->
                    song to Instant.fromEpochMilliseconds(at ?: work.startedAt).toLocalDateTime(TimeZone.currentSystemDefault())
                },
            )
            return
        }
        val id =
            importRepository.addToImportedPlaylist(progress.playlists[list.key], list.name, list.image, songs)
                ?: error("the playlist could not be written")
        progress = progress.copy(playlists = progress.playlists + (list.key to id))
    }

    private fun total(): Int = work.lists.sumOf { it.songs.size }

    private fun save() = files.write(PROGRESS_FILE, Progress.serializer(), progress)

    private fun show(step: SpotifyImportState.Step) {
        val only = work.lists.singleOrNull()
        _state.value =
            SpotifyImportState(
                step = step,
                name = only?.name.orEmpty(),
                liked = only?.liked == true,
                done = progress.done,
                total = total(),
                found = progress.found,
                notFound = progress.missing.mapNotNull { (list, song) -> work.lists.getOrNull(list)?.songs?.getOrNull(song) },
                partial = work.partial,
            )
    }

    private companion object {
        const val TAG = "SpotifyImport"
        const val WORK_FILE = "spotify_import_songs.json"
        const val PROGRESS_FILE = "spotify_import.json"

        /** Songs stored at a time. */
        const val CHUNK = 15
        const val PARALLEL = 3
        const val REFUSED_WAIT_MS = 60_000L
        const val NETWORK_WAIT_MS = 20_000L
        val LIKED_LINK = Regex("spotify\\.com/(?:[a-z-]+/)?collection|spotify:(?:user:[^:]+:)?collection")
    }
}
