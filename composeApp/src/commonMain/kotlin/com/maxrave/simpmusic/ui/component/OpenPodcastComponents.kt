package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.maxrave.domain.data.player.DirectAudio
import com.maxrave.domain.data.player.SpokenWord
import com.maxrave.simpmusic.expect.shareUrl
import com.maxrave.simpmusic.expect.ui.isTelevision
import com.maxrave.simpmusic.podcast.EpisodeChapter
import com.maxrave.simpmusic.podcast.OpenPodcastDirectory
import com.maxrave.simpmusic.podcast.OpenPodcastEpisode
import com.maxrave.simpmusic.podcast.OpenPodcastShow
import com.maxrave.simpmusic.podcast.SpokenDownloadState
import com.maxrave.simpmusic.podcast.openPodcastPlayer
import com.maxrave.simpmusic.podcast.spokenDownloads
import com.maxrave.simpmusic.ui.icon.Check
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.Delete
import com.maxrave.simpmusic.ui.icon.Download
import com.maxrave.simpmusic.ui.icon.Info
import com.maxrave.simpmusic.ui.icon.MoreVert
import com.maxrave.simpmusic.ui.icon.Pause
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.PlaylistAdd
import com.maxrave.simpmusic.ui.icon.QueueMusic
import com.maxrave.simpmusic.ui.icon.Replay
import com.maxrave.simpmusic.ui.icon.Share
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.typo
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.add_to_queue
import simpmusic.composeapp.generated.resources.download
import simpmusic.composeapp.generated.resources.downloaded
import simpmusic.composeapp.generated.resources.downloading
import simpmusic.composeapp.generated.resources.icon_close
import simpmusic.composeapp.generated.resources.more
import simpmusic.composeapp.generated.resources.play_next
import simpmusic.composeapp.generated.resources.remove_download
import simpmusic.composeapp.generated.resources.share
import simpmusic.composeapp.generated.resources.spoken_about
import simpmusic.composeapp.generated.resources.spoken_chapters
import simpmusic.composeapp.generated.resources.spoken_download_failed
import simpmusic.composeapp.generated.resources.spoken_download_waiting
import simpmusic.composeapp.generated.resources.spoken_hours_minutes
import simpmusic.composeapp.generated.resources.spoken_mark_played
import simpmusic.composeapp.generated.resources.spoken_mark_unplayed
import simpmusic.composeapp.generated.resources.spoken_minutes
import simpmusic.composeapp.generated.resources.spoken_no_notes
import simpmusic.composeapp.generated.resources.spoken_played
import simpmusic.composeapp.generated.resources.spoken_remove_continue
import simpmusic.composeapp.generated.resources.spoken_time_left

@Composable
fun OpenPodcastCover(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
    title: String? = null,
) {
    // No picture at all: a coloured cover with the title, as playlists without artwork have.
    if (url.isNullOrBlank() && !title.isNullOrBlank()) {
        val roomForTitle = size >= 100.dp
        Image(
            painter =
                painterPlaylistThumbnail(
                    title = title,
                    style = if (roomForTitle) typo().titleSmall else typo().bodySmall,
                    sizeDp = size to size,
                    showTitle = roomForTitle,
                ),
            contentDescription = null,
            modifier = modifier.size(size).clip(RoundedCornerShape(corner)),
        )
        return
    }
    AsyncImage(
        model =
            ImageRequest
                .Builder(LocalPlatformContext.current)
                .data(url)
                .crossfade(300)
                .build(),
        placeholder = rememberHolderPainter(),
        error = rememberHolderPainter(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier =
            modifier
                .size(size)
                .clip(RoundedCornerShape(corner)),
    )
}

/** One show in a list: cover, title, author. */
@Composable
fun OpenPodcastShowRow(
    show: OpenPodcastShow,
    rank: Int? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (rank != null) {
            Text(
                text = rank.toString(),
                style = typo().titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.width(28.dp),
            )
        }
        OpenPodcastCover(show.imageUrl, 56.dp, corner = 6.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = show.title,
                style = typo().titleSmall,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (show.author.isNotBlank()) {
                Text(
                    text = show.author,
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** "1 h 5 min" */
@Composable
fun spokenLength(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    return if (hours > 0) {
        stringResource(Res.string.spoken_hours_minutes, hours.toString(), minutes.toString())
    } else {
        stringResource(Res.string.spoken_minutes, minutes.coerceAtLeast(1).toString())
    }
}

/** "12 Mar 2026" where the listener is, the month named in the app's language. kotlinx-datetime has no month names but English. */
internal expect fun episodeDateText(millis: Long): String

/** "12 Mar 2026 · 1 h 5 min" */
@Composable
fun formatEpisodeMeta(
    pubDateMillis: Long?,
    durationSeconds: Long?,
): String {
    val date = pubDateMillis?.let { episodeDateText(it) }
    val duration = durationSeconds?.takeIf { it > 0 }?.let { spokenLength(it) }
    return listOfNotNull(date, duration).joinToString(" · ")
}

/** "1:02:03", as players show a place in a recording. */
internal fun clockTime(ms: Long): String {
    val total = ms / 1000
    val seconds = (total % 60).toString().padStart(2, '0')
    val minutes = (total % 3600) / 60
    return if (total >= 3600) "${total / 3600}:${minutes.toString().padStart(2, '0')}:$seconds" else "$minutes:$seconds"
}

/** How far [audioId] was heard. Moves while it plays, without redrawing the rows that do not. */
@Composable
fun rememberSpokenProgress(audioId: String): SpokenWord.Progress? {
    val flow = remember(audioId) { SpokenWord.progress.map { SpokenWord.find(it, audioId) }.distinctUntilChanged() }
    val progress by flow.collectAsStateWithLifecycle(initialValue = SpokenWord.of(audioId))
    return progress
}

@Composable
fun rememberSpokenDownload(audioId: String): SpokenDownloadState {
    val flow =
        remember(audioId) {
            val key = DirectAudio.progressKeyOf(audioId)
            spokenDownloads().states.map { it[key] ?: SpokenDownloadState.NONE }.distinctUntilChanged()
        }
    val state by flow.collectAsStateWithLifecycle(initialValue = SpokenDownloadState.NONE)
    return state
}

/** The thin line under an episode or part that was begun. */
@Composable
internal fun SpokenProgressLine(
    fraction: Float,
    modifier: Modifier = Modifier,
) {
    LinearProgressIndicator(
        progress = { fraction.coerceIn(0f, 1f) },
        color = MaterialTheme.colorScheme.primary,
        drawStopIndicator = {},
        modifier = modifier.height(3.dp),
    )
}

/**
 * One episode, wherever it is listed: a tap plays it where it was left, the menu queues, downloads,
 * marks and explains it. It reads its own state from the player, so a list only hands it over.
 */
@Composable
fun SpokenEpisodeRow(
    show: OpenPodcastShow,
    episode: OpenPodcastEpisode,
    /** What plays after it: the list it stands in. */
    episodes: List<OpenPodcastEpisode> = listOf(episode),
    /** Null on the show's own page, which has the cover and name above. */
    onOpenShow: (() -> Unit)? = null,
    /** Why it is suggested, in the accent colour. */
    reason: String? = null,
    onRemove: (() -> Unit)? = null,
) {
    val player = remember { openPodcastPlayer() }
    val playing by player.state.collectAsStateWithLifecycle()
    val isCurrent = playing.isEpisode(episode)
    val progress = rememberSpokenProgress(episode.audioId)
    val download = rememberSpokenDownload(episode.audioId)
    val played = progress?.finished == true
    var showAbout by remember { mutableStateOf(false) }
    val play = { if (isCurrent) player.togglePlayPause() else player.play(show, episode, episodes) }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = play)
                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onOpenShow != null) {
            OpenPodcastCover(episode.imageUrl ?: show.imageUrl, 56.dp, modifier = Modifier.clickable(onClick = onOpenShow), corner = 6.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = episode.title,
                style = typo().titleSmall,
                color =
                    when {
                        isCurrent -> MaterialTheme.colorScheme.primary
                        played -> MaterialTheme.colorScheme.onSurfaceVariant
                        else -> MaterialTheme.colorScheme.onBackground
                    },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val left = progress?.takeIf { !it.finished && it.positionMs > 0 && it.durationMs > 0 }?.let { (it.durationMs - it.positionMs) / 1000 }
            val line =
                listOfNotNull(
                    show.title.takeIf { onOpenShow != null },
                    formatEpisodeMeta(episode.pubDateMillis, episode.durationSeconds.takeIf { left == null }),
                    left?.let { stringResource(Res.string.spoken_time_left, spokenLength(it)) },
                    stringResource(Res.string.spoken_played).takeIf { played },
                    downloadText(download),
                ).filter { it.isNotBlank() }
                    // Each part keeps its own direction: a Persian show name used to pull the day out of "3 Jan 2025".
                    .joinToString(" · ") { "\u2068$it\u2069" }
            if (line.isNotEmpty()) {
                Text(
                    text = line,
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (onOpenShow == null) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!reason.isNullOrBlank()) {
                Text(
                    text = reason,
                    style = typo().bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (left != null && progress != null) {
                Spacer(Modifier.height(6.dp))
                SpokenProgressLine(progress.fraction, Modifier.fillMaxWidth(0.5f))
            }
        }
        IconButton(onClick = play) {
            Icon(
                if (isCurrent && playing.isPlaying) SimpIcons.Pause else SimpIcons.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground,
            )
        }
        SpokenEpisodeMenu(show, episode, played, download, onAbout = { showAbout = true }, onRemove = onRemove)
    }
    if (showAbout) EpisodeAbout(show, episode, onDismiss = { showAbout = false })
}

/** Nothing for a finished download beyond the word: the list says what is on the device. */
@Composable
internal fun downloadText(state: SpokenDownloadState): String? =
    when (state) {
        SpokenDownloadState.NONE -> null
        SpokenDownloadState.WAITING -> stringResource(Res.string.spoken_download_waiting)
        SpokenDownloadState.DOWNLOADING -> stringResource(Res.string.downloading)
        SpokenDownloadState.DONE -> stringResource(Res.string.downloaded)
        SpokenDownloadState.FAILED -> stringResource(Res.string.spoken_download_failed)
    }

@Composable
private fun SpokenEpisodeMenu(
    show: OpenPodcastShow,
    episode: OpenPodcastEpisode,
    played: Boolean,
    download: SpokenDownloadState,
    onAbout: () -> Unit,
    onRemove: (() -> Unit)?,
) {
    val player = remember { openPodcastPlayer() }
    var expanded by remember { mutableStateOf(false) }

    @Composable
    fun Action(
        text: String,
        icon: ImageVector,
        onClick: () -> Unit,
    ) = DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = {
            expanded = false
            onClick()
        },
    )

    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(SimpIcons.MoreVert, contentDescription = stringResource(Res.string.more), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Action(stringResource(Res.string.play_next), SimpIcons.PlaylistAdd) { player.playNext(show, episode) }
            Action(stringResource(Res.string.add_to_queue), SimpIcons.QueueMusic) { player.addToQueue(show, episode) }
            if (download == SpokenDownloadState.NONE || download == SpokenDownloadState.FAILED) {
                Action(stringResource(Res.string.download), SimpIcons.Download) { spokenDownloads().download(show, episode) }
            } else {
                Action(stringResource(Res.string.remove_download), SimpIcons.Delete) { spokenDownloads().remove(listOf(episode.audioId)) }
            }
            if (played) {
                Action(stringResource(Res.string.spoken_mark_unplayed), SimpIcons.Replay) { player.markPlayed(episode.audioId, false) }
            } else {
                Action(stringResource(Res.string.spoken_mark_played), SimpIcons.Check) { player.markPlayed(episode.audioId, true) }
            }
            Action(stringResource(Res.string.spoken_about), SimpIcons.Info, onAbout)
            // There is nothing to share to on a TV.
            if (!isTelevision()) {
                Action(stringResource(Res.string.share), SimpIcons.Share) { shareUrl(episode.title, episode.link ?: episode.audioUrl) }
            }
            if (onRemove != null) Action(stringResource(Res.string.spoken_remove_continue), SimpIcons.Close, onRemove)
        }
    }
}

/** An episode's notes and chapters. A chapter plays the episode from there. */
@Composable
private fun EpisodeAbout(
    show: OpenPodcastShow,
    episode: OpenPodcastEpisode,
    onDismiss: () -> Unit,
) {
    val player = remember { openPodcastPlayer() }
    // Rows kept from earlier carry no notes; the show's stored feed has them.
    val full by produceState(episode, episode.id) {
        if (episode.description != null) return@produceState
        value =
            runCatching { OpenPodcastDirectory.feed(show.feedUrl, show, maxAgeMs = Long.MAX_VALUE) }
                .getOrNull()
                ?.episodes
                ?.firstOrNull { it.id == episode.id }
                ?: episode
    }
    val chapters by produceState(emptyList<EpisodeChapter>(), full) {
        value = runCatching { OpenPodcastDirectory.chapters(full) }.getOrDefault(emptyList())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.icon_close)) } },
        title = { Text(episode.title, style = typo().titleMedium, color = MaterialTheme.colorScheme.onSurface) },
        text = {
            LazyColumn {
                if (chapters.isNotEmpty()) {
                    item {
                        Text(
                            stringResource(Res.string.spoken_chapters),
                            style = typo().titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    items(chapters) { chapter ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    player.playFrom(show, episode, chapter.startMs)
                                    onDismiss()
                                }.padding(vertical = 8.dp),
                        ) {
                            Text(
                                clockTime(chapter.startMs),
                                style = typo().bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(64.dp),
                            )
                            Text(chapter.title, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    item { Spacer(Modifier.height(12.dp)) }
                }
                val paragraphs =
                    full.description
                        .orEmpty()
                        .split("\n\n")
                        .filter { it.isNotBlank() }
                if (paragraphs.isEmpty()) {
                    item { Text(stringResource(Res.string.spoken_no_notes), style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(paragraphs) { paragraph ->
                    // Focusable: a remote scrolls only by moving the focus.
                    Text(
                        paragraph.trim(),
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 10.dp).focusable(isTelevision()),
                    )
                }
            }
        },
    )
}
