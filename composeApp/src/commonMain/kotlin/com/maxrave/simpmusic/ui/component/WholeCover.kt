package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.maxrave.simpmusic.expect.ui.isLyricsBlurSupported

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

/** Narrower than this, a cover is a book's: tall, with its title and writer along the edges. */
private const val TALL = 0.9f

/**
 * A cover in a square tile. A square or wide one fills it, as [OpenPodcastCover] does. A book's cover is
 * tall, and filling the square would cut its title and its writer off: it is shown whole, on a blurred and
 * darkened copy of itself, so that the tile stays as square as the ones beside it (owner, 2026-12-24).
 * Where blur is not drawn (before Android 12) the copy behind is only darkened, and more so.
 */
@Composable
fun SquareCover(
    url: String?,
    size: Dp,
    modifier: Modifier = Modifier,
    corner: Dp = 8.dp,
    title: String? = null,
) {
    if (url.isNullOrBlank()) {
        OpenPodcastCover(url, size, modifier, corner, title)
        return
    }
    var shape by remember(url) { mutableFloatStateOf(1f) }
    val tall = shape < TALL
    val request =
        ImageRequest
            .Builder(LocalPlatformContext.current)
            .data(url)
            .diskCachePolicy(CachePolicy.ENABLED)
            .diskCacheKey(url)
            .crossfade(300)
            .build()
    Box(modifier.size(size).clip(RoundedCornerShape(corner))) {
        if (tall) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().blur(18.dp),
            )
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = if (isLyricsBlurSupported()) 0.45f else 0.75f)))
        }
        AsyncImage(
            model = request,
            placeholder = rememberHolderPainter(),
            error = rememberHolderPainter(),
            contentDescription = null,
            contentScale = if (tall) ContentScale.Fit else ContentScale.Crop,
            onSuccess = {
                val image = it.result.image
                if (image.width > 0 && image.height > 0) shape = image.width.toFloat() / image.height
            },
            modifier = Modifier.matchParentSize(),
        )
    }
}
