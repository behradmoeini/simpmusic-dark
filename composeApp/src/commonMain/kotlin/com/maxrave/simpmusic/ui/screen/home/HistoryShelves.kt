package com.maxrave.simpmusic.ui.screen.home

import simpmusic.composeapp.generated.resources.ready_made_save
import simpmusic.composeapp.generated.resources.picks_new
import simpmusic.composeapp.generated.resources.picks_because
import simpmusic.composeapp.generated.resources.library_hide
import org.koin.compose.koinInject
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.maxrave.simpmusic.ui.icon.VisibilityOff
import com.maxrave.simpmusic.ui.icon.AddCircleOutline
import com.maxrave.simpmusic.ui.component.SheetRow
import com.maxrave.simpmusic.ui.component.PlainSheet
import com.maxrave.simpmusic.recommendation.picks.PlaylistPick
import com.maxrave.simpmusic.library.link.playlistUrl
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.domain.extension.now
import com.maxrave.simpmusic.recommendation.JumpTile
import com.maxrave.simpmusic.ui.component.MoodCategoryCard
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.icon.Favorite
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.library.LibraryDynamicPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AlbumDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.ArtistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.LocalPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.playlistPageOf
import com.maxrave.simpmusic.ui.screen.library.LibraryDynamicPlaylistType
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.HomeViewModel
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.home_favourite_artists
import simpmusic.composeapp.generated.resources.home_moods
import simpmusic.composeapp.generated.resources.home_on_repeat
import simpmusic.composeapp.generated.resources.home_on_repeat_subtitle
import simpmusic.composeapp.generated.resources.home_playlists
import simpmusic.composeapp.generated.resources.home_recently_played
import simpmusic.composeapp.generated.resources.liked_songs

/** The short tiles Home opens with: what the listener was in last, one tap away. */
@Composable
internal fun JumpBackInGrid(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    val tiles = history.tiles
    if (tiles.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { tile ->
                    Tile(tile, Modifier.weight(1f)) {
                        when (tile) {
                            is JumpTile.LikedSongs ->
                                navController.navigate(LibraryDynamicPlaylistDestination(type = LibraryDynamicPlaylistType.Favorite.toStringParams()))
                            is JumpTile.Playlist -> navController.navigate(LocalPlaylistDestination(tile.id))
                            is JumpTile.Album -> navController.navigate(AlbumDestination(tile.browseId))
                            is JumpTile.Artist ->
                                viewModel.openArtist(tile.channelId, tile.title) { navController.navigate(ArtistDestination(it)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(
    tile: JumpTile,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier
            .height(56.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceContainerHigh)
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tile is JumpTile.LikedSongs) {
            Box(Modifier.size(56.dp).background(colors.primary), contentAlignment = Alignment.Center) {
                Icon(SimpIcons.Favorite, contentDescription = null, tint = colors.onPrimary)
            }
        } else {
            OpenPodcastCover(tile.picture, 56.dp, corner = 0.dp)
        }
        Text(
            text = if (tile is JumpTile.LikedSongs) stringResource(Res.string.liked_songs) else tile.title,
            style = typo().titleSmall,
            color = colors.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

@Composable
internal fun RecentlyPlayedShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    TrackShelf(viewModel, navController, title = stringResource(Res.string.home_recently_played), subtitle = null, tracks = history.recent, own = true)
}

@Composable
internal fun OnRepeatShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    // Two or three songs are not a list yet.
    if (history.onRepeat.size < 4) return
    TrackShelf(
        viewModel,
        navController,
        title = stringResource(Res.string.home_on_repeat),
        subtitle = stringResource(Res.string.home_on_repeat_subtitle),
        tracks = history.onRepeat,
        own = true,
    )
}

@Composable
internal fun FavouriteArtistsShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val history by viewModel.history.collectAsStateWithLifecycle()
    if (history.artists.size < 3) return
    Column(Modifier.fillMaxWidth()) {
        ShelfTitle(stringResource(Res.string.home_favourite_artists))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(history.artists, key = { it.channelId ?: it.name }) { artist ->
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier =
                        Modifier
                            .width(CIRCLE)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { viewModel.openArtist(artist.channelId, artist.name) { navController.navigate(ArtistDestination(it)) } },
                ) {
                    OpenPodcastCover(artist.picture, CIRCLE, corner = CIRCLE / 2)
                    Text(
                        text = artist.name,
                        style = typo().bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** Playlists picked for this listener out of those other people made. */
@Composable
internal fun PlaylistPicksShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val picks by viewModel.playlists.collectAsStateWithLifecycle()
    var menuFor by remember { mutableStateOf<PlaylistPick?>(null) }
    if (picks.isEmpty()) return
    val sharedViewModel: SharedViewModel = koinInject()
    Column(Modifier.fillMaxWidth()) {
        ShelfTitle(stringResource(Res.string.home_playlists))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(picks, key = { it.key }) { pick ->
                LaunchedEffect(pick.key) { viewModel.pickShown(pick) }
                ShelfCard(
                    cover = pick.image,
                    title = pick.name,
                    subtitle = pick.reason(),
                    onClick = {
                        viewModel.pickOpened(pick)
                        navController.navigate(playlistPageOf(pick.service, pick.id))
                    },
                    onLongClick = { menuFor = pick },
                )
            }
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
            SheetRow(
                text = stringResource(Res.string.library_hide),
                icon = SimpIcons.VisibilityOff,
                onClick = {
                    menuFor = null
                    viewModel.refusePick(pick)
                },
            )
        }
    }
}

/** Why it is here: "Shadmehr, Ebi, Moein · 18 new songs". */
@Composable
internal fun PlaylistPick.reason(): String =
    if (because.isEmpty()) stringResource(Res.string.picks_new, newSongs) else stringResource(Res.string.picks_because, because.take(3).joinToString(), newSongs)

/** The moods, the ones that suit the hour first. */
@Composable
internal fun MoodGridShelf(viewModel: HomeViewModel) {
    val hour = remember { now().time.hour }
    val moods = remember(hour) { homeMoods.sortedByDescending { it.second in moodsFor(hour) } }
    Column(Modifier.fillMaxWidth()) {
        ShelfTitle(stringResource(Res.string.home_moods))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(moods, key = { it.second }) { (name, params) ->
                MoodCategoryCard(
                    title = stringResource(name),
                    artworkUrl = null,
                    modifier = Modifier.width(CARD),
                    onClick = { viewModel.setParams(params) },
                )
            }
        }
    }
}

internal fun moodsFor(hour: Int): Set<String> =
    when (hour) {
        in 5..10 -> setOf(HomeViewModel.HOME_PARAMS_ENERGIZE, HomeViewModel.HOME_PARAMS_COMMUTE)
        in 11..16 -> setOf(HomeViewModel.HOME_PARAMS_FOCUS, HomeViewModel.HOME_PARAMS_WORKOUT)
        in 17..21 -> setOf(HomeViewModel.HOME_PARAMS_FEEL_GOOD, HomeViewModel.HOME_PARAMS_PARTY)
        else -> setOf(HomeViewModel.HOME_PARAMS_SLEEP, HomeViewModel.HOME_PARAMS_RELAX)
    }

private val CIRCLE = 112.dp
