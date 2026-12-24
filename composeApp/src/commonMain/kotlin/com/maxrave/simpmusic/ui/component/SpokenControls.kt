package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.maxrave.domain.data.player.SpokenWord
import com.maxrave.simpmusic.podcast.openPodcastPlayer
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.spoken_skip_back
import simpmusic.composeapp.generated.resources.spoken_skip_forward

/** Whether an episode or a book is what is playing: its players step 15 and 30 seconds. */
@Composable
fun isSpokenPlaying(): Boolean = openPodcastPlayer().current.collectAsStateWithLifecycle().value != null

/** How tall a digit stands, as a share of the text size: what centres the number by its ink, not by its line. */
private const val DIGIT_HEIGHT = 0.7f

/**
 * "15 s back" or "30 s forward", for an episode or a book: a ring with an arrow, the number in its
 * middle. Drawn here, since Material has no arrow with a 15 in it, and its plain one has the ring
 * below the middle of its box, which left the number too high and tiny (owner, 2026-12-24).
 */
@Composable
fun SpokenSkipButton(
    forward: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    tint: Color = Color.White,
) {
    val seconds = ((if (forward) SpokenWord.SKIP_FORWARD_MS else SpokenWord.SKIP_BACK_MS) / 1000).toString()
    val spoken = stringResource(if (forward) Res.string.spoken_skip_forward else Res.string.spoken_skip_back, seconds)
    val measurer = rememberTextMeasurer()
    val style = typo().titleLarge
    val head = remember { Path() }
    IconButton(onClick = onClick, modifier = modifier) {
        Canvas(Modifier.size(size).semantics { contentDescription = spoken }) {
            val side = this.size.minDimension
            val radius = side * 0.4f
            val line = side * 0.075f
            // Drawn as "forward"; back is its mirror image. The number is not mirrored.
            scale(scaleX = if (forward) 1f else -1f, scaleY = 1f) {
                drawArc(
                    color = tint,
                    startAngle = -38f,
                    sweepAngle = 308f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2, radius * 2),
                    style = Stroke(line, cap = StrokeCap.Round),
                )
                val top = center.y - radius
                head.rewind()
                head.moveTo(center.x, top - side * 0.085f)
                head.lineTo(center.x + side * 0.12f, top)
                head.lineTo(center.x, top + side * 0.085f)
                head.close()
                drawPath(head, tint, style = Fill)
                drawPath(head, tint, style = Stroke(line * 0.5f, join = StrokeJoin.Round))
            }
            val textSize = side * 0.37f
            // toSp takes the text-size setting out again: the number has to fit the ring.
            val number = measurer.measure(seconds, style.copy(fontSize = textSize.toSp(), lineHeight = textSize.toSp(), fontWeight = FontWeight.Bold))
            drawText(
                number,
                color = tint,
                topLeft = Offset(center.x - number.size.width / 2f, center.y + textSize * DIGIT_HEIGHT / 2 - number.firstBaseline),
            )
        }
    }
}
