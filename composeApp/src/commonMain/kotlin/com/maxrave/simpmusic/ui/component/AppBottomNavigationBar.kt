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

package com.maxrave.simpmusic.ui.component

import simpmusic.composeapp.generated.resources.tv_now_playing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.currentBackStackEntryAsState
import com.maxrave.simpmusic.extension.greyScale
import com.maxrave.simpmusic.ui.navigation.destination.home.AnalyticsDestination
import com.maxrave.simpmusic.ui.navigation.destination.home.HomeDestination
import com.maxrave.simpmusic.ui.navigation.destination.library.LibraryDestination
import com.maxrave.simpmusic.ui.navigation.destination.library.MixForYouDestination
import com.maxrave.simpmusic.ui.navigation.destination.search.SearchDestination
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import com.maxrave.simpmusic.ui.icon.Headphones
import com.maxrave.simpmusic.ui.icon.RssFeed
import com.maxrave.simpmusic.ui.icon.Settings
import com.maxrave.simpmusic.ui.icon.SimpIcons
import simpmusic.composeapp.generated.resources.*
import kotlin.math.roundToInt
import kotlin.reflect.KClass

/**
 * The phone bottom bar with liquid glass OFF: the same floating capsule-and-FAB form as the glass
 * bar, drawn flat. One capsule of tabs (Search stays out — it is the round button beside it, the
 * same split the glass bar makes), a sliding rounded indicator instead of the frosted blob, solid
 * theme surfaces instead of refraction. Geometry mirrors the glass bar so switching the setting
 * changes the material, not the layout: 96dp tab cap, 64dp bar, 56dp indicator and FAB.
 */
@Composable
fun AppBottomNavigationBar(
    startDestination: Any = HomeDestination,
    navController: NavController,
    showAnalyticsTab: Boolean = false,
    showMixForYouTab: Boolean = false,
    reloadDestinationIfNeeded: (KClass<*>) -> Unit = { _ -> },
) {
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    // `ordinal` identifies a tab, it is NOT the position — Mix for you and Analytics sit before
    // Library here while keeping the ordinal they were declared with, so that the numbering stays
    // stable whether or not those tabs are present.
    val bottomNavScreens =
        listOfNotNull(
            BottomNavScreen.Home,
            BottomNavScreen.MixForYou.takeIf { showMixForYouTab },
            BottomNavScreen.Analytics.takeIf { showAnalyticsTab },
            BottomNavScreen.Library,
            BottomNavScreen.Search,
        )
    var selectedIndex by rememberSaveable {
        mutableIntStateOf(
            when (startDestination) {
                is HomeDestination -> BottomNavScreen.Home.ordinal
                is SearchDestination -> BottomNavScreen.Search.ordinal
                is LibraryDestination -> BottomNavScreen.Library.ordinal
                is AnalyticsDestination -> BottomNavScreen.Analytics.ordinal
                is MixForYouDestination -> BottomNavScreen.MixForYou.ordinal
                else -> BottomNavScreen.Home.ordinal // Default to Home if not recognized
            },
        )
    }
    // A tab can disappear from the list under the user: tracking gets turned off while Analytics is
    // selected, or the YouTube session ends while Mix for you is. Fall back to Home in both cases so
    // nothing is left highlighted.
    LaunchedEffect(showAnalyticsTab, showMixForYouTab) {
        if ((!showAnalyticsTab && selectedIndex == BottomNavScreen.Analytics.ordinal) ||
            (!showMixForYouTab && selectedIndex == BottomNavScreen.MixForYou.ordinal)
        ) {
            selectedIndex = BottomNavScreen.Home.ordinal
        }
    }
    // The page on screen decides the highlight, however it was reached: Back, a link, the system.
    LaunchedEffect(currentBackStackEntry) {
        val page = currentBackStackEntry?.destination ?: return@LaunchedEffect
        bottomNavScreens.firstOrNull { page.hasRoute(it.destination::class) }?.let { selectedIndex = it.ordinal }
    }
    val selectTab: (BottomNavScreen) -> Unit = { screen ->
        if (selectedIndex == screen.ordinal) {
            if (currentBackStackEntry?.destination?.hierarchy?.any {
                    it.hasRoute(screen.destination::class)
                } == true
            ) {
                reloadDestinationIfNeeded(screen.destination::class)
            } else if (!navController.popBackStack(screen.destination, inclusive = false)) {
                // From a page opened inside the tab, back to its first page rather than a second copy of it.
                navController.navigate(screen.destination)
            }
        } else {
            selectedIndex = screen.ordinal
            navController.navigate(screen.destination) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    // Full-width tab row in streaming-app order: Home, Search, Your Library, then the optional tabs.
    val streamTabs =
        listOfNotNull(
            BottomNavScreen.Home,
            BottomNavScreen.Search,
            BottomNavScreen.Library,
            BottomNavScreen.MixForYou.takeIf { showMixForYouTab },
            BottomNavScreen.Analytics.takeIf { showAnalyticsTab },
        )
    val pageBackground = MaterialTheme.colorScheme.background

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                // Content fades into black under the tabs instead of meeting a hard bar edge.
                .background(
                    Brush.verticalGradient(
                        0f to pageBackground.copy(alpha = 0.9f),
                        0.3f to pageBackground,
                        1f to pageBackground,
                    ),
                ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(NavigationBarDefaults.windowInsets)
                    .height(StreamBarHeight)
                    .padding(top = 6.dp),
        ) {
            streamTabs.forEach { screen ->
                StreamTab(
                    screen = screen,
                    selected = selectedIndex == screen.ordinal,
                    onClick = { selectTab(screen) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private val StreamBarHeight = 64.dp

/** One tab: icon over a small label, white when selected and grey otherwise, with no indicator. */
@Composable
private fun StreamTab(
    screen: BottomNavScreen,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "streamTabColor",
    )
    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides color) {
            Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) { screen.icon() }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text =
                if (screen == BottomNavScreen.Library) {
                    stringResource(Res.string.your_library)
                } else {
                    stringResource(screen.title)
                },
            style =
                typo().bodySmall.copy(
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                ),
            color = color,
            maxLines = 1,
        )
    }
}

/**
 * The flat capsule of tabs. Like the glass tab bar it can be handed any width from the folded
 * [CollapsedBarSize] circle up to its full width: the surface follows that width, the tabs keep
 * their full-width layout and are uncovered from the start edge, and folded it shows
 * [collapsedContent] instead.
 */
@Composable
internal fun FlatTabBar(
    tabs: List<BottomNavScreen>,
    selectedIndex: Int,
    availableWidth: Dp,
    onTabSelected: (BottomNavScreen) -> Unit,
    modifier: Modifier = Modifier,
    collapsedContent: (@Composable () -> Unit)? = null,
) {
    val capsuleColor = MaterialTheme.colorScheme.surfaceContainer
    val indicatorColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val tabWidth = flatTabWidth(tabs.size, availableWidth)
    val fullWidth = tabWidth * tabs.size + CapsuleInset * 2
    val selectedPosition = tabs.indexOfFirst { it.ordinal == selectedIndex }
    // Where a finger is holding the indicator, in tabs (0f = first); null when nobody is.
    var dragPosition by remember { mutableStateOf<Float?>(null) }
    val indicatorOffset by animateDpAsState(
        tabWidth * (dragPosition ?: selectedPosition.coerceAtLeast(0).toFloat()),
        // Under the finger while dragging; on release it springs to the tab it was let go on.
        animationSpec = if (dragPosition != null) snap() else spring(visibilityThreshold = Dp.VisibilityThreshold),
        label = "flatBarIndicator",
    )
    // The tab under the indicator lights up as it is dragged across.
    val activePosition = dragPosition?.roundToInt() ?: selectedPosition
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    Box(
        modifier =
            modifier
                .height(FlatBarHeight)
                .width(fullWidth)
                // Also what cuts the full-width tabs down to the surface while the bar is folding.
                .clip(RoundedCornerShape(FlatBarHeight / 2))
                .background(capsuleColor),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.matchParentSize().unfoldingTabs(fullWidth, clipShape = null)) {
            Box(
                modifier =
                    Modifier
                        .wrapContentSize(Alignment.CenterStart, unbounded = true)
                        .size(fullWidth, FlatBarHeight)
                        .padding(horizontal = CapsuleInset)
                        // Press and drag along the tabs to slide the indicator; letting go selects the
                        // tab it rests on. Once the drag starts it cancels the tab's own click.
                        .pointerInput(tabs, tabWidth, isLtr) {
                            fun positionAt(x: Float): Float {
                                val fromStart = if (isLtr) x else size.width - x
                                return (fromStart / tabWidth.toPx() - 0.5f).coerceIn(0f, tabs.lastIndex.toFloat())
                            }
                            detectHorizontalDragGestures(
                                onDragStart = { dragPosition = positionAt(it.x) },
                                onDragEnd = {
                                    val target = dragPosition?.roundToInt()?.let(tabs::get)
                                    dragPosition = null
                                    if (target != null && target.ordinal != selectedIndex) onTabSelected(target)
                                },
                                onDragCancel = { dragPosition = null },
                            ) { change, _ ->
                                change.consume()
                                dragPosition = positionAt(change.position.x)
                            }
                        },
                contentAlignment = Alignment.CenterStart,
            ) {
                // The sliding indicator — the flat stand-in for the glass bar's frosted blob. Hidden
                // while Search (a non-capsule tab) is the selection, so nothing sits half-lit.
                if (activePosition >= 0) {
                    Box(
                        modifier =
                            Modifier
                                .offset(x = indicatorOffset)
                                .size(width = tabWidth, height = FlatIndicatorHeight)
                                .clip(RoundedCornerShape(FlatIndicatorHeight / 2))
                                .background(indicatorColor),
                    )
                }
                Row {
                    tabs.forEachIndexed { position, screen ->
                        val selected = position == activePosition
                        val contentColor =
                            if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        Column(
                            modifier =
                                Modifier
                                    .width(tabWidth)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(FlatIndicatorHeight / 2))
                                    .clickable { onTabSelected(screen) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            CompositionLocalProvider(LocalContentColor provides contentColor) {
                                screen.icon()
                            }
                            Text(
                                stringResource(screen.title),
                                style = typo().bodySmall,
                                color = contentColor,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        if (collapsedContent != null) {
            Box(Modifier.matchParentSize().foldedCircle(fullWidth), contentAlignment = Alignment.Center) {
                collapsedContent()
            }
        }
    }
}

/** The flat round Search button beside [FlatTabBar], lit while Search is the selected tab. */
@Composable
internal fun FlatSearchButton(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .size(FlatIndicatorHeight)
                .clip(CircleShape)
                .background(
                    if (selected) {
                        MaterialTheme.colorScheme.surfaceContainerHighest
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                ).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides
                if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
        ) {
            BottomNavScreen.Search.icon()
        }
    }
}

// Mirrors the glass tab bar's geometry (TabWidth/BarHeight/BlobHeight/BarInset in
// LiquidGlassTabBar.android.kt) so the two bars are one form in two materials.
private val FlatTabWidth = 96.dp
private val FlatBarHeight = 64.dp
private val FlatIndicatorHeight = 56.dp
private val CapsuleInset = 6.dp

// Every tab the same width, capped so two tabs on a wide screen do not stretch into slabs — the
// same budget rule as the glass tab bar.
private fun flatTabWidth(
    tabsCount: Int,
    availableWidth: Dp,
): Dp = ((availableWidth - CapsuleInset * 2) / tabsCount).coerceAtMost(FlatTabWidth)

/** Full width of [FlatTabBar] for [tabsCount] tabs given [availableWidth]. */
internal fun flatTabBarWidth(
    tabsCount: Int,
    availableWidth: Dp,
): Dp = flatTabWidth(tabsCount, availableWidth) * tabsCount + CapsuleInset * 2

// The phone bar folds into one circle at its start edge (LiquidGlassAppBottomNavigationBar). Both
// tab bars accept any width between this and their full width and fold by it.
internal val CollapsedBarSize = 48.dp

// 0 at the folded circle, 1 at [fullWidth], read off the width the bar was actually handed.
private fun Density.foldProgress(
    width: Int,
    fullWidth: Dp,
): Float {
    val folded = CollapsedBarSize.roundToPx()
    return ((width - folded).toFloat() / (fullWidth.roundToPx() - folded).coerceAtLeast(1)).coerceIn(0f, 1f)
}

/**
 * For a tab bar's tabs, laid out at the bar's [fullWidth] while the bar itself may be narrower.
 * They fade in once the folded circle's icon has gone, stay unplaced (so untappable) before that,
 * and while the bar folds they are clipped to [clipShape] — null when the surface clips already.
 */
internal fun Modifier.unfoldingTabs(
    fullWidth: Dp,
    clipShape: Shape?,
): Modifier =
    layout { measurable, constraints ->
        val progress = foldProgress(constraints.maxWidth, fullWidth)
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height) {
            val tabsAlpha = ((progress - 0.3f) / 0.7f).coerceIn(0f, 1f)
            if (tabsAlpha > 0f) {
                placeable.placeRelativeWithLayer(0, 0) {
                    alpha = tabsAlpha
                    if (clipShape != null) {
                        // Only mid-fold, so whatever bulges out of the bar at rest still can.
                        clip = progress < 1f
                        shape = clipShape
                    }
                }
            }
        }
    }

/** For the folded circle's content: a [CollapsedBarSize] square at the bar's start, faded out as it unfolds. */
internal fun Modifier.foldedCircle(fullWidth: Dp): Modifier =
    layout { measurable, constraints ->
        val progress = foldProgress(constraints.maxWidth, fullWidth)
        val size = CollapsedBarSize.roundToPx()
        val placeable = measurable.measure(Constraints.fixed(size, size))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val circleAlpha = (1f - progress / 0.4f).coerceIn(0f, 1f)
            // Unplaced once gone, so the open bar has nothing over its first tab.
            if (circleAlpha > 0f) {
                placeable.placeRelativeWithLayer(0, (constraints.maxHeight - size) / 2) {
                    alpha = circleAlpha
                }
            }
        }
    }

@Composable
fun AppNavigationRail(
    startDestination: Any = HomeDestination,
    navController: NavController,
    showAnalyticsTab: Boolean = false,
    showMixForYouTab: Boolean = false,
    // A TV shows the same tabs as a bar across the top, the way Spotify's TV app does.
    topBar: Boolean = false,
    modifier: Modifier = Modifier,
    /** The playing song's cover, for the TV bar's way back to the player; null with nothing playing. */
    nowPlayingCover: String? = null,
    onNowPlaying: () -> Unit = {},
    reloadDestinationIfNeeded: (KClass<*>) -> Unit = { _ -> },
) {
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    // See the note in AppBottomNavigationBar: `ordinal` is the tab's identity, not its position.
    val bottomNavScreens =
        if (topBar) {
            // Spotify's order: Home, Search, Your Library.
            listOfNotNull(
                BottomNavScreen.Home,
                BottomNavScreen.Search,
                BottomNavScreen.Library,
                BottomNavScreen.MixForYou.takeIf { showMixForYouTab },
                BottomNavScreen.Analytics.takeIf { showAnalyticsTab },
            )
        } else {
            listOfNotNull(
                BottomNavScreen.Home,
                BottomNavScreen.MixForYou.takeIf { showMixForYouTab },
                BottomNavScreen.Analytics.takeIf { showAnalyticsTab },
                BottomNavScreen.Library,
                BottomNavScreen.Search,
            )
        }
    var selectedIndex by rememberSaveable {
        mutableIntStateOf(
            when (startDestination) {
                is HomeDestination -> BottomNavScreen.Home.ordinal
                is SearchDestination -> BottomNavScreen.Search.ordinal
                is LibraryDestination -> BottomNavScreen.Library.ordinal
                is AnalyticsDestination -> BottomNavScreen.Analytics.ordinal
                is MixForYouDestination -> BottomNavScreen.MixForYou.ordinal
                else -> BottomNavScreen.Home.ordinal // Default to Home if not recognized
            },
        )
    }
    // A tab can disappear from the list under the user: tracking gets turned off while Analytics is
    // selected, or the YouTube session ends while Mix for you is. Fall back to Home in both cases so
    // nothing is left highlighted.
    LaunchedEffect(showAnalyticsTab, showMixForYouTab) {
        if ((!showAnalyticsTab && selectedIndex == BottomNavScreen.Analytics.ordinal) ||
            (!showMixForYouTab && selectedIndex == BottomNavScreen.MixForYou.ordinal)
        ) {
            selectedIndex = BottomNavScreen.Home.ordinal
        }
    }
    // The highlight follows the page, so Back moves it too and does not leave it on the tab just left.
    LaunchedEffect(currentBackStackEntry) {
        val page = currentBackStackEntry?.destination ?: return@LaunchedEffect
        bottomNavScreens.firstOrNull { page.hasRoute(it.destination::class) }?.let { selectedIndex = it.ordinal }
    }
    val open: (BottomNavScreen) -> Unit = { screen ->
        if (selectedIndex == screen.ordinal) {
            if (currentBackStackEntry?.destination?.hierarchy?.any {
                    it.hasRoute(screen.destination::class)
                } == true
            ) {
                reloadDestinationIfNeeded(
                    screen.destination::class,
                )
            } else if (!navController.popBackStack(screen.destination, inclusive = false)) {
                // From a page opened inside the tab, the tab goes back to its own first page.
                navController.navigate(screen.destination)
            }
        } else {
            selectedIndex = screen.ordinal
            navController.navigate(screen.destination) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }
    }
    if (topBar) {
        // On Home itself, not on a page opened from it: from there the two tabs have to go back first.
        val atHomePage = currentBackStackEntry?.destination?.hasRoute(HomeDestination::class) == true
        Row(
            modifier =
                modifier
                    .fillMaxWidth()
                    .height(TvTopBarHeight)
                    // Down from any tab leads into the page, not past it to the mini player.
                    .tvDownToScreen()
                    .padding(start = TvOverscanSide, end = TvOverscanSide, top = TvOverscanTop),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The name over a cyan bar: the mark the owner's TV apps share (Watch, شبکه نمایش خانگی).
            androidx.compose.foundation.layout.Column(Modifier.width(TvTopBarSide)) {
                Text("Listen", style = typo().labelMedium.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold), color = Color.White)
                Spacer(Modifier.height(3.dp))
                androidx.compose.foundation.layout.Box(Modifier.width(30.dp).height(2.dp).background(Color(0xFF3DBEEC)))
            }
            // The tabs share whatever the two ends leave. Measured after them (weight), so a long tab
            // list is what gives way, never Settings: with six tabs the bar is ~1010dp on a 960dp TV,
            // and Settings used to be squeezed into a 16dp sliver.
            // In a language with long names the row scrolls to the tab the remote is on.
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
            bottomNavScreens.forEach { screen ->
                // Home has two faces on a TV, music and podcasts, each a tab of its own here; on a
                // phone they are chips on Home itself.
                val onHome = selectedIndex == BottomNavScreen.Home.ordinal
                val selected = selectedIndex == screen.ordinal && !(screen == BottomNavScreen.Home && (TvHomeMode.podcasts || TvHomeMode.audiobooks))
                Row(
                    modifier =
                        Modifier
                            .padding(horizontal = TvTabGap)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                // Coming from Podcasts or Audiobooks, Home only turns back to music;
                                // pressed while it is already there, it deals new shelves.
                                val turned = screen == BottomNavScreen.Home && (TvHomeMode.podcasts || TvHomeMode.audiobooks)
                                if (turned) {
                                    TvHomeMode.podcasts = false
                                    TvHomeMode.audiobooks = false
                                }
                                if (!turned || !atHomePage) open(screen)
                            }.padding(horizontal = TvTabPadding, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // The icon and label follow one colour: full for the open tab, grey for the rest.
                    CompositionLocalProvider(
                        LocalContentColor provides
                            MaterialTheme.colorScheme.onSurface.copy(alpha = if (selected) 1f else 0.6f),
                    ) {
                        Text(
                            stringResource(screen.title),
                            style = typo().labelMedium.copy(fontSize = 15.sp),
                            color = LocalContentColor.current,
                        )
                    }
                }
                if (screen == BottomNavScreen.Home) {
                    val podcastsSelected = onHome && TvHomeMode.podcasts
                    Row(
                        modifier =
                            Modifier
                                .padding(horizontal = TvTabGap)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    TvHomeMode.audiobooks = false
                                    TvHomeMode.podcasts = true
                                    if (!atHomePage) open(BottomNavScreen.Home)
                                }.padding(horizontal = TvTabPadding, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompositionLocalProvider(
                            LocalContentColor provides
                                MaterialTheme.colorScheme.onSurface.copy(alpha = if (podcastsSelected) 1f else 0.6f),
                        ) {
                            Text(stringResource(Res.string.podcasts), style = typo().labelMedium.copy(fontSize = 15.sp), color = LocalContentColor.current)
                        }
                    }
                    val audiobooksSelected = onHome && TvHomeMode.audiobooks
                    Row(
                        modifier =
                            Modifier
                                .padding(horizontal = TvTabGap)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    TvHomeMode.podcasts = false
                                    TvHomeMode.audiobooks = true
                                    if (!atHomePage) open(BottomNavScreen.Home)
                                }.padding(horizontal = TvTabPadding, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CompositionLocalProvider(
                            LocalContentColor provides
                                MaterialTheme.colorScheme.onSurface.copy(alpha = if (audiobooksSelected) 1f else 0.6f),
                        ) {
                            Text(stringResource(Res.string.audiobooks), style = typo().labelMedium.copy(fontSize = 15.sp), color = LocalContentColor.current)
                        }
                    }
                }
            }
            }
            // Settings, in a box as wide as the name on the left so the tabs sit on the screen's centre.
            // Drawn like a tab (same icon size, padding and grey/white), only without a label.
            val onSettings =
                currentBackStackEntry?.destination?.hierarchy?.any {
                    it.hasRoute(com.maxrave.simpmusic.ui.navigation.destination.home.SettingsDestination::class)
                } == true
            Row(Modifier.width(TvTopBarSide), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                if (nowPlayingCover != null) {
                    // The way back to the player from any page.
                    androidx.compose.foundation.layout.Box(
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onNowPlaying).padding(6.dp),
                    ) {
                        coil3.compose.AsyncImage(
                            model = nowPlayingCover,
                            contentDescription = stringResource(Res.string.tv_now_playing),
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.size(28.dp).clip(RoundedCornerShape(4.dp)),
                        )
                    }
                }
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { navController.navigate(com.maxrave.simpmusic.ui.navigation.destination.home.SettingsDestination) }
                        .padding(horizontal = TvTabPadding, vertical = 8.dp),
                ) {
                    androidx.compose.material3.Icon(
                        SimpIcons.Settings,
                        contentDescription = stringResource(Res.string.settings),
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (onSettings) 1f else 0.6f),
                    )
                }
            }
        }
        return
    }
    // Transparent, not the default `surface`: the rail sits on the Desktop window (pure black/white)
    // and on the page background on tablets, and must read as part of whatever is behind it.
    NavigationRail(containerColor = Color.Transparent) {
        Spacer(Modifier.height(16.dp))
        Image(
            painter = painterResource(Res.drawable.circle_app_icon),
            contentDescription = null,
            modifier =
                Modifier
                    .padding(horizontal = 16.dp)
                    .size(48.dp),
        )
        Spacer(Modifier.weight(1f))
        bottomNavScreens.forEach { screen ->
            NavigationRailItem(
                icon = screen.icon,
                label = {
                    Text(
                        stringResource(screen.title),
                        style =
                            if (selectedIndex == screen.ordinal) {
                                typo().bodySmall
                            } else {
                                typo().bodySmall.greyScale()
                            },
                    )
                },
                selected = selectedIndex == screen.ordinal,
                onClick = { open(screen) },
            )
        }
        Spacer(Modifier.height(32.dp))
    }
}

/** Where the TV's top bar ends and the page begins. */
val TvTopBarHeight = 72.dp

/** What a TV may cut off at its edges: nothing to read or press is drawn there. */
val TvOverscanSide = 48.dp
val TvOverscanTop = 14.dp

/** Width kept at each end of the TV top bar (the name, Settings), so the tabs centre. */
private val TvTopBarSide = 96.dp

/** One tab of the TV top bar: space around it, inside it, and between its icon and label. */
private val TvTabGap = 2.dp
private val TvTabPadding = 12.dp
private val TvTabIconGap = 8.dp