package com.maxrave.simpmusic.ui.component

import com.maxrave.simpmusic.expect.ui.isTelevision
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.kmpalette.rememberPaletteState
import com.maxrave.domain.data.entities.DownloadState
import com.maxrave.simpmusic.expect.ui.toImageBitmap
import com.maxrave.simpmusic.extension.barBlurStyle
import com.maxrave.simpmusic.extension.getScreenSizeInfo
import com.maxrave.simpmusic.extension.rememberPaletteColor
import com.maxrave.simpmusic.ui.icon.ArrowBackIosNew
import com.maxrave.simpmusic.ui.icon.DownloadForOffline
import com.maxrave.simpmusic.ui.icon.MoreVert
import com.maxrave.simpmusic.ui.icon.Pause
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.Shuffle
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.seed
import com.maxrave.simpmusic.ui.theme.typo
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.icon_download
import simpmusic.composeapp.generated.resources.icon_more
import simpmusic.composeapp.generated.resources.icon_pause
import simpmusic.composeapp.generated.resources.icon_play
import simpmusic.composeapp.generated.resources.icon_shuffle
import simpmusic.composeapp.generated.resources.liked_songs_count
import simpmusic.composeapp.generated.resources.spoken_hours_minutes
import simpmusic.composeapp.generated.resources.spoken_minutes

/*
 * One look for every page that is a list of songs: YouTube playlists, the listener's own, albums,
 * Liked songs and the app's other lists, and the ready-made Spotify ones. Cover, name, who made it,
 * how long it is, then one row: save, download and more on the left, shuffle and Play on the right.
 */

private val HeaderSide = 16.dp

/** The colour a page takes from its cover. [fallback] until one is loaded, or when there is none. */
@Composable
fun rememberCoverColor(
    cover: ImageBitmap?,
    fallback: Color = Color(0xFF3A3A3A),
): Color {
    val palette = rememberPaletteState()
    LaunchedEffect(cover) { cover?.let { palette.generate(it) } }
    return rememberPaletteColor(palette.palette, fallback)
}

/** "34 songs • 2 h 10 min"; the time is left out when it is not known. */
@Composable
fun songListLength(
    songs: Int,
    seconds: Long = 0,
): String {
    val count = pluralStringResource(Res.plurals.liked_songs_count, songs, songs)
    val minutes = seconds / 60
    return when {
        minutes <= 0 -> count
        minutes < 60 -> count + " • " + stringResource(Res.string.spoken_minutes, minutes.toString())
        else -> count + " • " + stringResource(Res.string.spoken_hours_minutes, (minutes / 60).toString(), (minutes % 60).toString())
    }
}

@Composable
fun PlaylistCover(
    url: String?,
    placeholder: Painter,
    modifier: Modifier = Modifier,
    onLoaded: (ImageBitmap) -> Unit = {},
) {
    AsyncImage(
        model =
            ImageRequest
                .Builder(LocalPlatformContext.current)
                .data(url)
                .diskCachePolicy(CachePolicy.ENABLED)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCacheKey(url)
                .memoryCacheKey(url)
                .crossfade(300)
                .build(),
        placeholder = placeholder,
        error = placeholder,
        fallback = placeholder,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { onLoaded(it.result.image.toImageBitmap()) },
        modifier = modifier,
    )
}

/** The cover made from a playlist's own songs: one picture, or four in a square. */
@Composable
fun PlaylistSongsCover(
    pictures: List<String>,
    placeholder: Painter,
    modifier: Modifier = Modifier,
    onLoaded: (ImageBitmap) -> Unit = {},
) {
    if (pictures.size < 4) {
        PlaylistCover(pictures.firstOrNull(), placeholder, modifier, onLoaded)
        return
    }
    Column(modifier) {
        pictures.take(4).chunked(2).forEachIndexed { row, pair ->
            Row(Modifier.weight(1f).fillMaxWidth()) {
                pair.forEachIndexed { column, url ->
                    // The page takes its colour from the first picture.
                    PlaylistCover(url, placeholder, Modifier.weight(1f).fillMaxHeight()) { if (row == 0 && column == 0) onLoaded(it) }
                }
            }
        }
    }
}

/** The cover of a list the app keeps itself, such as Liked songs. */
@Composable
fun PlaylistIconCover(
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.background(Brush.linearGradient(listOf(color, lerp(color, Color.White, 0.45f)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize(0.4f))
    }
}

/**
 * The top of the page.
 *
 * @param onPlay null for a list that cannot be played, such as followed artists.
 * @param corner buttons at the top right, across from Back.
 * @param actions the buttons on the left of the Play row.
 */
@Composable
fun PlaylistHeader(
    title: String,
    color: Color,
    cover: @Composable (Modifier) -> Unit,
    onBack: () -> Unit,
    isPlaying: Boolean,
    onPlay: (() -> Unit)?,
    onShuffle: (() -> Unit)?,
    modifier: Modifier = Modifier,
    owner: String? = null,
    onOwnerClick: (() -> Unit)? = null,
    details: String? = null,
    description: String? = null,
    corner: @Composable RowScope.() -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    val screen = getScreenSizeInfo()
    val portrait = screen.wDP < screen.hDP
    val page = MaterialTheme.colorScheme.background
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(color, lerp(color, page, 0.55f), page)))
            .windowInsetsPadding(WindowInsets.statusBars),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            // The remote has a Back key of its own; with no button here a TV lands on Play.
            if (!isTelevision()) RippleIconButton(SimpIcons.ArrowBackIosNew, onClick = onBack)
            Spacer(Modifier.weight(1f))
            corner()
        }
        if (portrait) {
            val side = (screen.wDP * 0.62f).coerceAtMost(screen.hDP * 0.36f).dp
            cover(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(side)
                    .shadow(24.dp, RoundedCornerShape(4.dp))
                    .clip(RoundedCornerShape(4.dp)),
            )
            Spacer(Modifier.height(20.dp))
            HeaderWords(title, owner, onOwnerClick, details, description, large = false, Modifier.padding(horizontal = HeaderSide))
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                cover(
                    Modifier
                        .size((screen.hDP * 0.36f).coerceIn(150f, 232f).dp)
                        .shadow(24.dp, RoundedCornerShape(4.dp))
                        .clip(RoundedCornerShape(4.dp)),
                )
                HeaderWords(title, owner, onOwnerClick, details, description, large = true, Modifier.weight(1f))
            }
        }
        Row(
            // The icons carry 12dp of their own room, so the first one lines up with the words above it.
            Modifier
                .fillMaxWidth()
                .padding(start = if (portrait) 4.dp else 24.dp, end = HeaderSide, top = 8.dp, bottom = 8.dp)
                .height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (portrait) {
                actions()
                Spacer(Modifier.weight(1f))
                if (onShuffle != null) ShuffleButton(onShuffle)
                Spacer(Modifier.size(8.dp))
                if (onPlay != null) PlayButton(isPlaying, onPlay)
            } else {
                // Beside a wide window's edge Play would be far from everything else, so it leads.
                if (onPlay != null) PlayButton(isPlaying, onPlay)
                Spacer(Modifier.size(12.dp))
                if (onShuffle != null) ShuffleButton(onShuffle)
                actions()
            }
        }
    }
}

@Composable
private fun HeaderWords(
    title: String,
    owner: String?,
    onOwnerClick: (() -> Unit)?,
    details: String?,
    description: String?,
    large: Boolean,
    modifier: Modifier,
) {
    val uriHandler = LocalUriHandler.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = typo().titleLarge.copy(fontSize = if (large) 34.sp else 24.sp, lineHeight = if (large) 40.sp else 30.sp),
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 3, // Bilingual names, English and Persian, need the third.
            overflow = TextOverflow.Ellipsis,
        )
        if (!description.isNullOrBlank()) {
            DescriptionView(
                text = description,
                limitLine = 2,
                color = Color.White.copy(alpha = 0.7f),
                showMoreOnlyWhenOverflowing = true,
                onTimeClicked = {},
                onURLClicked = { uriHandler.openUri(it) },
            )
        }
        if (!owner.isNullOrBlank()) {
            Text(
                text = owner,
                style = typo().titleSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (onOwnerClick != null) Modifier.clip(RoundedCornerShape(4.dp)).clickable(onClick = onOwnerClick) else Modifier,
            )
        }
        if (!details.isNullOrBlank()) {
            Text(text = details, style = typo().bodySmall, color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PlayButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(seed).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (isPlaying) SimpIcons.Pause else SimpIcons.PlayArrow,
            contentDescription = stringResource(if (isPlaying) Res.string.icon_pause else Res.string.icon_play),
            tint = Color.Black,
            modifier = Modifier.size(32.dp),
        )
    }
}

@Composable
private fun ShuffleButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(SimpIcons.Shuffle, contentDescription = stringResource(Res.string.icon_shuffle), tint = Color.White, modifier = Modifier.size(26.dp))
    }
}

/** Downloads the whole list, shows it at work, and once done offers to take the files off again. */
@Composable
fun DownloadListButton(
    state: Int,
    onDownload: () -> Unit,
    onBusy: () -> Unit,
    onRemove: () -> Unit,
) {
    // A TV has little storage and is always online: nothing to start there, only to take away.
    if (isTelevision() && state == DownloadState.STATE_NOT_DOWNLOADED) return
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Crossfade(state) {
            when (it) {
                DownloadState.STATE_DOWNLOADED -> RemoveDownloadsButton(onRemove)
                DownloadState.STATE_DOWNLOADING ->
                    IconButton(onClick = onBusy) { DownloadingIndicator(Modifier.size(26.dp)) }
                else ->
                    IconButton(onClick = onDownload) {
                        Icon(
                            SimpIcons.DownloadForOffline,
                            contentDescription = stringResource(Res.string.icon_download),
                            tint = Color.White.copy(alpha = 0.8f),
                            modifier = Modifier.size(26.dp),
                        )
                    }
            }
        }
    }
}

@Composable
fun MoreListButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            SimpIcons.MoreVert,
            contentDescription = stringResource(Res.string.icon_more),
            tint = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.size(26.dp),
        )
    }
}

/** The bar that takes over once the header has scrolled away: Back, the name, and the page's buttons. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistTopBar(
    visible: Boolean,
    title: String,
    color: Color,
    hazeState: HazeState,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    AnimatedVisibility(visible, enter = fadeIn() + slideInVertically(), exit = fadeOut() + slideOutVertically()) {
        TopAppBar(
            windowInsets = TopAppBarDefaults.windowInsets.exclude(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Start)),
            title = {
                Text(title, style = typo().titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            navigationIcon = { if (!isTelevision()) RippleIconButton(SimpIcons.ArrowBackIosNew, onClick = onBack) },
            actions = actions,
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            modifier = Modifier.hazeBlur(HazeInput.Sources(hazeState), barBlurStyle(color, 0.55f)),
        )
    }
}
