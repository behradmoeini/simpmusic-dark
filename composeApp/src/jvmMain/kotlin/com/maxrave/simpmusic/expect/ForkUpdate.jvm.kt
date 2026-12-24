package com.maxrave.simpmusic.expect

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
actual fun ForkUpdateScreenIfRequired(): Boolean = false

@Composable
actual fun ForkUpdateBanner(modifier: Modifier) = Unit

actual suspend fun checkForkUpdateNow(): Boolean? = null

actual fun forkBuildCommit(): String = ""
