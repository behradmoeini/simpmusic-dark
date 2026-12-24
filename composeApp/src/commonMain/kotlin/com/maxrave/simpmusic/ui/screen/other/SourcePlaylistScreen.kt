package com.maxrave.simpmusic.ui.screen.other

import com.maxrave.simpmusic.extension.currentTimeMillisNow
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import com.maxrave.simpmusic.ui.navigation.destination.list.LocalPlaylistDestination
import com.maxrave.simpmusic.ui.icon.CheckCircle
import com.maxrave.simpmusic.library.link.playlistUrl
import com.maxrave.simpmusic.library.link.SourceSong
import com.maxrave.simpmusic.library.link.SourceReader
import com.maxrave.simpmusic.chart.ChartShelves
import com.maxrave.simpmusic.library.link.SourcePlaylist
import com.maxrave.simpmusic.ui.component.ChartCoverArt
import com.maxrave.simpmusic.library.link.LinkService
import com.maxrave.simpmusic.library.link.FollowedPlaylists
import com.maxrave.logger.Logger
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.SearchPriority
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.recommendation.GrowingQueue
import com.maxrave.simpmusic.recommendation.NamedSong
import com.maxrave.simpmusic.recommendation.NamedSongsPlayer
import com.maxrave.simpmusic.recommendation.SongMatch
import com.maxrave.simpmusic.recommendation.YouTubeMatcher
import com.maxrave.simpmusic.ui.component.CenterLoadingBox
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.NowPlayingBottomSheet
import com.maxrave.simpmusic.ui.component.PageLoadFailed
import com.maxrave.simpmusic.ui.component.PlaylistCover
import com.maxrave.simpmusic.ui.component.PlaylistHeader
import com.maxrave.simpmusic.ui.component.PlaylistTopBar
import com.maxrave.simpmusic.ui.component.RippleIconButton
import com.maxrave.simpmusic.ui.component.SongFullWidthItems
import com.maxrave.simpmusic.ui.component.rememberCoverColor
import com.maxrave.simpmusic.ui.component.rememberHolderPainter
import com.maxrave.simpmusic.ui.component.songListLength
import com.maxrave.simpmusic.ui.icon.AddCircleOutline
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.library.LibraryDynamicPlaylistDestination
import com.maxrave.simpmusic.ui.screen.library.LibraryDynamicPlaylistType
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.maxrave.simpmusic.recommendation.picks.PlaylistVisit
import com.maxrave.simpmusic.recommendation.picks.PlaylistVisits
import com.maxrave.simpmusic.soundcloud.findAnywhere
import com.maxrave.simpmusic.viewModel.UIEvent
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.home_shelf_not_found
import simpmusic.composeapp.generated.resources.add_link_in_library
import simpmusic.composeapp.generated.resources.ready_made_save
import simpmusic.composeapp.generated.resources.search_refused
import simpmusic.composeapp.generated.resources.you_are_offline

/**
 * A playlist of another service, as it is there now, before it is in the library: its songs are looked up
 * on YouTube as they are played. It has the same page as any other playlist.
 */
@Composable
fun SourcePlaylistScreen(
    service: LinkService,
    id: String,
    navController: NavController,
    sharedViewModel: SharedViewModel = koinInject(),
    listPlayer: NamedSongsPlayer = koinInject(),
    matcher: YouTubeMatcher = koinInject(),
    reader: SourceReader = koinInject(),
    followed: FollowedPlaylists = koinInject(),
    chartShelves: ChartShelves = koinInject(),
    visits: PlaylistVisits = koinInject(),
) {
    val scope = rememberCoroutineScope()
    var playlist by remember { mutableStateOf<SourcePlaylist?>(null) }
    var loading by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    var menuFor by remember { mutableStateOf<SongEntity?>(null) }
    var cover by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(attempt) {
        loading = true
        playlist =
            try {
                withContext(Dispatchers.IO) { reader.seen(service, id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w("SourcePlaylist", "${service.label} playlist: ${e.message}")
                null
            }
        loading = false
        // Home goes back to it, and finds others like it.
        playlist?.takeIf { it.songs.isNotEmpty() }?.let { visits.note(PlaylistVisit(service, id, it.name, it.image, currentTimeMillisNow())) }
    }

    val name = playlist?.name.orEmpty()
    val tracks = playlist?.songs.orEmpty()
    val all by followed.all.collectAsStateWithLifecycle()
    val inLibrary = all.values.firstOrNull { it.service == service && it.id == id }?.localId

    val nowPlaying by sharedViewModel.nowPlayingState.collectAsStateWithLifecycle()
    val player by sharedViewModel.controllerState.collectAsStateWithLifecycle()
    val queue by sharedViewModel.getQueueDataState().collectAsStateWithLifecycle()
    val listIsPlaying =
        player.isPlaying && queue?.data?.playlistName == name && queue?.data?.playlistId?.startsWith(GrowingQueue.ID_PREFIX) == true

    fun play(
        songs: List<NamedSong>,
        skipMissing: Boolean,
    ) {
        scope.launch {
            visits.note(PlaylistVisit(service, id, name, playlist?.image, currentTimeMillisNow(), played = true))
            listPlayer
                .play(songs, name, skipMissing)
                .message()
                ?.let { sharedViewModel.makeToast(getString(it)) }
        }
    }

    /** Finds the row's song on YouTube, then hands it over; says so when it cannot. */
    fun withSong(
        song: SourceSong,
        use: (Track) -> Unit,
    ) {
        scope.launch {
            when (val match = matcher.findAnywhere(song.named(), SearchPriority.USER)) {
                is SongMatch.Found -> use(match.track)
                is SongMatch.NotThere -> sharedViewModel.makeToast(getString(Res.string.home_shelf_not_found))
                is SongMatch.Unavailable ->
                    sharedViewModel.makeToast(getString(if (match.refused) Res.string.search_refused else Res.string.you_are_offline))
            }
        }
    }

    if (loading) {
        CenterLoadingBox(Modifier.fillMaxSize())
        return
    }
    if (tracks.isEmpty()) {
        PageLoadFailed(
            onRetry = { attempt++ },
            onBack = { navController.navigateUp() },
            onOpenDownloaded = {
                navController.navigate(LibraryDynamicPlaylistDestination(LibraryDynamicPlaylistType.Downloaded.toStringParams()))
            },
        )
        return
    }

    val hazeState = rememberHazeState()
    val listState = rememberLazyListState()
    val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    // Iran's charts have the same cover here as on the card that opened them.
    val charts by chartShelves.state.collectAsStateWithLifecycle()
    val drawn = remember(charts.persian) { charts.persian.firstOrNull { it.service == service && it.id == id }?.cover }
    val picked = rememberCoverColor(cover)
    val color = drawn?.let { Color(it.color) } ?: picked
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).hazeSource(hazeState),
    ) {
        item(contentType = "header") {
            PlaylistHeader(
                title = name,
                color = color,
                cover = { modifier ->
                    if (drawn != null) {
                        ChartCoverArt(drawn, modifier)
                    } else {
                        PlaylistCover(playlist?.image ?: tracks.first().image, rememberHolderPainter(), modifier) { cover = it }
                    }
                },
                onBack = { navController.navigateUp() },
                details = songListLength(tracks.size, tracks.sumOf { (it.seconds ?: 0).toLong() }),
                isPlaying = listIsPlaying,
                onPlay = {
                    if (listIsPlaying) {
                        sharedViewModel.onUIEvent(UIEvent.PlayPause)
                    } else {
                        play(tracks.map { it.named() }, skipMissing = true)
                    }
                },
                onShuffle = { play(tracks.shuffled().map { it.named() }, skipMissing = true) },
            ) {
                if (inLibrary == null) {
                    RippleIconButton(SimpIcons.AddCircleOutline, contentDescription = stringResource(Res.string.ready_made_save)) {
                        sharedViewModel.addFromLink(service.playlistUrl(id))
                    }
                } else {
                    RippleIconButton(SimpIcons.CheckCircle, contentDescription = stringResource(Res.string.add_link_in_library)) {
                        navController.navigate(LocalPlaylistDestination(inLibrary))
                    }
                }
            }
        }
        // A list may hold a song twice, so the place in it is part of the key.
        itemsIndexed(tracks, key = { index, track -> "$index-${track.key}" }) { index, track ->
            // Asked again whenever another song starts: that is when new ones have been found.
            val found = remember(track, nowPlaying?.songEntity?.videoId) { matcher.foundBefore(track.named())?.videoId }
            SongFullWidthItems(
                track = remember(track, found) { track.asTrack(found ?: "$UNKNOWN$index") },
                isPlaying = found != null && found == nowPlaying?.songEntity?.videoId,
                onMoreClickListener = { withSong(track) { menuFor = it.toSongEntity() } },
                onClickListener = { play(tracks.drop(index).map { it.named() }, skipMissing = false) },
                onAddToQueue = { withSong(track) { sharedViewModel.addListToQueue(arrayListOf(it)) } },
                modifier = Modifier,
            )
        }
        item { EndOfPage() }
    }
    PlaylistTopBar(
        visible = scrolled,
        title = name,
        color = color,
        hazeState = hazeState,
        onBack = { navController.navigateUp() },
    )
    menuFor?.let { song ->
        NowPlayingBottomSheet(onDismiss = { menuFor = null }, navController = navController, song = song)
    }
}

/** Stands in for the video id of a song nobody has looked up yet. */
private const val UNKNOWN = "not-looked-up-"
