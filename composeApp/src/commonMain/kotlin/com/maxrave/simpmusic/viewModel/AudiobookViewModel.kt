package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.domain.data.player.SpokenWord
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.audiobook.Audiobook
import com.maxrave.simpmusic.audiobook.AudiobookBookmark
import com.maxrave.simpmusic.audiobook.AudiobookCatalog
import com.maxrave.simpmusic.audiobook.AudiobookChapter
import com.maxrave.simpmusic.audiobook.AudiobookLibrary
import com.maxrave.simpmusic.audiobook.AudiobookProgress
import com.maxrave.simpmusic.audiobook.AudiobookStore
import com.maxrave.simpmusic.audiobook.cutLongVideos
import com.maxrave.simpmusic.audiobook.isTheBook
import com.maxrave.simpmusic.audiobook.namedAs
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.podcast.OpenPodcastPlayer
import com.maxrave.simpmusic.podcast.OpenPodcastPlayerState
import com.maxrave.simpmusic.podcast.SpokenDownload
import com.maxrave.simpmusic.podcast.SpokenDownloadState
import com.maxrave.simpmusic.podcast.SpokenLanguage
import com.maxrave.simpmusic.podcast.openPodcastPlayer
import com.maxrave.simpmusic.podcast.spokenDownloads
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.core.component.inject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.audiobooks_bookmark_added

/** What a search of the Audiobooks page found, by where it was found. */
data class AudiobookSearch(
    /** From the catalogue and, after them, archive.org's own search. */
    val books: List<Audiobook> = emptyList(),
    /** YouTube playlists for "کتاب صوتی <query>" or "<query> audiobook". */
    val youtube: List<PlaylistsResult> = emptyList(),
)

/** Home's Audiobooks page and the book page. */
class AudiobookViewModel(
    dataStoreManager: DataStoreManager,
    private val searchRepository: SearchRepository,
) : BaseViewModel() {
    private val playlists: PlaylistRepository by inject()
    private val store = AudiobookStore(dataStoreManager)
    val player: OpenPodcastPlayer = openPodcastPlayer()
    val playerState: StateFlow<OpenPodcastPlayerState> = player.state

    val saved: StateFlow<List<Audiobook>> =
        store.saved.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val progress: StateFlow<List<AudiobookProgress>> =
        store.progress.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** [progress] without the books taken off the row by hand. */
    val continuing: StateFlow<List<AudiobookProgress>> =
        store.progress.map { all -> all.filter { !it.dropped } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val bookmarks: StateFlow<List<AudiobookBookmark>> =
        store.bookmarks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val downloadStates: StateFlow<Map<String, SpokenDownloadState>> = spokenDownloads().states

    /** Books with parts on the device, the last asked for first. */
    val downloadedBooks: StateFlow<List<Audiobook>> =
        spokenDownloads()
            .items
            .combine(AudiobookLibrary.current) { items: List<SpokenDownload>, _ ->
                items.mapNotNull { it.book }.distinctBy { it.id }.map { it.namedAs(AudiobookLibrary.listed(it.id)) }
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _catalog = MutableStateFlow<OpenPodcastLoad<AudiobookCatalog>>(OpenPodcastLoad.Idle)
    val catalog: StateFlow<OpenPodcastLoad<AudiobookCatalog>> = _catalog

    private var catalogJob: Job? = null

    private val _search = MutableStateFlow<OpenPodcastLoad<AudiobookSearch>>(OpenPodcastLoad.Idle)
    val search: StateFlow<OpenPodcastLoad<AudiobookSearch>> = _search
    private var searchJob: Job? = null

    private val _chapters = MutableStateFlow<OpenPodcastLoad<List<AudiobookChapter>>>(OpenPodcastLoad.Idle)
    val chapters: StateFlow<OpenPodcastLoad<List<AudiobookChapter>>> = _chapters

    /** The copy on the device at once, then the list as it is now. Asked on every opening: a list once read is not kept for good. */
    fun loadCatalog(force: Boolean = false) {
        if (catalogJob?.isActive == true) return
        if (_catalog.value !is OpenPodcastLoad.Ready) _catalog.value = OpenPodcastLoad.Loading
        catalogJob =
            viewModelScope.launch {
                try {
                    if (!force) _catalog.value = OpenPodcastLoad.Ready(AudiobookLibrary.held())
                    _catalog.value = OpenPodcastLoad.Ready(AudiobookLibrary.catalog(force))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Catalogue failed: ${e.message}")
                    if (_catalog.value !is OpenPodcastLoad.Ready) _catalog.value = OpenPodcastLoad.Failed
                }
            }
    }

    /** Debounced. The catalogue answers at once; archive.org and YouTube are asked alongside. */
    fun search(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _search.value = OpenPodcastLoad.Idle
            return
        }
        val local = (_catalog.value as? OpenPodcastLoad.Ready)?.value?.let { AudiobookLibrary.filter(it, query) }.orEmpty()
        _search.value = if (local.isEmpty()) OpenPodcastLoad.Loading else OpenPodcastLoad.Ready(AudiobookSearch(books = local))
        searchJob =
            viewModelScope.launch {
                delay(500)
                coroutineScope {
                    val archive = async { runCatching { AudiobookLibrary.searchArchive(query) }.getOrDefault(emptyList()) }
                    val youtube = async { youtubePlaylists(if (isEnglish(query)) "$query audiobook" else "$YOUTUBE_PREFIX $query").filter { isTheBook(it.title, query) } }
                    val books = (local + archive.await()).distinctBy { it.id }
                    _search.value = OpenPodcastLoad.Ready(AudiobookSearch(books = books))
                    _search.value = OpenPodcastLoad.Ready(AudiobookSearch(books = books, youtube = youtube.await()))
                }
            }
    }

    private suspend fun youtubePlaylists(query: String): List<PlaylistsResult> =
        try {
            (searchRepository.getSearchDataPlaylist(query).first() as? Resource.Success)?.data.orEmpty().distinctBy { it.browseId }.take(20)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(TAG, "YouTube playlists failed: ${e.message}")
            emptyList()
        }

    fun loadChapters(book: Audiobook) {
        _chapters.value = OpenPodcastLoad.Loading
        viewModelScope.launch {
            _chapters.value =
                try {
                    OpenPodcastLoad.Ready(if (book.source == Audiobook.SOURCE_YOUTUBE) youtubeChapters(book) else AudiobookLibrary.chapters(book))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Chapters failed for ${book.id}: ${e.message}")
                    // Without a connection: the parts that are on the device.
                    downloadedChapters(book).takeIf { it.isNotEmpty() }?.let { OpenPodcastLoad.Ready(it) } ?: OpenPodcastLoad.Failed
                }
        }
    }

    private fun downloadedChapters(book: Audiobook): List<AudiobookChapter> =
        if (book.source != Audiobook.SOURCE_YOUTUBE) {
            emptyList()
        } else {
            spokenDownloads().items.value.filter { it.book?.id == book.id }.map { AudiobookChapter(title = it.chapterTitle, audioUrl = "", durationSeconds = null, videoId = it.audioId) }
        }

    /** A playlist's videos as the parts of a book, so it keeps the listener's place like any other. */
    private suspend fun youtubeChapters(opened: Audiobook): List<AudiobookChapter> {
        // Opened from a copy with an old name, a book would get its parts named in the wrong language.
        runCatching { AudiobookLibrary.catalog() }.onFailure { if (it is CancellationException) throw it }
        val book = opened.namedAs(AudiobookLibrary.listed(opened.id))
        book.singleVideo?.let { return AudiobookLibrary.partsOfVideo(book, it) }
        AudiobookLibrary.listedParts(book).takeIf { it.isNotEmpty() }?.let { return cutLongVideos(it, persian = book.lang == "fa") }
        val playlist = (playlists.getFullPlaylistData(book.ref, "").lastOrNull() as? Resource.Success)?.data ?: error("No playlist ${book.ref}")
        return playlist.tracks
            .map { AudiobookChapter(title = it.title, audioUrl = "", durationSeconds = it.durationSeconds?.toLong()?.takeIf { s -> s > 0 }, videoId = it.videoId) }
            .distinctBy { it.videoId }
            .let { cutLongVideos(it, persian = book.lang == "fa") }
    }

    /** The catalogue's copy of a book, which has the description a navigation route does not carry. */
    fun catalogBook(id: String): Audiobook? = (_catalog.value as? OpenPodcastLoad.Ready)?.value?.books?.firstOrNull { it.id == id }

    fun toggleSaved(book: Audiobook) {
        viewModelScope.launch { store.toggleSaved(book) }
    }

    fun dropFromContinue(bookId: String) {
        viewModelScope.launch { store.dropFromContinue(bookId) }
    }

    fun forgetProgress(bookId: String) {
        viewModelScope.launch { store.forget(bookId) }
    }

    fun play(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
        index: Int,
    ) {
        val chapter = chapters.getOrNull(index) ?: return
        if (playerState.value.isChapter(chapter)) player.togglePlayPause() else player.playBook(book, chapters, index)
    }

    /** Remembers where the player is now; [chapters] are the open book's. */
    fun addBookmark(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
    ) {
        val chapter = chapters.firstOrNull { playerState.value.isChapter(it) } ?: return
        val position = (mediaPlayerHandler.player.currentPosition - chapter.startMs).coerceAtLeast(0L)
        viewModelScope.launch {
            store.addBookmark(AudiobookBookmark(book.id, chapter.audioId, chapter.title, position, currentTimeMillisNow()))
            makeToast(getString(Res.string.audiobooks_bookmark_added))
        }
    }

    fun removeBookmark(bookmark: AudiobookBookmark) {
        viewModelScope.launch { store.removeBookmark(bookmark) }
    }

    fun playBookmark(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
        bookmark: AudiobookBookmark,
    ) {
        val key = DirectAudio.progressKeyOf(bookmark.chapterId)
        val index = chapters.indexOfFirst { DirectAudio.progressKeyOf(it.audioId) == key }
        if (index >= 0) player.playBook(book, chapters, index, bookmark.positionMs)
    }

    fun download(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
    ) = spokenDownloads().download(book, chapters)

    fun removeDownload(chapters: List<AudiobookChapter>) = spokenDownloads().remove(chapters.map { it.downloadId })

    /** Back to never opened: the book leaves "Continue listening" and every part starts at its beginning. */
    fun startOver(
        book: Audiobook,
        chapters: List<AudiobookChapter>,
    ) {
        forgetProgress(book.id)
        chapters.forEach { if (SpokenWord.of(it.audioId) != null) player.markPlayed(it.audioId, false) }
    }

    companion object {
        /** A YouTube playlist as a book. */
        fun bookOf(playlist: PlaylistsResult): Audiobook =
            Audiobook(
                id = "yt:" + playlist.browseId,
                source = Audiobook.SOURCE_YOUTUBE,
                ref = playlist.browseId,
                title = playlist.title,
                author = playlist.author,
                lang = if (isEnglish(playlist.title)) "en" else "fa",
                cover = playlist.thumbnails.maxByOrNull { it.width }?.url.orEmpty(),
            )

        private fun isEnglish(text: String) = SpokenLanguage.of(text) == SpokenLanguage.LATIN

        private const val TAG = "Audiobook"
        private const val YOUTUBE_PREFIX = "کتاب صوتی"
    }
}
