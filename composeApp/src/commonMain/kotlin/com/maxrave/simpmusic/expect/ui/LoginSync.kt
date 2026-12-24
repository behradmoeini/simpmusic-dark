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

package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

/**
 * Desktop and Android TV show the pairing QR and receive sign-ins; an Android phone scans it and
 * sends them.
 */
@Composable
expect fun LoginSyncDialog(
    onDismiss: () -> Unit,
    /** Phone: the code the phone's own camera already read, so there is nothing left to scan. */
    code: String? = null,
    /** Phone: opens the login page, for a phone with no sign-in to send yet. */
    onSignIn: (() -> Unit)? = null,
)

/** True where [LoginSyncDialog] is the receiving end: the Desktop, and Android on a TV. */
@Composable
expect fun isLoginSyncHost(): Boolean
