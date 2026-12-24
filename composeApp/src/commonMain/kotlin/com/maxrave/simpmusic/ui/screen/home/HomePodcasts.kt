package com.maxrave.simpmusic.ui.screen.home

import com.maxrave.simpmusic.ui.component.TvTypeOnOk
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.eygraber.uri.toKmpUri
import com.maxrave.simpmusic.Platform
import com.maxrave.simpmusic.expect.ui.PlatformBackHandler
import com.maxrave.simpmusic.expect.ui.filePickerResult
import com.maxrave.simpmusic.expect.ui.isTelevision
import com.maxrave.simpmusic.getPlatform
import com.maxrave.simpmusic.podcast.ListenersShelf
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.podcast.PodcastSource
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.component.OpenPodcastShowRow
import com.maxrave.simpmusic.ui.component.SpokenEpisodeRow
import com.maxrave.simpmusic.ui.icon.Add
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.ArrowForwardIos
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.Notifications
import com.maxrave.simpmusic.ui.icon.Refresh
import com.maxrave.simpmusic.ui.icon.Search
import com.maxrave.simpmusic.ui.icon.Share
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.TrendingUp
import com.maxrave.simpmusic.ui.navigation.destination.list.OpenPodcastDestination
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.OpenPodcastLoad
import com.maxrave.simpmusic.viewModel.OpenPodcastViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.open_podcasts_because
import simpmusic.composeapp.generated.resources.open_podcasts_because_ai
import simpmusic.composeapp.generated.resources.open_podcasts_because_explore
import simpmusic.composeapp.generated.resources.open_podcasts_because_audience
import simpmusic.composeapp.generated.resources.open_podcasts_because_topic
import simpmusic.composeapp.generated.resources.open_podcasts_listeners_of
import simpmusic.composeapp.generated.resources.open_podcasts_episodes
import simpmusic.composeapp.generated.resources.open_podcasts_episodes_for_you
import simpmusic.composeapp.generated.resources.open_podcasts_error
import simpmusic.composeapp.generated.resources.open_podcasts_export
import simpmusic.composeapp.generated.resources.open_podcasts_for_you
import simpmusic.composeapp.generated.resources.open_podcasts_for_you_hint
import simpmusic.composeapp.generated.resources.open_podcasts_import
import simpmusic.composeapp.generated.resources.open_podcasts_import_hint
import simpmusic.composeapp.generated.resources.open_podcasts_new_episodes
import simpmusic.composeapp.generated.resources.open_podcasts_new_picks
import simpmusic.composeapp.generated.resources.open_podcasts_no_results
import simpmusic.composeapp.generated.resources.open_podcasts_notify
import simpmusic.composeapp.generated.resources.open_podcasts_search_hint
import simpmusic.composeapp.generated.resources.open_podcasts_source
import simpmusic.composeapp.generated.resources.open_podcasts_trending
import simpmusic.composeapp.generated.resources.open_podcasts_trending_sub
import simpmusic.composeapp.generated.resources.open_podcasts_your_shows
import simpmusic.composeapp.generated.resources.retry
import simpmusic.composeapp.generated.resources.spoken_continue
import simpmusic.composeapp.generated.resources.spoken_downloaded

internal fun NavController.openPodcastShow(show: OpenPodcastShow) =
    navigate(OpenPodcastDestination(feedUrl = show.feedUrl, title = show.title, author = show.author, imageUrl = show.imageUrl))

/**
 * Home's Podcasts filter, from open sources only: what you have begun, the shows you follow and
 * their new episodes, shows and episodes picked from what you listen to (PodcastRecommender), and a
 * search. The trending list has a page of its own behind a card; a listener with no shows yet, for
 * whom there is nothing else, gets it right here. Episodes play from each show's RSS feed,
 * never from YouTube.
 */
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
    val continuing by viewModel.continueListening.collectAsStateWithLifecycle()
    val listeners by viewModel.listeners.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var showTrending by rememberSaveable { mutableStateOf(false) }

    val shows = subscriptions.orEmpty()
    // Nothing to suggest from yet, or suggestions that came back empty.
    val isNewListener = subscriptions?.isEmpty() == true && (forYou as? OpenPodcastLoad.Ready)?.value?.shows?.isEmpty() == true

    // On every visit, for a fresh mix, and again when the followed shows change: the suggestions
    // are made from them. Null until they are read, when nothing is drawn.
    LaunchedEffect(subscriptions) {
        viewModel.loadForYou()
        viewModel.loadListeners()
    }
    LaunchedEffect(showTrending, isNewListener) { if (showTrending || isNewListener) viewModel.loadTrending() }
    PlatformBackHandler(enabled = showTrending && query.isBlank()) { showTrending = false }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = topPadding + 8.dp, bottom = 24.dp),
    ) {
        item {
            TvTypeOnOk(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) { field ->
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
                shape = RoundedCornerShape(8.dp),
                colors =
                    TextFieldDefaults.colors(
                        focusedIndicatorColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
                        unfocusedIndicatorColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
                    ),
                modifier = field.fillMaxWidth(),
            )
            }
        }

        if (query.isNotBlank()) {
            when (val r = results) {
                is OpenPodcastLoad.Ready -> {
                    if (r.value.shows.isEmpty() && r.value.episodes.isEmpty()) {
                        item { Hint(stringResource(Res.string.open_podcasts_no_results)) }
                    }
                    items(r.value.shows, key = { "s" + it.feedUrl }) { show ->
                        OpenPodcastShowRow(show) { navController.openPodcastShow(show) }
                    }
                    if (r.value.episodes.isNotEmpty()) {
                        item { SectionTitle(stringResource(Res.string.open_podcasts_episodes)) }
                        items(r.value.episodes, key = { "se" + it.episode.audioId }) { hit ->
                            SpokenEpisodeRow(hit.show, hit.episode, onOpenShow = { navController.openPodcastShow(hit.show) })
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

        if (continuing.isNotEmpty()) {
            item { SectionTitle(stringResource(Res.string.spoken_continue)) }
            items(continuing.take(3), key = { "c" + it.episode.id }) { hit ->
                SpokenEpisodeRow(
                    show = hit.show,
                    episode = hit.episode,
                    onOpenShow = { navController.openPodcastShow(hit.show) },
                    onRemove = { viewModel.dropFromContinue(hit) },
                )
            }
        }

        if (shows.isNotEmpty()) {
            item { SectionTitle(stringResource(Res.string.open_podcasts_your_shows)) }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(shows, key = { it.feedUrl }) { show ->
                        ShowCard(show = show, subtitle = show.author, onClick = { navController.openPodcastShow(show) })
                    }
                }
            }
        }

        val fresh = newEpisodes.distinctBy { it.episode.audioId }.take(8)
        if (fresh.isNotEmpty()) {
            item {
                Spacer(Modifier.height(16.dp))
                SectionTitle(stringResource(Res.string.open_podcasts_new_episodes))
            }
            items(fresh, key = { "n" + it.episode.audioId }) { suggestion ->
                SpokenEpisodeRow(suggestion.show, suggestion.episode, onOpenShow = { navController.openPodcastShow(suggestion.show) })
            }
        }

        items(listeners, key = { "l" + it.of.feedUrl }) { shelf ->
            ListenersRow(shelf, contentPadding = PaddingValues(horizontal = 16.dp)) { navController.openPodcastShow(it) }
        }

        val kept = downloads.filter { it.episode != null && it.show != null }
        if (kept.isNotEmpty()) {
            item {
                Spacer(Modifier.height(16.dp))
                SectionTitle(stringResource(Res.string.spoken_downloaded))
            }
            items(kept, key = { "d" + it.audioId }) { item ->
                val show = item.show ?: return@items
                val episode = item.episode ?: return@items
                SpokenEpisodeRow(show, episode, onOpenShow = { navController.openPodcastShow(show) })
            }
        }

        if (isNewListener) {
            item {
                SectionTitle(stringResource(Res.string.open_podcasts_trending))
                Hint(stringResource(Res.string.open_podcasts_for_you_hint))
            }
            when (val t = trending) {
                is OpenPodcastLoad.Ready ->
                    itemsIndexed(t.value, key = { _, show -> "t" + show.feedUrl }) { index, show ->
                        OpenPodcastShowRow(show, rank = index + 1, onClick = { navController.openPodcastShow(show) })
                    }

                OpenPodcastLoad.Failed -> item { ErrorRow { viewModel.loadTrending(force = true) } }
                else -> item { Loading() }
            }
            item { PodcastTools(viewModel, hasShows = false) }
            item { SourceNote() }
            item { EndOfPage() }
            return@LazyColumn
        }

        item {
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle(stringResource(Res.string.open_podcasts_for_you)) }
                if (shows.isNotEmpty() && forYou !is OpenPodcastLoad.Loading) {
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
                        items(f.value.episodes, key = { "e" + it.episode.audioId }) { suggestion ->
                            SpokenEpisodeRow(
                                show = suggestion.show,
                                episode = suggestion.episode,
                                onOpenShow = { navController.openPodcastShow(suggestion.show) },
                                reason = suggestion.becauseOf.takeIf { it.isNotBlank() }?.let { reasonText(suggestion.source, it) },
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
        item { PodcastTools(viewModel, hasShows = shows.isNotEmpty()) }
        item { SourceNote() }
        item { EndOfPage() }
    }
}

@Composable
private fun SourceNote() {
    Text(
        text = stringResource(Res.string.open_podcasts_source),
        style = typo().bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
    )
}

/** Notifications, and the followed shows in and out as a file. */
@Composable
private fun PodcastTools(
    viewModel: OpenPodcastViewModel,
    hasShows: Boolean,
) {
    val notify by viewModel.notifyNewEpisodes.collectAsStateWithLifecycle()
    // A TV has neither a file chooser nor anywhere to share to.
    val hasFiles = !isTelevision()
    val picker = filePickerResult { uri -> uri?.let { viewModel.importShows(it.toKmpUri()) } }
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        // Only Android checks the feeds while the app is closed.
        if (hasShows && getPlatform() == Platform.Android) {
            notify?.let { on ->
                ToolRow(SimpIcons.Notifications, stringResource(Res.string.open_podcasts_notify), onClick = { viewModel.setNotifyNewEpisodes(!on) }) {
                    // The row takes the press: two targets for one switch would double the remote's stops.
                    Switch(checked = on, onCheckedChange = null)
                }
            }
        }
        if (hasFiles) {
            ToolRow(
                SimpIcons.Add,
                stringResource(Res.string.open_podcasts_import),
                subtitle = stringResource(Res.string.open_podcasts_import_hint),
                onClick = { picker.launch() },
            )
            if (hasShows) ToolRow(SimpIcons.Share, stringResource(Res.string.open_podcasts_export), onClick = viewModel::exportShows)
        }
    }
}

@Composable
private fun ToolRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = typo().titleSmall, color = MaterialTheme.colorScheme.onBackground)
            if (subtitle != null) Text(subtitle, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

/** Why a show or episode was picked, worded by the recommender that picked it. */
@Composable
private fun reasonText(
    source: PodcastSource,
    because: String,
): String =
    when (source) {
        PodcastSource.AUDIENCE -> stringResource(Res.string.open_podcasts_because_audience, because)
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

/** "Popular with listeners of <show>", as Spotify lays it out: the show it speaks of, then theirs. */
@Composable
internal fun ListenersRow(
    shelf: ListenersShelf,
    contentPadding: PaddingValues = PaddingValues(),
    onOpen: (OpenPodcastShow) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        MoreLikeTitle(
            overline = stringResource(Res.string.open_podcasts_listeners_of),
            title = shelf.of.title,
            picture = shelf.of.imageUrl,
            modifier = Modifier.padding(contentPadding).clickable { onOpen(shelf.of) },
        )
        LazyRow(contentPadding = contentPadding, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(shelf.shows, key = { it.show.feedUrl }) { info ->
                ShowCard(show = info.show, subtitle = info.genres.take(2).joinToString(" • ").ifEmpty { info.show.author }, onClick = { onOpen(info.show) })
            }
        }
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
