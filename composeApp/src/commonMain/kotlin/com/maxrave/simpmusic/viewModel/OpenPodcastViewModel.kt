package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.podcast.EpisodeSuggestion
import com.maxrave.simpmusic.podcast.PodcastForYou
import com.maxrave.simpmusic.podcast.PodcastRecommender
import com.maxrave.simpmusic.podcast.OpenPodcastDirectory
import com.maxrave.simpmusic.podcast.OpenPodcastEpisode
import com.maxrave.simpmusic.podcast.OpenPodcastFeed
import com.maxrave.simpmusic.podcast.OpenPodcastPlayer
import com.maxrave.simpmusic.podcast.OpenPodcastPlayerState
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.podcast.OpenPodcastSubscriptions
import com.maxrave.simpmusic.podcast.openPodcastPlayer
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Loading state of one list or feed. */
sealed interface OpenPodcastLoad<out T> {
    data object Idle : OpenPodcastLoad<Nothing>

    data object Loading : OpenPodcastLoad<Nothing>

    data class Ready<T>(
        val value: T,
    ) : OpenPodcastLoad<T>

    data object Failed : OpenPodcastLoad<Nothing>
}

/** Home's Podcasts tab and the show page. Nothing here talks to YouTube. */
class OpenPodcastViewModel(
    dataStoreManager: DataStoreManager,
) : BaseViewModel() {
    private val subscriptionStore = OpenPodcastSubscriptions(dataStoreManager)
    private val recommender = PodcastRecommender(dataStoreManager)
    val player: OpenPodcastPlayer = openPodcastPlayer()
    val playerState: StateFlow<OpenPodcastPlayerState> = player.state

    val subscriptions: StateFlow<List<OpenPodcastShow>> =
        subscriptionStore.shows.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _trending = MutableStateFlow<OpenPodcastLoad<List<OpenPodcastShow>>>(OpenPodcastLoad.Idle)
    val trending: StateFlow<OpenPodcastLoad<List<OpenPodcastShow>>> = _trending

    private val _searchResults = MutableStateFlow<OpenPodcastLoad<List<OpenPodcastShow>>>(OpenPodcastLoad.Idle)
    val searchResults: StateFlow<OpenPodcastLoad<List<OpenPodcastShow>>> = _searchResults
    private var searchJob: Job? = null

    private val _feed = MutableStateFlow<OpenPodcastLoad<OpenPodcastFeed>>(OpenPodcastLoad.Idle)
    val feed: StateFlow<OpenPodcastLoad<OpenPodcastFeed>> = _feed

    private val _forYou = MutableStateFlow<OpenPodcastLoad<PodcastForYou>>(OpenPodcastLoad.Idle)

    /** Shows and episodes picked for the listener; empty lists when they have no shows yet. */
    val forYou: StateFlow<OpenPodcastLoad<PodcastForYou>> = _forYou

    private val _newEpisodes = MutableStateFlow<List<EpisodeSuggestion>>(emptyList())

    /** The newest episode of each followed show. */
    val newEpisodes: StateFlow<List<EpisodeSuggestion>> = _newEpisodes
    private var forYouJob: Job? = null
    private var forYouFor: String? = null
    private var forYouAt = 0L

    /**
     * Draws the suggestions afresh from the day's pool. Called whenever the page is shown or the
     * followed shows change, so every visit shows a different mix; [force] also rebuilds the pool
     * from new searches ("New picks"). A draw for the same shows within a minute is not repeated.
     */
    fun loadForYou(force: Boolean = false) {
        val key = subscriptions.value.joinToString("|") { it.feedUrl }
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
                        _newEpisodes.value = recommender.newFromFollowed(now)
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
                        OpenPodcastLoad.Ready(OpenPodcastDirectory.search(query))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Logger.w(TAG, "Search failed: ${e.message}")
                        OpenPodcastLoad.Failed
                    }
            }
    }

    fun loadFeed(show: OpenPodcastShow) {
        _feed.value = OpenPodcastLoad.Loading
        viewModelScope.launch {
            _feed.value =
                try {
                    OpenPodcastLoad.Ready(OpenPodcastDirectory.feed(show.feedUrl, show))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Feed failed for ${show.feedUrl}: ${e.message}")
                    OpenPodcastLoad.Failed
                }
        }
    }

    fun toggleSubscription(show: OpenPodcastShow) {
        viewModelScope.launch { subscriptionStore.toggle(show) }
    }

    fun play(
        show: OpenPodcastShow,
        episode: OpenPodcastEpisode,
    ) {
        val state = playerState.value
        if (state.isEpisode(episode)) player.togglePlayPause() else player.play(show, episode)
    }

    private companion object {
        const val TAG = "OpenPodcast"
        const val REDRAW_AFTER_MS = 60_000L
    }
}
