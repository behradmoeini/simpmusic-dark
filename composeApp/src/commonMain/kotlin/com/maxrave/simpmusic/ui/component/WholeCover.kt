package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade

private const val WIDE = 16f / 9f

/**
 * The shape a cover is shown in: its own, so that nothing is cut off. The covers of books and videos
 * are wide, with the title at the edges, and a square took exactly that away (owner, 2026-12-24).
 * A 4:3 picture from YouTube is a wide one between two black bars: shown wide, it loses only those.
 */
internal fun coverShape(
    url: String?,
    width: Int,
    height: Int,
): Float {
    val fromVideo = url != null && "ytimg.com/vi" in url
    if (width <= 0 || height <= 0) return if (fromVideo) WIDE else 1f
    val shape = width.toFloat() / height
    if (fromVideo && shape in 1.3f..1.37f) return WIDE
    return shape.coerceIn(0.5f, 2.2f)
}

/** A cover shown whole, as large as [maxWidth] and [maxHeight] allow. */
@Composable
fun WholeCover(
    url: String?,
    maxWidth: Dp,
    maxHeight: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
) {
    var shape by remember(url) { mutableFloatStateOf(coverShape(url, 0, 0)) }
    AsyncImage(
        model =
            ImageRequest
                .Builder(LocalPlatformContext.current)
                .data(url)
                .diskCachePolicy(CachePolicy.ENABLED)
                .diskCacheKey(url)
                .crossfade(300)
                .build(),
        placeholder = rememberHolderPainter(),
        error = rememberHolderPainter(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        onSuccess = { shape = coverShape(url, it.result.image.width, it.result.image.height) },
        modifier = modifier.sizeIn(maxWidth = maxWidth, maxHeight = maxHeight).aspectRatio(shape).clip(RoundedCornerShape(corner)),
    )
}
