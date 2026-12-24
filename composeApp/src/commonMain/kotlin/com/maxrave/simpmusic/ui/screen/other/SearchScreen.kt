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

package com.maxrave.simpmusic.ui.screen.other

import com.maxrave.simpmusic.extension.currentTimeMillisNow
import com.maxrave.simpmusic.utils.withoutService
import simpmusic.composeapp.generated.resources.voice_search_prompt
import simpmusic.composeapp.generated.resources.voice_search
import com.maxrave.simpmusic.ui.icon.Mic
import com.maxrave.simpmusic.expect.ui.rememberVoiceSearch
import com.maxrave.simpmusic.expect.ui.isTelevision
import com.maxrave.simpmusic.ui.component.tvTake
import com.maxrave.simpmusic.ui.component.TvTypeOnOk
import com.maxrave.simpmusic.ui.tips.FeatureTip
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import simpmusic.composeapp.generated.resources.search
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.maxrave.common.Config
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.intent.GenericIntent
import com.maxrave.domain.data.model.searchResult.albums.AlbumsResult
import com.maxrave.domain.data.model.searchResult.artists.ArtistsResult
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import com.maxrave.domain.data.type.SearchResultType
import com.maxrave.domain.mediaservice.handler.PlaylistType
import com.maxrave.domain.mediaservice.handler.QueueData
import com.maxrave.domain.utils.connectArtists
import com.maxrave.domain.utils.toTrack
import com.maxrave.simpmusic.Platform
import com.maxrave.simpmusic.expect.ui.DesktopMiniPlayerClearance
import com.maxrave.simpmusic.chart.ChartShelves
import com.maxrave.simpmusic.expect.ui.PlatformBackHandler
import com.maxrave.simpmusic.library.link.PastedLink
import com.maxrave.simpmusic.ui.navigation.destination.home.ChartsDestination
import com.maxrave.simpmusic.expect.ui.SongRecognitionSheet
import com.maxrave.simpmusic.expect.ui.VerticalScrollBar
import com.maxrave.simpmusic.expect.ui.layerBackdrop
import com.maxrave.simpmusic.expect.ui.rememberBackdrop
import com.maxrave.simpmusic.extension.ultraThinBarStyle
import com.maxrave.simpmusic.getPlatform
import com.maxrave.simpmusic.ui.component.HidePullIndicatorOnKeys
import com.maxrave.simpmusic.ui.component.TvDevice
import com.maxrave.simpmusic.ui.component.TvIdle
import com.maxrave.simpmusic.ui.component.TvPageFocus
import com.maxrave.simpmusic.ui.component.tvDownTo
import com.maxrave.simpmusic.ui.component.tvPage
import com.maxrave.simpmusic.ui.component.AddToPlaylistModalBottomSheet
import com.maxrave.simpmusic.ui.component.CenterLoadingBox
import com.maxrave.simpmusic.ui.component.MoodCategoryCard
import com.maxrave.simpmusic.ui.component.rememberHolderPainter
import com.maxrave.simpmusic.extension.getStringBlocking
import com.maxrave.simpmusic.extension.toAppDeepLinkOrNull
import com.maxrave.simpmusic.ui.component.Chip
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.NowPlayingBottomSheet
import com.maxrave.simpmusic.ui.component.selection.SelectedSongsBottomSheet
import com.maxrave.simpmusic.ui.component.selection.SongSelectionTopAppBar
import com.maxrave.simpmusic.ui.component.selection.rememberSongSelectionState
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.ArrowOutward
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.GraphicEq
import com.maxrave.simpmusic.ui.icon.History
import com.maxrave.simpmusic.ui.icon.Search
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.home.MoodDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AlbumDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.ArtistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.LocalPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.OpenPodcastDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.PlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.search.SearchDestination
import com.maxrave.simpmusic.ui.theme.ArtworkShape
import com.maxrave.simpmusic.ui.theme.LocalLiquidGlassEnabled
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.SearchType
import com.maxrave.simpmusic.viewModel.SearchViewModel
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.maxrave.simpmusic.viewModel.SongSelectionViewModel
import com.maxrave.simpmusic.viewModel.resultId
import com.maxrave.simpmusic.viewModel.toStringRes
import com.maxrave.simpmusic.utils.relevanceTitle
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.albums
import simpmusic.composeapp.generated.resources.artists
import simpmusic.composeapp.generated.resources.charts
import simpmusic.composeapp.generated.resources.clear_search_history
import simpmusic.composeapp.generated.resources.in_search
import simpmusic.composeapp.generated.resources.playlists
import simpmusic.composeapp.generated.resources.podcasts
import simpmusic.composeapp.generated.resources.recognize_song
import simpmusic.composeapp.generated.resources.retry
import simpmusic.composeapp.generated.resources.search_for
import simpmusic.composeapp.generated.resources.search_forget
import simpmusic.composeapp.generated.resources.you_are_offline
import simpmusic.composeapp.generated.resources.song
import simpmusic.composeapp.generated.resources.videos
import simpmusic.composeapp.generated.resources.what_do_you_want_to_listen_to

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    searchViewModel: SearchViewModel = koinInject(),
    sharedViewModel: SharedViewModel = koinInject(),
    navController: NavController,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchScreenState by searchViewModel.searchScreenState.collectAsStateWithLifecycle()
    val searchHistory by searchViewModel.searchHistory.collectAsStateWithLifecycle()
    val moodAndGenres by searchViewModel.moodAndGenres.collectAsStateWithLifecycle()
    val moodsFailed by searchViewModel.moodsFailed.collectAsStateWithLifecycle()
    val moodArtwork by searchViewModel.moodArtwork.collectAsStateWithLifecycle()

    var searchUIType by rememberSaveable { mutableStateOf(SearchUIType.EMPTY) }
    var searchText by rememberSaveable { mutableStateOf("") }
    val chartShelves: ChartShelves = koinInject()
    val charts by chartShelves.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        searchViewModel.loadMoods()
        chartShelves.load()
    }
    var isSearchSubmitted by rememberSaveable { mutableStateOf(false) }
    var isExpanded by rememberSaveable { mutableStateOf(false) }

    val focusRequester = remember { FocusRequester() }
    val pageFocus = remember { FocusRequester() }
    // Whether the remote is in the page under the header (results, mood cards).
    var pageHasFocus by remember { mutableStateOf(false) }
    // On a TV the results take the remote once they are in. Submitting closes the field the
    // remote was typing in, and focus then fell back to the Home tab in the top bar (seen
    // 2026-11-23). The results arrive a moment later, so this asks until one of them has it; a key
    // press means the person is steering and ends the wait.
    LaunchedEffect(searchUIType) {
        if (!TvDevice.isTv || searchUIType != SearchUIType.SEARCH_RESULTS) return@LaunchedEffect
        val startedAt = currentTimeMillisNow()
        repeat(20) {
            delay(250)
            if (pageHasFocus || TvIdle.lastKeyAt > startedAt) return@LaunchedEffect
            runCatching { pageFocus.requestFocus() }
        }
    }

    var isFocused by rememberSaveable { mutableStateOf(false) }

    val onTv = isTelevision()
    // On a TV focus has to go somewhere: cleared, it fell back to the first tab of the top bar.
    // So it does on a phone with a hardware keyboard, where it falls back into this very field.
    val inputModes = LocalInputModeManager.current
    // The results may not be there yet to take the focus: for a moment the field does not take it back.
    var fieldLeft by remember { mutableIntStateOf(0) }
    var fieldBack by remember { mutableIntStateOf(0) }
    LaunchedEffect(fieldLeft) {
        delay(500)
        fieldBack = fieldLeft
    }
    val leaveField: () -> Unit = {
        val byKeys = onTv || (getPlatform() == Platform.Android && inputModes.inputMode == InputMode.Keyboard)
        if (byKeys && !onTv) fieldLeft++
        if (!byKeys || !(pageFocus.tvTake() || TvPageFocus.header.tvTake())) focusManager.clearFocus()
    }

    val isSearchPanelVisible =
        searchUIType == SearchUIType.SEARCH_HISTORY || searchUIType == SearchUIType.SEARCH_SUGGESTIONS
    val dismissSearchPanel: () -> Unit = {
        // Backing out of typing leaves the last search as it was, words and results together. A field
        // that was emptied is done with that search: Back goes to the page with the charts and moods.
        if (searchText.isEmpty()) searchViewModel.clear() else searchText = searchScreenState.query
        isExpanded = false
        leaveField()
        keyboardController?.hide()
    }
    // From the results back to the page a search starts from.
    val leaveResults: () -> Unit = {
        searchText = ""
        isSearchSubmitted = false
        isExpanded = false
        searchViewModel.clear()
        leaveField()
        keyboardController?.hide()
    }
    PlatformBackHandler(enabled = searchUIType == SearchUIType.SEARCH_RESULTS, onBack = leaveResults)
    PlatformBackHandler(enabled = isSearchPanelVisible, onBack = dismissSearchPanel)

    // The bar floats OVER the content (a Box, not a Column) so there is something behind it to
    // blur — same arrangement HomeScreen uses. Each branch owns a scroll state, hoisted here so
    // the bar can tell whether the branch currently on screen is scrolled away from the top.
    val hazeState = rememberHazeState()
    // The floating chip row refracts the page scrolling under it, so the page is the glass source and
    // the row its sibling (nesting the row inside the source is the RuntimeShader feedback loop).
    val chipBackdrop = rememberBackdrop(MaterialTheme.colorScheme.background)
    val suggestionsState = rememberLazyListState()
    val historyState = rememberLazyListState()
    val moodGridState = rememberLazyGridState()
    val resultsState = rememberLazyListState()
    var searchBarHeightPx by remember { mutableIntStateOf(0) }
    val searchBarHeight = with(LocalDensity.current) { searchBarHeightPx.toDp() }
    val isContentAtTop by remember {
        derivedStateOf {
            when (searchUIType) {
                SearchUIType.EMPTY ->
                    moodGridState.firstVisibleItemIndex == 0 && moodGridState.firstVisibleItemScrollOffset == 0
                SearchUIType.SEARCH_HISTORY ->
                    historyState.firstVisibleItemIndex == 0 && historyState.firstVisibleItemScrollOffset == 0
                SearchUIType.SEARCH_SUGGESTIONS ->
                    suggestionsState.firstVisibleItemIndex == 0 && suggestionsState.firstVisibleItemScrollOffset == 0
                SearchUIType.SEARCH_RESULTS ->
                    resultsState.firstVisibleItemIndex == 0 && resultsState.firstVisibleItemScrollOffset == 0
            }
        }
    }

    val searchForString = stringResource(Res.string.search_for)
    val songString = stringResource(Res.string.song).lowercase()
    val artistString = stringResource(Res.string.artists).lowercase()
    val albumString = stringResource(Res.string.albums).lowercase()
    val playlistString = stringResource(Res.string.playlists).lowercase()
    val videoString = stringResource(Res.string.videos).lowercase()
    val podcastString = stringResource(Res.string.podcasts).lowercase()

    // Animated Placeholder
    val placeholderTexts =
        remember {
            listOf(
                "$searchForString $songString...",
                "$searchForString $artistString...",
                "$searchForString $albumString...",
                "$searchForString $playlistString...",
                "$searchForString $videoString...",
                "$searchForString $podcastString...",
            )
        }

    var currentPlaceholderIndex by remember { mutableIntStateOf(0) }

    // Animate placeholder - pause when focused
    LaunchedEffect(isFocused) {
        while (!isFocused) {
            delay(3000) // Change every 3 seconds
            currentPlaceholderIndex = (currentPlaceholderIndex + 1) % placeholderTexts.size
        }
    }

    var sheetSong by remember { mutableStateOf<SongEntity?>(null) }
    var showBottomSheet by remember { mutableStateOf(false) }

    val selectionState = rememberSongSelectionState()
    val selectionViewModel: SongSelectionViewModel = koinViewModel()
    var showSelectionSheet by rememberSaveable { mutableStateOf(false) }
    var showSelectionAddToPlaylist by rememberSaveable { mutableStateOf(false) }
    var showRecognition by rememberSaveable { mutableStateOf(false) }
    // The sheet asked for by simpmusic://recognize (the Quick Settings tile), opened once and cleared.
    val songRecognitionRequest by sharedViewModel.songRecognitionRequest.collectAsStateWithLifecycle()
    LaunchedEffect(songRecognitionRequest) {
        if (songRecognitionRequest) {
            showRecognition = true
            sharedViewModel.requestSongRecognition(false)
        }
    }
    val currentVideoId by searchViewModel.nowPlayingVideoId.collectAsStateWithLifecycle()
    val chipRowState = rememberScrollState()
    val pullToRefreshState = rememberPullToRefreshState()

    val onMoreClick: (SongEntity) -> Unit = { song ->
        sheetSong = song
        showBottomSheet = true
    }

    val submit: (String) -> Unit = { query ->
        searchText = query
        leaveField()
        keyboardController?.hide()
        isSearchSubmitted = true
        searchViewModel.submit(query)
    }

    // Typing with a remote is slow: a TV offers to listen instead.
    val voiceSearch =
        rememberVoiceSearch(stringResource(Res.string.voice_search_prompt)) { heard ->
            searchText = heard
            submit(heard.trim())
        }.takeIf { onTv }

    LaunchedEffect(searchText) {
        if (isFocused) {
            isSearchSubmitted = false
            isExpanded = true
            searchViewModel.suggest(searchText)
        }
    }

    // The words outlive the app's process, the results do not: they are asked for again.
    LaunchedEffect(searchUIType) {
        if (searchUIType == SearchUIType.SEARCH_RESULTS && searchScreenState.query.isEmpty() && searchText.isNotBlank()) {
            searchViewModel.submit(searchText)
        }
    }

    val play: (Track) -> Unit = { track ->
        leaveField()
        searchViewModel.setQueueData(
            QueueData.Data(
                listTracks = arrayListOf(track),
                firstPlayedTrack = track,
                playlistId = "RDAMVM${track.videoId}",
                playlistName = "\"${searchText}\" ${getStringBlocking(Res.string.in_search)}",
                playlistType = PlaylistType.RADIO,
                continuation = null,
            ),
        )
        searchViewModel.loadMediaItem(track, Config.SONG_CLICK)
    }
    val actions =
        SearchActions(
            open = { result ->
                when (result) {
                    is SongsResult -> play(result.toTrack())
                    is VideosResult -> play(result.toTrack())
                    is ArtistsResult -> navController.navigate(ArtistDestination(result.browseId))
                    is AlbumsResult -> navController.navigate(AlbumDestination(result.browseId))
                    is PlaylistsResult -> navController.navigate(PlaylistDestination(result.browseId))
                }
            },
            openShow = { show ->
                navController.navigate(
                    OpenPodcastDestination(feedUrl = show.feedUrl, title = show.title, author = show.author, imageUrl = show.imageUrl),
                )
            },
            openPlaylist = { navController.navigate(LocalPlaylistDestination(it.id)) },
            play = play,
            more = onMoreClick,
            addToQueue = { sharedViewModel.addListToQueue(arrayListOf(it)) },
            showType = { searchViewModel.setSearchType(it) },
            searchExactly = { searchViewModel.searchExactly() },
            searchFor = submit,
            retry = { searchViewModel.refresh() },
            loadMore = { searchViewModel.loadMore() },
        )
    // Another chip or another search starts at its top.
    LaunchedEffect(searchScreenState.searchType, searchScreenState.query) { resultsState.scrollToItem(0) }

    LaunchedEffect(isSearchSubmitted) {
        if (isSearchSubmitted) {
            isExpanded = false
        }
    }

    LaunchedEffect(isFocused) {
        if (isFocused) {
            isExpanded = true
        }
    }

    LaunchedEffect(isExpanded, searchText, isFocused) {
        searchUIType =
            if (searchText.isNotEmpty() && isExpanded) {
                SearchUIType.SEARCH_SUGGESTIONS
            } else if (isFocused && isExpanded) {
                SearchUIType.SEARCH_HISTORY
            } else if (searchText.isEmpty()) {
                SearchUIType.EMPTY
            } else {
                SearchUIType.SEARCH_RESULTS
            }
    }

    // The Search tab pressed on this very page: results give way to the page before them, and there the
    // keyboard opens (Android only).
    run {
        val reloadDestination by sharedViewModel.reloadDestination.collectAsStateWithLifecycle()
        LaunchedEffect(reloadDestination) {
            if (reloadDestination == SearchDestination::class) {
                if (!selectionState.isActive && searchUIType == SearchUIType.SEARCH_RESULTS) {
                    leaveResults()
                } else if (!selectionState.isActive && searchUIType == SearchUIType.EMPTY && getPlatform() == Platform.Android) {
                    isExpanded = true
                    focusRequester.requestFocus()
                    keyboardController?.show()
                }
                sharedViewModel.reloadDestinationDone()
            }
        }
    }

    if (showSelectionSheet) {
        val selectedIds = selectionState.selected.toList()
        SelectedSongsBottomSheet(
            count = selectedIds.size,
            onDismiss = { showSelectionSheet = false },
            onPlayNext = {
                selectionViewModel.playNext(selectedIds)
                selectionState.exit()
            },
            onAddToQueue = {
                selectionViewModel.addToQueue(selectedIds)
                selectionState.exit()
            },
            onAddToPlaylist = { showSelectionAddToPlaylist = true },
            onDownload = {
                selectionViewModel.download(selectedIds)
                selectionState.exit()
            },
            onAddToFavorite = {
                selectionViewModel.addToFavorite(selectedIds)
                selectionState.exit()
            },
        )
    }
    if (showSelectionAddToPlaylist) {
        val selectedIds = selectionState.selected.toList()
        val localPlaylists by selectionViewModel.listLocalPlaylist.collectAsStateWithLifecycle()
        AddToPlaylistModalBottomSheet(
            isBottomSheetVisible = true,
            listLocalPlaylist = localPlaylists,
            listYouTubePlaylist = emptyList(),
            onDismiss = { showSelectionAddToPlaylist = false },
            onClick = { playlist ->
                selectionViewModel.addToPlaylist(playlist.id, selectedIds)
                selectionState.exit()
            },
            onYTPlaylistClick = {},
        )
    }
    if (showBottomSheet) {
        NowPlayingBottomSheet(
            onDismiss = {
                showBottomSheet = false
                sheetSong = null
            },
            navController = navController,
            song = sheetSong,
            onSelect = { selectionState.start(it) },
        )
    }
    if (showRecognition) {
        SongRecognitionSheet(
            onFind = submit,
            onDismiss = { showRecognition = false },
        )
    }

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color.Transparent),
    ) {
        // Content scrolls under the bar (it is the haze source), so it needs top padding
        // equal to the bar's measured height to keep its first item clear of it.
        Crossfade(
            targetState = searchUIType,
            modifier = Modifier.fillMaxSize().onFocusChanged { pageHasFocus = it.hasFocus }.tvPage(pageFocus).then(if (LocalLiquidGlassEnabled.current) Modifier.layerBackdrop(chipBackdrop) else Modifier).hazeSource(hazeState),
        ) {
            when (it) {
                SearchUIType.SEARCH_SUGGESTIONS -> {
                    LazyColumn(
                        Modifier.padding(horizontal = 16.dp),
                        state = suggestionsState,
                        contentPadding = PaddingValues(top = searchBarHeight, bottom = 10.dp),
                    ) {
                        if (searchScreenState.suggestFailed && searchScreenState.suggestQueries.isEmpty() && searchScreenState.suggestItems.isEmpty()) {
                            item {
                                Notice(
                                    title = stringResource(Res.string.you_are_offline),
                                    button = Res.string.retry,
                                    onButton = { searchViewModel.suggest(searchText) },
                                )
                            }
                        }
                        items(searchScreenState.suggestLibrary.songs, key = { "own:" + it.videoId }) { song ->
                            OwnSongRow(song, currentVideoId, null, actions)
                        }
                        items(searchScreenState.suggestItems) { item ->
                            SuggestItemRow(
                                searchResult = item,
                                onItemClick = {
                                    // What was opened is worth finding again, under its own name.
                                    searchViewModel.remember(it.relevanceTitle())
                                    actions.open(it)
                                },
                            )
                        }
                        items(searchScreenState.suggestQueries) { suggestion ->
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = ripple(),
                                            onClick = { submit(suggestion) },
                                        ).padding(horizontal = 12.dp, vertical = 2.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = suggestion,
                                    style = typo().bodyMedium,
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                IconButton(
                                    onClick = {
                                        searchText = suggestion
                                        focusRequester.requestFocus()
                                    },
                                ) {
                                    Icon(
                                        imageVector = SimpIcons.ArrowOutward,
                                        contentDescription = "Search suggestion",
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }
                        }
                        item {
                            EndOfPage()
                        }
                    }
                    VerticalScrollBar(
                        scrollState = suggestionsState,
                        modifier = Modifier.padding(top = searchBarHeight, bottom = DesktopMiniPlayerClearance),
                    )
                }

                SearchUIType.SEARCH_HISTORY -> {
                    // Search history state
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                    ) {
                        LazyColumn(
                            state = historyState,
                            contentPadding = PaddingValues(top = searchBarHeight, bottom = 10.dp),
                        ) {
                            stickyHeader {
                                Crossfade(
                                    targetState = searchHistory.isNotEmpty(),
                                ) {
                                    if (it) {
                                        Row(
                                            modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .background(MaterialTheme.colorScheme.background),
                                        ) {
                                            TextButton(
                                                onClick = { searchViewModel.deleteSearchHistory() },
                                            ) {
                                                Text(
                                                    text = stringResource(Res.string.clear_search_history),
                                                    color = MaterialTheme.colorScheme.onBackground,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            items(searchHistory) { historyItem ->
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable { submit(historyItem) }
                                            .padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = SimpIcons.History,
                                        contentDescription = "Search history",
                                        modifier = Modifier.size(24.dp),
                                    )
                                    Spacer(modifier = Modifier.padding(horizontal = 12.dp))
                                    Text(
                                        text = historyItem,
                                        style = typo().bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { searchViewModel.forget(historyItem) }) {
                                        Icon(
                                            imageVector = SimpIcons.Close,
                                            contentDescription = stringResource(Res.string.search_forget, historyItem),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                            item {
                                EndOfPage()
                            }
                        }
                    }
                    VerticalScrollBar(
                        scrollState = historyState,
                        modifier = Modifier.padding(top = searchBarHeight, bottom = DesktopMiniPlayerClearance),
                    )
                }

                SearchUIType.EMPTY -> {
                    val mood = moodAndGenres
                    if (mood == null && moodsFailed) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Notice(
                                title = stringResource(Res.string.you_are_offline),
                                button = Res.string.retry,
                                onButton = { searchViewModel.loadMoods() },
                            )
                        }
                    } else if (mood == null) {
                        // First run only: the repository serves its cached copy before hitting the
                        // network, so this spinner is never seen again after the first fetch.
                        CenterLoadingBox(Modifier.fillMaxSize())
                    } else {
                        // Capped and centred: on a wide desktop window the grid would otherwise
                        // span the whole width, stretching four tiles into long bars. 1100.dp
                        // keeps a tile near 250.dp, which is its natural size.
                        BoxWithConstraints(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                        // As many tiles as fit at 160dp or wider, from two to four, counted on the page's
                        // own width: two on a phone held upright or in a narrow Desktop panel, four once
                        // there is room. More than four stretches nothing but adds columns of bars.
                        val moodGridColumns =
                            ((minOf(maxWidth, 1100.dp) - 32.dp + 12.dp) / (160.dp + 12.dp)).toInt().coerceIn(2, 4)
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(moodGridColumns),
                            modifier =
                                Modifier
                                    .fillMaxHeight()
                                    .widthIn(max = 1100.dp)
                                    .padding(horizontal = 16.dp),
                            state = moodGridState,
                            contentPadding = PaddingValues(top = searchBarHeight),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            mood.sections.forEachIndexed { index, section ->
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Text(
                                        // Section titles come from YouTube already localised,
                                        // so there is no string resource to pick here.
                                        text = section.title,
                                        style = typo().titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        modifier = Modifier.padding(top = 8.dp),
                                    )
                                }
                                // The charts are a tile among the others, as on Spotify, and have a page of their own.
                                if (index == 0) {
                                    item(key = "charts") {
                                        MoodCategoryCard(
                                            title = stringResource(Res.string.charts),
                                            artworkUrl = charts.picture,
                                        ) { navController.navigate(ChartsDestination) }
                                    }
                                }
                                // Key must include the section: every section lives in this ONE
                                // grid, and "For you" repeats categories that also appear under
                                // Moods or Genres, so params alone collides.
                                items(section.items, key = { "${section.title}/${it.params}" }) { item ->
                                    // LazyVerticalGrid only composes tiles inside the viewport, so
                                    // putting the request here IS the laziness — a category the
                                    // user never scrolls to never costs a browse.
                                    LaunchedEffect(item.params) {
                                        searchViewModel.loadMoodArtwork(item.params)
                                    }
                                    MoodCategoryCard(
                                        title = item.title,
                                        artworkUrl = moodArtwork[item.params],
                                    ) {
                                        navController.navigate(MoodDestination(item.params))
                                    }
                                }
                            }
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                EndOfPage()
                            }
                        }
                        VerticalScrollBar(
                            scrollState = moodGridState,
                            modifier = Modifier.padding(top = searchBarHeight, bottom = DesktopMiniPlayerClearance),
                        )
                        }
                    }
                }

                SearchUIType.SEARCH_RESULTS -> {
                    // The spinner is for pulling a page that already has results; a first search shows
                    // its grey rows and nothing on top of them.
                    val loading = searchScreenState.current.loading && (searchScreenState.current.items.isNotEmpty() || searchScreenState.overview != null)
                    HidePullIndicatorOnKeys(pullToRefreshState, loading)
                    PullToRefreshBox(
                        modifier = Modifier.fillMaxSize(),
                        state = pullToRefreshState,
                        onRefresh = { searchViewModel.refresh() },
                        isRefreshing = loading,
                        indicator = {
                            PullToRefreshDefaults.Indicator(
                                state = pullToRefreshState,
                                isRefreshing = loading,
                                // The box starts under the bar: without this the spinner sits behind it.
                                modifier = Modifier.align(Alignment.TopCenter).padding(top = searchBarHeight),
                                containerColor = PullToRefreshDefaults.indicatorContainerColor,
                                color = PullToRefreshDefaults.indicatorColor,
                                maxDistance = PullToRefreshDefaults.PositionalThreshold - 5.dp,
                            )
                        },
                    ) {
                        SearchResults(searchScreenState, resultsState, searchBarHeight, currentVideoId, selectionState, actions, navController)
                        VerticalScrollBar(
                            scrollState = resultsState,
                            modifier = Modifier.padding(top = searchBarHeight, bottom = DesktopMiniPlayerClearance),
                        )
                    }
                }
            }
        }
        Box(
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .onGloballyPositioned { searchBarHeightPx = it.size.height },
        ) {
            // Animate only the background so scrolling keeps the search input and its focus.
            AnimatedVisibility(
                visible = !isContentAtTop,
                modifier = Modifier.matchParentSize(),
                enter = fadeIn(tween(300)),
                exit = fadeOut(tween(300)),
                label = "search_bar_scrim",
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .hazeBlur(HazeInput.Sources(hazeState), ultraThinBarStyle()),
                )
            }
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        // Down from the field (which would keep the key for its cursor) or from
                        // the filter chips leads to the page; Up from the page finds them again.
                        .tvDownTo(pageFocus)
                        // Down from the app's top bar stops at the field first (see TvPageFocus.header).
                        .focusRequester(TvPageFocus.header)
                        .focusGroup()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(vertical = 10.dp),
            ) {
        AnimatedVisibility(visible = selectionState.isActive) {
            SongSelectionTopAppBar(
                state = selectionState,
                onSelectAll = {
                    val rows =
                        if (searchScreenState.searchType == SearchType.ALL) {
                            searchScreenState.overview?.let { listOfNotNull(it.top) + it.topMore + it.items }.orEmpty()
                        } else {
                            searchScreenState.current.items
                        }
                    val visible = rows.filter { it is SongsResult || it is VideosResult }.map { it.resultId() }
                    selectionState.toggleSelectAll(visible)
                },
                onOpenActions = { showSelectionSheet = true },
                containerColor = Color.Transparent,
                // Zero here AND on the SearchBar below: the Column that holds them both consumes
                // the status bar once, for the whole stack. Leaving it on either child reserves it
                // a second time — which is the slab of padding this screen used to show.
                windowInsets = WindowInsets(0),
            )
        }
        // Big page title above a white search field, hidden while the search panel is open.
        AnimatedVisibility(visible = !isSearchPanelVisible && searchUIType != SearchUIType.SEARCH_RESULTS) {
            Text(
                text = stringResource(Res.string.search),
                style = typo().titleLarge.copy(fontSize = 24.sp, fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            )
        }
        val searchFieldInk = Color.Black
        val searchFieldHint = Color(0xFF535353)
        // Search Bar with Animated Placeholder
        TvTypeOnOk(Modifier.padding(horizontal = 16.dp)) { field ->
        SearchBar(
            colors = SearchBarDefaults.colors(containerColor = Color.White),
            inputField = {
                // The field takes its text color from the ambient style first, and the theme's is grey.
                CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.copy(color = searchFieldInk)) {
                    SearchBarDefaults.InputField(
                        query = searchText,
                        onQueryChange = { newText ->
                            searchText = newText
                        },
                        onSearch = { query ->
                            // A pasted YouTube link is a destination, not a query. Translating it into
                            // the app's own deep link hands it to the same intent flow that handles
                            // shared links, so it plays or opens straight away instead of being
                            // searched for as text. Anything else falls through to a normal search.
                            val deepLink = query.toAppDeepLinkOrNull()
                            if (deepLink != null) {
                                leaveField()
                                sharedViewModel.setIntent(GenericIntent(data = deepLink))
                            } else if (PastedLink.of(query) != null) {
                                // A playlist or a person on another service: the sheet that brings it here.
                                searchText = ""
                                leaveField()
                                sharedViewModel.addFromLink(query)
                            } else if (query.isNotBlank()) {
                                submit(query.trim())
                            }
                        },
                        expanded = false,
                        onExpandedChange = {},
                        enabled = true,
                        colors =
                            SearchBarDefaults.inputFieldColors(
                                focusedTextColor = searchFieldInk,
                                unfocusedTextColor = searchFieldInk,
                                focusedPlaceholderColor = searchFieldHint,
                                unfocusedPlaceholderColor = searchFieldHint,
                                focusedLeadingIconColor = searchFieldInk,
                                unfocusedLeadingIconColor = searchFieldInk,
                                focusedTrailingIconColor = searchFieldInk,
                                unfocusedTrailingIconColor = searchFieldInk,
                                cursorColor = searchFieldInk,
                            ),
                        placeholder = {
                            // Animated placeholder text
                            AnimatedContent(
                                targetState = currentPlaceholderIndex,
                                transitionSpec = {
                                    (
                                        fadeIn(animationSpec = tween(500)) +
                                            slideInVertically { height -> height }
                                    ).togetherWith(
                                        fadeOut(animationSpec = tween(500)) +
                                            slideOutVertically { height -> -height },
                                    )
                                },
                                label = "placeholder_animation",
                            ) { index ->
                                Text(
                                    text = placeholderTexts[index],
                                    style = typo().labelMedium,
                                )
                            }
                        },
                        leadingIcon = {
                            Crossfade(
                                targetState = isSearchPanelVisible || searchUIType == SearchUIType.SEARCH_RESULTS,
                                modifier = Modifier.size(48.dp),
                                animationSpec = tween(200),
                                label = "search_back_icon",
                            ) { showBack ->
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (showBack) {
                                        IconButton(
                                            onClick = { if (isSearchPanelVisible) dismissSearchPanel() else leaveResults() },
                                            enabled = isSearchPanelVisible || searchUIType == SearchUIType.SEARCH_RESULTS,
                                        ) {
                                            Icon(
                                                imageVector = SimpIcons.ArrowBackIosNew,
                                                contentDescription = "Back",
                                            )
                                        }
                                    } else {
                                        Icon(
                                            imageVector = SimpIcons.Search,
                                            contentDescription = "Search",
                                        )
                                    }
                                }
                            }
                        },
                        trailingIcon = {
                            // X button only shows when there's text
                            if (searchText.isNotEmpty()) {
                                IconButton(
                                    modifier = Modifier.clip(CircleShape),
                                    onClick = {
                                        // Clear means type something else: the field keeps the keyboard.
                                        searchText = ""
                                        isSearchSubmitted = false
                                        focusRequester.requestFocus()
                                    },
                                ) {
                                    Icon(
                                        imageVector = SimpIcons.Close,
                                        contentDescription = "Clear search",
                                    )
                                }
                            } else if (voiceSearch != null) {
                                IconButton(onClick = voiceSearch, modifier = Modifier.clip(CircleShape)) {
                                    Icon(SimpIcons.Mic, contentDescription = stringResource(Res.string.voice_search))
                                }
                            } else if ((getPlatform() == Platform.Android || getPlatform() == Platform.iOS) && !onTv) {
                                // An empty field offers song recognition instead (Android and iOS).
                                FeatureTip("search_recognize") {
                                    IconButton(
                                        modifier = Modifier.clip(CircleShape),
                                        onClick = { showRecognition = true },
                                    ) {
                                        Icon(
                                            imageVector = SimpIcons.GraphicEq,
                                            contentDescription = stringResource(Res.string.recognize_song),
                                        )
                                    }
                                }
                            }
                        },
                    )
                }
            },
            expanded = false,
            onExpandedChange = {},
            modifier =
                field
                    .fillMaxWidth()
                    .focusRequester(focusRequester)
                    .focusProperties { canFocus = fieldLeft == fieldBack }
                    .onFocusChanged {
                        isFocused = it.isFocused
                    },
            shape = RoundedCornerShape(8.dp),
            // See the note on SongSelectionTopAppBar above — the Column owns the status-bar inset.
            windowInsets = WindowInsets(0),
            content = {},
        )
        }
                // Filter chips ride along inside the blurred block instead of sitting in the
                // results branch. That way searchBarHeight covers them too, results scroll
                // underneath the whole thing, and the glass has something to blur.
                AnimatedVisibility(visible = searchUIType == SearchUIType.SEARCH_RESULTS) {
                    FeatureTip("search_filters") {
                        Row(
                            modifier =
                                Modifier
                                    .horizontalScroll(chipRowState)
                                    .padding(top = 10.dp)
                                    .padding(horizontal = 12.dp),
                        ) {
                            SearchType.entries.forEach { id ->
                                val isSelected = id == searchScreenState.searchType
                                Spacer(modifier = Modifier.width(4.dp))
                                Chip(
                                    isSelected = isSelected,
                                    text = stringResource(id.toStringRes()),
                                    backdrop = chipBackdrop,
                                ) {
                                    searchViewModel.setSearchType(id)
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SuggestItemRow(
    searchResult: SearchResultType,
    onItemClick: (SearchResultType) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onItemClick(searchResult) }
                .padding(vertical = 8.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val url =
            when (searchResult) {
                is SongsResult -> {
                    searchResult.thumbnails?.lastOrNull()?.url
                }

                is AlbumsResult -> {
                    searchResult.thumbnails.lastOrNull()?.url
                }

                is ArtistsResult -> {
                    searchResult.thumbnails.lastOrNull()?.url
                }

                is PlaylistsResult -> {
                    searchResult.thumbnails.lastOrNull()?.url
                }

                is VideosResult -> {
                    searchResult.thumbnails?.lastOrNull()?.url
                }

                else -> {
                    null
                }
            }

        Box(
            modifier =
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(4.dp)),
        ) {
            AsyncImage(
                model =
                    ImageRequest
                        .Builder(LocalPlatformContext.current)
                        .data(url)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .diskCacheKey(url)
                        .crossfade(true)
                        .build(),
                placeholder = rememberHolderPainter(),
                error = rememberHolderPainter(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .size(40.dp)
                        .clip(
                            if (searchResult is ArtistsResult) {
                                CircleShape
                            } else {
                                ArtworkShape
                            },
                        ),
            )
        }

        Spacer(modifier = Modifier.padding(horizontal = 12.dp))

        Column(modifier = Modifier.weight(1f)) {
            val title =
                when (searchResult) {
                    is SongsResult -> {
                        searchResult.title
                    }

                    is AlbumsResult -> {
                        searchResult.title
                    }

                    is ArtistsResult -> {
                        searchResult.artist
                    }

                    is PlaylistsResult -> {
                        searchResult.title
                    }

                    is VideosResult -> {
                        searchResult.title
                    }

                    else -> {
                        null
                    }
                } ?: "Unknown"

            Text(
                text = title,
                style = typo().labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))

            val subtitle =
                when (searchResult) {
                    is SongsResult -> searchResult.artists?.map { it.name }?.connectArtists()
                    is AlbumsResult -> searchResult.artists.map { it.name }.connectArtists()
                    is PlaylistsResult -> searchResult.author.withoutService()
                    is ArtistsResult -> stringResource(Res.string.artists)
                    is VideosResult -> searchResult.artists?.map { it.name }?.connectArtists()
                    else -> null
                } ?: "Unknown"

            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

enum class SearchUIType {
    EMPTY,
    SEARCH_HISTORY,
    SEARCH_SUGGESTIONS,
    SEARCH_RESULTS,
}
