package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.simpmusic.podcast.SpokenResults
import com.maxrave.simpmusic.ui.screen.home.AudiobookRow
import com.maxrave.simpmusic.ui.screen.home.AudiobookSectionTitle
import com.maxrave.simpmusic.ui.screen.home.BookRow
import com.maxrave.simpmusic.ui.screen.home.ProgressCard
import com.maxrave.simpmusic.ui.screen.home.openAudiobook
import com.maxrave.simpmusic.ui.screen.home.openPodcastShow
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.AudiobookViewModel
import com.maxrave.simpmusic.viewModel.OpenPodcastViewModel
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.audiobooks_saved
import simpmusic.composeapp.generated.resources.open_podcasts_your_shows
import simpmusic.composeapp.generated.resources.spoken_continue
import simpmusic.composeapp.generated.resources.spoken_downloaded
import simpmusic.composeapp.generated.resources.spoken_search_title

/** Podcast episodes and audiobooks in the app's main search. Draws nothing when there are none. */
@Composable
fun SpokenSearchResults(
    results: SpokenResults,
    navController: NavController,
    maxEpisodes: Int = 5,
    maxBooks: Int = 5,
) {
    if (results.isEmpty) return
    Column(Modifier.fillMaxWidth()) {
        AudiobookSectionTitle(stringResource(Res.string.spoken_search_title))
        results.episodes.take(maxEpisodes).forEach { hit ->
            SpokenEpisodeRow(hit.show, hit.episode, onOpenShow = { navController.openPodcastShow(hit.show) })
        }
        results.books.take(maxBooks).forEach { book -> AudiobookRow(book) { navController.openAudiobook(book) } }
    }
}

/** The listener's shows, books and downloaded episodes for the Library. Draws nothing when there are none. */
@Composable
fun LibrarySpokenWord(
    navController: NavController,
    podcasts: OpenPodcastViewModel = koinViewModel(),
    audiobooks: AudiobookViewModel = koinViewModel(),
) {
    val shows by podcasts.subscriptions.collectAsStateWithLifecycle()
    val continuing by podcasts.continueListening.collectAsStateWithLifecycle()
    val downloads by podcasts.downloads.collectAsStateWithLifecycle()
    val saved by audiobooks.saved.collectAsStateWithLifecycle()
    val progress by audiobooks.continuing.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxWidth()) {
        val begun = progress.filter { !it.finished }
        if (continuing.isNotEmpty() || begun.isNotEmpty()) {
            AudiobookSectionTitle(stringResource(Res.string.spoken_continue))
            if (begun.isNotEmpty()) {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(begun, key = { it.book.id }) { entry ->
                        ProgressCard(entry, onRemove = { audiobooks.dropFromContinue(entry.book.id) }) { navController.openAudiobook(entry.book) }
                    }
                }
            }
            continuing.take(3).forEach { hit ->
                SpokenEpisodeRow(
                    show = hit.show,
                    episode = hit.episode,
                    onOpenShow = { navController.openPodcastShow(hit.show) },
                    onRemove = { podcasts.dropFromContinue(hit) },
                )
            }
        }
        val followed = shows.orEmpty()
        if (followed.isNotEmpty()) {
            AudiobookSectionTitle(stringResource(Res.string.open_podcasts_your_shows))
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(followed, key = { it.feedUrl }) { show ->
                    Column(Modifier.width(140.dp).clickable { navController.openPodcastShow(show) }) {
                        OpenPodcastCover(show.imageUrl, 140.dp)
                        Text(
                            text = show.title,
                            style = typo().titleSmall,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
            }
        }
        if (saved.isNotEmpty()) {
            AudiobookSectionTitle(stringResource(Res.string.audiobooks_saved))
            BookRow(saved) { navController.openAudiobook(it) }
        }
        val books = downloads.mapNotNull { it.book }.distinctBy { it.id }
        val episodes = downloads.filter { it.show != null && it.episode != null }
        if (books.isNotEmpty() || episodes.isNotEmpty()) {
            AudiobookSectionTitle(stringResource(Res.string.spoken_downloaded))
            if (books.isNotEmpty()) BookRow(books) { navController.openAudiobook(it) }
            episodes.forEach { item ->
                val show = item.show ?: return@forEach
                val episode = item.episode ?: return@forEach
                SpokenEpisodeRow(show, episode, onOpenShow = { navController.openPodcastShow(show) })
            }
        }
    }
}
