package com.maxrave.simpmusic.ui.screen.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.simpmusic.library.link.playlistUrl
import com.maxrave.simpmusic.recommendation.JumpTile
import com.maxrave.simpmusic.recommendation.picks.PlaylistMeaning
import com.maxrave.simpmusic.recommendation.picks.PlaylistPick
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.component.PlainSheet
import com.maxrave.simpmusic.ui.component.SheetRow
import com.maxrave.simpmusic.ui.icon.AddCircleOutline
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.library.LibraryDynamicPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AlbumDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.ArtistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.LocalPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.playlistPageOf
import com.maxrave.simpmusic.ui.screen.library.LibraryDynamicPlaylistType
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.HomeViewModel
import com.maxrave.simpmusic.viewModel.OpenPodcastViewModel
import com.maxrave.simpmusic.viewModel.SharedViewModel
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.album
import simpmusic.composeapp.generated.resources.artist
import simpmusic.composeapp.generated.resources.focus
import simpmusic.composeapp.generated.resources.home_best_of_artists
import simpmusic.composeapp.generated.resources.home_jump_back_in
import simpmusic.composeapp.generated.resources.home_meaning_chill
import simpmusic.composeapp.generated.resources.home_meaning_drive
import simpmusic.composeapp.generated.resources.home_meaning_love
import simpmusic.composeapp.generated.resources.home_meaning_old
import simpmusic.composeapp.generated.resources.home_meaning_sad
import simpmusic.composeapp.generated.resources.home_more_like
import simpmusic.composeapp.generated.resources.home_popular_radio
import simpmusic.composeapp.generated.resources.liked_songs
import simpmusic.composeapp.generated.resources.party
import simpmusic.composeapp.generated.resources.playlist
import simpmusic.composeapp.generated.resources.podcast
import simpmusic.composeapp.generated.resources.ready_made_save
import simpmusic.composeapp.generated.resources.sleep
import simpmusic.composeapp.generated.resources.workout

/** Opens what a "Jump back in" tile stands for. */
internal fun openTile(
    tile: JumpTile,
    viewModel: HomeViewModel,
    navController: NavController,
) {
    when (tile) {
        is JumpTile.LikedSongs ->
            navController.navigate(LibraryDynamicPlaylistDestination(type = LibraryDynamicPlaylistType.Favorite.toStringParams()))
        is JumpTile.Playlist -> navController.navigate(LocalPlaylistDestination(tile.id))
        is JumpTile.Album -> navController.navigate(AlbumDestination(tile.browseId))
        is JumpTile.Artist -> viewModel.openArtist(tile.channelId, tile.title) { navController.navigate(ArtistDestination(it)) }
        is JumpTile.Linked -> navController.navigate(playlistPageOf(tile.service, tile.id))
        is JumpTile.Podcast -> navController.openPodcastShow(tile.show)
    }
}

/** What was used last and is not among the tiles at the top: big cards, artists round. */
@Composable
internal fun JumpBackInShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    if (history.jumpBack.size < 3) return
    Column(Modifier.fillMaxWidth()) {
        ShelfTitle(stringResource(Res.string.home_jump_back_in))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(history.jumpBack) { tile ->
                Column(
                    Modifier
                        .width(CARD)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { openTile(tile, viewModel, navController) },
                ) {
                    OpenPodcastCover(tile.picture, CARD, corner = if (tile is JumpTile.Artist) CARD / 2 else 8.dp, title = tile.title)
                    Text(
                        text = stringResource(tile.kind()),
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Text(
                        text = tile.title,
                        style = typo().titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun JumpTile.kind(): StringResource =
    when (this) {
        is JumpTile.LikedSongs -> Res.string.liked_songs
        is JumpTile.Playlist, is JumpTile.Linked -> Res.string.playlist
        is JumpTile.Album -> Res.string.album
        is JumpTile.Artist -> Res.string.artist
        is JumpTile.Podcast -> Res.string.podcast
    }

/** "More like <playlist>": the [index]th of the day. */
@Composable
internal fun MoreLikePlaylistShelf(
    index: Int,
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val rows by viewModel.playlistRows.collectAsStateWithLifecycle()
    val row = rows.moreLike.getOrNull(index) ?: return
    Column(Modifier.fillMaxWidth()) {
        MoreLikeTitle(stringResource(Res.string.home_more_like), row.name, row.image)
        PlaylistCards(row.playlists, navController)
    }
}

/** Playlists for one thing people do or feel, of the listener's kind of music. */
@Composable
internal fun MeaningShelfRow(
    index: Int,
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val rows by viewModel.playlistRows.collectAsStateWithLifecycle()
    val row = rows.meanings.getOrNull(index) ?: return
    val title = row.meaning.title() ?: return
    Column(Modifier.fillMaxWidth()) {
        ShelfTitle(stringResource(title))
        PlaylistCards(row.playlists, navController)
    }
}

/** "This Is <artist>", for the artists the listener likes. */
@Composable
internal fun BestOfArtistsShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val rows by viewModel.playlistRows.collectAsStateWithLifecycle()
    if (rows.bestOf.size < 3) return
    Column(Modifier.fillMaxWidth()) {
        ShelfTitle(stringResource(Res.string.home_best_of_artists))
        PlaylistCards(rows.bestOf, navController)
    }
}

@Composable
internal fun PopularRadioShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val rows by viewModel.playlistRows.collectAsStateWithLifecycle()
    if (rows.radios.size < 3) return
    Column(Modifier.fillMaxWidth()) {
        ShelfTitle(stringResource(Res.string.home_popular_radio))
        PlaylistCards(rows.radios, navController)
    }
}

/** "Popular with listeners of <show>": the [index]th. */
@Composable
internal fun ListenersShelfRow(
    index: Int,
    podcasts: OpenPodcastViewModel,
    navController: NavController,
) {
    LaunchedEffect(Unit) { if (index == 0) podcasts.loadListeners() }
    val shelves by podcasts.listeners.collectAsStateWithLifecycle()
    val shelf = shelves.getOrNull(index) ?: return
    ListenersRow(shelf) { navController.openPodcastShow(it) }
}

/** Playlists with the artists in them under each, as Spotify has them; a long press offers to add one. */
@Composable
private fun PlaylistCards(
    playlists: List<PlaylistPick>,
    navController: NavController,
) {
    var menuFor by remember { mutableStateOf<PlaylistPick?>(null) }
    val sharedViewModel: SharedViewModel = koinInject()
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(playlists, key = { it.key }) { pick ->
            ShelfCard(
                cover = pick.image,
                title = pick.name,
                subtitle = pick.because.joinToString(),
                onClick = { navController.navigate(playlistPageOf(pick.service, pick.id)) },
                onLongClick = { menuFor = pick },
            )
        }
    }
    menuFor?.let { pick ->
        PlainSheet(pick.name, onDismiss = { menuFor = null }) {
            SheetRow(
                text = stringResource(Res.string.ready_made_save),
                icon = SimpIcons.AddCircleOutline,
                onClick = {
                    menuFor = null
                    sharedViewModel.addFromLink(pick.service.playlistUrl(pick.id))
                },
            )
        }
    }
}

private fun PlaylistMeaning.title(): StringResource? =
    when (this) {
        PlaylistMeaning.WORKOUT -> Res.string.workout
        PlaylistMeaning.PARTY -> Res.string.party
        PlaylistMeaning.CHILL -> Res.string.home_meaning_chill
        PlaylistMeaning.LOVE -> Res.string.home_meaning_love
        PlaylistMeaning.SAD -> Res.string.home_meaning_sad
        PlaylistMeaning.DRIVE -> Res.string.home_meaning_drive
        PlaylistMeaning.FOCUS -> Res.string.focus
        PlaylistMeaning.SLEEP -> Res.string.sleep
        PlaylistMeaning.OLD -> Res.string.home_meaning_old
        else -> null
    }
