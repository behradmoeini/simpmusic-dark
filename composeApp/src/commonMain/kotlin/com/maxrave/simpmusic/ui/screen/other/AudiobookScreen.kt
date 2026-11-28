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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.simpmusic.audiobook.Audiobook
import com.maxrave.simpmusic.audiobook.AudiobookChapter
import com.maxrave.simpmusic.podcast.OpenPodcastEpisode
import com.maxrave.simpmusic.ui.component.EndOfPage
import com.maxrave.simpmusic.ui.component.OpenPodcastCover
import com.maxrave.simpmusic.ui.component.formatEpisodeMeta
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.Check
import com.maxrave.simpmusic.ui.icon.Pause
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.screen.home.AudiobookLoading
import com.maxrave.simpmusic.ui.screen.home.ErrorRow
import com.maxrave.simpmusic.ui.screen.home.compactCount
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.AudiobookViewModel
import com.maxrave.simpmusic.viewModel.OpenPodcastLoad
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.audiobooks_chapters
import simpmusic.composeapp.generated.resources.audiobooks_downloads
import simpmusic.composeapp.generated.resources.audiobooks_downloads_month
import simpmusic.composeapp.generated.resources.audiobooks_heard
import simpmusic.composeapp.generated.resources.audiobooks_narrated_by
import simpmusic.composeapp.generated.resources.audiobooks_no_chapters
import simpmusic.composeapp.generated.resources.audiobooks_parts
import simpmusic.composeapp.generated.resources.audiobooks_play
import simpmusic.composeapp.generated.resources.audiobooks_resume
import simpmusic.composeapp.generated.resources.save
import simpmusic.composeapp.generated.resources.saved

/** A book: cover, who wrote and reads it, how much it is listened to, and its chapters. */
@Composable
fun AudiobookScreen(
    initial: Audiobook,
    navController: NavController,
    viewModel: AudiobookViewModel = koinViewModel(),
) {
    val chapters by viewModel.chapters.collectAsStateWithLifecycle()
    val savedBooks by viewModel.saved.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val catalog by viewModel.catalog.collectAsStateWithLifecycle()
    val playerState by viewModel.playerState.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(initial.id) {
        viewModel.loadCatalog()
        viewModel.loadChapters(initial)
    }

    // The route carries no description; the catalogue's copy of the book does.
    val book = remember(catalog, initial.id) { viewModel.catalogBook(initial.id) ?: initial }
    val isSaved = savedBooks.any { it.id == book.id }
    val mine = progress.firstOrNull { it.book.id == book.id }
    val list = (chapters as? OpenPodcastLoad.Ready)?.value.orEmpty()
    val totalSeconds = list.sumOf { it.durationSeconds ?: 0L }.takeIf { it > 0 } ?: book.seconds
    val partCount = list.size.takeIf { it > 0 } ?: book.chapters
    val resumeIndex = mine?.chapterIndex?.takeIf { it in list.indices }
    val playingIndex = list.indexOfFirst { playerState.isChapter(it) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 120.dp),
    ) {
        item {
            Box(Modifier.statusBarsPadding().padding(4.dp)) {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(SimpIcons.ArrowBackIosNew, contentDescription = null, tint = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                OpenPodcastCover(book.cover, 200.dp, corner = 12.dp)
                Spacer(Modifier.height(16.dp))
                Text(
                    text = book.title,
                    style = typo().titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
                if (book.author.isNotBlank()) {
                    Text(
                        text = book.author,
                        style = typo().bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                if (book.narrator.isNotBlank()) {
                    Text(
                        text = stringResource(Res.string.audiobooks_narrated_by, book.narrator),
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(8.dp))
                val facts =
                    listOfNotNull(
                        partCount.takeIf { it > 0 }?.let { stringResource(Res.string.audiobooks_parts, it.toString()) },
                        formatEpisodeMeta(null, totalSeconds.takeIf { it > 0 }).takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                if (facts.isNotBlank()) {
                    Text(text = facts, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val stats =
                    listOfNotNull(
                        book.downloads.takeIf { it > 0 }?.let { stringResource(Res.string.audiobooks_downloads, compactCount(it)) },
                        book.month.takeIf { it > 0 }?.let { stringResource(Res.string.audiobooks_downloads_month, compactCount(it)) },
                        mine?.chaptersHeard?.takeIf { it > 0 }?.let { stringResource(Res.string.audiobooks_heard, it.toString()) },
                    ).joinToString(" · ")
                if (stats.isNotBlank()) {
                    Text(text = stats, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        enabled = list.isNotEmpty(),
                        onClick = { viewModel.play(book, list, playingIndex.takeIf { it >= 0 } ?: resumeIndex ?: 0) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    ) {
                        val playing = playingIndex >= 0 && playerState.isPlaying
                        Icon(
                            if (playing) SimpIcons.Pause else SimpIcons.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(if (resumeIndex != null || playingIndex >= 0) Res.string.audiobooks_resume else Res.string.audiobooks_play),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                    OutlinedButton(onClick = { viewModel.toggleSaved(book) }) {
                        if (isSaved) {
                            Icon(SimpIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onBackground)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(stringResource(if (isSaved) Res.string.saved else Res.string.save), color = MaterialTheme.colorScheme.onBackground)
                    }
                }
                if (book.description.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = book.description,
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
            Text(
                text = stringResource(Res.string.audiobooks_chapters),
                style = typo().titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp),
            )
        }
        when (chapters) {
            is OpenPodcastLoad.Ready -> {
                if (list.isEmpty()) {
                    item {
                        Text(
                            stringResource(Res.string.audiobooks_no_chapters),
                            style = typo().bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                itemsIndexed(list, key = { index, chapter -> "$index:${chapter.audioUrl}" }) { index, chapter ->
                    ChapterRow(
                        number = index + 1,
                        chapter = chapter,
                        isCurrent = index == playingIndex || (playingIndex < 0 && index == resumeIndex),
                        isPlaying = index == playingIndex && playerState.isPlaying,
                        savedMs = remember(chapter.audioUrl, playerState.audioId) { viewModel.player.savedPosition(chapter.asEpisode()) },
                        onPlay = { viewModel.play(book, list, index) },
                    )
                }
            }

            OpenPodcastLoad.Failed -> item { ErrorRow { viewModel.loadChapters(book) } }
            else -> item { AudiobookLoading() }
        }
        item { EndOfPage() }
    }
}

// The player keeps positions by track id, which it derives from an episode's audio URL.
private fun AudiobookChapter.asEpisode() =
    OpenPodcastEpisode(
        id = DirectAudio.idFor(audioUrl),
        title = title,
        audioUrl = audioUrl,
        pubDateMillis = null,
        durationSeconds = durationSeconds,
        description = null,
        imageUrl = null,
    )

@Composable
private fun ChapterRow(
    number: Int,
    chapter: AudiobookChapter,
    isCurrent: Boolean,
    isPlaying: Boolean,
    savedMs: Long,
    onPlay: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onPlay)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = number.toString(),
            style = typo().bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(36.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(
                text = chapter.title,
                style = typo().titleSmall,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = formatEpisodeMeta(null, chapter.durationSeconds)
            if (meta.isNotEmpty()) {
                Text(text = meta, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val total = (chapter.durationSeconds ?: 0L) * 1000
            if (savedMs > 0 && total > 0) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (savedMs.toFloat() / total).coerceIn(0f, 1f) },
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(0.5f).height(3.dp),
                )
            }
        }
        Icon(
            if (isPlaying) SimpIcons.Pause else SimpIcons.PlayArrow,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onBackground,
        )
    }
}
