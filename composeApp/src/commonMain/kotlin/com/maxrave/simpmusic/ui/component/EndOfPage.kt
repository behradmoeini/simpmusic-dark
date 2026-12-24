package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Room under the last row, so it scrolls clear of the mini player and the navigation bar. */
@Composable
fun EndOfPage() {
    Spacer(Modifier.fillMaxWidth().height(200.dp))
}
