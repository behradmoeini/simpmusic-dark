package com.maxrave.simpmusic.expect

import androidx.compose.runtime.Composable

@Composable
actual fun ForkUpdateScreenIfRequired(): Boolean = false

actual suspend fun checkForkUpdateNow(): Boolean? = null

actual fun forkBuildCommit(): String = ""
