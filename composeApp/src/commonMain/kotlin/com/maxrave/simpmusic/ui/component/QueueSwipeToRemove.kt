package com.maxrave.simpmusic.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.maxrave.simpmusic.ui.icon.Delete
import com.maxrave.simpmusic.ui.icon.SimpIcons
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Past this share of its width, a queue row let go of leaves the queue. */
private const val REMOVE_AT = 0.4f

/** A queue row that a swipe to either side takes out of the queue. */
@Composable
fun QueueSwipeToRemove(
    enabled: Boolean,
    onRemove: () -> Unit,
    content: @Composable () -> Unit,
) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val remove by rememberUpdatedState(onRemove)
    Box(
        Modifier.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            detectHorizontalDragGestures(
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    scope.launch { offset.snapTo(offset.value + amount) }
                },
                onDragCancel = { scope.launch { offset.animateTo(0f) } },
                onDragEnd = {
                    scope.launch {
                        val width = size.width.toFloat()
                        if (width > 0 && abs(offset.value) > width * REMOVE_AT) {
                            offset.animateTo(if (offset.value > 0) width else -width)
                            remove()
                            // The row is gone by now; if it could not be removed it comes back.
                            offset.snapTo(0f)
                        } else {
                            offset.animateTo(0f)
                        }
                    }
                },
            )
        },
    ) {
        if (offset.value != 0f) {
            Box(
                Modifier.matchParentSize().background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = if (offset.value > 0) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Icon(
                    imageVector = SimpIcons.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
        }
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .then(if (offset.value != 0f) Modifier.background(rememberSurfaceDarkColors().container) else Modifier),
        ) { content() }
    }
}
