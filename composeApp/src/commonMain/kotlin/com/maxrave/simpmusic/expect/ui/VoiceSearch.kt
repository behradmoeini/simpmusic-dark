package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

/** Starts the system's speech prompt and hands over what was said; null where there is none. */
@Composable
expect fun rememberVoiceSearch(
    prompt: String,
    onHeard: (String) -> Unit,
): (() -> Unit)?
