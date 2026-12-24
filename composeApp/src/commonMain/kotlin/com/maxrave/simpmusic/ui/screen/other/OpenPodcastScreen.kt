package com.maxrave.simpmusic.ui.screen.other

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.domain.data.player.SpokenWord
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.component.SpokenEpisodeRow
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.Check
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.Refresh
import com.maxrave.simpmusic.ui.icon.Search
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.Sort
import com.maxrave.simpmusic.ui.screen.home.ErrorRow
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.OpenPodcastLoad
import com.maxrave.simpmusic.viewModel.OpenPodcastViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.back
import simpmusic.composeapp.generated.resources.clear
import simpmusic.composeapp.generated.resources.follow
import simpmusic.composeapp.generated.resources.open_podcasts_episodes
import simpmusic.composeapp.generated.resources.open_podcasts_following
import simpmusic.composeapp.generated.resources.open_podcasts_hide_played
import simpmusic.composeapp.generated.resources.open_podcasts_newest_first
import simpmusic.composeapp.generated.resources.open_podcasts_no_episodes
import simpmusic.composeapp.generated.resources.open_podcasts_no_match
import simpmusic.composeapp.generated.resources.open_podcasts_oldest_first
import simpmusic.composeapp.generated.resources.open_podcasts_search_show
import simpmusic.composeapp.generated.resources.reload

/** A show read straight from its RSS feed: header, follow, a search of its episodes, and the episodes. */
@Composable
fun OpenPodcastScreen(
    feedUrl: String,
    title: String,
    author: String,
    imageUrl: String?,
    navController: NavController,
    viewModel: OpenPodcastViewModel = koinViewModel(),
) {
    val initial = remember(feedUrl) { OpenPodcastShow(feedUrl = feedUrl, title = title, author = author, imageUrl = imageUrl) }
    val feed by viewModel.feed.collectAsStateWithLifecycle()
    val subscriptions by viewModel.subscriptions.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable(feedUrl) { mutableStateOf("") }
    var hidePlayed by rememberSaveable(feedUrl) { mutableStateOf(false) }
    // Null until the listener chooses: a serial starts with its first episode, any other show with its last.
    var oldestFirstChoice by rememberSaveable(feedUrl) { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(feedUrl) { viewModel.loadFeed(initial) }

    val loaded = (feed as? OpenPodcastLoad.Ready)?.value
    val show = loaded?.show ?: initial
    val following = subscriptions.orEmpty().any { it.isSameAs(show) }
    val oldestFirst = oldestFirstChoice ?: (loaded?.isSerial == true)
    val episodes =
        remember(loaded, query, oldestFirst, hidePlayed) {
            val words = query.trim().split(' ').filter { it.isNotEmpty() }
            // Read once, not followed: an episode that ends while its list is open stays in it.
            val heard = if (hidePlayed) SpokenWord.progress.value else emptyMap()
            loaded
                ?.episodes
                .orEmpty()
                .let { if (oldestFirst) it.asReversed() else it }
                .filter { episode ->
                    words.all { episode.title.contains(it, ignoreCase = true) || episode.description?.contains(it, ignoreCase = true) == true } &&
                        SpokenWord.find(heard, episode.audioId)?.finished != true
                }
        }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 120.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(SimpIcons.ArrowBackIosNew, contentDescription = stringResource(Res.string.back), tint = MaterialTheme.colorScheme.onBackground)
                }
                IconButton(onClick = { viewModel.loadFeed(initial, force = true) }) {
                    Icon(SimpIcons.Refresh, contentDescription = stringResource(Res.string.reload), tint = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                OpenPodcastCover(show.imageUrl, 180.dp, corner = 12.dp)
                Spacer(Modifier.height(16.dp))
                Text(
                    text = show.title,
                    style = typo().titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (show.author.isNotBlank()) {
                    Text(text = show.author, style = typo().bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                if (following) {
                    OutlinedButton(onClick = { viewModel.toggleSubscription(show) }) {
                        Icon(SimpIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(Res.string.open_podcasts_following), color = MaterialTheme.colorScheme.onBackground)
                    }
                } else {
                    Button(
                        onClick = { viewModel.toggleSubscription(show) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        Text(stringResource(Res.string.follow), color = MaterialTheme.colorScheme.onPrimary)
                    }
                }
                show.description?.takeIf { it.isNotBlank() }?.let { description ->
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = description,
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) Int.MAX_VALUE else 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                    )
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.open_podcasts_episodes),
                    style = typo().titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                )
                if (loaded != null && loaded.episodes.size > 1) {
                    TextButton(onClick = { oldestFirstChoice = !oldestFirst }) {
                        Icon(SimpIcons.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(if (oldestFirst) Res.string.open_podcasts_oldest_first else Res.string.open_podcasts_newest_first))
                    }
                }
            }
        }
        if (loaded != null && loaded.episodes.size > 10) {
            item {
                TextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(Res.string.open_podcasts_search_show)) },
                    leadingIcon = { Icon(SimpIcons.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(SimpIcons.Close, contentDescription = stringResource(Res.string.clear)) }
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors =
                        TextFieldDefaults.colors(
                            focusedIndicatorColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
                            unfocusedIndicatorColor = MaterialTheme.colorScheme.background.copy(alpha = 0f),
                        ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
                FilterChip(
                    selected = hidePlayed,
                    onClick = { hidePlayed = !hidePlayed },
                    label = { Text(stringResource(Res.string.open_podcasts_hide_played)) },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        when (val f = feed) {
            is OpenPodcastLoad.Ready -> {
                if (episodes.isEmpty()) {
                    item {
                        Text(
                            stringResource(if (f.value.episodes.isEmpty()) Res.string.open_podcasts_no_episodes else Res.string.open_podcasts_no_match),
                            style = typo().bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                // The index too: a feed may repeat an id, and a repeated key stops the app.
                itemsIndexed(episodes, key = { index, episode -> "${episode.id}\u0000$index" }) { _, episode ->
                    SpokenEpisodeRow(show = f.value.show, episode = episode, episodes = episodes)
                }
            }

            OpenPodcastLoad.Failed -> item { ErrorRow { viewModel.loadFeed(initial) } }
            else ->
                item {
                    Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }
        }
        item { EndOfPage() }
    }
}
