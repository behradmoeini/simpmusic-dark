package com.maxrave.simpmusic.expect

import androidx.compose.runtime.Composable

/**
 * Draws the forced-update screen in place of the whole app and returns true while this build is
 * behind the fork's `latest` release. Rechecked every time the app comes to the foreground.
 * Android only; Desktop always returns false.
 */
@Composable
expect fun ForkUpdateScreenIfRequired(): Boolean

/**
 * Asks for the fork's latest build right now, for the "Check for update" row in Settings. True
 * when a newer build exists (the update screen then takes over), false when this build is the
 * latest, null when the answer could not be had (offline, or a build that never updates itself).
 */
expect suspend fun checkForkUpdateNow(): Boolean?

/** The commit this build was made from, shortened, or empty for a build that never updates itself. */
expect fun forkBuildCommit(): String
