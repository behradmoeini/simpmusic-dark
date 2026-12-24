package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.maxrave.simpmusic.ui.theme.seed
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.baseline_downloaded
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.icon_delete
import simpmusic.composeapp.generated.resources.remove_downloads_text
import simpmusic.composeapp.generated.resources.remove_downloads_title

/** The mark of a fully downloaded album or playlist. A tap asks, then takes the files off the device. */
@Composable
fun RemoveDownloadsButton(onRemove: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().clickable { asking = true }, contentAlignment = Alignment.Center) {
        Icon(
            painter = painterResource(Res.drawable.baseline_downloaded),
            tint = seed,
            contentDescription = stringResource(Res.string.remove_downloads_title),
            modifier = Modifier.size(22.dp),
        )
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(Res.string.remove_downloads_title)) },
            text = { Text(stringResource(Res.string.remove_downloads_text)) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    onRemove()
                }) { Text(stringResource(Res.string.icon_delete)) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(Res.string.cancel)) } },
        )
    }
}
