package com.maxrave.simpmusic.ui.theme

import kotlin.concurrent.Volatile
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import kotlin.math.abs
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.geometry.Rect
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * The colour of focus on a TV: the theme's accent, set by AppTheme. The owner's rule (2026-11-23):
 * whatever the remote is on is painted in the theme's colour, so there is never a question of
 * where it is. A white outline on a dark page of white text and bright covers did not stand out.
 */
internal object TvFocusColor {
    @Volatile
    var accent: Color = Color(0xFF1ED760)
}

/**
 * What a `clickable` shows on a TV: the item the remote is on is filled with the accent. No outline: a thick frame looked crude, and next to the fill it said the same thing twice.
 *
 * The app-wide ripple paints focus as a 4% tint, which is right for a phone and invisible from a sofa.
 */
internal object TvFocusIndication : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = TvFocusNode(interactionSource)

    override fun equals(other: Any?): Boolean = other === this

    override fun hashCode(): Int = -7201
}

/**
 * Where on the screen the remote was when a page was opened from inside another.
 *
 * Coming back rebuilds the page at the same scroll position, with nothing focused. The card that was
 * pressed is then the one standing where it stood, so its place is all that has to be remembered, and
 * it works on every page without any of them naming their cards.
 */
internal object TvReturn {
    private val live = LinkedHashSet<TvFocusNode>()
    private val places = HashMap<String, Rect>()

    fun attach(node: TvFocusNode) {
        live += node
    }

    fun detach(node: TvFocusNode) {
        live -= node
    }

    /** OK was pressed on page [entryId]: keeps the place of whatever has the remote. */
    fun remember(entryId: String?) {
        val place = live.firstOrNull { it.focused }?.place() ?: return
        if (entryId != null) places[entryId] = place
    }

    /** Whether page [entryId] was left from a card. */
    fun knows(entryId: String): Boolean = entryId in places

    /** Lists hold still while the remote is walked back: the remembered place is a place on the screen. */
    var walking = false
        private set

    /**
     * Walks the remote from wherever [enter] puts it on the page to the card that stood where the
     * pressed one stood. It has to walk: a card draws its focus with a node that only exists once it
     * has been focused, so the others cannot be asked where they are.
     */
    suspend fun restore(
        entryId: String,
        focus: FocusManager,
        enter: () -> Boolean,
        interrupted: () -> Boolean,
    ): Boolean {
        val wanted = places.remove(entryId) ?: return false
        walking = true
        try {
            // The page is built again first.
            repeat(12) {
                delay(80)
                if (interrupted()) return true
                if (enter()) {
                    repeat(MAX_STEPS) {
                        delay(STEP_MS)
                        if (interrupted()) return true
                        val at = live.firstOrNull { it.focused }?.place() ?: return@repeat
                        if (abs(at.left - wanted.left) < SLACK_PX && abs(at.top - wanted.top) < SLACK_PX) return true
                        val sameRow = abs(at.center.y - wanted.center.y) < minOf(at.height, wanted.height) / 2
                        val direction =
                            when {
                                sameRow -> if (wanted.center.x > at.center.x) FocusDirection.Right else FocusDirection.Left
                                else -> if (wanted.center.y > at.center.y) FocusDirection.Down else FocusDirection.Up
                            }
                        if (!focus.moveFocus(direction)) return true
                    }
                    return true
                }
            }
            return false
        } finally {
            walking = false
        }
    }

    private const val MAX_STEPS = 16
    private const val STEP_MS = 40L
    private const val SLACK_PX = 12f
}

internal class TvFocusNode(
    private val interactionSource: InteractionSource,
) : Modifier.Node(),
    DrawModifierNode {
    var focused = false
        private set
    private var pressed = false

    override fun onAttach() {
        TvReturn.attach(this)
        coroutineScope.launch {
            var focusCount = 0
            var pressCount = 0
            interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is FocusInteraction.Focus -> focusCount++
                    is FocusInteraction.Unfocus -> focusCount--
                    is PressInteraction.Press -> pressCount++
                    is PressInteraction.Release, is PressInteraction.Cancel -> pressCount--
                }
                focused = focusCount > 0
                pressed = pressCount > 0
                invalidateDraw()
            }
        }
    }

    override fun onDetach() {
        TvReturn.detach(this)
        focused = false
        pressed = false
    }

    fun place(): Rect? = if (isAttached) runCatching { requireLayoutCoordinates().takeIf { it.isAttached }?.boundsInWindow() }.getOrNull() else null

    override fun ContentDrawScope.draw() {
        if (!focused && !pressed) {
            drawContent()
            return
        }
        // Small round things (an icon button) get a round fill, cards a softly rounded one.
        val radius = minOf(8.dp.toPx(), size.minDimension / 2)
        val corner = CornerRadius(radius, radius)
        val accent = TvFocusColor.accent
        // Filled, not grown: a row cuts whatever reaches past its first card's edge.
        drawRoundRect(accent.copy(alpha = 0.30f), cornerRadius = corner)
        drawContent()
        drawRoundRect(accent.copy(alpha = if (pressed) 0.38f else 0.22f), cornerRadius = corner)
    }
}

/**
 * Where a list puts the item the remote moves to, on a TV: its leading edge a fixed distance in
 * from the list's own, the way TV apps keep the focused row and card in one place and move the
 * page under it.
 *
 * The default only scrolls far enough for the item to be inside the list, and the lists here run
 * under a floating header, so the focused shelf ended up behind the header with nothing visibly
 * focused. [pivotPx] clears the header and leaves the shelf's title showing above its cards. In a
 * row the same distance keeps the previous card peeking in at the left.
 */
@OptIn(ExperimentalFoundationApi::class)
internal class TvBringIntoViewSpec(
    private val pivotPx: Float,
    /** What covers the list's far end (the mini player): the focused item is kept clear of it. */
    private val coveredEndPx: Float = 0f,
) : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float,
    ): Float {
        if (TvReturn.walking) return 0f
        // An item too large to sit at the pivot goes as far in as still fits whole.
        val target = minOf(pivotPx, (containerSize - coveredEndPx - size).coerceAtLeast(0f))
        return offset - target
    }
}
