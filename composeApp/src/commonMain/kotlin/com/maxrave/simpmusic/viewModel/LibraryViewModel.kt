package com.maxrave.simpmusic.viewModel

import androidx.lifecycle.viewModelScope
import com.maxrave.common.LibraryChipType
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.domain.data.model.library.LibraryCollectionPreview
import com.maxrave.domain.data.model.library.LibraryOverview
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.type.MonthlyRecapItem
import com.maxrave.domain.extension.now
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.AnalyticsRepository
import com.maxrave.domain.repository.CommonRepository
import com.maxrave.domain.repository.LibraryRepository
import com.maxrave.domain.repository.PlaylistRepository
import com.maxrave.domain.repository.SongRepository
import com.maxrave.domain.utils.LocalResource
import com.maxrave.domain.utils.Resource
import com.maxrave.simpmusic.audiobook.AudiobookStore
import com.maxrave.simpmusic.chart.PersianTrendingChart
import com.maxrave.simpmusic.chart.SPOTIFY_CHART_PREFIX
import com.maxrave.simpmusic.chart.SnapshotCovers
import com.maxrave.simpmusic.library.LibraryEntry
import com.maxrave.simpmusic.library.LibraryFilter
import com.maxrave.simpmusic.library.LibraryKind
import com.maxrave.simpmusic.library.LibraryPrefs
import com.maxrave.simpmusic.library.LibrarySort
import com.maxrave.simpmusic.library.LibrarySpecial
import com.maxrave.simpmusic.library.arrangeLibrary
import com.maxrave.simpmusic.library.datesAdded
import com.maxrave.simpmusic.podcast.OpenPodcastSubscriptions
import com.maxrave.simpmusic.ui.navigation.destination.library.LibraryDynamicPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AlbumDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.ArtistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AudiobookDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.LocalPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.OpenPodcastDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.PlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.PodcastDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.SpotifyChartDestination
import com.maxrave.simpmusic.ui.screen.home.analytics.monthFullNameResource
import com.maxrave.simpmusic.ui.screen.library.LibraryDynamicPlaylistType
import com.maxrave.simpmusic.viewModel.base.BaseViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import org.koin.core.component.inject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.downloaded
import simpmusic.composeapp.generated.resources.followed
import simpmusic.composeapp.generated.resources.liked_songs
import simpmusic.composeapp.generated.resources.most_played
import simpmusic.composeapp.generated.resources.replay_mix
import simpmusic.composeapp.generated.resources.wrapped_recap_month
import simpmusic.composeapp.generated.resources.wrapped_recap_month_year
import simpmusic.composeapp.generated.resources.youtube_liked_music

/** The chips of Your library. With none picked the page is the whole list. */
enum class LibraryTab(
    /** The kind of thing the chip leaves in the list; null for a chip with a page of its own. */
    val filter: LibraryFilter?,
) {
    PLAYLISTS(LibraryFilter.PLAYLISTS),
    ALBUMS(LibraryFilter.ALBUMS),
    ARTISTS(LibraryFilter.ARTISTS),
    PODCASTS(LibraryFilter.PODCASTS),
    AUDIOBOOKS(LibraryFilter.AUDIOBOOKS),
    DOWNLOADED(LibraryFilter.DOWNLOADED),

    /** The ready-made playlists of the daily snapshot. */
    FOR_YOU(null),

    /** The signed-in account's playlists. */
    YOUTUBE(null),
    WRAPPED(null),
    ;

    companion object {
        /** The chip that shows what an older link or shortcut asked for; null for the whole list. */
        fun of(type: LibraryChipType): LibraryTab? =
            when (type) {
                LibraryChipType.YOUR_LIBRARY, LibraryChipType.YOUTUBE_MIX_FOR_YOU -> null
                LibraryChipType.LOCAL_PLAYLIST, LibraryChipType.FAVORITE_PLAYLIST -> PLAYLISTS
                LibraryChipType.DOWNLOADED_PLAYLIST -> DOWNLOADED
                LibraryChipType.FAVORITE_PODCAST -> PODCASTS
                LibraryChipType.CHART -> FOR_YOU
                LibraryChipType.YOUTUBE_MUSIC_PLAYLIST -> YOUTUBE
                LibraryChipType.WRAPPED -> WRAPPED
            }
    }
}

/** The one list of Your library, as it is on screen. */
data class LibraryListState(
    val loading: Boolean = true,
    val entries: List<LibraryEntry> = emptyList(),
    val pins: List<String> = emptyList(),
    /** Nothing was made, saved or followed yet: only the app's own collections are there. */
    val nothingKept: Boolean = false,
)

/** The ready-made playlists, as the "Playlists for you" chip shows them. */
data class ReadyMadeState(
    val loading: Boolean = true,
    val entries: List<LibraryEntry> = emptyList(),
    val hiddenCount: Int = 0,
)

class LibraryViewModel(
    private val dataStoreManager: DataStoreManager,
    private val analyticsRepository: AnalyticsRepository,
    private val songRepository: SongRepository,
    commonRepository: CommonRepository,
    private val playlistRepository: PlaylistRepository,
    libraryRepository: LibraryRepository,
) : BaseViewModel() {
    private val prefs = LibraryPrefs(dataStoreManager)
    private val persianChart: PersianTrendingChart by inject()

    private val _tab = MutableStateFlow<LibraryTab?>(null)
    val tab: StateFlow<LibraryTab?> = _tab.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    val sort: StateFlow<LibrarySort> = prefs.sort.stateIn(viewModelScope, SharingStarted.Eagerly, LibrarySort.RECENTS)
    val grid: StateFlow<Boolean> = prefs.grid.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _youTubePlaylist: MutableStateFlow<LocalResource<List<PlaylistsResult>>> =
        MutableStateFlow(LocalResource.Loading())
    val youTubePlaylist: StateFlow<LocalResource<List<PlaylistsResult>>> get() = _youTubePlaylist.asStateFlow()

    private val _youTubeMixForYou: MutableStateFlow<LocalResource<List<PlaylistsResult>>> =
        MutableStateFlow(LocalResource.Loading())
    val youTubeMixForYou: StateFlow<LocalResource<List<PlaylistsResult>>> get() = _youTubeMixForYou.asStateFlow()

    /**
     * The months the Wrapped tab offers a recap for, newest first.
     *
     * A [MonthlyRecapItem] rather than the destination's own
     * [LibraryDynamicPlaylistType.MonthlyRecap]: the tab draws these through the shared
     * `GridLibraryPlaylist`, which renders only [PlaylistType]s, and a tile needs a title and a
     * cover on top of the year and month the destination carries. The destination is rebuilt from
     * the year and month when a tile is tapped.
     */
    private val _monthlyRecaps: MutableStateFlow<LocalResource<List<MonthlyRecapItem>>> =
        MutableStateFlow(LocalResource.Loading())
    val monthlyRecaps: StateFlow<LocalResource<List<MonthlyRecapItem>>> get() = _monthlyRecaps.asStateFlow()

    private val _accountThumbnail: MutableStateFlow<String?> = MutableStateFlow(null)
    val accountThumbnail: StateFlow<String?> get() = _accountThumbnail.asStateFlow()

    /** The Replay Mix's count and top artwork, read each time the screen is shown: it changes daily. */
    private val replayMix = MutableStateFlow<LibraryCollectionPreview?>(null)

    /** Null until the daily snapshot has been read, empty when it could not be. */
    private val readyMadeCards = MutableStateFlow<List<LibraryEntry>?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val youtubeLoggedIn = dataStoreManager.loggedIn.mapLatest { it == DataStoreManager.TRUE }

    /**
     * Whether the Wrapped chip has anything behind it.
     *
     * The same setting the Analytics tab follows, read the same way — Wrapped and the recaps are
     * built entirely from `playback_event`, which local tracking is what fills.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val localTrackingEnabled = dataStoreManager.localTrackingEnabled.mapLatest { it == DataStoreManager.TRUE }

    /** Playlists, albums, artists and podcasts, from the database. */
    private val kept: Flow<List<LibraryEntry>> =
        combine(
            combine(libraryRepository.localPlaylists(), libraryRepository.localPlaylistPictures(), ::Pair),
            libraryRepository.savedPlaylists(),
            libraryRepository.savedAlbums(),
            libraryRepository.followedArtists(),
            libraryRepository.savedPodcasts(),
        ) { (local, pictures), playlists, albums, artists, podcasts ->
            local.map {
                LibraryEntry(
                    key = "local_${it.id}",
                    kind = LibraryKind.PLAYLIST,
                    title = it.title,
                    image = it.thumbnail,
                    songImages = pictures[it.id].orEmpty(),
                    count = it.tracks?.size ?: 0,
                    addedAt = it.inLibrary.millis(),
                    downloaded = it.downloadState == DownloadState.STATE_DOWNLOADED,
                    destination = LocalPlaylistDestination(it.id),
                )
            } +
                // The account's own "Liked Music" has its row from the sign-in, below.
                playlists.filter { it.id != YOUTUBE_LIKED_ID }.map {
                    LibraryEntry(
                        key = "playlist_${it.id}",
                        kind = LibraryKind.PLAYLIST,
                        title = it.title,
                        creator = it.author.orEmpty(),
                        image = it.thumbnails,
                        addedAt = ((if (it.liked) it.favoriteAt else it.downloadedAt) ?: it.inLibrary).millis(),
                        openedAt = it.inLibrary.millis(),
                        downloaded = it.downloadState == DownloadState.STATE_DOWNLOADED,
                        destination = PlaylistDestination(it.id),
                    )
                } +
                albums.map {
                    LibraryEntry(
                        key = "album_${it.browseId}",
                        kind = LibraryKind.ALBUM,
                        title = it.title,
                        creator = it.artistName.orEmpty().joinToString(", "),
                        image = it.thumbnails,
                        addedAt = ((if (it.liked) it.favoriteAt else it.downloadedAt) ?: it.inLibrary).millis(),
                        openedAt = it.inLibrary.millis(),
                        downloaded = it.downloadState == DownloadState.STATE_DOWNLOADED,
                        destination = AlbumDestination(it.browseId),
                    )
                } +
                artists.map {
                    LibraryEntry(
                        key = "artist_${it.channelId}",
                        kind = LibraryKind.ARTIST,
                        title = it.name,
                        // Under Creator an artist stands with their albums.
                        creator = it.name,
                        image = it.thumbnails,
                        addedAt = (it.followedAt ?: it.inLibrary).millis(),
                        openedAt = it.inLibrary.millis(),
                        destination = ArtistDestination(it.channelId),
                    )
                } +
                podcasts.map {
                    LibraryEntry(
                        key = "podcast_${it.podcastId}",
                        kind = LibraryKind.PODCAST,
                        title = it.title,
                        creator = it.authorName,
                        image = it.thumbnail,
                        addedAt = (it.favoriteTime ?: it.inLibrary).millis(),
                        openedAt = it.inLibrary.millis(),
                        destination = PodcastDestination(it.podcastId),
                    )
                }
        }

    /** Followed shows of the open directory and saved books, which live outside the database. */
    private val spoken: Flow<List<LibraryEntry>> = run {
        val books = AudiobookStore(dataStoreManager)
        combine(
            OpenPodcastSubscriptions(dataStoreManager).shows.distinctUntilChanged(),
            books.saved.distinctUntilChanged(),
            books.progress.distinctUntilChanged(),
            prefs.added,
        ) { shows, saved, progress, added ->
            val heardAt = progress.associate { it.book.id to it.updatedAt }
            shows.map {
                val key = "show_${it.feedUrl}"
                LibraryEntry(
                    key = key,
                    kind = LibraryKind.PODCAST,
                    title = it.title,
                    creator = it.author,
                    image = it.imageUrl,
                    addedAt = added?.get(key) ?: 0,
                    destination = OpenPodcastDestination(feedUrl = it.feedUrl, title = it.title, author = it.author, imageUrl = it.imageUrl),
                )
            } +
                saved.map {
                    val key = "book_${it.id}"
                    LibraryEntry(
                        key = key,
                        kind = LibraryKind.AUDIOBOOK,
                        title = it.title,
                        creator = it.author,
                        image = it.cover.ifBlank { null },
                        addedAt = added?.get(key) ?: 0,
                        openedAt = heardAt[it.id] ?: 0,
                        destination =
                            AudiobookDestination(
                                id = it.id,
                                source = it.source,
                                ref = it.ref,
                                title = it.title,
                                author = it.author,
                                narrator = it.narrator,
                                lang = it.lang,
                                cover = it.cover,
                                chapters = it.chapters,
                                seconds = it.seconds,
                                downloads = it.downloads,
                                month = it.month,
                            ),
                    )
                }
        }
    }

    /** What the app fills by itself. Liked songs is always there; the others once they hold something. */
    private val special: Flow<List<LibraryEntry>> =
        combine(commonRepository.getLibraryOverview(), replayMix, youtubeLoggedIn) { overview: LibraryOverview, mix, loggedIn ->
            buildList {
                add(LibraryPrefs.LIKED_KEY.special(LibrarySpecial.LIKED, name(Res.string.liked_songs), overview.favorite, LibraryDynamicPlaylistType.Favorite))
                if (overview.downloaded.count > 0) {
                    add("downloaded".special(LibrarySpecial.DOWNLOADED, name(Res.string.downloaded), overview.downloaded, LibraryDynamicPlaylistType.Downloaded))
                }
                if (overview.mostPlayed.count > 0) {
                    add("most_played".special(LibrarySpecial.MOST_PLAYED, name(Res.string.most_played), overview.mostPlayed, LibraryDynamicPlaylistType.MostPlayed))
                }
                if (mix != null && mix.count > 0) {
                    add("replay_mix".special(LibrarySpecial.REPLAY_MIX, name(Res.string.replay_mix), mix, LibraryDynamicPlaylistType.ReplayMix))
                }
                if (overview.followed.count > 0) {
                    add(
                        "followed"
                            .special(LibrarySpecial.FOLLOWED, name(Res.string.followed), overview.followed, LibraryDynamicPlaylistType.Followed)
                            .copy(kind = LibraryKind.ARTIST, onlyUnder = LibraryFilter.ARTISTS),
                    )
                }
                if (loggedIn) {
                    add(
                        LibraryEntry(
                            key = "playlist_$YOUTUBE_LIKED_ID",
                            kind = LibraryKind.PLAYLIST,
                            title = name(Res.string.youtube_liked_music),
                            creator = "YouTube Music",
                            image = YOUTUBE_LIKED_IMAGE,
                            destination = PlaylistDestination(YOUTUBE_LIKED_ID),
                        ),
                    )
                }
            }
        }

    private fun String.special(
        special: LibrarySpecial,
        title: String,
        preview: LibraryCollectionPreview,
        type: LibraryDynamicPlaylistType,
    ) = LibraryEntry(
        key = this,
        kind = LibraryKind.PLAYLIST,
        title = title,
        image = preview.thumbnails.firstOrNull(),
        count = preview.count,
        special = special,
        destination = LibraryDynamicPlaylistDestination(type = type.toStringParams()),
    )

    val list: StateFlow<LibraryListState> =
        combine(
            combine(special, kept, spoken, readyMadeCards) { special, kept, spoken, cards -> Triple(special, kept + spoken, cards.orEmpty()) },
            combine(_tab, _query, ::Pair),
            prefs.sort,
            prefs.pins,
            prefs.opened,
        ) { (special, kept, cards), (tab, query), sort, pins, opened ->
            // A ready-made playlist is in the library once it is pinned there.
            val all =
                (special + kept + cards.filter { it.key in pins }).map { entry ->
                    opened[entry.key]?.let { entry.copy(openedAt = maxOf(it, entry.openedAt)) } ?: entry
                }
            LibraryListState(
                loading = false,
                entries = arrangeLibrary(all, tab?.filter, sort, query, pins),
                pins = pins,
                // A liked or downloaded song is something kept, even with no playlist, album or artist yet.
                nothingKept = kept.isEmpty() && special.none { (it.count ?: 0) > 0 },
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryListState())

    val readyMade: StateFlow<ReadyMadeState> =
        combine(readyMadeCards, prefs.hidden, _query) { cards, hidden, query ->
            ReadyMadeState(
                loading = cards == null,
                // In the snapshot's own order: it is an edited list, not a pile.
                entries = arrangeLibrary(cards.orEmpty().filterNot { it.key in hidden }, null, LibrarySort.RECENTLY_ADDED, query, emptyList()),
                hiddenCount = cards.orEmpty().count { it.key in hidden },
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadyMadeState())

    init {
        viewModelScope.launch {
            dataStoreManager.cookie.distinctUntilChanged().collect {
                _accountThumbnail.value = dataStoreManager.getString("AccountThumbUrl").first().takeIf { !it.isNullOrEmpty() }
            }
        }
        // Shows and books carry no date of their own; the day they turn up here is written down.
        viewModelScope.launch {
            combine(
                OpenPodcastSubscriptions(dataStoreManager).shows.map { shows -> shows.map { "show_${it.feedUrl}" } }.distinctUntilChanged(),
                AudiobookStore(dataStoreManager).saved.map { books -> books.map { "book_${it.id}" } }.distinctUntilChanged(),
            ) { shows, books -> shows + books }.collect { keys ->
                val known = prefs.added.first()
                val dates = datesAdded(known, keys, System.currentTimeMillis())
                if (dates != known) prefs.setAdded(dates)
            }
        }
        // Pinned ready-made playlists are part of the list from the start.
        viewModelScope.launch {
            if (prefs.pins.first().any { it.startsWith(READY_MADE_KEY) }) loadReadyMade()
        }
    }

    /** Shows [tab], or the whole list when it is null or already picked. */
    fun pick(tab: LibraryTab?) {
        _tab.value = tab.takeIf { it != _tab.value }
    }

    /** Shows what a link asked for (simpmusic://library?tab=…). */
    fun show(type: LibraryChipType) {
        _tab.value = LibraryTab.of(type)
    }

    fun search(query: String) {
        _query.value = query
    }

    fun sortBy(sort: LibrarySort) {
        viewModelScope.launch { prefs.setSort(sort) }
    }

    fun showGrid(grid: Boolean) {
        viewModelScope.launch { prefs.setGrid(grid) }
    }

    fun togglePin(entry: LibraryEntry) {
        viewModelScope.launch { prefs.togglePin(entry.key) }
    }

    fun hide(entry: LibraryEntry) {
        viewModelScope.launch { prefs.setHidden(entry.key, hide = true) }
    }

    fun showAllHidden() {
        viewModelScope.launch { prefs.showAllHidden() }
    }

    fun opened(entry: LibraryEntry) {
        viewModelScope.launch { prefs.markOpened(entry.key, System.currentTimeMillis()) }
    }

    fun refreshReplayMixPreview() {
        viewModelScope.launch {
            val songs = loadReplayMixSongs(analyticsRepository, songRepository)
            replayMix.value = LibraryCollectionPreview(songs.size, songs.mapNotNull { it.thumbnails }.take(1))
        }
    }

    fun getYouTubePlaylist() {
        _youTubePlaylist.value = LocalResource.Loading()
        viewModelScope.launch {
            playlistRepository.getLibraryPlaylist().collect { data ->
                _youTubePlaylist.value = LocalResource.Success(data ?: emptyList())
            }
        }
    }

    fun getYouTubeMixedForYou() {
        _youTubeMixForYou.value = LocalResource.Loading()
        viewModelScope.launch {
            playlistRepository.getMixedForYou().collect { res ->
                if (res is Resource.Error) toastFailure(res.message)
                _youTubeMixForYou.value = LocalResource.Success(res.data ?: emptyList())
            }
        }
    }

    /**
     * Which of the last twelve months the user actually listened in, and what each tile shows.
     *
     * A month with no plays is left out rather than shown empty: a "Recap March" that opens onto
     * nothing is worse than no row at all. Twelve is a cap, not a quota — a new install shows one
     * row, or none.
     *
     * The count comes first and gates everything after it: twelve `COUNT`s over an indexed
     * timestamp range are cheap, so the months with nothing in them are dropped before anything
     * asks them for a ranking. Only the survivors pay for a cover.
     *
     * Title and cover are resolved here rather than in the tile, which cannot suspend: the title
     * needs a month name out of a string resource with a format argument, and the cover needs a
     * ranking query followed by a song lookup.
     */
    fun getMonthlyRecaps() {
        _monthlyRecaps.value = LocalResource.Loading()
        viewModelScope.launch {
            val today = now().date
            val thisMonth = LocalDate(today.year, today.month, 1)
            val months =
                (0 until MONTHS_OF_RECAP)
                    .map { thisMonth.minus(it, DateTimeUnit.MONTH) }
                    .mapNotNull { firstDay ->
                        val lastDay = firstDay.plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
                        val start = firstDay.atTime(0, 0)
                        val end = lastDay.atTime(23, 59, 59)
                        val plays =
                            analyticsRepository
                                .getPlaybackEventCountInRange(
                                    startTimestamp = start,
                                    endTimestamp = end,
                                ).firstOrNull() ?: 0L
                        if (plays <= 0L) return@mapNotNull null
                        MonthlyRecapItem(
                            year = firstDay.year,
                            month = firstDay.month.number,
                            title = recapTitle(firstDay.year, firstDay.month, today.year),
                        )
                    }
            _monthlyRecaps.value = LocalResource.Success(months)
        }
    }

    /**
     * "Recap January", or "Recap January 2025" once the year stops being obvious.
     *
     * The same rule and the same two format strings as the header the tile opens — see
     * [LibraryDynamicPlaylistType.title]. Fully qualified because [BaseViewModel] has a `getString`
     * of its own that takes no format argument and wraps `runBlocking`, which has no business
     * running inside a coroutine that is already suspended here.
     */
    private suspend fun recapTitle(
        year: Int,
        month: Month,
        currentYear: Int,
    ): String {
        val monthName =
            org.jetbrains.compose.resources
                .getString(monthFullNameResource(month))
        return if (year == currentYear) {
            org.jetbrains.compose.resources
                .getString(Res.string.wrapped_recap_month, monthName)
        } else {
            org.jetbrains.compose.resources
                .getString(Res.string.wrapped_recap_month_year, monthName, year.toString())
        }
    }

    /** Reads the ready-made playlists: only the daily snapshot (scripts/spotify_playlists.py). */
    fun loadReadyMade() {
        if (!readyMadeCards.value.isNullOrEmpty()) return
        readyMadeCards.value = null
        viewModelScope.launch {
            val cards = persianChart.loadItems()
            readyMadeCards.value =
                cards.mapIndexed { index, card ->
                    val id = card.ytPlaylistId.removePrefix(SPOTIFY_CHART_PREFIX)
                    LibraryEntry(
                        key = READY_MADE_KEY + id,
                        kind = LibraryKind.PLAYLIST,
                        title = card.name,
                        image = SnapshotCovers.of(card.ytPlaylistId),
                        // Not a date but the snapshot's order, which "recently added" then keeps.
                        addedAt = (cards.size - index).toLong(),
                        // The same choice openSnapshotPlaylist makes.
                        destination = if (id.startsWith("PL")) PlaylistDestination(playlistId = id) else SpotifyChartDestination(playlistId = id),
                    )
                }
        }
    }

    private suspend fun name(res: org.jetbrains.compose.resources.StringResource): String =
        org.jetbrains.compose.resources
            .getString(res)

    private fun LocalDateTime.millis(): Long = toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds()

    companion object {
        /** How far back the Wrapped tab offers recaps, counting the current month as the first. */
        private const val MONTHS_OF_RECAP = 12

        /** What the keys of the ready-made playlists start with. */
        const val READY_MADE_KEY = "chart_"
        private const val YOUTUBE_LIKED_ID = "LM"
        private const val YOUTUBE_LIKED_IMAGE = "https://www.gstatic.com/youtube/media/ytm/images/pbg/liked-songs-delhi-1200.png"
    }
}
