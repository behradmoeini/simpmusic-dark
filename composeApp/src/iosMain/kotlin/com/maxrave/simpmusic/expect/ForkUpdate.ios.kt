/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.maxrave.simpmusic.expect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.maxrave.simpmusic.BuildKonfig
import com.maxrave.simpmusic.ui.theme.typo
import org.jetbrains.compose.resources.stringResource
import platform.Foundation.NSUserDefaults
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.fork_update_changes
import simpmusic.composeapp.generated.resources.fork_update_done
import simpmusic.composeapp.generated.resources.ok

private const val SEEN_KEY = "listen.whatsNewSeen"

/**
 * An iPhone app cannot replace itself, so there is never an update to wait for here. What it does
 * show is the list of changes, once, the first time a new version is opened; a first install shows
 * nothing.
 */
@Composable
actual fun ForkUpdateScreenIfRequired(): Boolean {
    val notes = BuildKonfig.whatsNew
    var show by remember {
        val defaults = NSUserDefaults.standardUserDefaults
        val seen = defaults.stringForKey(SEEN_KEY)
        // A first install has nothing to compare with: it only remembers this list.
        if (seen == null && notes.isNotBlank()) defaults.setObject(notes, SEEN_KEY)
        mutableStateOf(seen != null && notes.isNotBlank() && seen != notes)
    }
    if (show) {
        val close = {
            NSUserDefaults.standardUserDefaults.setObject(notes, SEEN_KEY)
            show = false
        }
        AlertDialog(
            onDismissRequest = close,
            confirmButton = { TextButton(onClick = close) { Text(stringResource(Res.string.ok)) } },
            title = { Text(stringResource(Res.string.fork_update_done), style = typo().titleMedium) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(Res.string.fork_update_changes),
                        style = typo().labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    notes.lines().filter { it.isNotBlank() }.forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(text = "•", style = typo().bodySmall, color = MaterialTheme.colorScheme.primary)
                            Text(text = line, style = typo().bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
        )
    }
    return false
}

@Composable
actual fun ForkUpdateBanner(modifier: Modifier) = Unit

actual suspend fun checkForkUpdateNow(): Boolean? = null

actual fun forkBuildCommit(): String = ""
