package com.maxrave.simpmusic.podcast

import com.maxrave.common.Config
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.songs.Artist
import com.maxrave.domain.data.model.searchResult.songs.Thumbnail
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.domain.data.player.PlayerConstants
import com.maxrave.domain.data.player.SpokenWord
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.repository.SongRepository
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.audiobook.Audiobook
import com.maxrave.simpmusic.audiobook.AudiobookCatalog
import com.maxrave.simpmusic.audiobook.AudiobookChapter
import com.maxrave.simpmusic.audiobook.AudiobookLibrary
import com.maxrave.simpmusic.audiobook.AudiobookStore
import com.maxrave.simpmusic.audiobook.namedAs
import com.maxrave.simpmusic.audiobook.partAt
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.koin.mp.KoinPlatform.getKoin

/**
 * Plays RSS podcast episodes and audiobook chapters through the music player, so they get the same
 * mini player, Now Playing screen, queue, notification and lock-screen controls as a song, on
 * Android and Desktop alike. The track id carries the audio URL ([DirectAudio]); core resolves it,
 * skips everything YouTube-only for it, and keeps the place in it ([SpokenWord]).
 *
 * This class adds what core cannot know: which show or book a track belongs to, and so what goes
 * into the listening history, the book's progress and "Continue listening".
 */
interface OpenPodcastPlayer {
    val state: StateFlow<OpenPodcastPlayerState>

    /** What is playing, with its show or book; null for a song. */
    val current: StateFlow<SpokenItem?>

    /** How far each episode and chapter was heard; look one up with [SpokenWord.find]. */
    val progress: StateFlow<Map<String, SpokenWord.Progress>>

    /** Plays [episode] where it was left, and goes on through [episodes], the list it was chosen from. */
    fun play(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
        episodes: List<OpenPodcastEpisode> = listOf(episode),
    )

    fun playNext(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
    )

    fun addToQueue(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
    )

    /**
     * Plays [book] from chapter [index], where that was left or at [positionMs]. The other chapters
     * are the player's queue, before and after it. Which one the listener has reached is remembered
     * per book ([AudiobookStore]).
     */
    fun playBook(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
        index: Int,
        positionMs: Long? = null,
    )

    fun togglePlayPause()

    /** Plays [episode] at [positionMs]: a chapter of it. */
    fun playFrom(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
        positionMs: Long,
    )

    fun markPlayed(
        audioId: String,
        played: Boolean,
    )
}

data class OpenPodcastPlayerState(
    /** Id of the episode or chapter the music player holds now, or null when it holds a song. */
    val audioId: String? = null,
    val isPlaying: Boolean = false,
) {
    fun isEpisode(episode: OpenPodcastEpisode): Boolean = holds(episode.audioId)

    fun isChapter(chapter: AudiobookChapter): Boolean = holds(chapter.audioId)

    private fun holds(id: String): Boolean = audioId != null && sameAudio(audioId, id)
}

/** The same episode: by its guid, or by its file when one of the two ids has no guid. */
internal fun sameAudio(
    a: String,
    b: String,
): Boolean = a == b || DirectAudio.progressKeyOf(a) == DirectAudio.progressKeyOf(b) || (DirectAudio.isDirect(a) && DirectAudio.withoutKey(a) == DirectAudio.withoutKey(b))

/** The show and episode, or the book and chapter, behind a track. */
data class SpokenItem(
    val audioId: String,
    val show: OpenPodcastShow? = null,
    val episode: OpenPodcastEpisode? = null,
    val book: Audiobook? = null,
    val chapterTitle: String? = null,
) {
    /** A page a person can open: the episode's own, the book's on archive.org, else the audio file. */
    val shareLink: String?
        get() =
            episode?.link
                ?: book?.takeIf { it.source == Audiobook.SOURCE_ARCHIVE }?.let { "https://archive.org/details/${it.ref}" }
                ?: book?.takeIf { it.source == Audiobook.SOURCE_YOUTUBE }?.let { b -> b.singleVideo?.let { "https://www.youtube.com/watch?v=$it" } ?: "https://www.youtube.com/playlist?list=${b.ref.removePrefix("VL")}" }
                ?: DirectAudio.urlOf(audioId)
}

/** What the queue was made of, so the app still knows it after a restart. */
@Serializable
internal data class SpokenQueue(
    val episodes: List<QueuedEpisode> = emptyList(),
    val book: Audiobook? = null,
    val chapters: List<QueuedChapter> = emptyList(),
)

@Serializable
internal data class QueuedEpisode(
    val show: OpenPodcastShow,
    val episode: OpenPodcastEpisode,
)

@Serializable
internal data class QueuedChapter(
    val title: String,
    val audioUrl: String,
    val durationSeconds: Long?,
    val key: String?,
    val videoId: String?,
    val startSeconds: Long? = null,
)

/** Where to start instead of the stored place: a bookmark or a chapter was chosen. */
private class DirectAudioPlace(
    val audioId: String,
    val positionMs: Long,
    val durationMs: Long,
)

/** [index] with up to [before] items ahead of it and [after] behind: a feed of a thousand episodes is no queue. */
internal fun <T> windowAround(
    items: List<T>,
    index: Int,
    before: Int,
    after: Int,
): List<T> = items.subList((index - before).coerceAtLeast(0), (index + after + 1).coerceAtMost(items.size))

/** A row of the player's queue. */
internal fun spokenTrack(
    audioId: String,
    title: String,
    source: String,
    image: String?,
    durationSeconds: Long?,
): Track =
    Track(
        album = null,
        artists = listOf(Artist(id = null, name = source)),
        duration = null,
        durationSeconds = durationSeconds?.toInt(),
        isAvailable = true,
        isExplicit = false,
        likeStatus = null,
        thumbnails = image?.takeIf { it.isNotBlank() }?.let { listOf(Thumbnail(height = 544, url = it, width = 544)) },
        title = title,
        videoId = audioId,
        videoType = "MUSIC_VIDEO_TYPE_PODCAST_EPISODE",
        category = null,
        feedbackTokens = null,
        resultType = null,
    )

private class MusicQueuePodcastPlayer(
    private val handler: MediaPlayerHandler,
    private val dataStore: DataStoreManager,
    private val songs: SongRepository,
) : OpenPodcastPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val bookStore = AudiobookStore(dataStore)
    private val history = OpenPodcastHistory(dataStore)
    private val queueFile = JsonFile("spoken_queue.json", SpokenQueue.serializer())
    private var playJob: Job? = null

    /** The part of a video that was asked for and is not reached yet. */
    @Volatile
    private var jumpingTo: String? = null

    /** What is in the queue. Only what this class put there: songs are not listed. */
    private val queue = MutableStateFlow(SpokenQueue())

    override val progress: StateFlow<Map<String, SpokenWord.Progress>> = SpokenWord.progress

    /** The part of a long video that plays now; the player itself only knows the video. */
    private val part = MutableStateFlow<String?>(null)

    override val state: StateFlow<OpenPodcastPlayerState> =
        combine(handler.nowPlaying, handler.controlState, queue, part) { item, control, queued, part ->
            // A YouTube chapter is a song to the player; only the book in the queue tells it apart.
            val id = item?.mediaId?.takeIf { DirectAudio.isDirect(it) || queued.chapters.any { chapter -> chapter.videoId == it } }
            val inParts = id != null && queued.chapters.any { it.videoId == id && it.startSeconds != null }
            OpenPodcastPlayerState(audioId = if (inParts) part?.takeIf { it.substringBefore('#') == id } else id, isPlaying = id != null && control.isPlaying)
        }.stateIn(scope, SharingStarted.Eagerly, OpenPodcastPlayerState())

    override val current: StateFlow<SpokenItem?> =
        combine(state, queue) { playing, queued -> playing.audioId?.let { itemOf(it, queued) } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            SpokenWord.load(dataStore)
            // Restored after a restart along with the player's own queue, unless something was played meanwhile.
            val stored = queueFile.read() ?: return@launch
            queue.compareAndSet(SpokenQueue(), stored)
            // The book left on may have been renamed since; asked for here, as its page may not be opened today.
            if (stored.book != null) runCatching { takeOverNames(AudiobookLibrary.catalog()) }.onFailure { Logger.w(TAG, "Catalogue: ${it.message}") }
        }
        scope.launch { AudiobookLibrary.current.filterNotNull().collectLatest { takeOverNames(it) } }
        scope.launch {
            combine(handler.nowPlaying, queue) { item, queued -> item?.mediaId to queued }.collectLatest { (id, queued) ->
                if (id == null || queued.chapters.none { it.videoId == id && it.startSeconds != null }) {
                    part.value = null
                    return@collectLatest
                }
                val chapters = queued.chapters.map { it.toChapter() }
                while (true) {
                    // A jump that has not happened yet: the place asked for counts, not the video's beginning.
                    part.value = jumpingTo ?: partAt(chapters, id, handler.player.currentPosition)?.audioId
                    delay(500)
                }
            }
        }
        // Whatever starts playing goes into the history, however it was reached: chosen, next in the
        // queue, or resumed from the notification. A queue only restored has not been listened to.
        scope.launch {
            combine(state, queue) { playing, queued -> if (playing.isPlaying) playing.audioId?.let { it to queued } else null }
                .distinctUntilChanged()
                .collect { playing ->
                    val (id, queued) = playing ?: return@collect
                    val now = currentTimeMillisNow()
                    queued.episodes.firstOrNull { sameAudio(it.episode.audioId, id) }?.let { history.record(it.show, it.episode, now) }
                    val chapters = queued.chapters.map { it.toChapter() }
                    val index = chapters.indexOfFirst { sameAudio(it.audioId, id) }
                    if (index >= 0) queued.book?.let { bookStore.record(it, chapters, index, now, positionMs = youtubePosition(chapters[index])) }
                }
        }
        // The last chapter heard out finishes the book.
        scope.launch {
            combine(queue, SpokenWord.progress) { queued, heard ->
                val last = queued.chapters.lastOrNull()?.takeIf { it.videoId == null } ?: return@combine null
                val end = SpokenWord.find(heard, last.toChapter().audioId) ?: return@combine null
                queued.takeIf { end.finished }?.let { it to end.updatedAt }
            }.distinctUntilChanged().collect { ended ->
                val (queued, at) = ended ?: return@collect
                val book = queued.book ?: return@collect
                val before = bookStore.progressOf(book.id)
                // Only news: the same end is seen again whenever the book is opened later.
                if (before == null || before.finished || before.updatedAt > at) return@collect
                bookStore.record(book, queued.chapters.map { it.toChapter() }, queued.chapters.lastIndex, at, finished = true)
            }
        }
        // YouTube chapters are not spoken word to core, so their place is kept here.
        scope.launch {
            state.collectLatest { playing ->
                val id = playing.audioId?.takeIf { playing.isPlaying && !DirectAudio.isDirect(it) } ?: return@collectLatest
                while (true) {
                    delay(SpokenWord.SAVE_INTERVAL_MS)
                    val queued = queue.value
                    val chapters = queued.chapters.map { it.toChapter() }
                    val index = chapters.indexOfFirst { it.audioId == id }
                    val book = queued.book
                    if (index < 0 || book == null) return@collectLatest
                    if (jumpingTo != null) continue
                    val inVideo = handler.player.currentPosition
                    val position = (inVideo - chapters[index].startMs).coerceAtLeast(0L)
                    val length = handler.player.duration
                    val ended = index == queued.chapters.lastIndex && length > 0 && length - inVideo < 30_000
                    bookStore.record(book, chapters, index, currentTimeMillisNow(), position, ended)
                }
            }
        }
    }

    /**
     * The names [catalog] has now, for every copy of a book: the started ones, the track the small player
     * and the full one show, and the book and parts in the queue.
     */
    private suspend fun takeOverNames(catalog: AudiobookCatalog) {
        bookStore.refreshFrom(catalog).forEach { book -> book.singleVideo?.let { songs.updateTitleSongEntity(book.title, it) } }
        val held = queue.value
        val old = held.book ?: return
        val book = old.namedAs(catalog.books.firstOrNull { it.id == old.id })
        if (book == old) return
        // The parts by their names now, and cut as the book's page cuts them.
        val video = book.singleVideo
        val chapters = video?.let { AudiobookLibrary.partsOfVideo(book, it).map { part -> part.toQueued() } } ?: held.chapters
        val renamed = held.copy(book = book, chapters = chapters)
        // Something else was started meanwhile.
        if (!queue.compareAndSet(held, renamed)) return
        queueFile.write(renamed)
        if (video == null) return
        songs.updateTitleSongEntity(book.title, video)
        val listed = handler.queueData.value?.data ?: return
        if (listed.listTracks.none { it.videoId == video && it.title != book.title }) return
        handler.setQueueData(listed.copy(listTracks = ArrayList(listed.listTracks.map { if (it.videoId == video) it.copy(title = book.title) else it })))
    }

    /** The stored place in a YouTube chapter, kept when it starts so that starting it does not lose it. */
    private suspend fun youtubePosition(chapter: AudiobookChapter): Long {
        if (chapter.videoId == null) return 0L
        val stored = queue.value.book?.let { bookStore.progressOf(it.id) } ?: return 0L
        return stored.placeIn(chapter, queue.value.chapters.map { it.toChapter() }) ?: 0L
    }

    override fun play(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
        episodes: List<OpenPodcastEpisode>,
    ) {
        val all = if (episodes.any { it.id == episode.id }) episodes else listOf(episode)
        val shown = windowAround(all, all.indexOfFirst { it.id == episode.id }, EPISODES_BEFORE, EPISODES_AFTER)
        val queued = shown.map { queued(show, it) }
        start(SpokenQueue(episodes = queued), queued.map(::trackOf), shown.indexOfFirst { it.id == episode.id }, show.title)
        Logger.i(TAG, "Playing ${episode.title} of ${show.title}, ${shown.size} in the queue")
    }

    override fun playNext(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
    ) = enqueue(show, episode) { track -> handler.playNext(track) }

    override fun addToQueue(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
    ) = enqueue(show, episode) { track -> handler.addToQueue(listOf(track)) }

    private fun enqueue(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
        add: suspend (Track) -> Unit,
    ) {
        // With nothing playing there is nothing to come after.
        if (handler.nowPlaying.value == null || handler.queueData.value?.data?.listTracks.isNullOrEmpty()) return play(show, episode)
        scope.launch {
            val item = queued(show, episode)
            queue.value = queue.value.let { it.copy(episodes = it.episodes.filterNot { old -> old.episode.id == episode.id } + item) }
            queueFile.write(queue.value)
            add(trackOf(item))
        }
    }

    override fun playBook(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
        index: Int,
        positionMs: Long?,
    ) {
        val chosen = chapters.getOrNull(index) ?: return
        val known = book.copy(description = "")
        val inPart = chosen.videoId?.takeIf { chosen.startSeconds != null }
        if (inPart != null && queue.value.book?.id == book.id && handler.nowPlaying.value?.mediaId == inPart && handler.player.duration > 0) {
            // Another part of the video that is on already.
            playJob?.cancel()
            jumpingTo = null
            // The page may know the parts better than the queue does: they are written down after a book is listed.
            queue.value = SpokenQueue(book = known, chapters = chapters.map { it.toQueued() })
            part.value = chosen.audioId
            handler.player.seekTo(chosen.startMs + (positionMs ?: 0L))
            if (!handler.controlState.value.isPlaying) togglePlayPause()
            return
        }
        // The parts of one video are one track.
        val shown = windowAround(chapters, index, CHAPTERS_BEFORE, CHAPTERS_AFTER).distinctBy { it.videoId ?: it.audioId }
        val tracks =
            shown.map { chapter ->
                val whole = chapters.takeIf { chapter.startSeconds != null }?.filter { it.videoId == chapter.videoId }
                if (whole == null || whole.size < 2) {
                    spokenTrack(chapter.videoId ?: playable(chapter.audioId), chapter.title, book.title, book.cover, chapter.durationSeconds)
                } else {
                    spokenTrack(chapter.videoId!!, book.title, book.author, book.cover, whole.sumOf { it.durationSeconds ?: 0L }.takeIf { it > 0 })
                }
            }
        // All the chapters are remembered, though not all are queued: their number and lengths are the book's.
        val all = chapters.map { it.toQueued() }
        val place = positionMs?.let { DirectAudioPlace(chosen.audioId, it, (chosen.durationSeconds ?: 0L) * 1000) }
        jumpingTo = chosen.audioId.takeIf { inPart != null }
        start(SpokenQueue(book = known, chapters = all), tracks, shown.indexOfFirst { (it.videoId ?: it.audioId) == (chosen.videoId ?: chosen.audioId) }, book.title, place) {
            if (chosen.videoId == null) return@start
            val stored = bookStore.progressOf(book.id)?.placeIn(chosen, chapters)
            seekWhenReady(chosen.videoId, chosen.startMs + (positionMs ?: stored ?: 0L))
            jumpingTo = null
        }
        Logger.i(TAG, "Playing ${book.id} chapter ${index + 1}/${chapters.size}")
    }

    private fun start(
        queued: SpokenQueue,
        tracks: List<Track>,
        index: Int,
        name: String,
        place: DirectAudioPlace? = null,
        afterStart: suspend () -> Unit = {},
    ) {
        val track = tracks.getOrNull(index) ?: return
        playJob?.cancel()
        playJob =
            scope.launch {
                // The player asks SpokenWord where to start.
                SpokenWord.load(dataStore)
                place?.let { SpokenWord.note(it.audioId, it.positionMs, it.durationMs) }
                // Chapters are heard in order and once: a shuffle left on by music would scatter them.
                handler.player.shuffleModeEnabled = false
                handler.player.repeatMode = PlayerConstants.REPEAT_MODE_OFF
                queue.value = queued
                // A track keeps the name it was first stored with, and a book's may have been corrected since.
                if (queued.book != null) tracks.forEach { songs.updateTitleSongEntity(it.title, it.videoId) }
                handler.reset()
                handler.setQueueData(
                    QueueData.Data(
                        listTracks = ArrayList(tracks),
                        firstPlayedTrack = track,
                        playlistId = null,
                        playlistName = name,
                        playlistType = PlaylistType.PLAYLIST,
                        continuation = null,
                    ),
                )
                handler.loadMediaItem(track, Config.PLAYLIST_CLICK, index)
                queueFile.write(queued)
                afterStart()
            }
    }

    private suspend fun seekWhenReady(
        mediaId: String,
        positionMs: Long,
    ) {
        if (positionMs < 5_000L) return
        // The player ignores a seek before it has the track; a known length means it has.
        withTimeoutOrNull(20_000L) {
            handler.nowPlaying.first { it?.mediaId == mediaId }
            while (handler.player.duration <= 0L) delay(200)
            if (handler.nowPlaying.value?.mediaId == mediaId) handler.player.seekTo(positionMs)
        }
    }

    override fun togglePlayPause() {
        scope.launch { handler.onPlayerEvent(PlayerEvent.PlayPause) }
    }

    override fun playFrom(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
        positionMs: Long,
    ) {
        if (state.value.isEpisode(episode)) {
            scope.launch {
                handler.player.seekTo(positionMs)
                if (!state.value.isPlaying) handler.onPlayerEvent(PlayerEvent.PlayPause)
            }
            return
        }
        scope.launch {
            // Loaded first: what is stored would otherwise replace the place noted here.
            SpokenWord.load(dataStore)
            SpokenWord.note(episode.audioId, positionMs, (episode.durationSeconds ?: 0L) * 1000)
            play(show, episode)
        }
    }

    override fun markPlayed(
        audioId: String,
        played: Boolean,
    ) {
        scope.launch {
            SpokenWord.load(dataStore)
            if (played) SpokenWord.markFinished(audioId) else SpokenWord.forget(audioId)
            SpokenWord.save(dataStore)
        }
    }

    private fun queued(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
    ) = QueuedEpisode(show.copy(description = null), episode.copy(description = null))

    private fun trackOf(item: QueuedEpisode): Track =
        spokenTrack(playable(item.episode.audioId), item.episode.title, item.show.title, item.episode.imageUrl ?: item.show.imageUrl, item.episode.durationSeconds)

    private fun playable(audioId: String): String = if (DirectAudio.isDirect(audioId)) spokenDownloads().playableId(audioId) else audioId

    private fun itemOf(
        audioId: String,
        queued: SpokenQueue,
    ): SpokenItem {
        queued.episodes.firstOrNull { sameAudio(it.episode.audioId, audioId) }?.let { return SpokenItem(audioId, show = it.show, episode = it.episode) }
        val chapter = queued.chapters.firstOrNull { sameAudio(it.toChapter().audioId, audioId) }
        return SpokenItem(audioId, book = queued.book.takeIf { chapter != null }, chapterTitle = chapter?.title)
    }

    private fun AudiobookChapter.toQueued() = QueuedChapter(title, audioUrl, durationSeconds, key, videoId, startSeconds)

    private fun QueuedChapter.toChapter() = AudiobookChapter(title, audioUrl, durationSeconds, key, videoId, startSeconds)

    private companion object {
        const val TAG = "OpenPodcast"
        const val EPISODES_BEFORE = 50
        const val EPISODES_AFTER = 150
        const val CHAPTERS_BEFORE = 200
        const val CHAPTERS_AFTER = 400
    }
}

private val podcastPlayerInstance: OpenPodcastPlayer by lazy {
    MusicQueuePodcastPlayer(getKoin().get(), getKoin().get(), getKoin().get())
}

/** One player per process. */
fun openPodcastPlayer(): OpenPodcastPlayer = podcastPlayerInstance
