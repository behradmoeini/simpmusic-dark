/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.maxrave.simpmusic

import androidx.compose.ui.platform.LocalFocusManager
import com.maxrave.simpmusic.extension.currentTimeMillisNow
import simpmusic.composeapp.generated.resources.ok
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.KeyEventType
import com.maxrave.simpmusic.ui.navigation.destination.list.LocalPlaylistDestination
import com.maxrave.simpmusic.ui.component.AddFromLinkSheet
import com.maxrave.simpmusic.library.link.PastedLink
import com.maxrave.simpmusic.library.link.LinkService
import kotlinx.coroutines.delay
import com.maxrave.simpmusic.library.link.FollowedPlaylists
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.maxrave.simpmusic.ui.component.isOk
import com.maxrave.simpmusic.ui.theme.TvReturn
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import com.maxrave.simpmusic.ui.component.PlayLinkDialog
import com.maxrave.simpmusic.podcast.openPodcastPlayer
import androidx.compose.runtime.snapshotFlow
import com.maxrave.simpmusic.ui.tips.TipLayer
import com.maxrave.simpmusic.ui.tips.FeatureTipCoordinator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.runtime.DisposableEffect
import androidx.navigation.compose.rememberNavController
import androidx.window.core.layout.WindowSizeClass.Companion.WIDTH_DP_MEDIUM_LOWER_BOUND
import com.maxrave.common.LibraryChipType
import com.maxrave.domain.data.player.GenericMediaItem
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.manager.DataStoreManager.Values.TRUE
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.expect.ForkUpdateScreenIfRequired
import com.maxrave.simpmusic.expect.Orientation
import com.maxrave.simpmusic.expect.currentOrientation
import com.maxrave.simpmusic.expect.openUrl
import com.maxrave.simpmusic.expect.ui.LibrarySyncDialog
import com.maxrave.simpmusic.expect.ui.LoginSyncDialog
import com.maxrave.simpmusic.expect.ui.isLoginSyncHost
import com.maxrave.simpmusic.expect.ui.isTelevision
import com.maxrave.simpmusic.expect.ui.LocalAppWindowHeight
import com.maxrave.simpmusic.expect.ui.layerBackdrop
import com.maxrave.simpmusic.expect.ui.LocalAppBackdrop
import com.maxrave.simpmusic.expect.ui.rememberBackdrop
import com.maxrave.simpmusic.extension.copy
import com.maxrave.simpmusic.ui.component.AppBottomNavigationBar
import com.maxrave.simpmusic.ui.component.AppNavigationRail
import com.maxrave.simpmusic.ui.component.TvTopBarHeight
import com.maxrave.simpmusic.ui.component.DesktopSidebar
import com.maxrave.simpmusic.ui.component.LiquidGlassAppBottomNavigationBar
import com.maxrave.simpmusic.ui.component.LiquidGlassLook
import com.maxrave.simpmusic.ui.icon.ArrowForwardIos
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.navigation.destination.home.AnalyticsDestination
import com.maxrave.simpmusic.ui.navigation.destination.home.HomeDestination
import com.maxrave.simpmusic.ui.navigation.destination.home.ListenTogetherDestination
import com.maxrave.simpmusic.ui.navigation.destination.home.NotificationDestination
import com.maxrave.simpmusic.ui.navigation.destination.home.WrappedDestination
import com.maxrave.simpmusic.ui.navigation.destination.library.LibraryDestination
import com.maxrave.simpmusic.ui.navigation.destination.library.LibraryDynamicPlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.library.MixForYouDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.AlbumDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.ArtistDestination
import com.maxrave.simpmusic.ui.navigation.destination.list.PlaylistDestination
import com.maxrave.simpmusic.ui.navigation.destination.login.LoginDestination
import com.maxrave.simpmusic.ui.navigation.destination.player.FullscreenDestination
import com.maxrave.simpmusic.ui.navigation.destination.search.SearchDestination
import com.maxrave.simpmusic.ui.navigation.graph.AppNavigationGraph
import com.maxrave.simpmusic.ui.screen.MiniPlayer
import com.maxrave.simpmusic.ui.screen.home.ArtistPickerIfNeeded
import com.maxrave.simpmusic.ui.screen.player.NowPlayingScreen
import com.maxrave.simpmusic.ui.screen.player.NowPlayingScreenContent
import com.maxrave.simpmusic.ui.screen.player.TvNowPlaying
import com.maxrave.simpmusic.ui.component.TvIdle
import com.maxrave.simpmusic.ui.component.TvDevice
import com.maxrave.simpmusic.ui.component.TvPageFocus
import com.maxrave.simpmusic.ui.component.tvUpTo
import com.maxrave.simpmusic.ui.component.tvContent
import com.maxrave.simpmusic.ui.component.tvTake
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.maxrave.simpmusic.ui.theme.AppTheme
import com.maxrave.simpmusic.ui.theme.ForceDarkContent
import com.maxrave.simpmusic.ui.theme.TextSize
import com.maxrave.simpmusic.ui.theme.desktopPanelDark
import com.maxrave.simpmusic.ui.theme.desktopWindowDark
import com.maxrave.simpmusic.ui.theme.desktopWindowLight
import com.maxrave.simpmusic.ui.theme.fontFamily
import com.maxrave.simpmusic.ui.theme.parseThemeColorHex
import com.maxrave.simpmusic.ui.theme.scaledSp
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.utils.DeviceLink
import com.maxrave.simpmusic.utils.LISTEN_TOGETHER_APP_PATH
import com.maxrave.simpmusic.utils.VersionManager
import com.maxrave.simpmusic.utils.usageScreenName
import com.maxrave.domain.utils.Telemetry
import androidx.navigation.toRoute
import com.maxrave.simpmusic.utils.isAppLinkAvailable
import com.maxrave.simpmusic.utils.libraryTabOf
import com.maxrave.simpmusic.utils.normalizedRoomCode
import com.maxrave.simpmusic.viewModel.SharedViewModel
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.format.MonthNames
import kotlinx.datetime.format.char
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.do_not_show_again
import simpmusic.composeapp.generated.resources.download
import simpmusic.composeapp.generated.resources.good_night
import simpmusic.composeapp.generated.resources.later
import simpmusic.composeapp.generated.resources.notification
import simpmusic.composeapp.generated.resources.settings
import simpmusic.composeapp.generated.resources.sleep_timer_off
import simpmusic.composeapp.generated.resources.this_app_needs_to_access_your_notification
import simpmusic.composeapp.generated.resources.this_link_is_not_supported
import simpmusic.composeapp.generated.resources.unknown
import simpmusic.composeapp.generated.resources.update_available
import simpmusic.composeapp.generated.resources.update_message
import simpmusic.composeapp.generated.resources.yes
import simpmusic.composeapp.generated.resources.youtube_session_expired_message
import simpmusic.composeapp.generated.resources.youtube_session_expired_sign_in
import simpmusic.composeapp.generated.resources.youtube_session_expired_title
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class, ExperimentalFoundationApi::class)
@Composable
fun App(
    viewModel: SharedViewModel = koinInject(),
    showDesktopNotificationPermissionDialog: Boolean = false,
    onDismissDesktopNotificationPermissionDialog: (doNotShowAgain: Boolean) -> Unit = {},
    onOpenDesktopNotificationSettings: (doNotShowAgain: Boolean) -> Unit = {},
    // The gap above the Desktop panels. macOS passes 0 while its system title bar shows: the bar
    // already leaves room above the panels, and 8dp more under it put twice the space below the
    // title as above it.
    desktopPanelTop: Dp = 8.dp,
) {
    val windowSize = currentWindowAdaptiveInfo().windowSizeClass
    val navController = rememberNavController()
    val lastNavigation = remember { mutableStateOf<TimeSource.Monotonic.ValueTimeMark?>(null) }
    DisposableEffect(navController) {
        val listener =
            androidx.navigation.NavController.OnDestinationChangedListener { _, destination, _ ->
                lastNavigation.value = TimeSource.Monotonic.markNow()
                com.maxrave.logger.Logger.i("Nav", "to ${destination.route}")
            }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    val isDesktopShell = getPlatform() == Platform.Desktop

    val sleepTimerState by viewModel.sleepTimerState.collectAsStateWithLifecycle()
    val nowPlayingData by viewModel.nowPlayingState.collectAsStateWithLifecycle()
    val intent by viewModel.intent.collectAsStateWithLifecycle()
    val linkToAdd by viewModel.linkToAdd.collectAsStateWithLifecycle()
    val youTubeSessionExpired by viewModel.youTubeSessionExpired.collectAsStateWithLifecycle()
    // Every time the app comes on screen; the ViewModel stops asking once it has an answer.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.checkYouTubeSession() }

    val isLiquidGlassEnabled by viewModel.getEnableLiquidGlass().collectAsStateWithLifecycle(DataStoreManager.FALSE)
    val titleMarquee by viewModel.getTitleMarquee().collectAsStateWithLifecycle(false)
    val liquidGlassTint by viewModel.getLiquidGlassTint().collectAsStateWithLifecycle(LiquidGlassLook.DEFAULT)
    // Keyed on the stored value only: the Settings slider writes LiquidGlassLook live while dragged,
    // and an App recomposition meanwhile must not snap it back to what is stored.
    LaunchedEffect(liquidGlassTint) { LiquidGlassLook.tint = liquidGlassTint }
    val systemFont by viewModel.getSystemFont().collectAsStateWithLifecycle(false)
    val textSize by viewModel.getTextSize().collectAsStateWithLifecycle(TextSize.DEFAULT)
    // Analytics only makes sense with local tracking on, so its tab follows that setting.
    val isLocalTrackingEnabled by viewModel.getLocalTrackingEnabled().collectAsStateWithLifecycle(DataStoreManager.FALSE)
    val showAnalyticsTab = isLocalTrackingEnabled == TRUE
    // Mix for you comes from the signed-in YouTube account, so its tab follows the session — the
    // same condition that used to hide the chip inside Library.
    val isYouTubeLoggedIn by viewModel.getYouTubeLoggedIn().collectAsStateWithLifecycle(DataStoreManager.FALSE)
    val showMixForYouTab = isYouTubeLoggedIn == TRUE

    val themeMode by viewModel.getThemeMode().collectAsStateWithLifecycle(DataStoreManager.THEME_MODE_DARK)
    val themeColorSource by viewModel.getThemeColorSource().collectAsStateWithLifecycle(DataStoreManager.THEME_COLOR_DEFAULT)
    val customThemeColorHex by viewModel.getCustomThemeColor().collectAsStateWithLifecycle(DataStoreManager.DEFAULT_THEME_COLOR_HEX)
    // MiniPlayer visibility: derived, never stored.
    //
    // This used to be a rememberSaveable Boolean written by a LaunchedEffect. Two things went
    // wrong with that. The effect only runs AFTER the first composition, so the first frame drew
    // whatever the initial value said — and rememberSaveable RESTORES a previously saved value,
    // so flipping that initial value from true to false changed nothing on a process that had
    // already saved true. The bar therefore showed, hid, and showed again on every start.
    //
    // Reading it straight from nowPlayingData removes both failure modes: there is no first-frame
    // guess to be wrong, and no saved copy to disagree with the source.
    val isShowMiniPlayer by remember {
        derivedStateOf {
            val item = nowPlayingData?.mediaItem
            item != null && item != GenericMediaItem.EMPTY
        }
    }

    // Now playing screen
    var isShowNowPlaylistScreen by rememberSaveable {
        mutableStateOf(false)
    }

    // Fullscreen
    var isInFullscreen by rememberSaveable {
        mutableStateOf(false)
    }

    var isNavBarVisible by rememberSaveable {
        mutableStateOf(true)
    }


    // Every dialog this file raises on its own (Fork: no update dialog, no Android notification
    // prompt). Feature tips wait until none is up.
    val otherAppDialogOpen = showDesktopNotificationPermissionDialog || sleepTimerState.isDone
    val showYouTubeSessionExpiredDialog = youTubeSessionExpired && !otherAppDialogOpen
    val appDialogOpen = otherAppDialogOpen || showYouTubeSessionExpiredDialog
    val tipCoordinator = koinInject<FeatureTipCoordinator>()
    LaunchedEffect(appDialogOpen) { tipCoordinator.setHold("app_dialog", appDialogOpen) }

    val hazeState =
        rememberHazeState()

    // Playlists that follow one elsewhere are read again when the app comes to the front, and hourly while it stays there.
    val followedPlaylists: FollowedPlaylists = koinInject()
    val appLifecycle = LocalLifecycleOwner.current
    LaunchedEffect(appLifecycle) {
        appLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                followedPlaylists.checkAll()
                delay(60 * 60_000L)
            }
        }
    }

    // A link can arrive before there is a page to open it on: the update screen and the first-launch
    // artist picker stand in front of the navigation. It waits here until they are gone.
    var navigationReady by remember { mutableStateOf(false) }
    // The video a web page asked to play while something else was playing; see PlayLinkDialog.
    var linkToConfirm by rememberSaveable { mutableStateOf<String?>(null) }
    // The code a TV or computer shows, read by the phone's own camera and opened as a link.
    var deviceLink by remember { mutableStateOf<DeviceLink?>(null) }
    val showsCodesItself = isLoginSyncHost()
    LaunchedEffect(Unit) { openPodcastPlayer() }

    LaunchedEffect(intent) {
        val intent = intent ?: return@LaunchedEffect
        snapshotFlow { navigationReady }.first { it }
        val data = intent.data
        // A link that launched the app can get here before NavHost, composed further down, has
        // set its graph, and navigating then throws. Wait here, before any setIntent(null):
        // clearing the intent changes this effect's key and would cancel the wait.
        navController.currentBackStackEntryFlow.first()
        // The launcher icon's shortcuts carry no link, only what they are for.
        val shortcut: Any? =
            when (intent.action?.substringAfter("com.maxrave.simpmusic.action.", "")) {
                "HOME" -> HomeDestination
                "SEARCH" -> SearchDestination
                "LIBRARY" -> LibraryDestination
                else -> null
            }
        if (data == null && shortcut != null) {
            viewModel.setIntent(null)
            navController.navigate(shortcut) {
                popUpTo(navController.graph.startDestinationId) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
        // Without what follows the "?": a sign-in code or a login token has no place in a log.
        Logger.d("MainActivity", "onCreate: ${data?.toString()?.substringBefore('?')}")
        val scanned = data?.let(DeviceLink::of)
        if (scanned != null) {
            viewModel.setIntent(null)
            // On a TV or computer there is nothing to do with another one's code.
            if (showsCodesItself) viewModel.makeToast(getString(Res.string.this_link_is_not_supported)) else deviceLink = scanned
        } else if (data != null) {
            // A playlist or a profile on another service (or a YouTube @name, which has no page of its own
            // here) shared to the app. Shared text may have words around the link.
            val pasted = PastedLink.of(data.toString())
            val ownPage = (pasted as? PastedLink.Playlist)?.service == LinkService.YOUTUBE || (pasted as? PastedLink.Profile)?.id?.startsWith("channel/") == true
            if (pasted != null && !ownPage) {
                viewModel.setIntent(null)
                viewModel.addFromLink(data.toString())
            } else if (data.scheme == "simpmusic" && data.host == "notification") {
                viewModel.setIntent(null)
                navController.navigate(
                    NotificationDestination,
                )
            } else if (data.scheme == "wordbyword" && data.host == "lastfm-auth") {
                // Last.fm sends the user back here after they approve access, carrying the request
                // token: wordbyword://lastfm-auth?token=xxx. The callback is fixed on the API
                // account, which is why the scheme is not "simpmusic".
                val token = data.getQueryParameter("token")
                Logger.d("MainActivity", "Last.fm callback, token present: ${!token.isNullOrEmpty()}")
                viewModel.setIntent(null)
                // Deliberately no navigation: the login screen is almost certainly already open —
                // the browser was opened from it — and navigating would stack a second copy on top
                // of it. The token is handed straight to the shared view model, and the screen
                // closes itself when it sees a session key appear.
                token?.let { viewModel.completeLastfmLogin(it) }
            } else if (data.scheme == "simpmusic" && data.host == "librefm-auth") {
                // Libre.fm sends the user back here after they approve access: simpmusic://librefm-auth?token=….
                // No navigation, as with Last.fm: the login screen is already open and closes itself
                // once the session is stored.
                val token = data.getQueryParameter("token")
                Logger.d("MainActivity", "Libre.fm callback, token present: ${!token.isNullOrEmpty()}")
                viewModel.setIntent(null)
                token?.let { viewModel.completeLibrefmLogin(it) }
            } else if (data.scheme == "simpmusic" && data.host == "discord-auth") {
                // Discord sends the user back here after they approve SimpMusic (Full builds):
                // simpmusic://discord-auth?code=…&state=…. No navigation, as with Last.fm: the login
                // screen is already open and closes itself once the login is stored.
                Logger.d("MainActivity", "Discord callback, code present: ${!data.getQueryParameter("code").isNullOrEmpty()}")
                viewModel.setIntent(null)
                viewModel.completeDiscordLogin(data.toString())
            } else if (data.scheme == "simpmusic" && data.host == com.maxrave.simpmusic.ai.OpenRouterConnect.CALLBACK_HOST) {
                // OpenRouter sends the listener back here after they approve the app:
                // simpmusic://openrouter-auth?code=…. Settings is still open underneath.
                Logger.i("Auth", "OpenRouter callback, code present: ${!data.getQueryParameter("code").isNullOrEmpty()}")
                viewModel.setIntent(null)
                viewModel.completeOpenRouterLogin(data.toString())
            } else if (data.host == "simpmusic.org" || data.scheme == "simpmusic") {
                // https://simpmusic.org/app/watch?v=VIDEO_ID
                // https://simpmusic.org/app/playlist?list=PLAYLIST_ID
                // https://simpmusic.org/app/channel/CHANNEL_ID
                // simpmusic://watch?v=VIDEO_ID  (host="watch", no path)
                // simpmusic://playlist?list=PLAYLIST_ID
                // simpmusic://channel/CHANNEL_ID
                val segments = data.pathSegments
                // For simpmusic.org: segments = ["app", "watch"] → appPath = segments[1]
                // For simpmusic://: host IS the appPath (e.g. host="watch"), segments = []
                val appPath =
                    if (data.scheme == "simpmusic") {
                        data.host
                    } else {
                        segments.getOrNull(1)
                    }
                Logger.d("MainActivity", "simpmusic.org deep link, appPath: $appPath")
                // A path added to the when below must also go into APP_LINK_PATHS in AppLinks.kt.
                // Some screens exist only with local tracking on or while signed in to YouTube; see
                // isAppLinkAvailable. Read before setIntent(null): clearing the intent changes this
                // effect's key, and the next frame cancels the effect wherever it is suspended, which
                // would lose a navigation waiting on these reads.
                val localTrackingOn = viewModel.getLocalTrackingEnabled().first() == TRUE
                val youTubeLoggedIn = viewModel.getYouTubeLoggedIn().first() == TRUE
                viewModel.setIntent(null)
                when (appPath) {
                    "watch" -> {
                        data.getQueryParameter("v")?.let { videoId ->
                            if (viewModel.controllerState.value.isPlaying) linkToConfirm = videoId else viewModel.loadSharedMediaItem(videoId)
                        }
                    }

                    "playlist" -> {
                        data.getQueryParameter("list")?.let { playlistId ->
                            if (playlistId.startsWith("OLAK5uy_")) {
                                navController.navigate(AlbumDestination(browseId = playlistId))
                            } else if (playlistId.startsWith("VL")) {
                                navController.navigate(PlaylistDestination(playlistId = playlistId))
                            } else {
                                navController.navigate(PlaylistDestination(playlistId = "VL$playlistId"))
                            }
                        }
                    }

                    "channel", "c" -> {
                        // simpmusic://channel/UCxxx → segments = ["UCxxx"]
                        // simpmusic.org/app/channel/UCxxx → segments = ["app", "channel", "UCxxx"]
                        val artistId =
                            if (data.scheme == "simpmusic") {
                                segments.firstOrNull()
                            } else {
                                segments.getOrNull(2)
                            }
                        artistId?.let {
                            if (it.startsWith("UC")) {
                                navController.navigate(ArtistDestination(channelId = it))
                            } else {
                                viewModel.makeToast(getString(Res.string.this_link_is_not_supported))
                            }
                        }
                    }

                    "album" -> {
                        data.getQueryParameter("id")?.let { albumId ->
                            navController.navigate(AlbumDestination(browseId = albumId))
                        }
                    }

                    // simpmusic://library                     → the Library tab
                    // simpmusic://library?type=favorite       → one of its collections
                    // Added for the Playlists widget, whose shortcuts have to reach these
                    // screens from the home screen without the app already running.
                    "library" -> {
                        val type = data.getQueryParameter("type")
                        if (type.isNullOrBlank()) {
                            // simpmusic://library?tab=wrapped → the Library tab on one of its chips,
                            // named as LibraryChipType stores them (a launch banner points at Wrapped).
                            val tab = libraryTabOf(data)
                            if (!isAppLinkAvailable(appPath, tab, localTrackingOn, youTubeLoggedIn)) {
                                viewModel.makeToast(getString(Res.string.this_link_is_not_supported))
                            } else {
                                viewModel.requestLibraryTab(tab)
                                navController.navigate(LibraryDestination)
                            }
                        } else {
                            navController.navigate(LibraryDynamicPlaylistDestination(type = type))
                        }
                    }

                    // simpmusic://analytics — added for the launch banners.
                    "analytics" -> {
                        if (isAppLinkAvailable(appPath, null, localTrackingOn, youTubeLoggedIn)) {
                            navController.navigate(AnalyticsDestination)
                        } else {
                            viewModel.makeToast(getString(Res.string.this_link_is_not_supported))
                        }
                    }

                    // simpmusic://taste — the AI taste card, which sits on Your library. A link of its
                    // own rather than library?tab=your_library, so it can say that the card exists only
                    // while local tracking is on.
                    "taste" -> {
                        if (isAppLinkAvailable(appPath, null, localTrackingOn, youTubeLoggedIn)) {
                            viewModel.requestLibraryTab(LibraryChipType.YOUR_LIBRARY)
                            navController.navigate(LibraryDestination)
                        } else {
                            viewModel.makeToast(getString(Res.string.this_link_is_not_supported))
                        }
                    }

                    // simpmusic://listen-together?code=ROOMCODE — a room's QR code, read by the phone's
                    // camera app. It only fills in the form: joining a room stays the user's tap.
                    LISTEN_TOGETHER_APP_PATH -> {
                        val roomCode = normalizedRoomCode(data.getQueryParameter("code"))
                        if (roomCode != null) {
                            viewModel.requestListenTogetherRoom(roomCode)
                            // Single top: already on Listen Together, that screen takes the request.
                            navController.navigate(ListenTogetherDestination) { launchSingleTop = true }
                        } else {
                            viewModel.makeToast(getString(Res.string.this_link_is_not_supported))
                        }
                    }

                    // simpmusic://recognize — the Quick Settings tile (Android only): Search with the
                    // song recognition sheet open.
                    "recognize" -> {
                        if (isAppLinkAvailable(appPath, null, localTrackingOn, youTubeLoggedIn)) {
                            viewModel.requestSongRecognition(true)
                            // Single top: already on Search, that screen opens the sheet. A second
                            // copy would race the one leaving for the request.
                            navController.navigate(SearchDestination) { launchSingleTop = true }
                        } else {
                            viewModel.makeToast(getString(Res.string.this_link_is_not_supported))
                        }
                    }

                    else -> {
                        viewModel.makeToast(getString(Res.string.this_link_is_not_supported))
                    }
                }
            } else {
                Logger.d("MainActivity", "onCreate: $data")
                when (val path = data.pathSegments.firstOrNull()) {
                    "playlist" -> {
                        data
                            .getQueryParameter("list")
                            ?.let { playlistId ->
                                viewModel.setIntent(null)
                                if (playlistId.startsWith("OLAK5uy_")) {
                                    navController.navigate(
                                        AlbumDestination(
                                            browseId = playlistId,
                                        ),
                                    )
                                } else if (playlistId.startsWith("VL")) {
                                    navController.navigate(
                                        PlaylistDestination(
                                            playlistId = playlistId,
                                        ),
                                    )
                                } else {
                                    navController.navigate(
                                        PlaylistDestination(
                                            playlistId = "VL$playlistId",
                                        ),
                                    )
                                }
                            }
                    }

                    "channel", "c" -> {
                        data.lastPathSegment?.let { artistId ->
                            if (artistId.startsWith("UC")) {
                                viewModel.setIntent(null)
                                navController.navigate(
                                    ArtistDestination(
                                        channelId = artistId,
                                    ),
                                )
                            } else {
                                viewModel.makeToast(
                                    getString(
                                        Res.string.this_link_is_not_supported,
                                    ),
                                )
                            }
                        }
                    }

                    else -> {
                        when {
                            path == "watch" -> data.getQueryParameter("v")
                            data.host == "youtu.be" -> path
                            else -> null
                        }?.let { videoId ->
                            viewModel.loadSharedMediaItem(videoId)
                        }
                    }
                }
            }
        }
    }


    val navBackStackEntry by navController.currentBackStackEntryAsState()
    LaunchedEffect(navBackStackEntry?.id) { tipCoordinator.onNavigated() }
    LaunchedEffect(navBackStackEntry) {
        Logger.d("MainActivity", "Current destination: ${navBackStackEntry?.destination?.route}")
        navBackStackEntry?.let { entry ->
            val libraryList =
                if (entry.destination.hasRoute(LibraryDynamicPlaylistDestination::class)) {
                    entry.toRoute<LibraryDynamicPlaylistDestination>().type
                } else {
                    null
                }
            usageScreenName(entry.destination.route, libraryList)?.let { Telemetry.event("screen", "screen" to it) }
        }
        if (navBackStackEntry?.destination?.route?.contains("FullscreenDestination") == true) {
            isShowNowPlaylistScreen = false
        }
        // Wrapped counts as fullscreen for the same reason the video player does: it is a
        // full-bleed reel, and the rail and the mini player would sit on top of the card the user
        // is meant to be reading — and on top of every card captured as a share image.
        isInFullscreen = navBackStackEntry?.destination?.hierarchy?.any {
            it.hasRoute(FullscreenDestination::class) || it.hasRoute(WrappedDestination::class)
        } == true
    }
    LaunchedEffect(showAnalyticsTab) {
        // Turning tracking off removes the Analytics tab, so leaving the user standing on it would
        // strand them on a screen no tab points at anymore.
        if (!showAnalyticsTab &&
            navBackStackEntry?.destination?.hierarchy?.any {
                it.hasRoute(AnalyticsDestination::class)
            } == true
        ) {
            navController.navigate(HomeDestination) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
    LaunchedEffect(showMixForYouTab) {
        // Same for signing out of YouTube: the Mix for you tab goes away, so nobody may be left
        // standing on a screen that has no mixes to show and no tab pointing at it.
        if (!showMixForYouTab &&
            navBackStackEntry?.destination?.hierarchy?.any {
                it.hasRoute(MixForYouDestination::class)
            } == true
        ) {
            navController.navigate(HomeDestination) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
    var isScrolledToTop by rememberSaveable {
        mutableStateOf(false)
    }
    // On a TV a page opened from inside another takes the remote with it. The card that was
    // pressed goes away with its page, and focus then fell back to the first thing on screen, the
    // Home tab: after opening an artist the remote sat in the top bar (seen 2026-11-23). A page
    // chosen from the top bar leaves the remote on its tab, and any key press ends the wait.
    val tvEntryId = navBackStackEntry?.id
    val tvFocusManager = LocalFocusManager.current
    var tvStarted by remember { mutableStateOf(false) }
    LaunchedEffect(tvEntryId) {
        if (!TvDevice.isTv || tvEntryId == null) return@LaunchedEffect
        val startedAt = currentTimeMillisNow()
        // Coming back: the remote returns to the card this page was left from.
        if (TvReturn.knows(tvEntryId)) {
            val back =
                TvReturn.restore(
                    entryId = tvEntryId,
                    focus = tvFocusManager,
                    enter = { TvPageFocus.requester.tvTake() || TvPageFocus.content.tvTake() },
                    interrupted = { TvIdle.lastKeyAt > startedAt },
                )
            if (back) return@LaunchedEffect
        }
        // At launch the remote starts on the first card, not on the Home tab above it.
        val launch = !tvStarted
        tvStarted = true
        if (!launch && !TvPageFocus.inContent && startedAt - TvPageFocus.leftContentAt > 600) return@LaunchedEffect
        repeat(if (launch) 40 else 14) {
            kotlinx.coroutines.delay(150)
            if (TvIdle.lastKeyAt > startedAt) return@LaunchedEffect
            if (!TvPageFocus.inContent) {
                if (!TvPageFocus.requester.tvTake()) TvPageFocus.content.tvTake()
            }
        }
    }

    val isTablet = windowSize.isWidthAtLeastBreakpoint(WIDTH_DP_MEDIUM_LOWER_BOUND)
    val isTabletLandscape = isTablet && currentOrientation() == Orientation.LANDSCAPE
    val onTv = isTelevision()

    AppTheme(
        themeMode = themeMode,
        themeColorSource = themeColorSource,
        customThemeColor = parseThemeColorHex(customThemeColorHex),
        // The setting governs Desktop too, the same as Android: off, every glass surface draws flat.
        liquidGlassEnabled = isLiquidGlassEnabled == TRUE,
        titleMarquee = titleMarquee,
        systemFont = systemFont,
        textSize = textSize,
    ) {
        // Fork: a build behind the "latest" release is replaced by the update screen until it updates.
        if (ForkUpdateScreenIfRequired()) return@AppTheme
        // A new install asks which artists the listener likes before the first Home.
        if (ArtistPickerIfNeeded()) return@AppTheme
        LaunchedEffect(Unit) { navigationReady = true }
        linkToConfirm?.let { videoId ->
            PlayLinkDialog(
                onPlay = {
                    linkToConfirm = null
                    viewModel.loadSharedMediaItem(videoId)
                },
                onDismiss = { linkToConfirm = null },
            )
        }
        deviceLink?.let { link ->
            when (link.kind) {
                DeviceLink.Kind.SIGN_IN -> {
                    LoginSyncDialog(
                        onDismiss = { deviceLink = null },
                        code = link.code,
                        onSignIn = {
                            deviceLink = null
                            navController.navigate(LoginDestination)
                        },
                    )
                }

                DeviceLink.Kind.LIBRARY -> {
                    LibrarySyncDialog(onDismiss = { deviceLink = null }, code = link.code)
                }
            }
        }
        linkToAdd?.let { link ->
            AddFromLinkSheet(
                shared = link,
                onDismiss = viewModel::addFromLinkDone,
                onOpen = { navController.navigate(LocalPlaylistDestination(it)) },
            )
        }
        // Read inside AppTheme so MaterialTheme reflects the resolved scheme.
        val isLightScheme = MaterialTheme.colorScheme.background.luminance() > 0.5f

        // The desktop shell is a window colour with panels floating on it. The two schemes mirror
        // each other: the window takes the extreme (pure black / pure white) and the panel steps
        // one shade back towards the middle, so the panels read as raised either way.
        val desktopWindow = if (isLightScheme) desktopWindowLight else desktopWindowDark
        val desktopPanel =
            if (isLightScheme) MaterialTheme.colorScheme.surfaceContainer else desktopPanelDark

        // Backdrop base must match the page, so glass over an empty area reads as the page itself.
        // On Desktop the page is the panel: its colour is painted outside the recorded layer, and
        // colorScheme.background carries the seed's hue, which the glass's saturation boost brings out.
        val backdrop = rememberBackdrop(if (isDesktopShell) desktopPanel else MaterialTheme.colorScheme.background)
        Scaffold(
            modifier =
                Modifier
                    // Every remote key resets the TV's idle clock (see TvIdle); nothing is consumed.
                    .onPreviewKeyEvent { event ->
                        TvIdle.stamp(event)
                        if (TvDevice.isTv && event.isOk() && event.type == KeyEventType.KeyDown && TvPageFocus.inContent) {
                            TvReturn.remember(navController.currentBackStackEntry?.id)
                        }
                        false
                    },
            containerColor =
                if (isDesktopShell) desktopWindow else MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!isTablet) {
                    AnimatedVisibility(
                        isNavBarVisible,
                        enter = fadeIn() + slideInHorizontally(),
                        exit = fadeOut(),
                    ) {
                        // On phones liquid glass goes through the folding capsule bar, which draws the
                        // mini player itself. Flat (default): a full-width mini player card stacked on
                        // the full-width tab row. Desktop has no folding bar, glass or not: it keeps
                        // the always-open flat bar under its own mini player.
                        val useFoldingBar =
                            (getPlatform() == Platform.Android || getPlatform() == Platform.iOS) && isLiquidGlassEnabled == TRUE
                        Column {
                            AnimatedVisibility(
                                isShowMiniPlayer && !useFoldingBar,
                                enter = fadeIn() + slideInHorizontally(),
                                exit = fadeOut(),
                            ) {
                                MiniPlayer(
                                    Modifier
                                        // 56dp card + the 2dp gap below.
                                        .height(58.dp)
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp)
                                        .padding(bottom = 2.dp),
                                    backdrop = backdrop,
                                    navController = navController,
                                    onClick = {
                                        isShowNowPlaylistScreen = true
                                    },
                                    onClose = {
                                        viewModel.stopPlayer()
                                        viewModel.isServiceRunning = false
                                    },
                                )
                            }
                            if (useFoldingBar) {
                                LiquidGlassAppBottomNavigationBar(
                                    navController = navController,
                                    backdrop = backdrop,
                                    viewModel = viewModel,
                                    onOpenNowPlaying = { isShowNowPlaylistScreen = true },
                                    isScrolledToTop = isScrolledToTop,
                                    showAnalyticsTab = showAnalyticsTab,
                                    showMixForYouTab = showMixForYouTab,
                                    liquidGlass = isLiquidGlassEnabled == TRUE,
                                ) { klass ->
                                    viewModel.reloadDestination(klass)
                                }
                            } else {
                                AppBottomNavigationBar(
                                    navController = navController,
                                    showAnalyticsTab = showAnalyticsTab,
                                    showMixForYouTab = showMixForYouTab,
                                ) { klass ->
                                    viewModel.reloadDestination(klass)
                                }
                            }
                        }
                    }
                }
            },
            content = { innerPadding ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (isLiquidGlassEnabled == TRUE && !isTablet) {
                                Modifier.layerBackdrop(backdrop)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    val tabletMiniPlayer: @Composable (Modifier) -> Unit = { modifier ->
                        // Out of the tree at once when the window turns phone-sized, with no exit animation: the
                        // Box around it starts recording the glass source in that same frame, and a capsule still
                        // fading out inside it would draw a layer that contains itself until the stack runs out.
                        if (isTablet) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = isShowMiniPlayer && !isInFullscreen,
                                // Up from the mini player leads into the page, not past it to the top bar.
                                modifier = modifier.tvUpTo(TvPageFocus.requester),
                                enter = fadeIn() + slideInHorizontally(),
                                exit = fadeOut(),
                            ) {
                                MiniPlayer(
                                    if (getPlatform() == Platform.Android || getPlatform() == Platform.iOS) {
                                        Modifier
                                            // Clear of what a TV may cut off at the bottom.
                                            .padding(bottom = if (onTv) 12.dp else 0.dp)
                                            // Glass keeps its 52dp card; the flat one is 56dp.
                                            .height(if (onTv) 76.dp else if (isLiquidGlassEnabled == TRUE) 56.dp else 60.dp)
                                            .fillMaxWidth(0.8f)
                                            .padding(
                                                horizontal = 12.dp,
                                            ).padding(
                                                bottom = 4.dp,
                                            )
                                    } else {
                                        // Floating capsule, Apple Music style: a fixed size so it never
                                        // stretches to the window width, and no haze at all — the capsule
                                        // paints its own liquid glass. Layering haze underneath blurs the
                                        // same pixels twice and reads as a dark smear, not glass.
                                        // padding BEFORE height: the other way round the bottom margin
                                        // eats into the 72dp and the capsule ends up 52dp tall.
                                        // 60dp is the floor for this layout: the content row is centred
                                        // on the capsule's axis and the 16dp progress box hangs off the
                                        // bottom, so the height has to cover the taller of the artwork
                                        // (32dp) and the two text lines (~33dp), plus that 16dp, plus a
                                        // gap. Going lower means shrinking the artwork again.
                                        Modifier
                                            .wrapContentWidth()
                                            .padding(bottom = 20.dp)
                                            .height(60.dp)
                                    },
                                    backdrop = backdrop,
                                    navController = navController,
                                    onClick = {
                                        isShowNowPlaylistScreen = true
                                    },
                                    onClose = {
                                        viewModel.stopPlayer()
                                        viewModel.isServiceRunning = false
                                    },
                                    // The page lives in the Now Playing panel, so the panel opens with it.
                                    onOpenFullscreenLyrics = {
                                        viewModel.requestFullscreenLyrics()
                                        isShowNowPlaylistScreen = true
                                    },
                                )
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxSize(),
                    ) {
                        // Everything left of Now Playing. On Desktop the capsule player sits on the centre of
                        // this whole area, sidebar included, so it lives here rather than in the content panel,
                        // which is both narrower than the capsule and clipped; and the area is what its glass
                        // records, so the part over the sidebar refracts the sidebar instead of nothing.
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxSize()
                                    .then(
                                        // The Desktop capsule player's glass refracts this. Off, the capsule
                                        // draws flat and nothing reads the recording, so skip it.
                                        if (isLiquidGlassEnabled == TRUE && isDesktopShell && isTablet && !isInFullscreen) {
                                            Modifier.layerBackdrop(backdrop)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            ) {
                                if (isTablet && !isInFullscreen) {
                                    if (isDesktopShell) {
                                        DesktopSidebar(
                                            navController = navController,
                                            containerColor = desktopPanel,
                                            showAnalyticsTab = showAnalyticsTab,
                                            showMixForYouTab = showMixForYouTab,
                                            // No end padding: the content panel's own 8dp is the gap between the two.
                                            modifier = Modifier.padding(start = 8.dp, top = desktopPanelTop, bottom = 8.dp),
                                        ) { klass ->
                                            viewModel.reloadDestination(klass)
                                        }
                                    } else if (!onTv) {
                                        AppNavigationRail(
                                            navController = navController,
                                            showAnalyticsTab = showAnalyticsTab,
                                            showMixForYouTab = showMixForYouTab,
                                        ) { klass ->
                                            viewModel.reloadDestination(klass)
                                        }
                                    }
                                }
                                // Desktop only: the content sits in its own rounded panel floating on a
                                // pure black window, Spotify style, while the rail stays flat black
                                // outside it. Phones keep one continuous surface — the inset only reads
                                // as deliberate when there is a window frame around it.
                                Box(
                                    Modifier
                                        .fillMaxSize()
                                        .weight(1f)
                                        .then(
                                            if (isDesktopShell) {
                                                Modifier
                                                    .padding(start = 8.dp, top = desktopPanelTop, end = 8.dp, bottom = 8.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(desktopPanel)
                                            } else {
                                                Modifier
                                            },
                                        ),
                                ) {
                                    // A TV has its tabs in a bar across the top (below), not in a rail.
                                    val tvTopBar = onTv && isTablet && !isInFullscreen
                                    Box(
                                        Modifier
                                            .fillMaxSize()
                                            .ignorePressesJustAfter(lastNavigation)
                                            .then(if (tvTopBar) Modifier.padding(top = TvTopBarHeight, start = TV_PAGE_SIDE, end = TV_PAGE_SIDE) else Modifier)
                                            .then(if (onTv) Modifier.tvContent() else Modifier)
                                            .then(
                                                // Tablets record the capsule's source here; Desktop records it on
                                                // the Row above, which takes in the sidebar as well.
                                                if (isLiquidGlassEnabled == TRUE && !isDesktopShell && isTablet && !isInFullscreen) {
                                                    Modifier.layerBackdrop(backdrop)
                                                } else {
                                                    Modifier
                                                },
                                            ).hazeSource(hazeState),
                                    ) {
                                        CompositionLocalProvider(
                                            // Glass action sheets opened from these screens refract it.
                                            LocalAppBackdrop provides backdrop,
                                            LocalAppWindowHeight provides LocalWindowInfo.current.containerSize.height,
                                        ) {
                                            AppNavigationGraph(
                                                innerPadding = innerPadding,
                                                navController = navController,
                                                hideNavBar = {
                                                    isNavBarVisible = false
                                                },
                                                showNavBar = {
                                                    isNavBarVisible = true
                                                },
                                                showNowPlayingSheet = {
                                                    isShowNowPlaylistScreen = true
                                                },
                                                onScrolling = {
                                                    isScrolledToTop = it
                                                },
                                            )
                                        }
                                    }
                                    if (tvTopBar) {
                                        AppNavigationRail(
                                            navController = navController,
                                            showAnalyticsTab = showAnalyticsTab,
                                            showMixForYouTab = showMixForYouTab,
                                            topBar = true,
                                            modifier = Modifier.align(Alignment.TopCenter),
                                            nowPlayingCover = nowPlayingData?.mediaItem?.metadata?.artworkUri?.toString()?.takeIf { isShowMiniPlayer },
                                            onNowPlaying = { isShowNowPlaylistScreen = true },
                                        ) { klass ->
                                            viewModel.reloadDestination(klass)
                                        }
                                    }
                                    if (!isDesktopShell) {
                                        tabletMiniPlayer(Modifier.padding(innerPadding).align(Alignment.BottomCenter))
                                    }
                                }
                            }
                            if (isDesktopShell) {
                                tabletMiniPlayer(Modifier.padding(innerPadding).align(Alignment.BottomCenter))
                            }
                        }
                        // Not on a TV: there Now Playing is a screen of its own (TvNowPlaying), below.
                        if (isTablet && isTabletLandscape && !isInFullscreen && !onTv) {
                            AnimatedVisibility(
                                isShowNowPlaylistScreen,
                                enter = expandHorizontally() + fadeIn(),
                                exit = fadeOut() + shrinkHorizontally(),
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxHeight()
                                        // The width Now Playing has always had: `fillMaxWidth(0.35f)` of what the
                                        // 80dp NavigationRail left in this Row. The rail and the sidebar now sit
                                        // inside the weighted Box, so that share is taken by hand from the Row's
                                        // own width; otherwise it would follow the sidebar. On Desktop it is 8dp
                                        // less, the spacer it no longer has, so the card keeps its exact size.
                                        .layout { measurable, constraints ->
                                            val width =
                                                (
                                                    ((constraints.maxWidth - 80.dp.roundToPx()) * 0.35f).roundToInt() -
                                                        if (isDesktopShell) 8.dp.roundToPx() else 0
                                                ).coerceIn(0, constraints.maxWidth)
                                            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                                            layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                                        },
                                ) {
                                    // On Desktop the content panel's own 8dp end padding is already the gap,
                                    // the same 8dp it keeps from the sidebar; a spacer here doubled it.
                                    if (!isDesktopShell) Spacer(Modifier.width(8.dp))
                                    Box(
                                        Modifier
                                            .padding(
                                                innerPadding.copy(
                                                    start = 0.dp,
                                                    top = 0.dp,
                                                    bottom = 0.dp,
                                                ),
                                            ).then(
                                                // Matches the inset of the content panel so the two
                                                // read as a pair of floating cards, not one panel
                                                // with a seam down the middle.
                                                if (isDesktopShell) {
                                                    Modifier.padding(top = desktopPanelTop, end = 8.dp, bottom = 8.dp)
                                                } else {
                                                    Modifier
                                                },
                                            ).clip(
                                                RoundedCornerShape(8.dp),
                                            ).then(
                                                if (isDesktopShell) {
                                                    Modifier.background(desktopPanel)
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                    ) {
                                        // The Desktop panel sits inside the Row the backdrop records, so the
                                        // sheets it opens (song menu, comments, output) can be glass too.
                                        // Elsewhere the panel is not in the recording and they stay flat.
                                        val nowPlayingPanel: @Composable () -> Unit = {
                                            CompositionLocalProvider(
                                                LocalAppBackdrop provides if (isDesktopShell) backdrop else null,
                                                LocalAppWindowHeight provides LocalWindowInfo.current.containerSize.height,
                                            ) {
                                                TipLayer(modal = false) {
                                                    NowPlayingScreenContent(
                                                        navController = navController,
                                                        sharedViewModel = viewModel,
                                                        isExpanded = true,
                                                        dismissIcon = SimpIcons.ArrowForwardIos,
                                                    ) {
                                                        isShowNowPlaylistScreen = false
                                                    }
                                                }
                                            }
                                        }
                                        ForceDarkContent { nowPlayingPanel() }
                                    }
                                }
                            }
                        }
                    }
                }

                if (onTv) {
                    if (isShowNowPlaylistScreen) {
                        TvNowPlaying(sharedViewModel = viewModel, navController = navController) { isShowNowPlaylistScreen = false }
                    }
                    // Left alone while music plays, a TV shows the player by itself: the cover and
                    // the lyrics instead of a page nobody is steering (and instead of the system
                    // screensaver, which the player keeps away by holding the screen on).
                    // A song started from a page opens the player, the way TV music apps do: it
                    // was otherwise reached only through the mini player, which sits below the
                    // whole of a long list (20 rows of Down on a search, seen 2026-11-23). Only a
                    // song the person just chose counts: OK within the last few seconds, with
                    // the remote in the page, so neither the queue moving on by itself nor the
                    // mini player's own buttons open it. The song restored at launch is skipped.
                    val tvSongId = nowPlayingData?.mediaItem?.mediaId
                    var tvLastSongId by remember { mutableStateOf<String?>(null) }
                    var tvSongSeen by remember { mutableStateOf(false) }
                    LaunchedEffect(tvSongId) {
                        val first = !tvSongSeen
                        tvSongSeen = true
                        val changed = !tvSongId.isNullOrEmpty() && tvSongId != tvLastSongId
                        tvLastSongId = tvSongId
                        if (first || !changed || isInFullscreen) return@LaunchedEffect
                        if (TvPageFocus.inContent && currentTimeMillisNow() - TvIdle.lastOkAt < TV_PLAYER_AFTER_CHOICE_MS) {
                            isShowNowPlaylistScreen = true
                        }
                    }
                    val playing by viewModel.controllerState.collectAsStateWithLifecycle()
                    // A dialog or a sheet is a window of its own, so this one losing its focus means one is
                    // open; it, and the keyboard, are being used and must not be covered.
                    val inFront = LocalWindowInfo.current.isWindowFocused
                    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                    LaunchedEffect(playing.isPlaying, isShowNowPlaylistScreen, isInFullscreen, inFront, keyboardOpen) {
                        if (!playing.isPlaying || isShowNowPlaylistScreen || isInFullscreen || !inFront || keyboardOpen) return@LaunchedEffect
                        TvIdle.lastKeyAt = currentTimeMillisNow()
                        while (true) {
                            kotlinx.coroutines.delay(5_000)
                            if (currentTimeMillisNow() - TvIdle.lastKeyAt >= TV_PLAYER_AFTER_IDLE_MS) {
                                isShowNowPlaylistScreen = true
                                return@LaunchedEffect
                            }
                        }
                    }
                }

                if (isShowNowPlaylistScreen && !isTabletLandscape) {
                    ForceDarkContent {
                        NowPlayingScreen(
                            navController = navController,
                        ) {
                            isShowNowPlaylistScreen = false
                        }
                    }
                }

                if (showYouTubeSessionExpiredDialog) {
                    AlertDialog(
                        onDismissRequest = viewModel::dismissYouTubeSessionExpired,
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    viewModel.dismissYouTubeSessionExpired()
                                    // On a phone the player is a full-screen sheet and would hide the login page.
                                    isShowNowPlaylistScreen = false
                                    navController.navigate(LoginDestination) { launchSingleTop = true }
                                },
                            ) {
                                Text(
                                    stringResource(Res.string.youtube_session_expired_sign_in),
                                    color = LocalContentColor.current,
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = viewModel::dismissYouTubeSessionExpired) {
                                Text(
                                    stringResource(Res.string.later),
                                    color = LocalContentColor.current,
                                )
                            }
                        },
                        title = {
                            Text(
                                stringResource(Res.string.youtube_session_expired_title),
                                style = typo().titleSmall,
                            )
                        },
                        text = {
                            Text(stringResource(Res.string.youtube_session_expired_message))
                        },
                    )
                }

                if (sleepTimerState.isDone) {
                    Logger.w("MainActivity", "Sleep Timer Done: $sleepTimerState")
                    AlertDialog(
                        onDismissRequest = {
                            viewModel.stopSleepTimer()
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                viewModel.stopSleepTimer()
                            }) {
                                Text(
                                    stringResource(Res.string.ok),
                                    style = typo().bodySmall,
                                )
                            }
                        },
                        text = {
                            Text(
                                stringResource(Res.string.sleep_timer_off),
                                style = typo().labelSmall,
                            )
                        },
                        title = {
                            Text(
                                stringResource(Res.string.good_night),
                                style = typo().bodySmall,
                            )
                        },
                    )
                }


                if (showDesktopNotificationPermissionDialog) {
                    var doNotShowAgain by remember { mutableStateOf(false) }
                    val dismissPermissionDialog = { onDismissDesktopNotificationPermissionDialog(doNotShowAgain) }
                    AlertDialog(
                        onDismissRequest = {
                            dismissPermissionDialog()
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    onOpenDesktopNotificationSettings(doNotShowAgain)
                                },
                            ) {
                                Text(
                                    stringResource(Res.string.settings),
                                    style = typo().bodySmall,
                                )
                            }
                        },
                        dismissButton =
                            {
                                TextButton(onClick = dismissPermissionDialog) {
                                    Text(
                                        stringResource(Res.string.cancel),
                                        style = typo().bodySmall,
                                    )
                                }
                            },
                        title = {
                            Text(
                                stringResource(Res.string.notification),
                                style = typo().labelSmall,
                            )
                        },
                        text = {
                            Column {
                                Text(
                                    stringResource(Res.string.this_app_needs_to_access_your_notification),
                                    style = typo().bodySmall,
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier =
                                        Modifier
                                            .clickable { doNotShowAgain = !doNotShowAgain }
                                            .fillMaxWidth(),
                                ) {
                                    Checkbox(
                                        checked = doNotShowAgain,
                                        onCheckedChange = { doNotShowAgain = it },
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        stringResource(Res.string.do_not_show_again),
                                        style = typo().bodySmall,
                                    )
                                }
                            }
                        },
                    )
                }
            },
        )
    }
}

/** With the 24dp the pages keep themselves, the 48dp a TV may cut off. */
private val TV_PAGE_SIDE = 24.dp

/** How long a TV is left alone, while music plays, before the player opens by itself. */
private const val TV_PLAYER_AFTER_IDLE_MS = 90_000L

/** How recent a key press must be for a song change to count as the person's own choice. */
private const val TV_PLAYER_AFTER_CHOICE_MS = 4_000L

/**
 * The second tap of a quick double tap lands on the page the first one just left, and opened it
 * twice. A press this soon after a page change is not for the page that is leaving.
 */
private fun Modifier.ignorePressesJustAfter(lastNavigation: State<TimeSource.Monotonic.ValueTimeMark?>): Modifier =
    pointerInput(lastNavigation) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && lastNavigation.value?.let { it.elapsedNow() < 300.milliseconds } == true) {
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }
