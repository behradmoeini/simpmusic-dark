package com.maxrave.simpmusic.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.maxrave.simpmusic.ui.theme.typo
import kotlin.math.abs

// Lyrics read from a sofa: the sung line is the largest and brightest thing on the page, and the page
// moves with the song.

/** The sung line's size. Every line is laid out at it and drawn smaller at rest, so none re-wraps as it grows. */
internal val TvLyricFontSize = 32.sp
internal val TvLyricLineHeight = 42.sp

private const val REST_SCALE = 0.72f
private const val REST_ALPHA = 0.38f
private const val FOCUS_MS = 350

/** The page's move to the next line: timed lyrics step with the singer, guessed ones drift. */
internal const val TV_STEP_MS = 450
internal const val TV_DRIFT_MS = 1_800

/** Where the first and the last line of a song are sung, as shares of its length (30 Persian songs, 2026-12-24). */
private const val FIRST_LINE_AT = 0.06
private const val LAST_LINE_AT = 0.91

/**
 * About when each line is sung, for lyrics that came without times: the lines share the sung part of the
 * song by how long they are to sing. Blank lines take no time and are never the current one.
 *
 * Checked against the real times of 30 songs: on the exact line 27% of the time, within one line 63%,
 * within two 83%. Good enough to turn the page by, not to point at one line: see [guessedFocus].
 */
internal fun guessedLineStarts(
    words: List<String>,
    totalMs: Long,
): List<TimedLineIndex> {
    if (totalMs <= 0L) return emptyList()
    val sung = words.mapIndexedNotNull { index, line -> line.count { it.isLetterOrDigit() }.takeIf { it > 0 }?.let { index to it } }
    if (sung.size < 2) return emptyList()
    val length = sung.dropLast(1).sumOf { it.second }
    var before = 0
    return sung.map { (index, letters) ->
        val share = FIRST_LINE_AT + (LAST_LINE_AT - FIRST_LINE_AT) * before / length
        before += letters
        TimedLineIndex(index, (totalMs * share).toLong())
    }
}

/** How much a line stands out when the place is a guess: the lines around it, fading outwards. */
internal fun guessedFocus(distance: Int): Float =
    when (abs(distance)) {
        0, 1 -> 1f
        2 -> 0.6f
        else -> 0f
    }

/** Lines leave the page by fading into [background] instead of being cut through at its edges. */
internal fun Modifier.fadedEdges(background: Color): Modifier =
    drawWithContent {
        drawContent()
        val fade = 56.dp.toPx().coerceAtMost(size.height / 4)
        val strip = Size(size.width, fade)
        drawRect(Brush.verticalGradient(listOf(background, Color.Transparent), endY = fade), size = strip)
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, background), startY = size.height - fade, endY = size.height),
            topLeft = Offset(0f, size.height - fade),
            size = strip,
        )
    }

/** Draws a line at [focus] between resting (small, dim) and sung (full size, white), growing from its own edge. */
@Composable
internal fun TvLyricFocus(
    text: String,
    focus: Float,
    content: @Composable BoxScope.() -> Unit,
) {
    val shown by animateFloatAsState(focus, tween(FOCUS_MS), label = "lyricFocus")
    val edge = if (rememberLyricLayoutDirection(text) == LayoutDirection.Rtl) 1f else 0f
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val scale = lerp(REST_SCALE, 1f, shown)
                scaleX = scale
                scaleY = scale
                alpha = lerp(REST_ALPHA, 1f, shown)
                transformOrigin = TransformOrigin(edge, 0.5f)
            },
        content = content,
    )
}

@Composable
internal fun TvLyricLine(
    words: String,
    romanizedWords: String?,
    translatedWords: String?,
    focus: Float,
) {
    TvLyricFocus(words, focus) {
        Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
            LyricText(
                text = words,
                modifier = Modifier.fillMaxWidth(),
                style = typo().headlineLarge.copy(fontSize = TvLyricFontSize, lineHeight = TvLyricLineHeight),
                color = Color.White,
            )
            listOfNotNull(romanizedWords, translatedWords).forEach {
                LyricText(
                    text = it,
                    alignmentText = words,
                    modifier = Modifier.fillMaxWidth(),
                    style = typo().bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp),
                    color = Color.White.copy(alpha = 0.7f),
                )
            }
        }
    }
}
