package com.maxrave.simpmusic.ui.screen.player

import com.maxrave.simpmusic.ui.icon.MoreVert
import com.maxrave.simpmusic.ui.icon.Fullscreen
import com.maxrave.simpmusic.ui.icon.QueueMusic
import com.maxrave.simpmusic.ui.icon.PlaylistAdd
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.TimeZone
import kotlin.time.Instant
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import org.koin.compose.viewmodel.koinViewModel
import com.maxrave.simpmusic.viewModel.NowPlayingBottomSheetUIEvent
import com.maxrave.simpmusic.viewModel.NowPlayingBottomSheetViewModel
import com.maxrave.simpmusic.ui.navigation.destination.player.FullscreenDestination
import com.maxrave.simpmusic.ui.component.AddToPlaylistModalBottomSheet
import com.maxrave.simpmusic.ui.component.NowPlayingBottomSheet
import com.maxrave.simpmusic.ui.component.QueueBottomSheet
import com.maxrave.simpmusic.ui.component.spokenName
import com.maxrave.simpmusic.ui.component.TvIdle
import com.maxrave.simpmusic.ui.component.tvTake
import com.maxrave.simpmusic.ui.component.SpokenSkipButton
import com.maxrave.simpmusic.ui.component.isSpokenPlaying
import androidx.navigation.NavController
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.maxrave.domain.mediaservice.handler.RepeatState
import com.maxrave.simpmusic.extension.KeepScreenOn
import com.maxrave.simpmusic.extension.formatDuration
import com.maxrave.simpmusic.recommendation.engine.RecommendationEngine
import com.maxrave.simpmusic.expect.ui.PlatformBackHandler
import com.maxrave.simpmusic.ui.component.LyricsView
import com.maxrave.simpmusic.ui.component.rememberHolderPainter
import com.maxrave.simpmusic.ui.icon.Favorite
import com.maxrave.simpmusic.ui.icon.FavoriteBorder
import com.maxrave.simpmusic.ui.icon.Pause
import com.maxrave.simpmusic.ui.icon.PlayArrow
import com.maxrave.simpmusic.ui.icon.Repeat
import com.maxrave.simpmusic.ui.icon.RepeatOne
import com.maxrave.simpmusic.ui.icon.Shuffle
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.SkipNext
import com.maxrave.simpmusic.ui.icon.SkipPrevious
import com.maxrave.simpmusic.ui.component.DislikeDialog
import com.maxrave.simpmusic.ui.icon.ThumbDown
import com.maxrave.simpmusic.ui.theme.ForceDarkContent
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.maxrave.simpmusic.viewModel.UIEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.hide_artist
import simpmusic.composeapp.generated.resources.hide_song

/*
 * Now Playing on a TV.
 *
 * The phone's player is a tall page of small controls, and the tablet's is a narrow side panel; on
 * a 960x540dp TV screen the panel's transport buttons fell off the bottom and nothing showed which
 * one the remote was on. This is a screen of its own, laid out for a remote:
 *
 * - Left: the cover, the title, the seek bar, one row of transport buttons, one row of opinions
 *   (like, don't recommend). Every control is a large round button, and the one the remote is on
 *   is filled with the theme's accent, so there is never a question of where the focus is.
 * - Right: the lyrics, always, at reading size.
 * - It opens with the focus on Play/Pause. Left and Right on the seek bar move through the song.
 * - Left alone while music plays, the controls slide away and the cover and lyrics take the
 *   screen (an "ambient" view, the app's own screensaver); any key brings the controls back. The
 *   screen is kept on while it shows, so the system screensaver does not cover it.
 *
 * It is a Dialog, a window of its own: the remote cannot wander onto the page behind it, and Back
 * closes it.
 */

/** With no key pressed for this long while playing, the controls slide away. */
private const val AMBIENT_AFTER_MS = 20_000L

@Composable
fun TvNowPlaying(
    sharedViewModel: SharedViewModel,
    navController: NavController,
    onDismiss: () -> Unit,
) {
    val data by sharedViewModel.nowPlayingScreenData.collectAsStateWithLifecycle()
    val control by sharedViewModel.controllerState.collectAsStateWithLifecycle()
    val timeline by sharedViewModel.timeline.collectAsStateWithLifecycle()
    val nowPlaying by sharedViewModel.nowPlayingState.collectAsStateWithLifecycle()
    val engine: RecommendationEngine = koinInject()
    val scope = rememberCoroutineScope()
    val accent = MaterialTheme.colorScheme.primary
    val playFocus = remember { FocusRequester() }
    // The whole view, for when it holds no button. A key reaches the handler below only through
    // something focused; the ambient view removes every button, and Back then did nothing at all
    // while only an arrow key brought the controls back, with none of them selected (2026-11-23).
    val viewFocus = remember { FocusRequester() }
    var lastKeyAt by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var ambient by remember { mutableStateOf(false) }
    var hideMenu by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var showPlaylists by remember { mutableStateOf(false) }
    // A sheet or a dialog over the player has the remote to itself.
    val covered = hideMenu || showQueue || showMore || showPlaylists
    val spoken = isSpokenPlaying()

    // The remote is always somewhere: on the view itself while it is ambient, on Play again once
    // the controls are back (they take a moment to return, hence the second try).
    LaunchedEffect(ambient) {
        if (ambient) {
            // The buttons fade out first and take focus with them when they go, so asking once,
            // while they are still there, left nothing focused. Ask again until they are gone.
            repeat(6) {
                runCatching { viewFocus.requestFocus() }
                delay(200)
            }
        } else {
            // Only until the first key: asked again after it, Play pulled the remote back from
            // wherever the person had just moved it.
            val woke = System.currentTimeMillis()
            repeat(3) {
                delay(120)
                if (lastKeyAt > woke) return@LaunchedEffect
                if (playFocus.tvTake()) return@LaunchedEffect
            }
        }
    }

    // The screen saver stays while the music goes on, and leaves when it stops: paused, the TV's own takes over.
    LaunchedEffect(control.isPlaying, covered) {
        if (!control.isPlaying) ambient = false
        while (true) {
            delay(2_000)
            val idle = System.currentTimeMillis() - lastKeyAt
            if (control.isPlaying && idle >= AMBIENT_AFTER_MS && !covered) ambient = true
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        // Back is handled below, on release. Left to the dialog it closed on the press, and the
        // release then reached the screen behind and closed the app as well.
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, dismissOnBackPress = false),
    ) {
        ForceDarkContent {
            if (control.isPlaying) KeepScreenOn()
            // Back, as the system reports it to this window. On the Google TV Streamer (Android 14)
            // it does not arrive as a key at all, so the key handler below never saw it and Back
            // did nothing here (seen 2026-11-24); that handler stays for a keyboard's Escape.
            PlatformBackHandler(enabled = !covered, onBack = onDismiss)
            Row(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0B0B0B))
                    .onPreviewKeyEvent { event ->
                        // The page behind counts idle time too; without this it reopened the player
                        // seconds after Back.
                        TvIdle.stamp(event)
                        if (event.key == Key.Back || event.key == Key.Escape) {
                            if (event.type == KeyEventType.KeyUp && !covered) onDismiss()
                            return@onPreviewKeyEvent true
                        }
                        if (event.type == KeyEventType.KeyDown) {
                            lastKeyAt = System.currentTimeMillis()
                            if (ambient) {
                                // The first key only wakes the controls; it does not also press one. The
                                // media keys say what they want, so they go on to the player.
                                ambient = false
                                return@onPreviewKeyEvent event.key !in MEDIA_KEYS
                            }
                        }
                        false
                    }.focusRequester(viewFocus)
                    .focusable()
                    .padding(horizontal = 48.dp, vertical = 27.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The cover stays in both views; in the ambient one it is all the left side holds.
                Column(
                    Modifier.fillMaxHeight().width(if (ambient) 340.dp else 400.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = if (ambient) Alignment.CenterHorizontally else Alignment.Start,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(
                            model =
                                ImageRequest
                                    .Builder(LocalPlatformContext.current)
                                    .data(data.thumbnailURL)
                                    .diskCachePolicy(CachePolicy.ENABLED)
                                    .diskCacheKey(data.thumbnailURL)
                                    .crossfade(300)
                                    .build(),
                            placeholder = rememberHolderPainter(),
                            error = rememberHolderPainter(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(if (ambient) 300.dp else 132.dp).clip(RoundedCornerShape(8.dp)),
                        )
                        if (!ambient) {
                            Spacer(Modifier.width(20.dp))
                            TrackNames(data.nowPlayingTitle, data.artistName, TextAlign.Start)
                        }
                    }
                    if (ambient) {
                        Spacer(Modifier.height(20.dp))
                        TrackNames(data.nowPlayingTitle, data.artistName, TextAlign.Center)
                    }
                    AnimatedVisibility(!ambient, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                        Column {
                            Spacer(Modifier.height(24.dp))
                            SeekBar(
                                current = timeline.current,
                                total = timeline.total,
                                accent = accent,
                                onSeek = { ms -> sharedViewModel.onUIEvent(UIEvent.UpdateProgress(ms * 100f / timeline.total)) },
                            )
                            Spacer(Modifier.height(20.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                if (spoken) {
                                    SkipButton(forward = false, accent) { sharedViewModel.onUIEvent(UIEvent.Backward) }
                                } else {
                                    PlayerButton(SimpIcons.Shuffle, accent, active = control.isShuffle) { sharedViewModel.onUIEvent(UIEvent.Shuffle) }
                                }
                                PlayerButton(SimpIcons.SkipPrevious, accent) { sharedViewModel.onUIEvent(UIEvent.Previous) }
                                PlayerButton(
                                    if (control.isPlaying) SimpIcons.Pause else SimpIcons.PlayArrow,
                                    accent,
                                    size = 68.dp,
                                    primary = true,
                                    modifier = Modifier.focusRequester(playFocus),
                                ) { sharedViewModel.onUIEvent(UIEvent.PlayPause) }
                                PlayerButton(SimpIcons.SkipNext, accent) { sharedViewModel.onUIEvent(UIEvent.Next) }
                                if (spoken) {
                                    SkipButton(forward = true, accent) { sharedViewModel.onUIEvent(UIEvent.Forward) }
                                } else {
                                    PlayerButton(
                                        if (control.repeatState == RepeatState.One) SimpIcons.RepeatOne else SimpIcons.Repeat,
                                        accent,
                                        active = control.repeatState != RepeatState.None,
                                    ) { sharedViewModel.onUIEvent(UIEvent.Repeat) }
                                }
                            }
                            Spacer(Modifier.height(14.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                // An episode is not a song to like, hide or put in a playlist.
                                if (!spoken) {
                                    PlayerButton(
                                        if (control.isLiked) SimpIcons.Favorite else SimpIcons.FavoriteBorder,
                                        accent,
                                        active = control.isLiked,
                                    ) { sharedViewModel.onUIEvent(UIEvent.ToggleLike) }
                                    PlayerButton(SimpIcons.PlaylistAdd, accent) { showPlaylists = true }
                                }
                                PlayerButton(SimpIcons.QueueMusic, accent) { showQueue = true }
                                if (data.isVideo) {
                                    PlayerButton(SimpIcons.Fullscreen, accent) {
                                        onDismiss()
                                        navController.navigate(FullscreenDestination)
                                    }
                                }
                                if (!spoken) PlayerButton(SimpIcons.ThumbDown, accent) { hideMenu = true }
                                // Artist, album, sleep timer, speed and the rest.
                                PlayerButton(SimpIcons.MoreVert, accent) { showMore = true }
                            }
                        }
                    }
                }
                Spacer(Modifier.width(40.dp))
                Box(Modifier.fillMaxHeight().weight(1f), contentAlignment = Alignment.Center) {
                    val lyrics = data.lyricsData
                    if (lyrics != null) {
                        LyricsView(
                            lyricsData = lyrics,
                            timeLine = sharedViewModel.timeline,
                            onLineClick = { sharedViewModel.onUIEvent(UIEvent.UpdateProgress(it)) },
                            modifier = Modifier.fillMaxSize(),
                            backgroundColor = Color(0xFF0B0B0B),
                        )
                    } else {
                        // Nothing to read: the cover takes the half the lyrics would have had. In the
                        // ambient view it is already on the left, so what plays next stands here.
                        if (!ambient) {
                            AsyncImage(
                                model = data.thumbnailURL,
                                placeholder = rememberHolderPainter(),
                                error = rememberHolderPainter(),
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(320.dp).clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            AmbientClock()
                        }
                    }
                }
            }

            if (showQueue) {
                QueueBottomSheet(onDismiss = { showQueue = false }, navController = navController, onNavigateToOtherScreen = onDismiss)
            }
            if (showMore) {
                NowPlayingBottomSheet(
                    song = nowPlaying?.songEntity,
                    setSleepTimerEnable = true,
                    onDismiss = { showMore = false },
                    navController = navController,
                    onNavigateToOtherScreen = onDismiss,
                )
            }
            if (showPlaylists) AddPlayingToPlaylist(onDismiss = { showPlaylists = false })
            if (hideMenu) DislikeDialog(onDismiss = { hideMenu = false }, sharedViewModel = sharedViewModel, engine = engine)
        }
    }
}

@Composable
private fun TrackNames(
    title: String,
    artist: String,
    align: TextAlign,
) {
    Column(horizontalAlignment = if (align == TextAlign.Center) Alignment.CenterHorizontally else Alignment.Start) {
        Text(
            text = title,
            style = typo().titleLarge.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold),
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = align,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = artist,
            style = typo().bodyLarge,
            color = Color.White.copy(alpha = 0.7f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = align,
        )
    }
}

/**
 * A round player button. Its own look says where the remote is: focused, it is filled with the
 * accent and its icon turns dark, far easier to find from a sofa than an outline. [active] (shuffle
 * on, liked) tints the icon in the accent while it is not focused.
 */
@Composable
private fun PlayerButton(
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    active: Boolean = false,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(
                when {
                    focused -> accent
                    primary -> Color.White
                    else -> Color.White.copy(alpha = 0.08f)
                },
            ).onFocusChanged { focused = it.isFocused }
            // No indication of its own: the fill above is the indication.
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = icon.spokenName(),
            tint =
                when {
                    focused || primary -> Color.Black
                    active -> accent
                    else -> Color.White
                },
            modifier = Modifier.size(size * 0.5f),
        )
    }
}

/** Skips a few seconds back or forward in an episode or a book, in place of shuffle and repeat. */
@Composable
private fun SkipButton(
    forward: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    SpokenSkipButton(
        forward = forward,
        onClick = onClick,
        tint = if (focused) Color.Black else Color.White,
        size = 28.dp,
        modifier =
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(if (focused) accent else Color.White.copy(alpha = 0.08f))
                .onFocusChanged { focused = it.isFocused },
    )
}

/** The time, moving a little every minute so nothing stays burnt into the screen. */
@Composable
private fun AmbientClock() {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000)
            now = System.currentTimeMillis()
        }
    }
    val time = remember(now) { Instant.fromEpochMilliseconds(now).toLocalDateTime(TimeZone.currentSystemDefault()).time }
    val step = (now / 60_000 % 5).toInt() - 2
    Text(
        text = "${time.hour}:${time.minute.toString().padStart(2, '0')}",
        style = typo().titleLarge.copy(fontSize = 64.sp, lineHeight = 72.sp),
        color = Color.White.copy(alpha = 0.45f),
        modifier = Modifier.offset(x = (step * 12).dp, y = (step * 20).dp),
    )
}

@Composable
private fun AddPlayingToPlaylist(onDismiss: () -> Unit) {
    val viewModel: NowPlayingBottomSheetViewModel = koinViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        viewModel.resetPlaylists()
        viewModel.setSongEntity(null) // The song that is playing.
    }
    AddToPlaylistModalBottomSheet(
        isBottomSheetVisible = true,
        listLocalPlaylist = uiState.listLocalPlaylist,
        listYouTubePlaylist = uiState.listYouTubePlaylist,
        videoId = uiState.songUIState.videoId,
        onClick = {
            viewModel.onUIEvent(NowPlayingBottomSheetUIEvent.AddToPlaylist(it.id))
            onDismiss()
        },
        onYTPlaylistClick = {
            viewModel.onUIEvent(NowPlayingBottomSheetUIEvent.AddToYouTubePlaylist(it.browseId))
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

/** The remote's own playback keys. */
private val MEDIA_KEYS =
    setOf(Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause, Key.MediaNext, Key.MediaPrevious, Key.MediaFastForward, Key.MediaRewind, Key.MediaStop)

/**
 * The seek bar: a line and two times. With the remote on it, Left and Right move 10 seconds a press,
 * and further the longer one is held, so an hour-long episode takes a few seconds to cross. The sound
 * jumps once, when the key is let go.
 */
@Composable
private fun SeekBar(
    current: Long,
    total: Long,
    accent: Color,
    onSeek: (Long) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<Long?>(null) }
    var presses by remember { mutableIntStateOf(0) }
    val latest by rememberUpdatedState(current)
    // The position catches up a moment after the jump; until then the bar stays where it was put.
    LaunchedEffect(target, presses) {
        if (target != null && presses == 0) {
            delay(1_200)
            target = null
        }
    }
    val shown = target ?: current
    val share = if (total > 0 && shown >= 0) (shown.toFloat() / total).coerceIn(0f, 1f) else 0f
    Column(
        Modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                val direction =
                    when (event.key) {
                        Key.DirectionLeft -> -1
                        Key.DirectionRight -> 1
                        else -> return@onKeyEvent false
                    }
                if (total <= 0) return@onKeyEvent true
                if (event.type == KeyEventType.KeyDown) {
                    presses++
                    val step = if (presses < 5) 10_000L else if (presses < 15) 30_000L else 60_000L
                    target = ((target ?: latest.coerceAtLeast(0)) + direction * step.coerceAtMost(total / 12)).coerceIn(0, (total - 1_000).coerceAtLeast(0))
                } else {
                    presses = 0
                    target?.let(onSeek)
                }
                true
            }.focusable()
            .padding(vertical = 8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(if (focused) 10.dp else 4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(share).background(if (focused) accent else Color.White))
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val tint = Color.White.copy(alpha = if (focused) 1f else 0.7f)
            Text(formatDuration(shown), style = typo().bodySmall, color = tint)
            Text(formatDuration(total), style = typo().bodySmall, color = tint)
        }
    }
}
