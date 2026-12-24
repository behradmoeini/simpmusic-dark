package com.maxrave.simpmusic.ui.screen.other

import com.maxrave.simpmusic.utils.withoutService
import com.maxrave.simpmusic.ui.component.SpokenSearchResults
import com.maxrave.simpmusic.podcast.searchSpoken
import com.maxrave.simpmusic.podcast.SpokenResults
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import kotlinx.coroutines.delay
import androidx.navigation.NavController
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.maxrave.domain.data.entities.LocalPlaylistEntity
import com.maxrave.domain.data.entities.SongEntity
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.data.model.searchResult.albums.AlbumsResult
import com.maxrave.domain.data.model.searchResult.artists.ArtistsResult
import com.maxrave.domain.data.model.searchResult.playlists.PlaylistsResult
import com.maxrave.domain.data.model.searchResult.songs.SongsResult
import com.maxrave.domain.data.model.searchResult.videos.VideosResult
import com.maxrave.domain.data.type.SearchResultType
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.domain.utils.toTrack
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.ui.component.ArtistFullWidthItems
import com.maxrave.simpmusic.ui.component.OpenPodcastShowRow
import com.maxrave.simpmusic.ui.component.PlaylistFullWidthItems
import com.maxrave.simpmusic.ui.component.ShimmerSearchItem
import com.maxrave.simpmusic.ui.component.SongFullWidthItems
import com.maxrave.simpmusic.ui.component.rememberHolderPainter
import com.maxrave.simpmusic.ui.component.selection.SongSelectionState
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.ArtworkShape
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.utils.searchRelevance
import com.maxrave.simpmusic.viewModel.LibraryHits
import com.maxrave.simpmusic.viewModel.SearchFailure
import com.maxrave.simpmusic.viewModel.SearchScreenState
import com.maxrave.simpmusic.viewModel.SearchType
import com.maxrave.simpmusic.viewModel.resultId
import com.maxrave.simpmusic.viewModel.toStringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.album
import simpmusic.composeapp.generated.resources.artist
import simpmusic.composeapp.generated.resources.open_podcasts_no_results
import simpmusic.composeapp.generated.resources.playlist
import simpmusic.composeapp.generated.resources.retry
import simpmusic.composeapp.generated.resources.search_did_you_mean
import simpmusic.composeapp.generated.resources.search_in_library
import simpmusic.composeapp.generated.resources.search_instead_for
import simpmusic.composeapp.generated.resources.search_nothing_for
import simpmusic.composeapp.generated.resources.search_nothing_hint
import simpmusic.composeapp.generated.resources.search_refused
import simpmusic.composeapp.generated.resources.search_see_all
import simpmusic.composeapp.generated.resources.search_showing_for
import simpmusic.composeapp.generated.resources.search_top_result
import simpmusic.composeapp.generated.resources.song
import simpmusic.composeapp.generated.resources.video
import simpmusic.composeapp.generated.resources.you_are_offline

/** Everything a tap in the results can do. */
internal class SearchActions(
    /** Plays a song or video, opens anything else. */
    val open: (SearchResultType) -> Unit,
    val openShow: (OpenPodcastShow) -> Unit,
    val openPlaylist: (LocalPlaylistEntity) -> Unit,
    val play: (Track) -> Unit,
    val more: (SongEntity) -> Unit,
    val addToQueue: (Track) -> Unit,
    val showType: (SearchType) -> Unit,
    val searchExactly: () -> Unit,
    val searchFor: (String) -> Unit,
    val retry: () -> Unit,
    val loadMore: () -> Unit,
)

/** The page under the chips: All in sections, or one chip's list to its end. */
@Composable
internal fun SearchResults(
    state: SearchScreenState,
    listState: LazyListState,
    top: Dp,
    playingId: String,
    selection: SongSelectionState,
    actions: SearchActions,
    navController: NavController,
) {
    val list = state.current
    // Episodes and books come from other catalogues; they are asked for once the words have settled.
    var spoken by remember { mutableStateOf(SpokenResults()) }
    LaunchedEffect(state.query) {
        spoken = SpokenResults()
        delay(500)
        spoken = searchSpoken(state.query)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        // The bottom clears the navigation bar and the mini player.
        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = top, bottom = 160.dp),
    ) {
        if (state.searchType == SearchType.ALL) {
            // The device's own songs do not wait for the network, and stand in for it when there is none.
            library(state.library, playingId, selection, actions)
        }
        when {
            list.loading -> items(8) { ShimmerSearchItem() }

            list.failure != null ->
                item(key = "failure") {
                    Notice(
                        title =
                            stringResource(
                                if (list.failure == SearchFailure.REFUSED) Res.string.search_refused else Res.string.you_are_offline,
                            ),
                        button = Res.string.retry,
                        onButton = actions.retry,
                    )
                }

            state.searchType == SearchType.ALL -> {
                overview(state, spoken, playingId, selection, actions)
                if (!spoken.isEmpty) item(key = "spoken") { SpokenSearchResults(spoken, navController) }
            }

            state.searchType == SearchType.PODCASTS -> {
                val shows = state.podcasts.orEmpty()
                items(shows, key = { it.feedUrl }) { show -> OpenPodcastShowRow(show = show, onClick = { actions.openShow(show) }) }
                if (!spoken.isEmpty) item(key = "spoken") { SpokenSearchResults(spoken, navController) }
                if (shows.isEmpty() && spoken.isEmpty) item(key = "none") { Notice(stringResource(Res.string.open_podcasts_no_results)) }
            }

            else -> {
                items(list.items, key = { it.resultId() }) { ResultRow(it, playingId, selection, actions) }
                if (list.items.isEmpty()) item(key = "none") { NothingFound(state.query) }
                if (list.next != null) {
                    // Composed only when the end of the list comes into view.
                    item(key = "more") {
                        LaunchedEffect(list.next) { actions.loadMore() }
                        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }
                }
            }
        }
    }
}

private fun LazyListScope.library(
    hits: LibraryHits,
    playingId: String,
    selection: SongSelectionState,
    actions: SearchActions,
) {
    if (hits.isEmpty) return
    item(key = "library") { SectionTitle(stringResource(Res.string.search_in_library)) }
    items(hits.songs, key = { "own:" + it.videoId }) { OwnSongRow(it, playingId, selection, actions) }
    items(hits.playlists, key = { "own:" + it.id }) { playlist ->
        PlaylistFullWidthItems(data = playlist, onClickListener = { actions.openPlaylist(playlist) })
    }
}

/** YouTube Music's own order inside each kind, a few of each; the rest is one tap away on its chip. */
private fun LazyListScope.overview(
    state: SearchScreenState,
    spoken: SpokenResults,
    playingId: String,
    selection: SongSelectionState,
    actions: SearchActions,
) {
    val overview = state.overview
    val shows = state.podcasts.orEmpty().filter { searchRelevance(state.query, it.title) >= 2 }.take(3)
    if (overview == null || (overview.top == null && overview.items.isEmpty())) {
        if (shows.isEmpty()) {
            if (state.library.isEmpty && spoken.isEmpty) item(key = "none") { NothingFound(state.query) }
            return
        }
    }
    overview?.showingResultsFor?.let { used ->
        item(key = "corrected") {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(
                    stringResource(Res.string.search_showing_for, used),
                    style = typo().titleSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    stringResource(Res.string.search_instead_for, state.query),
                    style = typo().bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = actions.searchExactly).padding(vertical = 6.dp),
                )
            }
        }
    }
    overview?.didYouMean?.let { other ->
        item(key = "meant") {
            Text(
                stringResource(Res.string.search_did_you_mean, other),
                style = typo().bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { actions.searchFor(other) }.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
    overview?.top?.let { best ->
        item(key = "top") {
            SectionTitle(stringResource(Res.string.search_top_result))
            TopResult(best, actions)
        }
        items(overview.topMore, key = { "top:" + it.resultId() }) { ResultRow(it, playingId, selection, actions) }
    }
    val rows = overview?.items.orEmpty()
    section(SearchType.SONGS, rows.filterIsInstance<SongsResult>(), 5, playingId, selection, actions)
    section(SearchType.ARTISTS, rows.filterIsInstance<ArtistsResult>(), 3, playingId, selection, actions)
    section(SearchType.ALBUMS, rows.filterIsInstance<AlbumsResult>(), 4, playingId, selection, actions)
    section(SearchType.PLAYLISTS, rows.filterIsInstance<PlaylistsResult>(), 4, playingId, selection, actions)
    section(SearchType.VIDEOS, rows.filterIsInstance<VideosResult>(), 4, playingId, selection, actions)
    if (shows.isNotEmpty()) {
        item(key = "title:podcasts") {
            SectionTitle(stringResource(SearchType.PODCASTS.toStringRes()), onAll = { actions.showType(SearchType.PODCASTS) })
        }
        items(shows, key = { "podcast:" + it.feedUrl }) { show -> OpenPodcastShowRow(show = show, onClick = { actions.openShow(show) }) }
    }
}

private fun LazyListScope.section(
    type: SearchType,
    rows: List<SearchResultType>,
    most: Int,
    playingId: String,
    selection: SongSelectionState,
    actions: SearchActions,
) {
    if (rows.isEmpty()) return
    item(key = "title:$type") { SectionTitle(stringResource(type.toStringRes()), onAll = { actions.showType(type) }) }
    items(rows.take(most), key = { "$type:" + it.resultId() }) { ResultRow(it, playingId, selection, actions) }
}

@Composable
private fun SectionTitle(
    text: String,
    onAll: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 14.dp, bottom = 2.dp).height(40.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            style = typo().titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
        if (onAll != null) {
            TextButton(onClick = onAll) {
                Text(stringResource(Res.string.search_see_all), style = typo().labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ResultRow(
    result: SearchResultType,
    playingId: String,
    selection: SongSelectionState,
    actions: SearchActions,
) {
    when (result) {
        is SongsResult -> TrackRow(result.toTrack(), playingId, selection, actions)
        is VideosResult -> TrackRow(result.toTrack(), playingId, selection, actions, kind = stringResource(Res.string.video))
        is AlbumsResult -> PlaylistFullWidthItems(data = result, onClickListener = { actions.open(result) })
        is ArtistsResult -> ArtistFullWidthItems(data = result, onClickListener = { actions.open(result) })
        is PlaylistsResult -> PlaylistFullWidthItems(data = result, onClickListener = { actions.open(result) })
    }
}

@Composable
private fun TrackRow(
    track: Track,
    playingId: String,
    selection: SongSelectionState,
    actions: SearchActions,
    kind: String? = null,
) = SongFullWidthItems(
    track = track,
    kind = kind,
    isPlaying = track.videoId == playingId,
    modifier = Modifier,
    onMoreClickListener = { actions.more(track.toSongEntity()) },
    onClickListener = { actions.play(track) },
    onAddToQueue = { actions.addToQueue(track) },
    selectionMode = selection.isActive,
    isSelected = selection.isSelected(track.videoId),
    onLongClick = { selection.start(it) },
    onSelectToggle = { selection.toggle(it) },
)

/** A liked or downloaded song. Also drawn under the field while typing, where nothing is selected. */
@Composable
internal fun OwnSongRow(
    song: SongEntity,
    playingId: String,
    selection: SongSelectionState?,
    actions: SearchActions,
) = SongFullWidthItems(
    songEntity = song,
    isPlaying = song.videoId == playingId,
    modifier = Modifier,
    onMoreClickListener = { actions.more(song) },
    onClickListener = { actions.play(song.toTrack()) },
    onAddToQueue = { actions.addToQueue(song.toTrack()) },
    selectionMode = selection?.isActive == true,
    isSelected = selection?.isSelected(song.videoId) == true,
    onLongClick = { selection?.start(it) },
    onSelectToggle = { selection?.toggle(it) },
)

/** The best match, drawn large. A song has its play button on it; everything else opens. */
@Composable
private fun TopResult(
    result: SearchResultType,
    actions: SearchActions,
) {
    val kind: StringResource
    val title: String
    val by: String
    val picture: String?
    when (result) {
        is SongsResult -> {
            kind = Res.string.song
            title = result.title.orEmpty()
            by = result.artists.orEmpty().joinToString { it.name }
            picture = result.thumbnails?.lastOrNull()?.url
        }

        is VideosResult -> {
            kind = Res.string.video
            title = result.title
            by = result.artists.orEmpty().joinToString { it.name }
            picture = result.thumbnails?.lastOrNull()?.url
        }

        is AlbumsResult -> {
            kind = Res.string.album
            title = result.title
            by = result.artists.joinToString { it.name }
            picture = result.thumbnails.lastOrNull()?.url
        }

        is ArtistsResult -> {
            kind = Res.string.artist
            title = result.artist
            by = ""
            picture = result.thumbnails.lastOrNull()?.url
        }

        is PlaylistsResult -> {
            kind = Res.string.playlist
            title = result.title
            by = result.author.withoutService()
            picture = result.thumbnails.lastOrNull()?.url
        }

        else -> return
    }
    Row(
        Modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { actions.open(result) }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = picture,
            placeholder = rememberHolderPainter(),
            error = rememberHolderPainter(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(88.dp).clip(if (result is ArtistsResult) CircleShape else ArtworkShape),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = typo().titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                listOf(stringResource(kind), by).filter { it.isNotBlank() }.joinToString(" • "),
                style = typo().bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (result is SongsResult || result is VideosResult) {
            Spacer(Modifier.width(12.dp))
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(SimpIcons.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

@Composable
private fun NothingFound(query: String) =
    Notice(stringResource(Res.string.search_nothing_for, query), subtitle = stringResource(Res.string.search_nothing_hint))

@Composable
internal fun Notice(
    title: String,
    subtitle: String? = null,
    button: StringResource? = null,
    onButton: () -> Unit = {},
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = typo().titleMedium, color = MaterialTheme.colorScheme.onBackground, textAlign = TextAlign.Center)
        if (subtitle != null) {
            Text(subtitle, style = typo().bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
        if (button != null) Button(onClick = onButton) { Text(stringResource(button), color = MaterialTheme.colorScheme.onPrimary) }
    }
}
