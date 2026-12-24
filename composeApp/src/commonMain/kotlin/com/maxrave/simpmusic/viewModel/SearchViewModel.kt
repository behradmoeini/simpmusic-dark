/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.utils.toTrack
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.SearchHistory
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.mood.Mood
import com.maxrave.domain.data.model.searchResult.SearchKind
import com.maxrave.domain.data.model.searchResult.SearchOutcome
import com.maxrave.domain.data.model.searchResult.SearchOverview
import com.maxrave.domain.data.model.searchResult.albums.AlbumsResult
import com.maxrave.domain.data.model.searchResult.artists.ArtistsResult
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import com.maxrave.domain.data.type.SearchResultType
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.repository.LocalPlaylistRepository
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toQueryList
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.podcast.OpenPodcastDirectory
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.recommendation.SimilarMix
import com.maxrave.simpmusic.utils.searchRelevance
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.albums
import simpmusic.composeapp.generated.resources.all
import simpmusic.composeapp.generated.resources.artists
import simpmusic.composeapp.generated.resources.featured_playlists
import simpmusic.composeapp.generated.resources.playlists
import simpmusic.composeapp.generated.resources.podcasts
import simpmusic.composeapp.generated.resources.songs
import simpmusic.composeapp.generated.resources.videos

/** Why a search has nothing to show, when it is not that nothing was found. */
enum class SearchFailure { REFUSED, OFFLINE }

/** One chip's list. */
data class SearchList(
    val items: List<SearchResultType> = emptyList(),
    /** Asks for the next page; null at the end. */
    val next: String? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val failure: SearchFailure? = null,
)

/** What the device itself has for the words: it answers at once, and offline. */
data class LibraryHits(
    val songs: List<SongEntity> = emptyList(),
    val playlists: List<LocalPlaylistEntity> = emptyList(),
) {
    val isEmpty: Boolean get() = songs.isEmpty() && playlists.isEmpty()
}

data class SearchScreenState(
    /** The words the results below answer; the field may already hold others. */
    val query: String = "",
    val searchType: SearchType = SearchType.ALL,
    /** All: the best match, then a few of each kind. */
    val overview: SearchOverview? = null,
    /** Every chip but Podcasts, by type. ALL holds only its loading and failure here. */
    val lists: Map<SearchType, SearchList> = emptyMap(),
    /** Podcasts from the open directory (Apple, fyyd); null while they are not asked for yet. */
    val podcasts: List<OpenPodcastShow>? = null,
    val library: LibraryHits = LibraryHits(),
    val suggestQueries: List<String> = emptyList(),
    val suggestItems: List<SearchResultType> = emptyList(),
    val suggestLibrary: LibraryHits = LibraryHits(),
    /** YouTube Music could not be asked for suggestions, so an empty list does not mean "nothing found". */
    val suggestFailed: Boolean = false,
) {
    val current: SearchList get() = lists[searchType] ?: SearchList()
}

enum class SearchType(
    /** The filter of YouTube Music's search page this chip asks for. */
    val kind: SearchKind?,
) {
    ALL(null),
    SONGS(SearchKind.SONG),
    ARTISTS(SearchKind.ARTIST),
    ALBUMS(SearchKind.ALBUM),
    PLAYLISTS(SearchKind.PLAYLIST),
    VIDEOS(SearchKind.VIDEO),
    PODCASTS(null),
    FEATURED_PLAYLISTS(SearchKind.FEATURED_PLAYLIST),
}

fun SearchType.toStringRes(): StringResource =
    when (this) {
        SearchType.ALL -> Res.string.all
        SearchType.SONGS -> Res.string.songs
        SearchType.VIDEOS -> Res.string.videos
        SearchType.ALBUMS -> Res.string.albums
        SearchType.ARTISTS -> Res.string.artists
        SearchType.PLAYLISTS -> Res.string.playlists
        SearchType.FEATURED_PLAYLISTS -> Res.string.featured_playlists
        SearchType.PODCASTS -> Res.string.podcasts
    }

class SearchViewModel(
    private val searchRepository: SearchRepository,
    private val homeRepository: HomeRepository,
    private val songRepository: SongRepository,
    private val localPlaylistRepository: LocalPlaylistRepository,
) : BaseViewModel() {
    private val _state = MutableStateFlow(SearchScreenState())
    val searchScreenState: StateFlow<SearchScreenState> = _state

    private val _searchHistory: MutableStateFlow<List<String>> = MutableStateFlow(emptyList())

    /** Past searches, newest first. */
    val searchHistory: StateFlow<List<String>> = _searchHistory

    init {
        viewModelScope.launch { readHistory() }
    }

    /* ------------------------------------------------------------ results */

    private var searchJob: Job? = null
    private val listJobs = HashMap<SearchType, Job>()
    private var podcastJob: Job? = null

    /** Someone asked for [query]: it goes on the list of recent searches, and its results replace the last ones. */
    fun submit(query: String) {
        val words = query.trim()
        if (words.isEmpty()) return
        remember(words)
        run(words)
    }

    /** The words as typed, when YouTube Music had searched for another spelling. */
    fun searchExactly() = run(_state.value.query, exact = true)

    /** The same search again: pull to refresh, and Retry. Only what the chip on screen shows is asked for. */
    fun refresh() {
        val state = _state.value
        if (state.query.isEmpty()) return
        when (state.searchType) {
            SearchType.ALL -> run(state.query)
            SearchType.PODCASTS -> loadPodcasts(state.query)
            else -> loadList(state.searchType, state.query)
        }
    }

    private fun run(
        words: String,
        exact: Boolean = false,
    ) {
        searchJob?.cancel()
        podcastJob?.cancel()
        listJobs.values.forEach { it.cancel() }
        listJobs.clear()
        suggestJob?.cancel()
        val type = _state.value.searchType
        _state.value = SearchScreenState(query = words, searchType = type, lists = mapOf(SearchType.ALL to SearchList(loading = true)))
        searchJob =
            viewModelScope.launch {
                launch {
                    val hits = library(words)
                    _state.update { it.copy(library = hits) }
                }
                val outcome = searchRepository.searchOverview(words, exact)
                _state.update { state ->
                    state.copy(
                        overview = outcome.valueOrNull()?.withoutDoubles(),
                        lists = state.lists + (SearchType.ALL to SearchList(failure = outcome.failure())),
                    )
                }
                val found = outcome.valueOrNull()?.let { listOfNotNull(it.top) + it.topMore + it.items }.orEmpty()
                resolveAhead(found.filterIsInstance<SongsResult>().map { it.toTrack() })
            }
        loadPodcasts(words)
        if (type != SearchType.ALL && type != SearchType.PODCASTS) loadList(type, words)
    }

    /** A chip shows its own search, made the first time it is opened for these words. */
    fun setSearchType(type: SearchType) {
        _state.update { it.copy(searchType = type) }
        val state = _state.value
        if (type.kind != null && state.query.isNotEmpty() && state.lists[type].let { it == null || it.failure != null }) {
            loadList(type, state.query)
        }
    }

    /** Back to the page before the search: its words and results are gone, the chip starts at All. */
    fun clear() {
        searchJob?.cancel()
        podcastJob?.cancel()
        suggestJob?.cancel()
        listJobs.values.forEach { it.cancel() }
        listJobs.clear()
        _state.value = SearchScreenState()
    }

    private fun loadList(
        type: SearchType,
        query: String,
    ) {
        val kind = type.kind ?: return
        listJobs[type]?.cancel()
        setList(type) { it.copy(loading = true, failure = null) }
        listJobs[type] =
            viewModelScope.launch {
                val outcome = searchRepository.searchPage(kind, query)
                setList(type) { last ->
                    when (outcome) {
                        is SearchOutcome.Found -> SearchList(outcome.value.items.distinctById(), outcome.value.continuation)
                        else -> last.copy(loading = false, failure = outcome.failure())
                    }
                }
            }
    }

    /** The list on screen reached its end. A page that does not come leaves the list as it is; scrolling asks again. */
    fun loadMore() {
        val state = _state.value
        val type = state.searchType
        val kind = type.kind ?: return
        val list = state.current
        val next = list.next ?: return
        if (list.loading || list.loadingMore) return
        setList(type) { it.copy(loadingMore = true) }
        listJobs[type] =
            viewModelScope.launch {
                val outcome = searchRepository.searchPage(kind, state.query, next)
                setList(type) { last ->
                    when (outcome) {
                        is SearchOutcome.Found -> {
                            val all = (last.items + outcome.value.items).distinctById()
                            // A page that brings nothing new is the end, whatever it says about another.
                            SearchList(all, outcome.value.continuation.takeIf { all.size > last.items.size })
                        }
                        else -> last.copy(loadingMore = false)
                    }
                }
            }
    }

    private fun setList(
        type: SearchType,
        change: (SearchList) -> SearchList,
    ) = _state.update { it.copy(lists = it.lists + (type to change(it.lists[type] ?: SearchList()))) }

    private fun loadPodcasts(query: String) {
        podcastJob?.cancel()
        setList(SearchType.PODCASTS) { SearchList(loading = true) }
        podcastJob =
            viewModelScope.launch {
                try {
                    val shows = OpenPodcastDirectory.search(query)
                    _state.update { it.copy(podcasts = shows.sortedByDescending { show -> searchRelevance(query, show.title, show.author) }) }
                    setList(SearchType.PODCASTS) { SearchList() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    setList(SearchType.PODCASTS) { SearchList(failure = SearchFailure.OFFLINE) }
                }
            }
    }

    private fun SearchOutcome<*>.failure(): SearchFailure? =
        when (this) {
            is SearchOutcome.Found -> null
            is SearchOutcome.Blocked -> SearchFailure.REFUSED
            is SearchOutcome.Failed -> SearchFailure.OFFLINE
        }

    /* ------------------------------------------------------ while typing */

    private var suggestJob: Job? = null

    /**
     * What to show under the field for the words so far. The device's own songs come with every
     * letter; YouTube Music is asked once the typing rests, and an older answer never lands on newer words.
     */
    fun suggest(query: String) {
        suggestJob?.cancel()
        val words = query.trim()
        if (words.isEmpty()) {
            _state.update { it.copy(suggestQueries = emptyList(), suggestItems = emptyList(), suggestLibrary = LibraryHits(), suggestFailed = false) }
            return
        }
        suggestJob =
            viewModelScope.launch {
                val hits = library(words)
                _state.update { it.copy(suggestLibrary = hits) }
                delay(TYPING_REST_MS)
                searchRepository.getSuggestQuery(words).collect { answer ->
                    val data = (answer as? Resource.Success)?.data
                    if (data == null) {
                        _state.update { it.copy(suggestFailed = true) }
                        return@collect
                    }
                    _state.update {
                        it.copy(suggestQueries = data.queries, suggestItems = data.recommendedItems.distinctById(), suggestFailed = false)
                    }
                }
            }
    }

    /* ----------------------------------------------------------- library */

    private var ownSongs: List<SongEntity> = emptyList()
    private var ownPlaylists: List<LocalPlaylistEntity> = emptyList()
    private var ownReadAt = 0L

    /** Liked and downloaded songs and the listener's own playlists that answer [words], best first. */
    private suspend fun library(words: String): LibraryHits =
        withContext(Dispatchers.Default) {
            if (currentTimeMillisNow() - ownReadAt > LIBRARY_FRESH_MS) {
                ownSongs = (songRepository.getLikedSongs().first() + songRepository.getDownloadedSongs().first().orEmpty()).distinctBy { it.videoId }
                ownPlaylists = localPlaylistRepository.getAllLocalPlaylists().first()
                ownReadAt = currentTimeMillisNow()
            }

            fun <T> List<T>.best(score: (T) -> Int): List<T> =
                map { it to score(it) }.filter { it.second > 0 }.sortedByDescending { it.second }.take(LIBRARY_HITS).map { it.first }
            LibraryHits(
                songs = ownSongs.best { searchRelevance(words, it.title, it.artistName.orEmpty().joinToString(" ")) },
                playlists = ownPlaylists.best { searchRelevance(words, it.title) },
            )
        }

    /* ----------------------------------------------------------- history */

    private suspend fun readHistory() {
        _searchHistory.value =
            searchRepository
                .getSearchHistory()
                .first()
                .toQueryList()
                .asReversed()
                .distinctBy { it.trim().lowercase() }
                .take(MAX_HISTORY)
    }

    /** Puts [query] on top of the recent searches. */
    fun remember(query: String) {
        val words = query.trim()
        if (words.isEmpty()) return
        viewModelScope.launch {
            // "Hello" typed after "hello" is the same search.
            _searchHistory.value.filter { it != words && it.equals(words, ignoreCase = true) }.forEach { searchRepository.deleteSearchHistory(it) }
            searchRepository.insertSearchHistory(SearchHistory(query = words)).first()
            readHistory()
        }
    }

    fun forget(query: String) {
        viewModelScope.launch {
            searchRepository.deleteSearchHistory(query)
            readHistory()
        }
    }

    fun deleteSearchHistory() {
        viewModelScope.launch {
            searchRepository.deleteSearchHistory()
            readHistory()
        }
    }

    /* ------------------------------------------------- the page without words */

    /** Browse categories shown while nothing is searched, the way YouTube Music itself does. */
    private val _moodAndGenres: MutableStateFlow<Mood?> = MutableStateFlow(null)
    val moodAndGenres: StateFlow<Mood?> = _moodAndGenres

    /** They could not be read, and no copy of them is on the device. */
    val moodsFailed = MutableStateFlow(false)

    /** Cover art per category params, filled in as tiles scroll into view. */
    private val _moodArtwork: MutableStateFlow<Map<String, String>> = MutableStateFlow(emptyMap())
    val moodArtwork: StateFlow<Map<String, String>> = _moodArtwork

    private val requestedArtwork = mutableSetOf<String>()
    private var moodJob: Job? = null

    /**
     * Read once for the app's lifetime: this ViewModel is a Koin `single`, and the list changes about
     * as often as YouTube ships a new mood. Called each time the page opens, for the times it failed.
     */
    fun loadMoods() {
        if (_moodAndGenres.value != null || moodJob?.isActive == true) return
        moodsFailed.value = false
        moodJob =
            viewModelScope.launch {
                homeRepository.getMoodAndMomentsData().collect { resource ->
                    if (resource is Resource.Success) resource.data?.let { _moodAndGenres.value = it }
                }
                moodsFailed.value = _moodAndGenres.value == null
            }
    }

    /**
     * Resolves the cover for one category. Called from the tile itself, so only categories someone
     * scrolls to cost a request; [requestedArtwork] keeps a tile scrolling in and out from asking again.
     */
    fun loadMoodArtwork(params: String) {
        if (!requestedArtwork.add(params)) return
        viewModelScope.launch {
            homeRepository.getMoodCategoryArtwork(params).collect { url ->
                if (url != null) _moodArtwork.update { it + (params to url) } else requestedArtwork.remove(params)
            }
        }
    }

    private companion object {
        const val TYPING_REST_MS = 250L
        const val LIBRARY_FRESH_MS = 30_000L
        const val LIBRARY_HITS = 4
        const val MAX_HISTORY = 50
    }
}

/** The song or page a result stands for; a list keyed by it can hold each one once. */
fun SearchResultType.resultId(): String =
    when (this) {
        is SongsResult -> videoId
        is VideosResult -> videoId
        is AlbumsResult -> browseId
        is ArtistsResult -> browseId
        is PlaylistsResult -> browseId
        else -> hashCode().toString()
    }

private fun List<SearchResultType>.distinctById(): List<SearchResultType> = filter { it.resultId().isNotBlank() }.distinctBy { it.resultId() }

/**
 * Each recording once. YouTube Music lists a song and its video as two rows; the video goes when the
 * song is there, and nothing shown in the top result comes again under it. Its own podcasts are left
 * out: Listen's podcasts come from the open directory.
 */
internal fun SearchOverview.withoutDoubles(): SearchOverview {
    fun SearchResultType.recording(): String? =
        when (this) {
            is SongsResult -> SimilarMix.matchKey(artists?.firstOrNull()?.name.orEmpty(), title.orEmpty())
            is VideosResult -> SimilarMix.matchKey(artists?.firstOrNull()?.name.orEmpty(), title)
            else -> null
        }

    fun SearchResultType.isPodcast() = this is PlaylistsResult && resultType == "Podcast"
    val top = top?.takeUnless { it.isPodcast() }
    val shown = listOfNotNull(top) + topMore
    val ids = shown.map { it.resultId() }.toHashSet()
    val songs = (shown + items).filterIsInstance<SongsResult>().mapNotNull { it.recording() }.toSet()
    val more = topMore.filter { it.resultId() != top?.resultId() && !it.isPodcast() }.distinctBy { it.resultId() }
    return copy(
        top = top,
        topMore = more,
        items =
            items.filter { item ->
                !item.isPodcast() && ids.add(item.resultId()) && !(item is VideosResult && item.recording() in songs)
            },
    )
}
