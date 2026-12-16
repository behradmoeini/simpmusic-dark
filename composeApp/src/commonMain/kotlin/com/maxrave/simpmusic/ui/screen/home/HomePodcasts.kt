package com.maxrave.simpmusic.ui.screen.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import com.maxrave.simpmusic.expect.ui.PlatformBackHandler
import com.maxrave.simpmusic.podcast.EpisodeSuggestion
import com.maxrave.simpmusic.ui.component.formatEpisodeMeta
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.ArrowForwardIos
import com.maxrave.simpmusic.ui.icon.Pause
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.TrendingUp
import simpmusic.composeapp.generated.resources.open_podcasts_because
import simpmusic.composeapp.generated.resources.open_podcasts_because_ai
import simpmusic.composeapp.generated.resources.open_podcasts_because_explore
import simpmusic.composeapp.generated.resources.open_podcasts_because_topic
import simpmusic.composeapp.generated.resources.open_podcasts_new_picks
import com.maxrave.simpmusic.podcast.PodcastSource
import com.maxrave.simpmusic.ui.icon.Refresh
import simpmusic.composeapp.generated.resources.open_podcasts_episodes_for_you
import simpmusic.composeapp.generated.resources.open_podcasts_for_you
import simpmusic.composeapp.generated.resources.open_podcasts_for_you_hint
import simpmusic.composeapp.generated.resources.open_podcasts_new_episodes
import simpmusic.composeapp.generated.resources.open_podcasts_trending_sub
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.component.OpenPodcastShowRow
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.Search
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.list.OpenPodcastDestination
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.OpenPodcastLoad
import com.maxrave.simpmusic.viewModel.OpenPodcastViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.open_podcasts_error
import simpmusic.composeapp.generated.resources.open_podcasts_no_results
import simpmusic.composeapp.generated.resources.open_podcasts_no_shows
import simpmusic.composeapp.generated.resources.open_podcasts_search_hint
import simpmusic.composeapp.generated.resources.open_podcasts_source
import simpmusic.composeapp.generated.resources.open_podcasts_trending
import simpmusic.composeapp.generated.resources.open_podcasts_your_shows
import simpmusic.composeapp.generated.resources.retry

internal fun NavController.openPodcastShow(show: OpenPodcastShow) =
    navigate(OpenPodcastDestination(feedUrl = show.feedUrl, title = show.title, author = show.author, imageUrl = show.imageUrl))

/**
 * Home's Podcasts filter, from open sources only: the shows you follow and their new episodes,
 * shows and episodes picked from what you listen to (PodcastRecommender), a search, and the
 * trending list on a page of its own behind a card. Episodes play from each show's RSS feed,
 * never from YouTube.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomePodcastsView(
    navController: NavController,
    topPadding: Dp,
    viewModel: OpenPodcastViewModel = koinViewModel(),
) {
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    val trending by viewModel.trending.collectAsStateWithLifecycle()
    val results by viewModel.searchResults.collectAsStateWithLifecycle()
    val forYou by viewModel.forYou.collectAsStateWithLifecycle()
    val newEpisodes by viewModel.newEpisodes.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var showTrending by rememberSaveable { mutableStateOf(false) }

    // Again whenever the followed shows change: they are what the suggestions are made from.
    // Keyed on Unit too, so every visit to the page draws a fresh mix from the day's pool.
    LaunchedEffect(Unit, subscriptions) { viewModel.loadForYou() }
    LaunchedEffect(showTrending) { if (showTrending) viewModel.loadTrending() }
    PlatformBackHandler(enabled = showTrending && query.isBlank()) { showTrending = false }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = topPadding + 8.dp, bottom = 24.dp),
    ) {
        item {
            TextField(
                value = query,
                onValueChange = {
                    query = it
                    viewModel.search(it)
                },
                singleLine = true,
                placeholder = { Text(stringResource(Res.string.open_podcasts_search_hint)) },
                leadingIcon = { Icon(SimpIcons.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = {
                            query = ""
                            viewModel.search("")
                        }) { Icon(SimpIcons.Close, contentDescription = null) }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                shape = RoundedCornerShape(12.dp),
                colors =
                    TextFieldDefaults.colors(
                        focusedIndicatorColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
                        unfocusedIndicatorColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
                    ),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        if (query.isNotBlank()) {
            when (val r = results) {
                is OpenPodcastLoad.Ready -> {
                    if (r.value.isEmpty()) {
                        item { Hint(stringResource(Res.string.open_podcasts_no_results)) }
                    } else {
                        items(r.value, key = { "s" + it.feedUrl }) { show ->
                            OpenPodcastShowRow(show) { navController.openPodcastShow(show) }
                        }
                    }
                }

                OpenPodcastLoad.Failed -> item { ErrorRow { viewModel.search(query) } }
                else -> item { Loading() }
            }
            item { EndOfPage() }
            return@LazyColumn
        }

        if (showTrending) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { showTrending = false }) {
                        Icon(SimpIcons.ArrowBackIosNew, contentDescription = null, tint = MaterialTheme.colorScheme.onBackground)
                    }
                    Text(
                        text = stringResource(Res.string.open_podcasts_trending),
                        style = typo().titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when (val t = trending) {
                is OpenPodcastLoad.Ready ->
                    itemsIndexed(t.value, key = { _, show -> "t" + show.feedUrl }) { index, show ->
                        OpenPodcastShowRow(show, rank = index + 1, onClick = { navController.openPodcastShow(show) })
                    }

                OpenPodcastLoad.Failed -> item { ErrorRow { viewModel.loadTrending(force = true) } }
                else -> item { Loading() }
            }
            item { EndOfPage() }
            return@LazyColumn
        }

        item { SectionTitle(stringResource(Res.string.open_podcasts_your_shows)) }
        item {
            if (subscriptions.isEmpty()) {
                Hint(stringResource(Res.string.open_podcasts_no_shows))
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(subscriptions, key = { it.feedUrl }) { show ->
                        ShowCard(show = show, subtitle = show.author, onClick = { navController.openPodcastShow(show) })
                    }
                }
            }
        }

        if (newEpisodes.isNotEmpty()) {
            item {
                Spacer(Modifier.height(16.dp))
                SectionTitle(stringResource(Res.string.open_podcasts_new_episodes))
            }
            items(newEpisodes.take(8), key = { "n" + it.episode.audioUrl }) { suggestion ->
                SuggestedEpisodeRow(
                    suggestion = suggestion,
                    isCurrent = playerState.isEpisode(suggestion.episode),
                    isPlaying = playerState.isPlaying,
                    onPlay = { viewModel.play(suggestion.show, suggestion.episode) },
                    onOpenShow = { navController.openPodcastShow(suggestion.show) },
                )
            }
        }

        item {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle(stringResource(Res.string.open_podcasts_for_you)) }
                if (subscriptions.isNotEmpty() && forYou !is OpenPodcastLoad.Loading) {
                    IconButton(onClick = { viewModel.loadForYou(force = true) }, modifier = Modifier.padding(end = 4.dp)) {
                        Icon(SimpIcons.Refresh, contentDescription = stringResource(Res.string.open_podcasts_new_picks), tint = MaterialTheme.colorScheme.onBackground)
                    }
                }
            }
        }
        when (val f = forYou) {
            is OpenPodcastLoad.Ready -> {
                if (f.value.shows.isEmpty()) {
                    item { Hint(stringResource(Res.string.open_podcasts_for_you_hint)) }
                } else {
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(f.value.shows, key = { "f" + it.show.feedUrl }) { suggestion ->
                                ShowCard(
                                    show = suggestion.show,
                                    subtitle = reasonText(suggestion.source, suggestion.becauseOf),
                                    onClick = { navController.openPodcastShow(suggestion.show) },
                                )
                            }
                        }
                    }
                    if (f.value.episodes.isNotEmpty()) {
                        item {
                            Spacer(Modifier.height(16.dp))
                            SectionTitle(stringResource(Res.string.open_podcasts_episodes_for_you))
                        }
                        items(f.value.episodes, key = { "e" + it.episode.audioUrl }) { suggestion ->
                            SuggestedEpisodeRow(
                                suggestion = suggestion,
                                isCurrent = playerState.isEpisode(suggestion.episode),
                                isPlaying = playerState.isPlaying,
                                onPlay = { viewModel.play(suggestion.show, suggestion.episode) },
                                onOpenShow = { navController.openPodcastShow(suggestion.show) },
                            )
                        }
                    }
                }
            }

            OpenPodcastLoad.Failed -> item { ErrorRow { viewModel.loadForYou(force = true) } }
            else -> item { Loading() }
        }

        item {
            Spacer(Modifier.height(20.dp))
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { showTrending = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(SimpIcons.TrendingUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(Res.string.open_podcasts_trending),
                        style = typo().titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(Res.string.open_podcasts_trending_sub),
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Icon(SimpIcons.ArrowForwardIos, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
        }
        item {
            Text(
                text = stringResource(Res.string.open_podcasts_source),
                style = typo().bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
            )
        }
        item { EndOfPage() }
    }
}

/** Why a show or episode was picked, worded by the recommender that picked it. */
@Composable
private fun reasonText(
    source: PodcastSource,
    because: String,
): String =
    when (source) {
        PodcastSource.LIKE -> stringResource(Res.string.open_podcasts_because, because)
        PodcastSource.TOPIC -> stringResource(Res.string.open_podcasts_because_topic, because)
        PodcastSource.AI -> stringResource(Res.string.open_podcasts_because_ai, because)
        PodcastSource.EXPLORE -> stringResource(Res.string.open_podcasts_because_explore, because)
    }

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = typo().titleLarge.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onBackground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = typo().bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun Loading() {
    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun ErrorRow(onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = stringResource(Res.string.open_podcasts_error),
            style = typo().bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onRetry) { Text(stringResource(Res.string.retry), color = MaterialTheme.colorScheme.primary) }
    }
}

/** A show as a card in a row: cover, name, one line under it. */
@Composable
private fun ShowCard(
    show: OpenPodcastShow,
    subtitle: String,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .width(140.dp)
            .clickable(onClick = onClick),
    ) {
        OpenPodcastCover(show.imageUrl, 140.dp)
        Spacer(Modifier.height(8.dp))
        Text(
            text = show.title,
            style = typo().titleSmall.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = typo().bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An episode picked for the listener. The row plays it; the cover opens its show. */
@Composable
private fun SuggestedEpisodeRow(
    suggestion: EpisodeSuggestion,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onOpenShow: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onPlay)
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OpenPodcastCover(suggestion.episode.imageUrl ?: suggestion.show.imageUrl, 56.dp, modifier = Modifier.clickable(onClick = onOpenShow), corner = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = suggestion.episode.title,
                style = typo().titleSmall,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text =
                    listOf(suggestion.show.title, formatEpisodeMeta(suggestion.episode.pubDateMillis, suggestion.episode.durationSeconds))
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                style = typo().bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (suggestion.becauseOf.isNotBlank()) {
                Text(
                    text = reasonText(suggestion.source, suggestion.becauseOf),
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onPlay) {
            Icon(
                if (isCurrent && isPlaying) SimpIcons.Pause else SimpIcons.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
    }
}
