package com.maxrave.simpmusic.ui.component

import com.maxrave.simpmusic.extension.currentTimeMillisNow
import kotlin.concurrent.Volatile
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import com.maxrave.simpmusic.recommendation.StreamPrewarmer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.maxrave.simpmusic.expect.ui.isTelevision

/*
 * A floating header and the page under it, for a TV remote.
 *
 * Most screens here float their header over a page that scrolls underneath it, so the page starts
 * at the top of the screen, level with the header or above it. Compose's arrow-key focus search only
 * takes a group as a candidate for Down when its top edge is BELOW the focused item's, so from the
 * header Down found nothing and focus never reached the page (Home, Search and Library on the Google
 * TV Streamer, 2026-11-21). A text field makes it worse: it keeps Down for its cursor.
 *
 * So the header hands the key over by name: [tvPage] marks the page, [tvDownTo] goes on the header.
 * Only on a TV; elsewhere both do nothing but mark the group.
 */

/** Marks the page a header's Down key leads to. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun Modifier.tvPage(page: FocusRequester): Modifier =
    focusRequester(page)
        // The same page under a name the app's own bars know (see [TvPageFocus]).
        .focusRequester(TvPageFocus.requester)
        // Coming back to the page returns to the card it was left on, not to its first one.
        .focusRestorer()
        .focusGroup()

/**
 * The page of whichever screen is showing, for the bars that sit outside every screen: the TV's
 * top bar above it and the mini player below. Arrow-key focus search judges by geometry alone, and
 * with the page running under both bars it went from the top bar straight to the mini player and
 * back, skipping the page between them (seen on the Google TV Streamer, 2026-11-23: Down from the
 * Search tab landed on the mini player, Up from the mini player on the top bar). Those two hand
 * the key to the page by this name instead.
 */
object TvPageFocus {
    val requester = FocusRequester()

    /**
     * A screen's own header, where Down from the top bar should stop before the page: Search's
     * field, which the page name alone skipped (Down from the Search tab landed on the first mood
     * card, and the field took Down, Up, Up to reach; seen 2026-11-23).
     */
    val header = FocusRequester()

    /**
     * Whatever screen is showing, for the many that mark no page of their own. An artist's page
     * runs its picture up under the top bar, so Down from the bar found nothing by geometry and the
     * page could not be entered with a remote at all (seen 2026-11-23).
     */
    val content = FocusRequester()

    /** Whether the remote is inside the screen rather than on a bar; written by [tvContent]. */
    @Volatile
    var inContent: Boolean = false

    /** When the remote last left the screen (a page closing under it counts). */
    @Volatile
    var leftContentAt: Long = 0L
}

/** Marks the area every screen is drawn in (see [TvPageFocus.content]). */
fun Modifier.tvContent(): Modifier =
    onFocusChanged {
        if (TvPageFocus.inContent && !it.hasFocus) TvPageFocus.leftContentAt = currentTimeMillisNow()
        TvPageFocus.inContent = it.hasFocus
    }.focusRequester(TvPageFocus.content)
        .focusGroup()

/**
 * Down from the app's top bar: the screen's header if it marked one, else its page, else whatever
 * the screen has, each asked in turn until one takes the remote (see [tvTake]).
 */
@Composable
fun Modifier.tvDownToScreen(): Modifier {
    if (!isTelevision()) return this
    return onPreviewKeyEvent { event ->
        event.type == KeyEventType.KeyDown &&
            event.key == Key.DirectionDown &&
            (
                TvPageFocus.header.tvTake() ||
                    TvPageFocus.requester.tvTake() ||
                    TvPageFocus.content.tvTake()
            )
    }
}

/** Up from here leads to [page]; the counterpart of [tvDownTo], for what sits below a page. */
@Composable
fun Modifier.tvUpTo(page: FocusRequester): Modifier {
    if (!isTelevision()) return this
    return onPreviewKeyEvent { event ->
        event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp && page.tvTake()
    }
}

/**
 * On a TV, Down from anything inside this header moves focus into [page]. When the page is not on
 * screen its requester is unattached and throws; the key then takes its normal course.
 */
@Composable
fun Modifier.tvDownTo(page: FocusRequester): Modifier {
    if (!isTelevision()) return this
    return onPreviewKeyEvent { event ->
        event.type == KeyEventType.KeyDown &&
            event.key == Key.DirectionDown &&
            page.tvTake()
    }
}

/**
 * Whether this device is a TV, for code that is not composable. A device does not stop being a TV,
 * so the theme writes it once on its first composition ([isTelevision] needs a composition to ask).
 */
object TvDevice {
    @Volatile
    var isTv: Boolean = false
}

/**
 * `focusable()` everywhere but on a TV. The scrolling (marquee) text lines are focusable so a
 * keyboard can reach them; with a remote each one was an extra stop inside its own row, where OK
 * does nothing. Not composable, so it can stand wherever `focusable()` stood.
 */
fun Modifier.focusableUnlessTv(): Modifier = if (TvDevice.isTv) this else focusable()

/**
 * Which face of Home a TV shows. On a phone Music and Podcasts are chips on Home; on a TV the chip
 * row is gone (two rows of controls above the page was one too many to steer with a remote) and
 * the two are tabs in the top bar, which lives outside Home and so needs the state here.
 */
object TvHomeMode {
    var podcasts by androidx.compose.runtime.mutableStateOf(false)

    /** The Audiobooks tab. Never true together with [podcasts]. */
    var audiobooks by androidx.compose.runtime.mutableStateOf(false)
}

/** When the remote was last used, for the TV's idle behaviour (the player opening by itself). */
object TvIdle {
    @Volatile
    var lastKeyAt: Long = 0L

    /** When OK was last pressed: only that chooses a song, moving about does not. */
    @Volatile
    var lastOkAt: Long = 0L

    /** Called for every key, from whichever window has it. */
    fun stamp(event: KeyEvent) {
        if (event.type != KeyEventType.KeyDown) return
        lastKeyAt = currentTimeMillisNow()
        if (event.isOk()) lastOkAt = lastKeyAt
    }
}

/** The remote's OK, or a keyboard's Enter. */
fun KeyEvent.isOk(): Boolean = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter

/**
 * A text field the remote passes over like any other row: OK opens it for typing. Focus alone used
 * to open the keyboard, over half the screen, on the way to what is under the field.
 * Off a TV it is only a box around [field].
 */
@Composable
fun TvTypeOnOk(
    modifier: Modifier = Modifier,
    field: @Composable (Modifier) -> Unit,
) {
    if (!isTelevision()) {
        Box(modifier) { field(Modifier) }
        return
    }
    var typing by remember { mutableStateOf(false) }
    var wasFocused by remember { mutableStateOf(false) }
    val requester = remember { FocusRequester() }
    Box(modifier.clip(RoundedCornerShape(8.dp)).clickable { typing = true }) {
        field(
            Modifier
                .focusRequester(requester)
                .onFocusChanged {
                    if (wasFocused && !it.hasFocus) typing = false
                    wasFocused = it.hasFocus
                }.focusProperties { canFocus = typing },
        )
    }
    LaunchedEffect(typing) { if (typing) requester.tvTake() }
}

/** A Material slider takes Up and Down as well as Left and Right; on a TV those two leave it. */
@Composable
fun Modifier.tvSlider(): Modifier {
    if (!isTelevision()) return this
    val focus = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        val direction =
            when (event.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> return@onPreviewKeyEvent false
            }
        if (event.type == KeyEventType.KeyDown) focus.moveFocus(direction)
        true
    }
}

/** Gets a song's stream ready once the remote has rested on its row for a moment. */
@Composable
fun Modifier.tvPrewarm(videoId: String?): Modifier {
    if (!isTelevision() || videoId.isNullOrEmpty()) return this
    val prewarmer: StreamPrewarmer = koinInject()
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused, videoId) {
        if (!focused) return@LaunchedEffect
        delay(500)
        prewarmer.prewarm(listOf(videoId))
    }
    return onFocusChanged { focused = it.hasFocus }
}

/**
 * Asks for focus and says whether anything took it. A requester that no node carries answers false
 * (older Compose threw; this one only logs), and so does a group with nothing focusable in it.
 * Counting "did not throw" as taken is what left Down dead on an artist's page: the first, absent
 * target was believed and the key was swallowed (2026-11-23).
 */
fun FocusRequester.tvTake(): Boolean = runCatching { requestFocus() }.getOrDefault(false)
