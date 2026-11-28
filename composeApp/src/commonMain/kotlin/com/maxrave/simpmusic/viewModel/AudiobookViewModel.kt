package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.audiobook.Audiobook
import com.maxrave.simpmusic.audiobook.AudiobookCatalog
import com.maxrave.simpmusic.audiobook.AudiobookChapter
import com.maxrave.simpmusic.audiobook.AudiobookLibrary
import com.maxrave.simpmusic.audiobook.AudiobookProgress
import com.maxrave.simpmusic.audiobook.AudiobookStore
import com.maxrave.simpmusic.podcast.OpenPodcastPlayer
import com.maxrave.simpmusic.podcast.OpenPodcastPlayerState
import com.maxrave.simpmusic.podcast.openPodcastPlayer
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What a search of the Audiobooks page found, by where it was found. */
data class AudiobookSearch(
    /** From the catalogue and, after them, archive.org's own search. */
    val books: List<Audiobook> = emptyList(),
    /** YouTube playlists for "کتاب صوتی <query>": where most Persian audiobooks are. */
    val youtube: List<PlaylistsResult> = emptyList(),
)

/** Home's Audiobooks page and the book page. */
class AudiobookViewModel(
    dataStoreManager: DataStoreManager,
    private val searchRepository: SearchRepository,
) : BaseViewModel() {
    private val store = AudiobookStore(dataStoreManager)
    val player: OpenPodcastPlayer = openPodcastPlayer()
    val playerState: StateFlow<OpenPodcastPlayerState> = player.state

    val saved: StateFlow<List<Audiobook>> =
        store.saved.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val progress: StateFlow<List<AudiobookProgress>> =
        store.progress.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _catalog = MutableStateFlow<OpenPodcastLoad<AudiobookCatalog>>(OpenPodcastLoad.Idle)
    val catalog: StateFlow<OpenPodcastLoad<AudiobookCatalog>> = _catalog

    private val _search = MutableStateFlow<OpenPodcastLoad<AudiobookSearch>>(OpenPodcastLoad.Idle)
    val search: StateFlow<OpenPodcastLoad<AudiobookSearch>> = _search
    private var searchJob: Job? = null

    /** YouTube's playlists for "کتاب صوتی", shown as a shelf of their own. */
    private val _youtubeShelf = MutableStateFlow<List<PlaylistsResult>>(emptyList())
    val youtubeShelf: StateFlow<List<PlaylistsResult>> = _youtubeShelf

    private val _chapters = MutableStateFlow<OpenPodcastLoad<List<AudiobookChapter>>>(OpenPodcastLoad.Idle)
    val chapters: StateFlow<OpenPodcastLoad<List<AudiobookChapter>>> = _chapters

    fun loadCatalog(force: Boolean = false) {
        if (!force && (_catalog.value is OpenPodcastLoad.Ready || _catalog.value is OpenPodcastLoad.Loading)) return
        _catalog.value = OpenPodcastLoad.Loading
        viewModelScope.launch {
            _catalog.value =
                try {
                    OpenPodcastLoad.Ready(AudiobookLibrary.catalog(force))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Catalogue failed: ${e.message}")
                    OpenPodcastLoad.Failed
                }
        }
        if (_youtubeShelf.value.isEmpty()) {
            viewModelScope.launch { _youtubeShelf.value = youtubePlaylists(YOUTUBE_SHELF_QUERY) }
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
                    val youtube = async { youtubePlaylists("$YOUTUBE_PREFIX $query") }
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
                    OpenPodcastLoad.Ready(AudiobookLibrary.chapters(book))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Chapters failed for ${book.id}: ${e.message}")
                    OpenPodcastLoad.Failed
                }
        }
    }

    /** The catalogue's copy of a book, which has the description a navigation route does not carry. */
    fun catalogBook(id: String): Audiobook? = (_catalog.value as? OpenPodcastLoad.Ready)?.value?.books?.firstOrNull { it.id == id }

    fun toggleSaved(book: Audiobook) {
        viewModelScope.launch { store.toggleSaved(book) }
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

    private companion object {
        const val TAG = "Audiobook"
        const val YOUTUBE_PREFIX = "کتاب صوتی"
        const val YOUTUBE_SHELF_QUERY = "کتاب صوتی کامل"
    }
}
