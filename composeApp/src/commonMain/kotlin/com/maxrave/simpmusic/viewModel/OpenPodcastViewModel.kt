package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.eygraber.uri.Uri
import com.maxrave.domain.data.player.SpokenWord
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.expect.shareImage
import com.maxrave.simpmusic.podcast.EpisodeSuggestion
import com.maxrave.simpmusic.podcast.ListenersShelf
import com.maxrave.simpmusic.podcast.NewEpisodes
import com.maxrave.simpmusic.podcast.OpenPodcastDirectory
import com.maxrave.simpmusic.podcast.OpenPodcastFeed
import com.maxrave.simpmusic.podcast.OpenPodcastHistory
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.podcast.OpenPodcastSubscriptions
import com.maxrave.simpmusic.podcast.Opml
import com.maxrave.simpmusic.podcast.PodcastForYou
import com.maxrave.simpmusic.podcast.PodcastRecommender
import com.maxrave.simpmusic.podcast.SpokenDownload
import com.maxrave.simpmusic.podcast.SpokenDownloadState
import com.maxrave.simpmusic.podcast.SpokenEpisodeHit
import com.maxrave.simpmusic.podcast.searchEpisodes
import com.maxrave.simpmusic.podcast.spokenDownloads
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.open_podcasts_export
import simpmusic.composeapp.generated.resources.open_podcasts_export_failed
import simpmusic.composeapp.generated.resources.open_podcasts_import_done
import simpmusic.composeapp.generated.resources.open_podcasts_import_failed

/** Loading state of one list or feed. */
sealed interface OpenPodcastLoad<out T> {
    data object Idle : OpenPodcastLoad<Nothing>

    data object Loading : OpenPodcastLoad<Nothing>

    data class Ready<T>(
        val value: T,
    ) : OpenPodcastLoad<T>

    data object Failed : OpenPodcastLoad<Nothing>
}

/** What a search of the Podcasts page found. */
data class OpenPodcastSearch(
    val shows: List<OpenPodcastShow> = emptyList(),
    val episodes: List<SpokenEpisodeHit> = emptyList(),
)

/** Home's Podcasts tab and the show page. Nothing here talks to YouTube. */
class OpenPodcastViewModel(
    dataStoreManager: DataStoreManager,
) : BaseViewModel() {
    private val subscriptionStore = OpenPodcastSubscriptions(dataStoreManager)
    private val recommender = PodcastRecommender(dataStoreManager)
    private val history = OpenPodcastHistory(dataStoreManager)
    private val newEpisodeStore = NewEpisodes(dataStoreManager)

    /** The followed shows, or null until they are read: "none" and "not known yet" look different. */
    val subscriptions: StateFlow<List<OpenPodcastShow>?> =
        subscriptionStore.shows.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Episodes begun and not finished, the last played first. */
    val continueListening: StateFlow<List<SpokenEpisodeHit>> =
        combine(history.plays, SpokenWord.progress) { plays, progress ->
            plays
                .mapNotNull { play -> play.episode?.let { SpokenEpisodeHit(play.show, it) } }
                .filter { hit -> SpokenWord.find(progress, hit.episode.audioId)?.let { !it.finished && it.positionMs > 0 } == true }
                .take(MAX_CONTINUE)
        }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Episodes and books on the device or on their way to it. */
    val downloads: StateFlow<List<SpokenDownload>> = spokenDownloads().items
    val downloadStates: StateFlow<Map<String, SpokenDownloadState>> = spokenDownloads().states

    /** Null until it is read, so the switch does not flip in front of the listener. */
    val notifyNewEpisodes: StateFlow<Boolean?> =
        newEpisodeStore.notify.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _trending = MutableStateFlow<OpenPodcastLoad<List<OpenPodcastShow>>>(OpenPodcastLoad.Idle)
    val trending: StateFlow<OpenPodcastLoad<List<OpenPodcastShow>>> = _trending

    private val _searchResults = MutableStateFlow<OpenPodcastLoad<OpenPodcastSearch>>(OpenPodcastLoad.Idle)
    val searchResults: StateFlow<OpenPodcastLoad<OpenPodcastSearch>> = _searchResults
    private var searchJob: Job? = null
    private var feedJob: Job? = null

    private val _feed = MutableStateFlow<OpenPodcastLoad<OpenPodcastFeed>>(OpenPodcastLoad.Idle)
    val feed: StateFlow<OpenPodcastLoad<OpenPodcastFeed>> = _feed

    private val _forYou = MutableStateFlow<OpenPodcastLoad<PodcastForYou>>(OpenPodcastLoad.Idle)

    /** Shows and episodes picked for the listener; empty lists when they have no shows yet. */
    val forYou: StateFlow<OpenPodcastLoad<PodcastForYou>> = _forYou

    private val _newEpisodes = MutableStateFlow<List<EpisodeSuggestion>>(emptyList())

    /** The latest episodes of the followed shows. */
    val newEpisodes: StateFlow<List<EpisodeSuggestion>> = _newEpisodes
    private val _listeners = MutableStateFlow<List<ListenersShelf>>(emptyList())

    /** "Popular with listeners of", one shelf for each show the listener keeps coming back to. */
    val listeners: StateFlow<List<ListenersShelf>> = _listeners
    private var listenersFor: String? = null

    /** Made again when something new was played or followed; a visit without either costs nothing. */
    fun loadListeners() {
        viewModelScope.launch {
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val key = (history.plays.first().map { it.episodeId } + subscriptionStore.shows.first().map { it.feedUrl }).hashCode().toString() + now / DAY_MS
            if (listenersFor == key) return@launch
            listenersFor = key
            try {
                _listeners.value = recommender.listenersShelves(now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                listenersFor = null
                Logger.w(TAG, "Listeners' shelves failed: ${e.message}")
            }
        }
    }

    private var forYouJob: Job? = null
    private var forYouFor: String? = null
    private var forYouAt = 0L

    /**
     * Draws the suggestions afresh from the day's pool. Called whenever the page is shown or the
     * followed shows change, so every visit shows a different mix; [force] also rebuilds the pool
     * from new searches ("New picks"). A draw for the same shows within a minute is not repeated.
     */
    fun loadForYou(force: Boolean = false) {
        // Not read yet: this is called again when it is, and a draw for "no shows" would waste one.
        val key = (subscriptions.value ?: return).joinToString("|") { it.feedUrl }
        val nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
        if (!force && forYouFor == key && _forYou.value is OpenPodcastLoad.Loading) return
        if (!force && forYouFor == key && _forYou.value is OpenPodcastLoad.Ready && nowMs - forYouAt < REDRAW_AFTER_MS) return
        forYouFor = key
        forYouAt = nowMs
        if (force) _forYou.value = OpenPodcastLoad.Loading
        forYouJob?.cancel()
        if (_forYou.value !is OpenPodcastLoad.Ready) _forYou.value = OpenPodcastLoad.Loading
        forYouJob =
            viewModelScope.launch {
                val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
                launch {
                    try {
                        val latest = recommender.newFromFollowed(now)
                        _newEpisodes.value = latest
                        // Seen here, so no notification tells of them later.
                        newEpisodeStore.markSeen(latest)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.w(TAG, "New episodes failed: ${e.message}")
                    }
                }
                _forYou.value =
                    try {
                        OpenPodcastLoad.Ready(recommender.forYou(now, refresh = force))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.w(TAG, "For you failed: ${e.message}")
                        OpenPodcastLoad.Failed
                    }
            }
    }

    fun loadTrending(force: Boolean = false) {
        if (!force && (_trending.value is OpenPodcastLoad.Ready || _trending.value is OpenPodcastLoad.Loading)) return
        _trending.value = OpenPodcastLoad.Loading
        viewModelScope.launch {
            _trending.value =
                try {
                    OpenPodcastLoad.Ready(OpenPodcastDirectory.trending())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Trending failed: ${e.message}")
                    OpenPodcastLoad.Failed
                }
        }
    }

    /** Debounced: typing does not fire a request per key. */
    fun search(query: String) {
        searchJob?.cancel()
        if (query.isBlank()) {
            _searchResults.value = OpenPodcastLoad.Idle
            return
        }
        _searchResults.value = OpenPodcastLoad.Loading
        searchJob =
            viewModelScope.launch {
                delay(400)
                _searchResults.value =
                    try {
                        coroutineScope {
                            val episodes =
                                async {
                                    try {
                                        searchEpisodes(query)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        Logger.w(TAG, "Episode search failed: ${e.message}")
                                        emptyList()
                                    }
                                }
                            val shows = OpenPodcastDirectory.search(query)
                            _searchResults.value = OpenPodcastLoad.Ready(OpenPodcastSearch(shows))
                            OpenPodcastLoad.Ready(OpenPodcastSearch(shows, episodes.await()))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.w(TAG, "Search failed: ${e.message}")
                        OpenPodcastLoad.Failed
                    }
            }
    }

    /** The stored feed at once, then the server's if it changed; [force] asks the server whatever the age. */
    fun loadFeed(
        show: OpenPodcastShow,
        force: Boolean = false,
    ) {
        feedJob?.cancel()
        _feed.value = OpenPodcastLoad.Loading
        feedJob =
            viewModelScope.launch {
                try {
                    if (!force) _feed.value = OpenPodcastLoad.Ready(OpenPodcastDirectory.feed(show.feedUrl, show, maxAgeMs = Long.MAX_VALUE))
                    val maxAge = if (force) 0L else OpenPodcastDirectory.FEED_FRESH_MS
                    _feed.value = OpenPodcastLoad.Ready(OpenPodcastDirectory.feed(show.feedUrl, show, maxAgeMs = maxAge))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Feed failed for ${show.feedUrl}: ${e.message}")
                    if (_feed.value !is OpenPodcastLoad.Ready) _feed.value = OpenPodcastLoad.Failed
                }
            }
    }

    fun toggleSubscription(show: OpenPodcastShow) {
        viewModelScope.launch { subscriptionStore.toggle(show) }
    }

    fun dropFromContinue(hit: SpokenEpisodeHit) {
        viewModelScope.launch { history.dropFromContinue(hit.episode.id) }
    }

    fun setNotifyNewEpisodes(on: Boolean) {
        viewModelScope.launch { newEpisodeStore.setNotify(on) }
    }

    fun importShows(file: Uri) {
        viewModelScope.launch {
            val shows = withContext(Dispatchers.IO) { runCatching { Opml.read(readPickedFile(file)) }.getOrDefault(emptyList()) }
            if (shows.isEmpty()) {
                makeToast(getString(Res.string.open_podcasts_import_failed))
                return@launch
            }
            val added = subscriptionStore.addAll(shows)
            makeToast(getString(Res.string.open_podcasts_import_done).replace("%1\$s", added.toString()))
            fillCovers(shows)
        }
    }

    /** An OPML file names shows and nothing more; their feeds have the covers and authors. */
    private suspend fun fillCovers(shows: List<OpenPodcastShow>) {
        for (show in shows) {
            try {
                subscriptionStore.update(OpenPodcastDirectory.feed(show.feedUrl, show, maxAgeMs = Long.MAX_VALUE).show)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "No cover for ${show.feedUrl}: ${e.message}")
            }
        }
    }

    fun exportShows() {
        viewModelScope.launch {
            val opml = Opml.write(subscriptionStore.shows.first())
            val shared = shareImage(opml.encodeToByteArray(), "podcasts.opml", getString(Res.string.open_podcasts_export), "text/xml")
            if (!shared) makeToast(getString(Res.string.open_podcasts_export_failed))
        }
    }

    private companion object {
        const val TAG = "OpenPodcast"
        const val DAY_MS = 86_400_000L
        const val REDRAW_AFTER_MS = 60_000L
        const val MAX_CONTINUE = 20
    }
}
