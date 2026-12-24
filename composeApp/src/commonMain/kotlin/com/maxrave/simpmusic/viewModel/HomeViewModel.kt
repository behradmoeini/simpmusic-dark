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
import com.maxrave.common.Config
import com.maxrave.domain.data.model.blocked.withoutBlocked
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.home.HomeItem
import com.maxrave.domain.data.model.home.chart.Chart
import com.maxrave.domain.data.model.mood.Mood
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.DataStoreManager.Values.FALSE
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import com.maxrave.domain.manager.NetworkPrefs
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.recommendation.OwnRadio
import com.maxrave.domain.repository.BlockedContentRepository
import com.maxrave.domain.repository.HomeRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.recommendation.DeezerAlbum
import com.maxrave.simpmusic.recommendation.DeezerArtist
import com.maxrave.simpmusic.recommendation.HomeHistory
import com.maxrave.simpmusic.recommendation.HomeHistoryLoader
import com.maxrave.simpmusic.recommendation.HomeShelves
import com.maxrave.simpmusic.recommendation.HomeShelvesLoader
import com.maxrave.simpmusic.recommendation.NamedSong
import com.maxrave.simpmusic.recommendation.NamedSongsPlayer
import com.maxrave.simpmusic.recommendation.StreamPrewarmer
import com.maxrave.simpmusic.recommendation.YouTubeMatcher
import com.maxrave.simpmusic.recommendation.engine.DailyLists
import com.maxrave.simpmusic.recommendation.engine.HiddenItem
import com.maxrave.simpmusic.recommendation.engine.RecommendationEngine
import com.maxrave.simpmusic.recommendation.engine.TasteMix
import com.maxrave.simpmusic.recommendation.engine.WeeklyList
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import com.maxrave.simpmusic.recommendation.picks.HomePlaylists
import com.maxrave.simpmusic.recommendation.picks.PlaylistPicks
import com.maxrave.simpmusic.recommendation.picks.PlaylistShelves
import com.maxrave.simpmusic.recommendation.picks.PlaylistPick
import com.maxrave.simpmusic.utils.withoutYouTubePodcasts
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.component.get
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.hidden_done
import simpmusic.composeapp.generated.resources.home_mix_name
import simpmusic.composeapp.generated.resources.home_new_releases
import simpmusic.composeapp.generated.resources.home_shelf_not_found
import simpmusic.composeapp.generated.resources.home_weekly_name
import simpmusic.composeapp.generated.resources.music_video
import simpmusic.composeapp.generated.resources.new_release
import simpmusic.composeapp.generated.resources.search_refused
import simpmusic.composeapp.generated.resources.song
import simpmusic.composeapp.generated.resources.view_count
import simpmusic.composeapp.generated.resources.you_are_offline
import com.maxrave.ktorext.network.AppNetwork

/**
 * Home has two pages. The All page ([params] null) is the listener's own: every shelf comes from the
 * recommender's one daily build and from the play history, and YouTube's Home is not asked for
 * anything. A Mood page is YouTube's, with its charts and new releases under it.
 */
class HomeViewModel(
    private val dataStoreManager: DataStoreManager,
    private val homeRepository: HomeRepository,
    private val historyLoader: HomeHistoryLoader,
    private val blockedContentRepository: BlockedContentRepository,
) : BaseViewModel() {
    private val _params: MutableStateFlow<String?> = MutableStateFlow(null)
    val params: StateFlow<String?> = _params

    /** The signed-in account's name and picture. */
    private val _accountInfo: MutableStateFlow<Pair<String?, String?>?> = MutableStateFlow(null)
    val accountInfo: StateFlow<Pair<String?, String?>?> = _accountInfo

    private data class Account(
        val location: String,
        val language: String,
        val cookie: String,
    )

    fun setParams(params: String?) {
        // Set together with the choice, or the page would show its empty state for a frame first.
        loading.value = params != null
        _params.value = params
    }

    /** Pull to refresh: another set of the listener's own shelves, or the Mood page again. */
    fun refresh() {
        val params = _params.value
        if (params == null) loadOwn(newVariant = true) else loadMoodPage(params)
    }

    /* ---------------------------------------------------------- own Home */

    // Both shelves, the mixes and the player's radio come from one engine (recommendation/engine).
    private val engine: RecommendationEngine by lazy { get() }
    private val matcher: YouTubeMatcher by lazy { get() }
    private val listPlayer: NamedSongsPlayer by lazy { get() }

    // Streams of the songs most likely to be pressed are resolved ahead (StreamPrewarmer).
    private val prewarmer: StreamPrewarmer by lazy { get() }
    private val homeShelvesLoader by lazy { HomeShelvesLoader(get(), get(), dataStoreManager) }

    /** The recommender's lists for today; null until the first ones are read or built. */
    val daily: StateFlow<DailyLists?> get() = engine.daily

    /** This week's list; null until there is one. */
    val weekly: StateFlow<WeeklyList?> get() = engine.weekly

    private val _ownLoading = MutableStateFlow(true)
    val ownLoading: StateFlow<Boolean> = _ownLoading
    private var ownJob: Job? = null

    private val _homeShelves = MutableStateFlow(HomeShelves())

    /** The shelves made from the play history: more like an artist, new releases, albums. */
    val homeShelves: StateFlow<HomeShelves> = _homeShelves

    private val _history = MutableStateFlow(HomeHistory())

    /** Jump back in, recently played, on repeat, favourite artists. */
    val history: StateFlow<HomeHistory> = _history

    private val picks: PlaylistPicks by lazy { get() }

    /** Playlists picked for this listener, best first. */
    val playlists: StateFlow<List<PlaylistPick>> by lazy {
        picks.open.map { it.orEmpty() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    private val playlistShelves: PlaylistShelves by lazy { get() }

    /** The rows of playlists that start from something of the listener's: more like one of theirs, moods, artists. */
    val playlistRows: StateFlow<HomePlaylists> by lazy { playlistShelves.state }

    fun pickShown(pick: PlaylistPick) {
        viewModelScope.launch { picks.shown(listOf(pick)) }
    }

    fun pickOpened(pick: PlaylistPick) {
        viewModelScope.launch { picks.opened(pick) }
    }

    fun refusePick(pick: PlaylistPick) {
        viewModelScope.launch { picks.refuse(pick) }
    }

    // Downloaded music only: Home shows its own state instead of the feed.
    private val _offlineOnly = MutableStateFlow(false)
    val offlineOnly: StateFlow<Boolean> = _offlineOnly

    fun turnOffOfflineOnly() {
        viewModelScope.launch { dataStoreManager.putString(NetworkPrefs.OFFLINE_ONLY, FALSE) }
    }

    init {
        viewModelScope.launch {
            engine.daily
                .map { lists -> lists?.let { (it.discover.take(PREWARM_PER_SHELF) + it.newArtists.take(PREWARM_PER_SHELF)).map { t -> t.videoId } }.orEmpty() }
                .distinctUntilChanged()
                .collectLatest { if (it.isNotEmpty()) prewarmer.prewarm(it) }
        }
    }

    /**
     * Makes sure the own Home is today's; costs nothing when it already is, so it is also called each
     * time the app comes back to the front. [newVariant] deals another set.
     */
    fun loadOwn(newVariant: Boolean = false) {
        if (ownJob?.isActive == true && !newVariant) return
        ownJob?.cancel()
        ownJob =
            viewModelScope.launch {
                _ownLoading.value = true
                try {
                    quietly("history") {
                        _history.value = withContext(Dispatchers.IO) { historyLoader.load() }
                        if (withContext(Dispatchers.IO) { historyLoader.completeArtists() }) {
                            _history.value = withContext(Dispatchers.IO) { historyLoader.load() }
                        }
                    }
                    launch {
                        quietly("playlists") { picks.showLast() }
                        quietly("playlist rows") { playlistShelves.showLast() }
                    }
                    quietly("shelves") { _homeShelves.value = homeShelvesLoader.load() }
                    quietly("daily lists") { engine.refreshDaily(newVariant) }
                    _ownLoading.value = false
                    // After the daily lists: it judges with the map of artists they have just brought up to date.
                    launch {
                        quietly("playlists") { picks.refresh() }
                        quietly("playlist rows") { playlistShelves.refresh() }
                    }
                    quietly("releases") { fillReleases() }
                } finally {
                    _ownLoading.value = false
                }
            }
    }

    private suspend fun quietly(
        what: String,
        block: suspend () -> Unit,
    ) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(TAG, "Home's $what failed: ${e.message}")
    }

    /**
     * The day's shelves can come back without releases (a lookup that failed at startup). The taste
     * mixes already know their artists on Deezer, so ask again with those.
     */
    private suspend fun fillReleases() {
        if (_homeShelves.value.newReleases.isNotEmpty()) return
        val groups = daily.value?.mixes.orEmpty()
        val known = groups.filter { it.deezerId != 0L }.map { DeezerArtist(it.deezerId, it.name, it.picture) }
        val names = groups.flatMap { listOf(it.name) + it.others }
        val releases = homeShelvesLoader.releasesFor(known, names)
        if (releases.isEmpty()) return
        _homeShelves.update { it.copy(newReleases = releases) }
        homeShelvesLoader.saveReleases(releases)
    }

    /** Plays one of the recommender's shelves from [index], and carries on with the radio of its last song. */
    fun playShelf(
        tracks: List<Track>,
        index: Int,
        name: String,
    ) {
        val first = tracks.getOrNull(index) ?: return
        setQueueData(
            QueueData.Data(
                listTracks = ArrayList(tracks),
                firstPlayedTrack = first,
                playlistId = "RDAMVM${tracks.last().videoId}",
                playlistName = name,
                playlistType = PlaylistType.RADIO,
                continuation = OwnRadio.continuation(tracks.last().videoId),
            ),
        )
        loadMediaItem(first, Config.PLAYLIST_CLICK, index)
    }

    /** Key of the card being looked up (it shows a spinner), or null. */
    val shelfBusy = MutableStateFlow<String?>(null)
    private var shelfJob: Job? = null

    /** One card at a time: a second tap while one is resolving replaces it. */
    private fun shelfAction(
        key: String,
        block: suspend () -> Unit,
    ) {
        shelfJob?.cancel()
        shelfJob =
            viewModelScope.launch {
                shelfBusy.value = key
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Card $key failed: ${e.message}")
                    makeToast(getString(Res.string.you_are_offline))
                } finally {
                    if (shelfBusy.value == key) shelfBusy.value = null
                }
            }
    }

    private suspend fun start(
        songs: List<NamedSong>,
        name: String,
        mix: Boolean,
    ) {
        val started =
            if (mix) {
                listPlayer.play(songs, name, skipMissing = true, onFound = engine::offered)
            } else {
                listPlayer.play(songs, name)
            }
        started.message()?.let { makeToast(getString(it)) }
    }

    fun playMix(mix: TasteMix) =
        shelfAction("mix:${mix.key}") {
            start(engine.mix(mix), getString(Res.string.home_mix_name).replace("%1\$s", mix.name), mix = true)
        }

    fun playWeekly() =
        shelfAction("weekly") {
            start(weekly.value?.songs.orEmpty(), getString(Res.string.home_weekly_name), mix = true)
        }

    /** Singles and EPs carry their song's name; an album's does not say which song to play. */
    fun releaseSongs(): List<NamedSong> =
        _homeShelves.value.newReleases.filter { it.recordType != "album" }.map { NamedSong(it.title, listOf(it.artist)) }

    fun playReleases() = shelfAction("releases") { start(releaseSongs(), getString(Res.string.home_new_releases), mix = true) }

    fun playMoreLike(index: Int) {
        val shelf = _homeShelves.value.moreLike ?: return
        shelfAction("more:$index") {
            start(shelf.tracks.drop(index).map { NamedSong(it.title, listOf(it.artist), it.seconds) }, shelf.artist.name, mix = false)
        }
    }

    fun openRelease(
        album: DeezerAlbum,
        onFound: (String) -> Unit,
    ) = shelfAction("release:${album.artist}:${album.title}") {
        val browseId = matcher.album(album.artist, album.title)
        if (browseId != null) onFound(browseId) else makeToast(getString(Res.string.home_shelf_not_found))
    }

    /** An artist's page; one known by name alone is found on YouTube Music first. */
    fun openArtist(
        id: String?,
        name: String,
        onFound: (String) -> Unit,
    ) {
        if (id != null) return onFound(id)
        shelfAction("artist:$name") {
            val found = withContext(Dispatchers.IO) { historyLoader.artistPage(name) }
            if (!found.isNullOrEmpty()) onFound(found) else makeToast(getString(if (found == null) Res.string.search_refused else Res.string.home_shelf_not_found))
        }
    }

    private var focusPrewarmJob: Job? = null

    /** The TV remote landed on a song: once it has rested there a moment, get the song ready. */
    fun prewarmFocused(videoId: String) {
        focusPrewarmJob?.cancel()
        focusPrewarmJob =
            viewModelScope.launch {
                delay(450)
                prewarmer.prewarm(listOf(videoId))
            }
    }

    // Songs and artists the listener asked never to be recommended (RecommendationEngine).
    private val _hidden = MutableStateFlow<List<HiddenItem>>(emptyList())
    val hidden: StateFlow<List<HiddenItem>> = _hidden

    fun loadHidden() {
        viewModelScope.launch(Dispatchers.IO) { _hidden.value = engine.hidden() }
    }

    fun hideSong(track: Track) = hideThen { engine.hideSong(track) }

    fun hideArtist(name: String) = hideThen { engine.hideArtist(name) }

    fun showAgain(item: HiddenItem) {
        viewModelScope.launch {
            engine.showAgain(item)
            _hidden.value = engine.hidden()
        }
    }

    /** The engine takes what is hidden out of the shelves on screen as well. */
    private fun hideThen(hide: suspend () -> Unit) {
        viewModelScope.launch {
            hide()
            _hidden.value = engine.hidden()
            makeToast(getString(Res.string.hidden_done))
        }
    }

    /* --------------------------------------------------------- Mood page */

    private val _homeItemList: MutableStateFlow<List<HomeItem>> = MutableStateFlow(emptyList())
    val homeItemList: StateFlow<List<HomeItem>> = _homeItemList

    private val _homeListState = MutableStateFlow<ListState>(ListState.PAGINATION_EXHAUST)
    val homeListState: StateFlow<ListState> = _homeListState

    private val _continuation = MutableStateFlow<String?>(null)
    val continuation: StateFlow<String?> = _continuation

    private val _exploreMoodItem: MutableStateFlow<Mood?> = MutableStateFlow(null)
    val exploreMoodItem: StateFlow<Mood?> = _exploreMoodItem

    private val _chart: MutableStateFlow<Chart?> = MutableStateFlow(null)
    val chart: StateFlow<Chart?> = _chart

    private val _newRelease: MutableStateFlow<List<HomeItem>> = MutableStateFlow(emptyList())
    val newRelease: StateFlow<List<HomeItem>> = _newRelease

    private val _regionCodeChart: MutableStateFlow<String?> = MutableStateFlow(null)
    val regionCodeChart: StateFlow<String?> = _regionCodeChart

    private val _loadingChart = MutableStateFlow(true)
    val loadingChart: StateFlow<Boolean> = _loadingChart

    /** Whether the Mood page's first shelves are on their way. */
    val loading = MutableStateFlow(false)

    // The page background image YouTube sends with a page, null when it sends none.
    private val _homeBackground: MutableStateFlow<String?> = MutableStateFlow(null)
    val homeBackground: StateFlow<String?> = _homeBackground

    private val _mainHomeThumbnail: MutableStateFlow<String?> = MutableStateFlow(null)
    val mainHomeThumbnail: StateFlow<String?> = _mainHomeThumbnail

    private var moodJob: Job? = null
    private var continuationJob: Job? = null

    init {
        viewModelScope.launch {
            homeItemList.collectLatest { list ->
                _mainHomeThumbnail.value =
                    list
                        .firstOrNull()
                        ?.contents
                        ?.firstOrNull()
                        ?.thumbnails
                        ?.lastOrNull()
                        ?.url
            }
        }
    }

    private fun leaveMoodPage() {
        moodJob?.cancel()
        continuationJob?.cancel()
        _continuation.value = null
        _homeItemList.value = emptyList()
        _homeBackground.value = null
        _homeListState.value = ListState.PAGINATION_EXHAUST
        loading.value = false
    }

    private fun loadMoodPage(params: String) {
        moodJob?.cancel()
        continuationJob?.cancel()
        loading.value = true
        _homeListState.value = ListState.LOADING
        moodJob =
            viewModelScope.launch {
                // Every part is fetched on its own and retried until it answers, and none of them can
                // overwrite another. What is already here from an earlier Mood page is not asked again.
                if (_chart.value == null) launch { exploreChart(dataStoreManager.chartKey.first()) }
                if (_newRelease.value.isEmpty()) {
                    launch {
                        _newRelease.value =
                            retryHome("new releases") {
                                homeRepository.getNewRelease(getString(Res.string.new_release), getString(Res.string.music_video))
                            }.data.orEmpty()
                    }
                }
                if (_exploreMoodItem.value == null) launch { loadMoods() }
                val home =
                    retryHome(
                        "first page",
                        onStillFailing = {
                            // Show the error state now; the request keeps going behind it.
                            _continuation.value = null
                            _homeItemList.value = emptyList()
                            _homeListState.value = ListState.PAGINATION_EXHAUST
                            loading.value = false
                        },
                    ) {
                        homeRepository.getHomeData(params, getString(Res.string.view_count), getString(Res.string.song))
                    }
                _continuation.value = home.data?.first
                _homeItemList.value = home.data?.second.orEmpty().withoutYouTubePodcasts()
                _homeBackground.value = home.data?.third
                _homeListState.value = if (continuation.value.isNullOrEmpty()) ListState.PAGINATION_EXHAUST else ListState.IDLE
                loading.value = false
                // The rest is fetched now, page after page, instead of waiting for the list to be
                // scrolled to its end.
                loadRemainingHomePages()
            }
    }

    private suspend fun loadMoods() {
        // Cached copy first, then the network copy: each one replaces the last. The repository emits
        // no error over a cached copy, so a run that ends with anything is enough.
        var attempt = 0
        while (_exploreMoodItem.value == null) {
            if (attempt > 0) delay(retryDelayMs(attempt))
            attempt++
            homeRepository.getMoodAndMomentsData().collect { mood -> if (mood is Resource.Success) _exploreMoodItem.value = mood.data }
        }
    }

    /**
     * One Home request, asked again with a growing wait (up to a minute) until it answers.
     * A flow that ends without emitting (an exception swallowed in the repository) counts as a
     * failure too. After [HOME_ATTEMPTS] failures [onStillFailing] runs once, so the screen can
     * show the error, and the request keeps being retried behind it. A refresh or leaving the
     * screen cancels it.
     */
    private suspend fun <T> retryHome(
        what: String,
        onStillFailing: suspend (Resource<T>) -> Unit = {},
        request: suspend () -> kotlinx.coroutines.flow.Flow<Resource<T>>,
    ): Resource.Success<T> {
        var attempt = 0
        var result: Resource<T>?
        do {
            if (attempt > 0) delay(retryDelayMs(attempt))
            result =
                try {
                    request().lastOrNull()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Resource.Error<T>(e.message ?: e::class.simpleName.orEmpty())
                }
            if (result !is Resource.Success) {
                val failure: Resource<T> = result ?: Resource.Error<T>("No answer")
                attempt++
                Logger.w("Home", "$what failed (try $attempt): ${failure.message}")
                if (attempt == HOME_ATTEMPTS) onStillFailing(failure)
            }
        } while (result !is Resource.Success)
        @Suppress("UNCHECKED_CAST")
        return result as Resource.Success<T>
    }

    private fun retryDelayMs(attempt: Int): Long = (1_000L shl (attempt - 1).coerceIn(0, 6)).coerceAtMost(MAX_RETRY_DELAY_MS)

    /** Fetches every remaining Home page, retrying each, until YouTube says there is no more. */
    private fun loadRemainingHomePages() {
        if (continuationJob?.isActive == true) return
        continuationJob =
            viewModelScope.launch {
                var pages = 0
                while (pages < MAX_HOME_PAGES) {
                    val token = continuation.value
                    if (token.isNullOrEmpty()) {
                        _homeListState.value = ListState.PAGINATION_EXHAUST
                        return@launch
                    }
                    _homeListState.value = ListState.PAGINATING
                    val page =
                        retryHome("page ${pages + 2}") {
                            homeRepository.getHomeDataContinue(token, getString(Res.string.view_count), getString(Res.string.song))
                        }
                    _homeItemList.update { it + (page.data?.second ?: listOf()).withoutYouTubePodcasts() }
                    _continuation.value = page.data?.first
                    pages++
                }
                _homeListState.value = ListState.PAGINATION_EXHAUST
            }
    }

    /** A shelf's "Play all": YouTube's own finite queue of that shelf's songs. */
    fun playAll(item: HomeItem) {
        item.playAllEndpoint?.let { playFromEndpoint(it, item.title) }
    }

    fun getContinueHomeItem(continuation: String?) {
        if (continuation.isNullOrEmpty()) {
            _homeListState.value = ListState.PAGINATION_EXHAUST
            return
        }
        loadRemainingHomePages()
    }

    private var chartJob: Job? = null

    fun exploreChart(region: String) {
        chartJob?.cancel()
        chartJob =
            viewModelScope.launch {
                _loadingChart.value = true
                // "IR" was a chart of this app's own, made from playlists that are gone.
                val country = if (region == "IR") "ZZ" else region
                _regionCodeChart.value = country
                dataStoreManager.setChartKey(country)
                // No YouTube podcast shows in the chart either.
                _chart.value =
                    homeRepository
                        .getChartData(country)
                        .lastOrNull()
                        ?.data
                        ?.copy(podcasts = null)
                _loadingChart.value = false
            }
    }

    // Last in the class: it starts at once, and uses what is declared above.
    init {
        viewModelScope.launch {
            dataStoreManager.getString(NetworkPrefs.OFFLINE_ONLY).map { it == TRUE }.distinctUntilChanged().collect { on ->
                val wasOn = _offlineOnly.value
                _offlineOnly.value = on
                if (wasOn && !on) {
                    // The network gate opens when AppNetwork hears of it, which can be a moment after this.
                    AppNetwork.settings.first { !it.offlineOnly }
                    // Fork: the page that is up is loaded again, the listener's own Home or the Mood page.
                    val params = _params.value
                    if (params == null) loadOwn() else loadMoodPage(params)
                }
            }
        }
        // A page arrives without what was blocked before it; this takes out what is blocked while it is up.
        viewModelScope.launch {
            blockedContentRepository.blocked.collect { blocked ->
                _homeItemList.update { it.withoutBlocked(blocked) }
                _newRelease.update { it.withoutBlocked(blocked) }
            }
        }
        viewModelScope.launch {
            // Everything a page depends on, in one place: Home loads once at launch, and again only
            // when one of these really changes.
            val account =
                combine(dataStoreManager.location, dataStoreManager.language, dataStoreManager.cookie) { location, language, cookie ->
                    Account(location, language, cookie)
                }.distinctUntilChanged()
            var last: Account? = null
            combine(account, _params) { now, params -> now to params }.collectLatest { (now, params) ->
                val signedInOrOut = last != null && last?.cookie != now.cookie
                // The rest of a new sign-in (the account's name, its page id) is saved just after the cookie.
                if (signedInOrOut) delay(SIGN_IN_SETTLE_MS)
                last = now
                _accountInfo.value =
                    if (now.cookie.isEmpty()) {
                        null
                    } else {
                        dataStoreManager.getString("AccountName").first() to dataStoreManager.getString("AccountThumbUrl").first()
                    }
                if (params == null) {
                    leaveMoodPage()
                    loadOwn(newVariant = signedInOrOut && now.cookie.isNotEmpty())
                } else {
                    loadMoodPage(params)
                }
            }
        }
    }

    companion object {
        private const val TAG = "Home"

        private const val SIGN_IN_SETTLE_MS = 1_000L

        // Tries before Home reports a failure (it keeps retrying after that), the longest wait
        // between two tries, and a ceiling on the pages fetched in one go.
        private const val HOME_ATTEMPTS = 4
        private const val MAX_RETRY_DELAY_MS = 60_000L
        private const val MAX_HOME_PAGES = 20

        // How many of a shelf's first songs get their stream resolved when the shelf loads.
        private const val PREWARM_PER_SHELF = 4

        // Home params
        const val HOME_PARAMS_RELAX = "ggM8SgQIBxADSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_SLEEP = "ggM8SgQIBxABSgQIBRADSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_ENERGIZE = "ggM8SgQIBxABSgQIBRABSgQICRADSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_SAD = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChADSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_ROMANCE = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRADSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_FEEL_GOOD = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBADSgQIBBABSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_WORKOUT = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBADSgQIDhABSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_PARTY = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhADSgQIAxABSgQIBhAB"
        const val HOME_PARAMS_COMMUTE = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxADSgQIBhAB"
        const val HOME_PARAMS_FOCUS = "ggM8SgQIBxABSgQIBRABSgQICRABSgQIChABSgQIDRABSgQICBABSgQIBBABSgQIDhABSgQIAxABSgQIBhAD"
    }
}