package com.maxrave.simpmusic.ui.screen.other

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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.SearchPriority
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.simpmusic.chart.SnapshotStore
import com.maxrave.simpmusic.chart.SpotifySnapshot
import com.maxrave.simpmusic.chart.SpotifySnapshotTrack
import com.maxrave.simpmusic.chart.asRow
import com.maxrave.simpmusic.chart.named
import com.maxrave.simpmusic.library.ImportedList
import com.maxrave.simpmusic.library.ImportedSong
import com.maxrave.simpmusic.library.SpotifyImporter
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
import com.maxrave.simpmusic.ui.component.SpotifyImportSheet
import com.maxrave.simpmusic.ui.component.rememberCoverColor
import com.maxrave.simpmusic.ui.component.rememberHolderPainter
import com.maxrave.simpmusic.ui.component.songListLength
import com.maxrave.simpmusic.ui.icon.AddCircleOutline
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.library.LibraryDynamicPlaylistDestination
import com.maxrave.simpmusic.ui.screen.library.LibraryDynamicPlaylistType
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.maxrave.simpmusic.viewModel.UIEvent
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.home_shelf_not_found
import simpmusic.composeapp.generated.resources.playlist
import simpmusic.composeapp.generated.resources.ready_made_save
import simpmusic.composeapp.generated.resources.search_refused
import simpmusic.composeapp.generated.resources.you_are_offline

/**
 * A ready-made playlist (Gooshyar and the others): songs known by their Spotify names, looked up on
 * YouTube as they are played. It has the same page as any other playlist.
 */
@Composable
fun SpotifyChartScreen(
    playlistId: String,
    navController: NavController,
    sharedViewModel: SharedViewModel = koinInject(),
    listPlayer: NamedSongsPlayer = koinInject(),
    matcher: YouTubeMatcher = koinInject(),
    importer: SpotifyImporter = koinInject(),
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<SpotifySnapshot?>(null) }
    var loading by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<SongEntity?>(null) }
    var cover by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(attempt) {
        loading = true
        snapshot = SnapshotStore.get()
        loading = false
    }

    // The playlist's own order, as Spotify lists it.
    val playlist = snapshot?.playlists?.firstOrNull { it.id == playlistId }
    val name = playlist?.name.orEmpty()
    val tracks = playlist?.tracks.orEmpty()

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
            listPlayer
                .play(songs, name, skipMissing)
                .message()
                ?.let { sharedViewModel.makeToast(getString(it)) }
        }
    }

    /** Finds the row's song on YouTube, then hands it over; says so when it cannot. */
    fun withSong(
        song: SpotifySnapshotTrack,
        use: (Track) -> Unit,
    ) {
        scope.launch {
            when (val match = matcher.find(song.named(), SearchPriority.USER)) {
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
    val color = rememberCoverColor(cover)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).hazeSource(hazeState),
    ) {
        item(contentType = "header") {
            PlaylistHeader(
                title = name,
                color = color,
                cover = { modifier ->
                    PlaylistCover(playlist?.artwork ?: tracks.first().artwork, rememberHolderPainter(), modifier) { cover = it }
                },
                onBack = { navController.navigateUp() },
                details = stringResource(Res.string.playlist) + " • " + songListLength(tracks.size, tracks.sumOf { it.durationMs ?: 0L } / 1000),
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
                RippleIconButton(SimpIcons.AddCircleOutline, contentDescription = stringResource(Res.string.ready_made_save)) {
                    importer.importSongs(
                        ImportedList(
                            // The key a pasted link to it would have, so neither makes a second copy.
                            key = "spotify:$playlistId",
                            name = name,
                            songs = tracks.map { ImportedSong(it.title, it.artists, it.durationMs ?: 0) },
                            image = playlist?.artwork,
                        ),
                    )
                    saving = true
                }
            }
        }
        // A list may hold a song twice, so the place in it is part of the key.
        itemsIndexed(tracks, key = { index, track -> "$index-${track.uri ?: track.title}" }) { index, track ->
            // Asked again whenever another song starts: that is when new ones have been found.
            val found = remember(track, nowPlaying?.songEntity?.videoId) { matcher.foundBefore(track.named())?.videoId }
            SongFullWidthItems(
                track = remember(track, found) { track.asRow(found ?: "$UNKNOWN$index") },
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
    if (saving) SpotifyImportSheet(onDismiss = { saving = false })
    menuFor?.let { song ->
        NowPlayingBottomSheet(onDismiss = { menuFor = null }, navController = navController, song = song)
    }
}

/** Stands in for the video id of a song nobody has looked up yet. */
private const val UNKNOWN = "not-looked-up-"
