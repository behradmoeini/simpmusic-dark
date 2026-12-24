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

package com.maxrave.simpmusic.ui.screen.library

import com.maxrave.simpmusic.ui.tips.FeatureTip
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.maxrave.domain.utils.Telemetry
import com.maxrave.domain.data.model.taste.TasteProfile
import com.maxrave.simpmusic.Platform
import com.maxrave.simpmusic.expect.ui.DesktopMiniPlayerClearance
import com.maxrave.simpmusic.expect.ui.VerticalScrollBar
import com.maxrave.simpmusic.expect.ui.isTelevision
import com.maxrave.simpmusic.expect.ui.layerBackdrop
import com.maxrave.simpmusic.expect.ui.rememberBackdrop
import com.maxrave.simpmusic.extension.copy
import com.maxrave.simpmusic.extension.isScrollingUp
import com.maxrave.simpmusic.extension.mouseDragScroll
import com.maxrave.simpmusic.extension.ultraThinBarStyle
import com.maxrave.simpmusic.getPlatform
import com.maxrave.simpmusic.library.LibraryEntry
import com.maxrave.simpmusic.library.LibrarySort
import com.maxrave.simpmusic.library.SpotifyImportState
import com.maxrave.simpmusic.library.SpotifyImporter
import com.maxrave.simpmusic.ui.component.CenterLoadingBox
import com.maxrave.simpmusic.ui.component.Chip
import com.maxrave.simpmusic.ui.component.ChoiceSheet
import com.maxrave.simpmusic.ui.component.CreateActions
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.GridLibraryPlaylist
import com.maxrave.simpmusic.ui.component.LibraryGridCells
import com.maxrave.simpmusic.ui.component.SearchTextField
import com.maxrave.simpmusic.ui.component.SpotifyImportSheet
import com.maxrave.simpmusic.ui.component.taste.ShareTasteSheet
import com.maxrave.simpmusic.ui.component.taste.TasteCard
import com.maxrave.simpmusic.ui.component.tvDownTo
import com.maxrave.simpmusic.ui.component.tvPage
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.FormatListBulleted
import com.maxrave.simpmusic.ui.icon.GridView
import com.maxrave.simpmusic.ui.icon.PeopleAlt
import com.maxrave.simpmusic.ui.icon.Search
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.Sort
import com.maxrave.simpmusic.ui.navigation.destination.home.SettingsDestination
import com.maxrave.simpmusic.ui.theme.LocalLiquidGlassEnabled
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.LibraryTab
import com.maxrave.simpmusic.viewModel.LibraryViewModel
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.maxrave.simpmusic.viewModel.TasteUiState
import com.maxrave.simpmusic.viewModel.TasteViewModel
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.albums
import simpmusic.composeapp.generated.resources.all
import simpmusic.composeapp.generated.resources.alphabetical
import simpmusic.composeapp.generated.resources.artists
import simpmusic.composeapp.generated.resources.audiobooks
import simpmusic.composeapp.generated.resources.downloaded
import simpmusic.composeapp.generated.resources.import_progress_songs
import simpmusic.composeapp.generated.resources.library_close_search
import simpmusic.composeapp.generated.resources.library_empty
import simpmusic.composeapp.generated.resources.library_empty_here
import simpmusic.composeapp.generated.resources.library_for_you
import simpmusic.composeapp.generated.resources.library_podcasts_shows
import simpmusic.composeapp.generated.resources.library_show_as_grid
import simpmusic.composeapp.generated.resources.library_show_as_list
import simpmusic.composeapp.generated.resources.library_show_hidden
import simpmusic.composeapp.generated.resources.library_sort_creator
import simpmusic.composeapp.generated.resources.no_YouTube_playlists
import simpmusic.composeapp.generated.resources.picks_none
import simpmusic.composeapp.generated.resources.picks_unknown
import simpmusic.composeapp.generated.resources.add_link
import simpmusic.composeapp.generated.resources.playlists
import simpmusic.composeapp.generated.resources.recently_added
import simpmusic.composeapp.generated.resources.recents
import simpmusic.composeapp.generated.resources.retry
import simpmusic.composeapp.generated.resources.search_in_your_library
import simpmusic.composeapp.generated.resources.search_nothing_for
import simpmusic.composeapp.generated.resources.sort_by
import simpmusic.composeapp.generated.resources.spotify_import
import simpmusic.composeapp.generated.resources.spotify_import_done
import simpmusic.composeapp.generated.resources.spotify_import_running
import simpmusic.composeapp.generated.resources.spotify_import_stopped
import simpmusic.composeapp.generated.resources.wrapped
import simpmusic.composeapp.generated.resources.your_library
import simpmusic.composeapp.generated.resources.your_youtube_playlists

/**
 * Your library: one list of everything the listener made, saved or follows, narrowed by the chips,
 * searched and sorted in place, as rows or as a grid. Two chips have pages of their own: the signed-in
 * account's playlists, and Wrapped with its monthly recaps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    innerPadding: PaddingValues,
    viewModel: LibraryViewModel = koinViewModel(),
    sharedViewModel: SharedViewModel = koinInject(),
    navController: NavController,
    onScrolling: (onTop: Boolean) -> Unit = {},
) {
    val density = LocalDensity.current
    val loggedIn by viewModel.youtubeLoggedIn.collectAsStateWithLifecycle(initialValue = false)
    // Wrapped and its recaps are built entirely from playback_event, so the chip follows the same
    // setting the Analytics tab does.
    val localTrackingEnabled by viewModel.localTrackingEnabled.collectAsStateWithLifecycle(initialValue = false)
    val monthlyRecaps by viewModel.monthlyRecaps.collectAsStateWithLifecycle()
    val youTubePlaylist by viewModel.youTubePlaylist.collectAsStateWithLifecycle()
    val accountThumbnail by viewModel.accountThumbnail.collectAsStateWithLifecycle()
    val tab by viewModel.tab.collectAsStateWithLifecycle()
    val query by viewModel.query.collectAsStateWithLifecycle()
    val tasteViewModel: TasteViewModel = koinViewModel()
    // Held here rather than inside the list item, so the sheet does not close if its card scrolls
    // out of composition behind it.
    var sharingTaste by remember { mutableStateOf<TasteProfile?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var importing by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(localTrackingEnabled) {
        if (localTrackingEnabled) viewModel.refreshReplayMixPreview()
    }
    // A chip asked for by a deep link (simpmusic://library?tab=…), applied once and cleared.
    val libraryTabRequest by sharedViewModel.libraryTabRequest.collectAsStateWithLifecycle()
    LaunchedEffect(libraryTabRequest) {
        libraryTabRequest?.let {
            viewModel.show(it)
            sharedViewModel.requestLibraryTab(null)
        }
    }
    LaunchedEffect(tab) {
        Telemetry.event("library_tab", "tab" to (tab?.name?.lowercase() ?: "all"))
        when (tab) {
            LibraryTab.YOUTUBE -> if (youTubePlaylist.data.isNullOrEmpty()) viewModel.getYouTubePlaylist()
            LibraryTab.WRAPPED -> viewModel.getMonthlyRecaps()
            LibraryTab.FOR_YOU -> viewModel.loadForYou()
            else -> Unit
        }
    }
    val closeSearch = {
        searching = false
        viewModel.search("")
    }

    val hazeState = rememberHazeState()
    var topAppBarHeight by remember { mutableStateOf(0.dp) }
    // The floating chip row refracts the page scrolling under it, so the page is the glass source and
    // the row its sibling (nesting the row inside the source is the RuntimeShader feedback loop).
    val chipBackdrop = rememberBackdrop(MaterialTheme.colorScheme.background)
    val pageFocus = remember { FocusRequester() }
    Crossfade(
        modifier =
            Modifier
                .tvPage(pageFocus)
                .then(if (LocalLiquidGlassEnabled.current) Modifier.layerBackdrop(chipBackdrop) else Modifier)
                .hazeSource(hazeState),
        // Every chip but these two shows the same list, which stays put and only changes what is in it.
        targetState = tab.takeIf { it == LibraryTab.YOUTUBE || it == LibraryTab.WRAPPED },
    ) { page ->
        when (page) {
            LibraryTab.YOUTUBE ->
                GridLibraryPlaylist(
                    navController,
                    innerPadding.copy(top = topAppBarHeight),
                    youTubePlaylist,
                    emptyText = Res.string.no_YouTube_playlists,
                    onScrolling = onScrolling,
                ) {
                    viewModel.getYouTubePlaylist()
                }

            LibraryTab.WRAPPED ->
                LibraryWrappedTab(
                    navController = navController,
                    contentPadding = innerPadding.copy(top = topAppBarHeight),
                    recaps = monthlyRecaps,
                    onScrolling = onScrolling,
                    belowCard = {
                        val tasteState by tasteViewModel.uiState.collectAsStateWithLifecycle()
                        if (tasteState != TasteUiState.Hidden) {
                            FeatureTip("library_taste") {
                                TasteCard(
                                    state = tasteState,
                                    onGenerate = tasteViewModel::generate,
                                    onOpenSettings = { navController.navigate(SettingsDestination) },
                                    onShare = { sharingTaste = it },
                                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                                )
                            }
                        }
                    },
                ) {
                    viewModel.getMonthlyRecaps()
                }

            else ->
                LibraryList(
                    viewModel = viewModel,
                    sharedViewModel = sharedViewModel,
                    tab = tab,
                    query = query,
                    contentPadding = innerPadding.copy(top = topAppBarHeight),
                    onOpen = { entry ->
                        viewModel.opened(entry)
                        navController.navigate(entry.destination)
                    },
                    onImport = { importing = true },
                    onScrolling = onScrolling,
                )
        }
    }
    sharingTaste?.let { profile ->
        ShareTasteSheet(profile = profile, onDismiss = { sharingTaste = null })
    }
    if (importing) SpotifyImportSheet(onDismiss = { importing = false })

    Column(
        Modifier
            .tvDownTo(pageFocus)
            .background(Color.Transparent)
            .hazeBlur(HazeInput.Sources(hazeState), ultraThinBarStyle())
            .onGloballyPositioned { coordinates ->
                topAppBarHeight = with(density) { coordinates.size.height.toDp() }
            },
    ) {
        TopAppBar(
            title = {
                Text(
                    text = stringResource(Res.string.your_library),
                    style = typo().titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            navigationIcon = {
                AnimatedVisibility(
                    !accountThumbnail.isNullOrEmpty(),
                    modifier = Modifier.padding(horizontal = 12.dp),
                    enter = fadeIn() + expandHorizontally(),
                    exit = fadeOut() + shrinkHorizontally(),
                ) {
                    AsyncImage(
                        model =
                            ImageRequest
                                .Builder(LocalPlatformContext.current)
                                .data(accountThumbnail)
                                .crossfade(550)
                                .build(),
                        placeholder = rememberVectorPainter(SimpIcons.PeopleAlt),
                        error = rememberVectorPainter(SimpIcons.PeopleAlt),
                        contentDescription = null,
                        modifier =
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape),
                    )
                }
            },
            actions = {
                IconButton(
                    onClick = {
                        if (searching) {
                            closeSearch()
                        } else {
                            // The two pages with lists of their own are not searched; the library is.
                            if (tab == LibraryTab.YOUTUBE || tab == LibraryTab.WRAPPED) viewModel.pick(null)
                            searching = true
                        }
                    },
                ) {
                    Icon(
                        imageVector = if (searching) SimpIcons.Close else SimpIcons.Search,
                        contentDescription = stringResource(if (searching) Res.string.library_close_search else Res.string.search_in_your_library),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
                // Create a playlist or a radio, import from Spotify, listen together.
                CreateActions(backdrop = chipBackdrop, navController = navController)
                Spacer(Modifier.size(8.dp))
            },
        )
        AnimatedVisibility(searching) {
            val field = remember { FocusRequester() }
            // Only when it was just opened: coming back to a search must not raise the keyboard.
            LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { field.requestFocus() } }
            SearchTextField(
                query = query,
                onQueryChange = viewModel::search,
                placeholder = stringResource(Res.string.search_in_your_library),
                modifier = Modifier.fillMaxWidth().padding(start = 15.dp, end = 15.dp, bottom = 8.dp).focusRequester(field),
            )
        }
        val chipRowState = rememberScrollState()
        Row(
            modifier =
                Modifier
                    // A mouse drags the row on Desktop, as Home's chip row does.
                    .mouseDragScroll(chipRowState)
                    .horizontalScroll(chipRowState)
                    .padding(horizontal = 15.dp)
                    .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Chip(isSelected = tab == null, text = stringResource(Res.string.all), backdrop = chipBackdrop) { viewModel.pick(null) }
            LibraryTab.entries
                .filter { (it != LibraryTab.YOUTUBE || loggedIn) && (it != LibraryTab.WRAPPED || localTrackingEnabled) }
                .forEach { chip ->
                    // Only the Wrapped chip carries a tooltip; any other id is not in FeatureTips and draws as is.
                    FeatureTip(if (chip == LibraryTab.WRAPPED) "library_wrapped" else "") {
                        Chip(isSelected = chip == tab, text = chip.label(), backdrop = chipBackdrop) {
                            if (chip == LibraryTab.YOUTUBE || chip == LibraryTab.WRAPPED) closeSearch()
                            viewModel.pick(chip)
                        }
                    }
                }
        }
    }
}

@Composable
private fun LibraryTab.label(): String =
    stringResource(
        when (this) {
            LibraryTab.PLAYLISTS -> Res.string.playlists
            LibraryTab.ALBUMS -> Res.string.albums
            LibraryTab.ARTISTS -> Res.string.artists
            LibraryTab.PODCASTS -> Res.string.library_podcasts_shows
            LibraryTab.AUDIOBOOKS -> Res.string.audiobooks
            LibraryTab.DOWNLOADED -> Res.string.downloaded
            LibraryTab.FOR_YOU -> Res.string.library_for_you
            LibraryTab.YOUTUBE -> Res.string.your_youtube_playlists
            LibraryTab.WRAPPED -> Res.string.wrapped
        },
    )

@Composable
private fun LibrarySort.label(): String =
    stringResource(
        when (this) {
            LibrarySort.RECENTS -> Res.string.recents
            LibrarySort.RECENTLY_ADDED -> Res.string.recently_added
            LibrarySort.ALPHABETICAL -> Res.string.alphabetical
            LibrarySort.CREATOR -> Res.string.library_sort_creator
        },
    )

/** The one list (and, under "Playlists for you", the ones picked for the listener), as rows or a grid. */
@Composable
private fun LibraryList(
    viewModel: LibraryViewModel,
    sharedViewModel: SharedViewModel,
    tab: LibraryTab?,
    query: String,
    contentPadding: PaddingValues,
    onOpen: (LibraryEntry) -> Unit,
    onImport: () -> Unit,
    onScrolling: (onTop: Boolean) -> Unit,
) {
    val list by viewModel.list.collectAsStateWithLifecycle()
    val picked by viewModel.forYou.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val grid by viewModel.grid.collectAsStateWithLifecycle()
    val importState by koinInject<SpotifyImporter>().state.collectAsStateWithLifecycle()
    var menuFor by remember { mutableStateOf<LibraryEntry?>(null) }
    var choosingSort by remember { mutableStateOf(false) }
    val forYou = tab == LibraryTab.FOR_YOU
    val entries = if (forYou) picked.entries else list.entries
    val loading = if (forYou) picked.loading else list.loading
    // A long press opens the menu on a phone; a remote and a mouse get a button they can reach.
    val showMore = isTelevision() || getPlatform() == Platform.Desktop

    val state = rememberLazyGridState()
    val isScrollingUp by state.isScrollingUp()
    LaunchedEffect(state) {
        snapshotFlow { state.firstVisibleItemIndex }.collect { onScrolling(it <= 1 || isScrollingUp) }
    }
    // Another chip, order or shape starts at the top; coming back from a page does not.
    LaunchedEffect(state) {
        combine(viewModel.tab, viewModel.sort, viewModel.grid, ::Triple).drop(1).collect { state.scrollToItem(0) }
    }

    if (loading) {
        CenterLoadingBox(Modifier.fillMaxSize())
        return
    }
    // Desktop windows run wide; rows keep to the floating capsule player's width instead of stretching
    // edge to edge. Done as content padding rather than by narrowing the list, so the side gutters stay
    // part of it and the wheel still scrolls there.
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val layoutDirection = LocalLayoutDirection.current
        val innerStart = contentPadding.calculateStartPadding(layoutDirection)
        val innerEnd = contentPadding.calculateEndPadding(layoutDirection)
        val sideInset =
            if (getPlatform() == Platform.Desktop && !grid) {
                ((maxWidth - innerStart - innerEnd - YOUR_LIBRARY_MAX_WIDTH) / 2).coerceAtLeast(0.dp)
            } else {
                0.dp
            }
        LazyVerticalGrid(
            columns = if (grid) LibraryGridCells else GridCells.Fixed(1),
            contentPadding = contentPadding.copy(start = innerStart + sideInset, end = innerEnd + sideInset),
            state = state,
            modifier = Modifier.fillMaxSize(),
        ) {
            wide("controls") {
                ListControls(
                    sort = sort.takeUnless { forYou },
                    grid = grid,
                    onSort = { choosingSort = true },
                    onGrid = { viewModel.showGrid(!grid) },
                )
            }
            if (importState.step != SpotifyImportState.Step.IDLE && importState.step != SpotifyImportState.Step.FAILED) {
                wide("import") { ImportRow(importState, onImport) }
            }
            items(entries, key = { it.key }) { entry ->
                val pinned = entry.key in list.pins
                if (grid) {
                    LibraryTile(entry, pinned, showMore, onClick = { onOpen(entry) }, onMenu = { menuFor = entry })
                } else {
                    LibraryRow(entry, pinned, showMore, onClick = { onOpen(entry) }, onMenu = { menuFor = entry })
                }
            }
            if (forYou && picked.hiddenCount > 0) {
                wide("hidden") {
                    TextButton(onClick = viewModel::showAllHidden) {
                        Text(stringResource(Res.string.library_show_hidden, picked.hiddenCount), style = typo().labelMedium)
                    }
                }
            }
            when {
                query.isNotBlank() -> if (entries.isEmpty()) wide("nothing") { Note(stringResource(Res.string.search_nothing_for, query.trim())) }

                forYou ->
                    if (entries.isEmpty() && picked.hiddenCount == 0) {
                        wide("nothing") {
                            Note(stringResource(if (picked.unknownListener) Res.string.picks_unknown else Res.string.picks_none)) {
                                Button(onClick = viewModel::loadForYou) { Text(stringResource(Res.string.retry), color = MaterialTheme.colorScheme.onPrimary) }
                            }
                        }
                    }

                // A new library: the way in for someone who comes from Spotify.
                list.nothingKept && (tab == null || tab == LibraryTab.PLAYLISTS) ->
                    wide("nothing") {
                        Note(stringResource(Res.string.library_empty)) {
                            Button(onClick = { sharedViewModel.addFromLink() }) { Text(stringResource(Res.string.add_link), color = MaterialTheme.colorScheme.onPrimary) }
                        }
                    }

                entries.isEmpty() -> wide("nothing") { Note(stringResource(Res.string.library_empty_here)) }
            }
            wide("end") { EndOfPage() }
        }
        VerticalScrollBar(
            scrollState = state,
            modifier = Modifier.padding(top = contentPadding.calculateTopPadding(), bottom = DesktopMiniPlayerClearance),
        )
    }
    menuFor?.let { entry ->
        LibraryEntrySheet(
            entry = entry,
            pinned = entry.key in list.pins,
            onPin = if (forYou) null else ({ viewModel.togglePin(entry) }),
            onSave = if (forYou) ({ viewModel.linkOf(entry)?.let(sharedViewModel::addFromLink) }) else null,
            onHide = if (forYou) ({ viewModel.hide(entry) }) else null,
            onDismiss = { menuFor = null },
        )
    }
    if (choosingSort) {
        ChoiceSheet(
            title = stringResource(Res.string.sort_by),
            choices = LibrarySort.entries.map { it to it.label() },
            chosen = sort,
            onChoose = viewModel::sortBy,
            onDismiss = { choosingSort = false },
        )
    }
}

private fun LazyGridScope.wide(
    key: String,
    content: @Composable () -> Unit,
) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

/** The order on the left, rows or grid on the right. [sort] is null for a list with an order of its own. */
@Composable
private fun ListControls(
    sort: LibrarySort?,
    grid: Boolean,
    onSort: () -> Unit,
    onGrid: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (sort != null) {
            TextButton(onClick = onSort, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(
                    SimpIcons.Sort,
                    contentDescription = stringResource(Res.string.sort_by),
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(sort.label(), style = typo().labelMedium, color = MaterialTheme.colorScheme.onBackground)
            }
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onGrid) {
            Icon(
                if (grid) SimpIcons.FormatListBulleted else SimpIcons.GridView,
                contentDescription = stringResource(if (grid) Res.string.library_show_as_list else Res.string.library_show_as_grid),
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}

/** An import under way, paused, or done and not looked at yet; a tap opens it. */
@Composable
private fun ImportRow(
    state: SpotifyImportState,
    onClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable(onClick = onClick)
                .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(if (state.running) Res.string.spotify_import_running else Res.string.spotify_import), style = typo().titleSmall, color = MaterialTheme.colorScheme.onSurface)
        if (state.running && state.total > 0) {
            LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
        } else if (state.running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (state.total > 0) {
            Text(
                when (state.step) {
                    SpotifyImportState.Step.DONE -> stringResource(Res.string.spotify_import_done, state.found, state.total)
                    SpotifyImportState.Step.STOPPED -> stringResource(Res.string.spotify_import_stopped)
                    else -> stringResource(Res.string.import_progress_songs, state.done, state.total)
                },
                style = typo().bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Note(
    text: String,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text, style = typo().bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action?.invoke()
    }
}

/**
 * How wide the rows may get on Desktop: the floating capsule player's own width plus the 10dp gutter
 * on each side, so their edges land on the capsule's. The capsule has no width constant of its own —
 * `MiniPlayer`'s Desktop row sums to 16 + 200 (controls) + 29 (divider) + 300 (track) + 29 (divider) +
 * 232 (heart cell 40 + four 48dp icon buttons) + 16 = 822dp — so this must follow if that row changes.
 */
private val YOUR_LIBRARY_MAX_WIDTH = 842.dp
