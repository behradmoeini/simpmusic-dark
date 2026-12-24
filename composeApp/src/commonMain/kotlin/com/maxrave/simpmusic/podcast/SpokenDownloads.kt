package com.maxrave.simpmusic.podcast

import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.domain.mediaservice.handler.DownloadHandler
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.simpmusic.audiobook.Audiobook
import com.maxrave.simpmusic.audiobook.AudiobookChapter
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import org.koin.mp.KoinPlatform.getKoin

/** An episode or chapter kept for listening offline, with what its show or book page would say. */
@Serializable
data class SpokenDownload(
    /** The player's id, under which the file is stored. */
    val audioId: String,
    val show: OpenPodcastShow? = null,
    val episode: OpenPodcastEpisode? = null,
    val book: Audiobook? = null,
    val chapterTitle: String = "",
    val at: Long = 0,
)

enum class SpokenDownloadState { NONE, WAITING, DOWNLOADING, DONE, FAILED }

/**
 * Episodes and chapters on the device. The files are kept by the same downloader as songs; this
 * remembers what they are, since a song row cannot lead back to its show or book.
 */
class SpokenDownloads internal constructor(
    private val handler: DownloadHandler,
    private val songs: SongRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val file = JsonFile("spoken_downloads.json", ListSerializer(SpokenDownload.serializer()))
    private val lock = Mutex()
    private var read = false

    private val _items = MutableStateFlow<List<SpokenDownload>>(emptyList())

    /** Everything asked for, latest first, whatever its state. */
    val items: StateFlow<List<SpokenDownload>> = _items

    /** YouTube videos of books that are on the device. The task list only knows what this process downloaded. */
    private val videosHere: Flow<Set<String>> =
        combine(_items, handler.downloadTask) { items, _ -> items.map { it.audioId }.filterNot { DirectAudio.isDirect(it) } }
            .conflate()
            .map { ids ->
                ids.chunked(500).flatMapTo(HashSet()) { some ->
                    songs.getSongsByListVideoId(some).first().filter { it.downloadState == DownloadState.STATE_DOWNLOADED }.map { it.videoId }
                }
            }

    /** By [DirectAudio.progressKeyOf], so an episode is still "downloaded" when its publisher moves the file. */
    val states: StateFlow<Map<String, SpokenDownloadState>> =
        combine(_items, handler.downloadTask, songs.getDownloadedSpokenWord(), videosHere) { items, tasks, stored, videos ->
            val done = stored.mapTo(HashSet(videos)) { it.videoId }
            items.associate { item ->
                val state =
                    when {
                        item.audioId in done -> SpokenDownloadState.DONE
                        else ->
                            when (tasks[item.audioId]) {
                                DownloadHandler.STATE_COMPLETED -> SpokenDownloadState.DONE
                                DownloadHandler.STATE_DOWNLOADING, DownloadHandler.STATE_RESTARTING -> SpokenDownloadState.DOWNLOADING
                                DownloadHandler.STATE_FAILED -> SpokenDownloadState.FAILED
                                DownloadHandler.STATE_REMOVING -> SpokenDownloadState.NONE
                                else -> SpokenDownloadState.WAITING
                            }
                    }
                DirectAudio.progressKeyOf(item.audioId) to state
            }
        }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    init {
        scope.launch { change { it } }
    }

    fun download(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
    ) = download(listOf(SpokenDownload(episode.audioId, show = show.copy(description = null), episode = episode.copy(description = null), at = now())))

    /** The parts of one long video are one download. */
    fun download(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
    ) = download(
        chapters
            .distinctBy { it.downloadId }
            .map { SpokenDownload(it.downloadId, book = book.copy(description = ""), chapterTitle = if (it.startSeconds == null) it.title else book.title, at = now()) },
    )

    private fun download(wanted: List<SpokenDownload>) {
        scope.launch {
            val held = states.value
            val new =
                wanted.filter {
                    val state = held[DirectAudio.progressKeyOf(it.audioId)]
                    state == null || state == SpokenDownloadState.FAILED || state == SpokenDownloadState.NONE
                }
            if (new.isEmpty()) return@launch
            val ids = new.mapTo(HashSet()) { it.audioId }
            change { list -> new + list.filterNot { it.audioId in ids } }
            for (item in new) {
                val track =
                    if (item.episode != null && item.show != null) {
                        spokenTrack(item.audioId, item.episode.title, item.show.title, item.episode.imageUrl ?: item.show.imageUrl, item.episode.durationSeconds)
                    } else {
                        spokenTrack(item.audioId, item.chapterTitle, item.book?.title.orEmpty(), item.book?.cover, null)
                    }
                // The downloader reports into the song's row, which must be there first.
                songs.insertSong(track.toSongEntity()).lastOrNull()
                handler.downloadTrack(item.audioId, track.title, track.thumbnails?.lastOrNull()?.url.orEmpty())
            }
        }
    }

    fun remove(audioIds: Collection<String>) {
        val keys = audioIds.mapTo(HashSet()) { DirectAudio.progressKeyOf(it) }
        scope.launch {
            val gone = _items.value.filter { DirectAudio.progressKeyOf(it.audioId) in keys }
            gone.forEach { handler.removeDownload(it.audioId) }
            change { list -> list - gone.toSet() }
        }
    }

    /** The id [audioId] was downloaded under: a later copy of the feed may give the same episode another address. */
    fun playableId(audioId: String): String {
        val key = DirectAudio.progressKeyOf(audioId)
        if (states.value[key] != SpokenDownloadState.DONE) return audioId
        return _items.value.firstOrNull { DirectAudio.progressKeyOf(it.audioId) == key }?.audioId ?: audioId
    }

    private suspend fun change(edit: (List<SpokenDownload>) -> List<SpokenDownload>) =
        lock.withLock {
            if (!read) {
                _items.value = file.read().orEmpty()
                read = true
            }
            val next = edit(_items.value)
            if (next != _items.value) {
                _items.value = next
                file.write(next)
            }
        }

    private fun now() = currentTimeMillisNow()
}

private val spokenDownloadsInstance by lazy { SpokenDownloads(getKoin().get(), getKoin().get()) }

/** One per process: a download goes on when the page that started it is closed. */
fun spokenDownloads(): SpokenDownloads = spokenDownloadsInstance
