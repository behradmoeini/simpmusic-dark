package com.maxrave.simpmusic.ui.screen.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.utils.toSongEntity
import com.maxrave.simpmusic.expect.ui.isTelevision
import com.maxrave.simpmusic.ui.component.NowPlayingBottomSheet
import com.maxrave.simpmusic.ui.component.TvHeroItem
import com.maxrave.simpmusic.ui.component.tvHero
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.Refresh
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.HomeViewModel
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.discover_mix_play
import simpmusic.composeapp.generated.resources.discover_mix_refresh
import simpmusic.composeapp.generated.resources.discover_mix_subtitle
import simpmusic.composeapp.generated.resources.discover_mix_title
import simpmusic.composeapp.generated.resources.home_because
import simpmusic.composeapp.generated.resources.home_popular_now
import simpmusic.composeapp.generated.resources.home_popular_now_subtitle
import simpmusic.composeapp.generated.resources.similar_mix_subtitle
import simpmusic.composeapp.generated.resources.similar_mix_title

/** "Like what you play": songs the listener has not played, from the recommender's daily build. */
@Composable
internal fun SimilarShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val daily by viewModel.daily.collectAsStateWithLifecycle()
    val because = daily?.because.orEmpty()
    // With nothing to go on yet this is the chart, and it says so.
    val cold = daily?.coldStart == true
    TrackShelf(
        viewModel = viewModel,
        navController = navController,
        title = stringResource(if (cold) Res.string.home_popular_now else Res.string.similar_mix_title),
        subtitle =
            if (cold) {
                stringResource(Res.string.home_popular_now_subtitle)
            } else if (because.isEmpty()) {
                stringResource(Res.string.similar_mix_subtitle)
            } else {
                stringResource(Res.string.home_because, because.joinToString())
            },
        tracks = daily?.discover.orEmpty(),
    )
}

/** "Same vibe, new artists": the same build, kept to artists the listener has not played. */
@Composable
internal fun DiscoverMixShelf(
    viewModel: HomeViewModel,
    navController: NavController,
) {
    val daily by viewModel.daily.collectAsStateWithLifecycle()
    TrackShelf(
        viewModel = viewModel,
        navController = navController,
        title = stringResource(Res.string.discover_mix_title),
        subtitle = stringResource(Res.string.discover_mix_subtitle),
        tracks = daily?.newArtists.orEmpty(),
    )
}

/** A row of songs that plays from the one tapped. Draws nothing until it has some. */
@Composable
internal fun TrackShelf(
    viewModel: HomeViewModel,
    navController: NavController,
    title: String,
    subtitle: String?,
    tracks: List<Track>,
    /** From the listener's own history: nothing to deal again, and no Play button over the row. */
    own: Boolean = false,
) {
    if (tracks.isEmpty()) return
    val loading by viewModel.ownLoading.collectAsStateWithLifecycle()
    val onTv = isTelevision()
    var menuFor by remember { mutableStateOf<Track?>(null) }
    menuFor?.let { track ->
        // The remote's short menu on a TV; everywhere else the same song menu as in every list,
        // with "don't recommend" in it.
        if (onTv) {
            HideMenu(track, viewModel) { menuFor = null }
        } else {
            NowPlayingBottomSheet(
                onDismiss = { menuFor = null },
                navController = navController,
                song = remember(track) { track.toSongEntity() },
                onHideSong = if (own) null else ({ viewModel.hideSong(track) }),
                onHideArtist =
                    track.artists?.firstOrNull()?.name?.takeIf { !own && it.isNotBlank() }?.let { name -> name to { viewModel.hideArtist(name) } },
            )
        }
    }

    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = typo().headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) Text(
                    text = subtitle,
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
            }
            // Not on a TV: a remote only moves up, down and sideways, and a lone button at the far
            // end of a title is one more place to get lost. There a shelf is its title and its cards.
            if (!onTv && !own) IconButton(onClick = { viewModel.loadOwn(newVariant = true) }, enabled = !loading) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                } else {
                    Icon(SimpIcons.Refresh, contentDescription = stringResource(Res.string.discover_mix_refresh), tint = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        // On a TV, OK on a card plays the shelf from that card; a separate Play button is not needed.
        if (!onTv && !own) Button(
            onClick = { viewModel.playShelf(tracks, 0, title) },
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Icon(SimpIcons.PlayArrow, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(Res.string.discover_mix_play), color = MaterialTheme.colorScheme.onPrimary)
        }
        if (!own) Spacer(Modifier.height(12.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(tracks, key = { _, t -> t.videoId }) { index, track ->
                Column(
                    Modifier
                        .tvHero(
                            TvHeroItem(
                                title = track.title,
                                subtitle = track.artists?.joinToString { it.name },
                                artwork = track.cover(),
                                videoId = track.videoId,
                            ),
                        ).width(CARD)
                        // Holding (OK on a remote) opens "don't recommend this".
                        .songCardActions(onClick = { viewModel.playShelf(tracks, index, title) }, onLongClick = { menuFor = track }),
                ) {
                    Box {
                        // Artist-page rows carry 60 px art; YouTube serves any size from the same URL.
                        OpenPodcastCover(track.cover(), CARD)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = track.title,
                        style = typo().titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.artists?.joinToString { it.name }.orEmpty(),
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private val SIZED = Regex("=w\\d+-h\\d+")

/** The song's picture at card size: rows carry a 60 px one, and YouTube serves any size from the same address. */
private fun Track.cover(): String? = thumbnails?.maxByOrNull { it.width }?.url?.replace(SIZED, "=w544-h544")
