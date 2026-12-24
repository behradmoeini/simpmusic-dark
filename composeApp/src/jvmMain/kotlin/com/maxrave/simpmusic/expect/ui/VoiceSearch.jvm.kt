package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable

@Composable
actual fun rememberVoiceSearch(
    prompt: String,
    onHeard: (String) -> Unit,
): (() -> Unit)? = null
