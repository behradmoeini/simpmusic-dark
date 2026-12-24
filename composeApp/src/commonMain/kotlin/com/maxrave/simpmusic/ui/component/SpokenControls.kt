package com.maxrave.simpmusic.ui.component

import com.maxrave.simpmusic.podcast.openPodcastPlayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maxrave.domain.data.player.SpokenWord
import com.maxrave.simpmusic.ui.icon.Replay
import com.maxrave.simpmusic.ui.icon.SimpIcons
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.spoken_skip_back
import simpmusic.composeapp.generated.resources.spoken_skip_forward

/** Whether an episode or a book is what is playing: its players step 15 and 30 seconds. */
@Composable
fun isSpokenPlaying(): Boolean = openPodcastPlayer().current.collectAsStateWithLifecycle().value != null

/**
 * "15 s back" or "30 s forward", for an episode or a book. Material has no arrow with a 15 in it,
 * so the number is written into the plain one, for both to match.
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
    IconButton(onClick = onClick, modifier = modifier) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                SimpIcons.Replay,
                contentDescription = stringResource(if (forward) Res.string.spoken_skip_forward else Res.string.spoken_skip_back, seconds),
                tint = tint,
                modifier = Modifier.size(size).scale(scaleX = if (forward) -1f else 1f, scaleY = 1f),
            )
            Text(seconds, color = tint, fontSize = (size.value * 0.25f).sp, fontWeight = FontWeight.Bold)
        }
    }
}
