package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.em
import com.maxrave.simpmusic.chart.ChartCover
import com.maxrave.simpmusic.ui.icon.ArrowOutward
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.TrendingUp
import com.maxrave.simpmusic.ui.theme.typo

/**
 * A chart's cover in the look of Spotify's own, for the ones Spotify has none of. Everything is a share of the
 * cover's side, measured off theirs, so it reads the same on a card and on the playlist's page. It is a picture:
 * it does not mirror and its words do not follow the phone's text size.
 */
@Composable
fun ChartCoverArt(
    cover: ChartCover,
    modifier: Modifier = Modifier,
) {
    val color = Color(cover.color)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier) {
            val side = minOf(maxWidth, maxHeight)
            if (cover.daily) Daily(cover, color, side) else Weekly(cover, color, side)
        }
    }
}

@Composable
private fun Weekly(
    cover: ChartCover,
    color: Color,
    side: Dp,
) {
    Box(Modifier.fillMaxSize().background(color)) {
        Mark(color, side)
        val words = cover.title.split(' ')
        val lines = if (words.size < 2) words else listOf(words.dropLast(1).joinToString(" "), words.last())
        // The widest line has to fit: "New Happy" is longer than any "Top".
        val size = side * minOf(0.148f, 1.24f / (lines + cover.country).maxOf { it.length })
        Column(Modifier.padding(start = side * 0.05f, top = side * 0.17f)) {
            // One line of text keeps the font's own height whatever its style says, so the row is given its height here.
            (lines.map { it to Color.White } + (cover.country to Color.White.copy(alpha = 0.7f))).forEach { (text, ink) ->
                Box(Modifier.height(side * 0.172f), contentAlignment = Alignment.CenterStart) {
                    Box(Modifier.wrapContentHeight(unbounded = true)) { Line(text, size, ink) }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomStart).size(side * 0.16f).background(Color.White), contentAlignment = Alignment.Center) {
            Icon(SimpIcons.ArrowOutward, contentDescription = null, tint = color, modifier = Modifier.size(side * 0.12f))
        }
        Box(Modifier.align(Alignment.BottomStart).padding(start = side * 0.22f).height(side * 0.16f), contentAlignment = Alignment.CenterStart) {
            Line(cover.label, side * 0.066f, Color.White)
        }
    }
}

@Composable
private fun Daily(
    cover: ChartCover,
    color: Color,
    side: Dp,
) {
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(lerp(color, Color.White, 0.12f), lerp(color, Color.Black, 0.45f))))) {
        Mark(color, side, alpha = 0.4f)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Top) {
            Spacer(Modifier.height(side * 0.24f))
            Line(cover.title, side * 0.14f, Color.White)
            Spacer(Modifier.height(side * 0.08f))
            Box(Modifier.width(side * 0.49f).height(side * 0.005f).background(Color.White.copy(alpha = 0.5f)))
            Spacer(Modifier.height(side * 0.11f))
            Line(cover.country.uppercase(), side * 0.054f, Color.White, spacing = 0.12f)
        }
    }
}

@Composable
private fun Mark(
    color: Color,
    side: Dp,
    alpha: Float = 1f,
) {
    Box(
        Modifier.offset(side * 0.037f, side * 0.037f).size(side * 0.077f).background(Color.White.copy(alpha = alpha), CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(SimpIcons.TrendingUp, contentDescription = null, tint = color, modifier = Modifier.size(side * 0.055f)) }
}

@Composable
private fun Line(
    text: String,
    size: Dp,
    color: Color,
    spacing: Float = 0f,
) {
    val fontSize = with(LocalDensity.current) { size.toSp() }
    Text(
        text = text,
        color = color,
        maxLines = 1,
        softWrap = false,
        style =
            typo().titleLarge.merge(
                TextStyle(fontSize = fontSize, lineHeight = 1.02.em, letterSpacing = spacing.em, fontWeight = FontWeight.Bold, textAlign = TextAlign.Start),
            ),
    )
}
