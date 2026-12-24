package com.maxrave.simpmusic.ui.screen.library

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.maxrave.simpmusic.library.LibraryEntry
import com.maxrave.simpmusic.library.LibraryKind
import com.maxrave.simpmusic.library.LibrarySpecial
import com.maxrave.simpmusic.ui.component.PlaylistSongsCover
import com.maxrave.simpmusic.ui.component.PlainSheet
import com.maxrave.simpmusic.ui.component.SheetRow
import com.maxrave.simpmusic.ui.component.playlistTitleGradient
import com.maxrave.simpmusic.ui.component.rememberHolderPainter
import com.maxrave.simpmusic.ui.icon.AddCircleOutline
import com.maxrave.simpmusic.ui.icon.Album
import com.maxrave.simpmusic.ui.icon.DownloadForOffline
import com.maxrave.simpmusic.ui.icon.Favorite
import com.maxrave.simpmusic.ui.icon.Headphones
import com.maxrave.simpmusic.ui.icon.MoreVert
import com.maxrave.simpmusic.ui.icon.PeopleAlt
import com.maxrave.simpmusic.ui.icon.Person
import com.maxrave.simpmusic.ui.icon.PushPin
import com.maxrave.simpmusic.ui.icon.QueueMusic
import com.maxrave.simpmusic.ui.icon.Replay
import com.maxrave.simpmusic.ui.icon.Sensors
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.TrendingUp
import com.maxrave.simpmusic.ui.icon.VisibilityOff
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.album
import simpmusic.composeapp.generated.resources.artist
import simpmusic.composeapp.generated.resources.downloaded
import simpmusic.composeapp.generated.resources.library_artist_count
import simpmusic.composeapp.generated.resources.library_audiobook
import simpmusic.composeapp.generated.resources.library_favorite_empty_hint
import simpmusic.composeapp.generated.resources.library_hide
import simpmusic.composeapp.generated.resources.ready_made_save
import simpmusic.composeapp.generated.resources.library_more_for
import simpmusic.composeapp.generated.resources.library_pin
import simpmusic.composeapp.generated.resources.library_pinned
import simpmusic.composeapp.generated.resources.library_unpin
import simpmusic.composeapp.generated.resources.liked_songs_count
import simpmusic.composeapp.generated.resources.playlist
import simpmusic.composeapp.generated.resources.podcast

/** One line of Your library. The menu opens on a long press, and on its own button when [showMore]. */
@Composable
internal fun LibraryRow(
    entry: LibraryEntry,
    pinned: Boolean,
    showMore: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier =
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .combinedClickable(onClick = onClick, onLongClick = onMenu)
                    .heightIn(min = 72.dp)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LibraryArtwork(entry, Modifier.size(56.dp))
            LibraryWords(entry, pinned, Modifier.weight(1f))
        }
        if (showMore) MoreButton(entry, onMenu)
    }
}

/** One tile of Your library in the grid; the same words under a larger picture. */
@Composable
internal fun LibraryTile(
    entry: LibraryEntry,
    pinned: Boolean,
    showMore: Boolean,
    onClick: () -> Unit,
    onMenu: () -> Unit,
) {
    Column {
        Column(
            modifier =
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .combinedClickable(onClick = onClick, onLongClick = onMenu)
                    .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryArtwork(entry, Modifier.fillMaxWidth().aspectRatio(1f))
            LibraryWords(entry, pinned, Modifier.fillMaxWidth())
        }
        if (showMore) MoreButton(entry, onMenu)
    }
}

@Composable
private fun MoreButton(
    entry: LibraryEntry,
    onMenu: () -> Unit,
) {
    IconButton(onClick = onMenu) {
        Icon(
            SimpIcons.MoreVert,
            contentDescription = stringResource(Res.string.library_more_for, entry.title),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LibraryWords(
    entry: LibraryEntry,
    pinned: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = entry.title,
            style = typo().titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (pinned) {
                Icon(
                    SimpIcons.PushPin,
                    contentDescription = stringResource(Res.string.library_pinned),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
            }
            if (entry.downloaded) {
                Icon(
                    SimpIcons.DownloadForOffline,
                    contentDescription = stringResource(Res.string.downloaded),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = entry.subtitle(),
                style = typo().bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** "Playlist • 34 songs", "Album • Googoosh", "Artist". */
@Composable
private fun LibraryEntry.subtitle(): String {
    val count = count
    if (special == LibrarySpecial.LIKED && count == 0) return stringResource(Res.string.library_favorite_empty_hint)
    if (special == LibrarySpecial.FOLLOWED && count != null) return pluralStringResource(Res.plurals.library_artist_count, count, count)
    val what =
        when (kind) {
            LibraryKind.PLAYLIST -> stringResource(Res.string.playlist)
            LibraryKind.ALBUM -> stringResource(Res.string.album)
            LibraryKind.ARTIST -> return stringResource(Res.string.artist)
            LibraryKind.PODCAST -> stringResource(Res.string.podcast)
            LibraryKind.AUDIOBOOK -> stringResource(Res.string.library_audiobook)
        }
    val more = creator.ifBlank { count?.let { pluralStringResource(Res.plurals.liked_songs_count, it, it) }.orEmpty() }
    return if (more.isBlank()) what else "$what • $more"
}

/** The picture of an entry: its cover, a round photo for an artist, an icon for the app's own lists. */
@Composable
private fun LibraryArtwork(
    entry: LibraryEntry,
    modifier: Modifier = Modifier,
) {
    val shape = if (entry.kind == LibraryKind.ARTIST && entry.special == null) CircleShape else RoundedCornerShape(8.dp)
    val colors = MaterialTheme.colorScheme
    when {
        entry.special != null ->
            IconPicture(
                icon =
                    when (entry.special) {
                        LibrarySpecial.LIKED -> SimpIcons.Favorite
                        LibrarySpecial.DOWNLOADED -> SimpIcons.DownloadForOffline
                        LibrarySpecial.MOST_PLAYED -> SimpIcons.TrendingUp
                        LibrarySpecial.REPLAY_MIX -> SimpIcons.Replay
                        LibrarySpecial.FOLLOWED -> SimpIcons.PeopleAlt
                    },
                // Liked songs is the one to find at a glance.
                modifier =
                    modifier
                        .clip(shape)
                        .background(if (entry.special == LibrarySpecial.LIKED) colors.primaryContainer else colors.surfaceContainerHighest),
                tint = if (entry.special == LibrarySpecial.LIKED) colors.onPrimaryContainer else colors.onSurface,
            )
        entry.image.isNullOrBlank() && entry.songImages.isNotEmpty() ->
            PlaylistSongsCover(entry.songImages, rememberHolderPainter(), modifier.clip(shape))
        entry.image.isNullOrBlank() ->
            IconPicture(
                icon =
                    when (entry.kind) {
                        LibraryKind.PLAYLIST -> SimpIcons.QueueMusic
                        LibraryKind.ALBUM -> SimpIcons.Album
                        LibraryKind.ARTIST -> SimpIcons.Person
                        LibraryKind.PODCAST -> SimpIcons.Sensors
                        LibraryKind.AUDIOBOOK -> SimpIcons.Headphones
                    },
                // A playlist without a cover has its own two colours, the ones its page is tinted with.
                modifier =
                    if (entry.kind == LibraryKind.PLAYLIST) {
                        modifier.clip(shape).background(Brush.linearGradient(playlistTitleGradient(entry.title)))
                    } else {
                        modifier.clip(shape).background(colors.surfaceContainerHighest)
                    },
                tint = colors.onSurface,
            )
        else ->
            AsyncImage(
                model =
                    ImageRequest
                        .Builder(LocalPlatformContext.current)
                        .data(entry.image)
                        .crossfade(true)
                        .build(),
                placeholder = rememberHolderPainter(),
                error = rememberHolderPainter(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = modifier.clip(shape),
            )
    }
}

@Composable
private fun IconPicture(
    icon: ImageVector,
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.fillMaxSize(0.45f))
    }
}

/** What can be done with an entry: pin it, or, for a playlist picked for the listener, save it or say no to it. */
@Composable
internal fun LibraryEntrySheet(
    entry: LibraryEntry,
    pinned: Boolean,
    onPin: (() -> Unit)?,
    onSave: (() -> Unit)?,
    onHide: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    PlainSheet(entry.title, onDismiss) {
        if (onPin != null) {
            SheetRow(
                text = stringResource(if (pinned) Res.string.library_unpin else Res.string.library_pin),
                icon = SimpIcons.PushPin,
                onClick = {
                    onPin()
                    onDismiss()
                },
            )
        }
        if (onSave != null) {
            SheetRow(
                text = stringResource(Res.string.ready_made_save),
                icon = SimpIcons.AddCircleOutline,
                onClick = {
                    onDismiss()
                    onSave()
                },
            )
        }
        if (onHide != null) {
            SheetRow(
                text = stringResource(Res.string.library_hide),
                icon = SimpIcons.VisibilityOff,
                onClick = {
                    onHide()
                    onDismiss()
                },
            )
        }
    }
}
