package com.maxrave.simpmusic.ui.component

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.play_link_confirm
import simpmusic.composeapp.generated.resources.play_link_message
import simpmusic.composeapp.generated.resources.play_link_title

/**
 * Asked before a `watch` link replaces what is playing: any web page can open one, and the music
 * should not change because of a page.
 */
@Composable
fun PlayLinkDialog(
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        containerColor = rememberSurfaceDarkColors().container,
        titleContentColor = rememberSurfaceDarkColors().content,
        textContentColor = rememberSurfaceDarkColors().content,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.play_link_title), style = typo().labelSmall) },
        text = { Text(stringResource(Res.string.play_link_message), style = typo().bodySmall) },
        confirmButton = {
            TextButton(onClick = onPlay) { Text(stringResource(Res.string.play_link_confirm), style = typo().bodySmall) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel), style = typo().bodySmall) }
        },
    )
}
