package com.maxrave.simpmusic.expect

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Draws the update screen in place of the whole app and returns true, but only when the app was
 * started on a build older than the oldest one still supported, and only until the listener
 * continues without the update. Every other newer build is left to [ForkUpdateBanner].
 *
 * Also asks for the newest build each time the app comes to the foreground, at most every few
 * hours, so it must stay composed. Android only; Desktop always returns false.
 */
@Composable
expect fun ForkUpdateScreenIfRequired(): Boolean

/**
 * One row that says a newer build is out and downloads it in the background, with a cross to put
 * it away. Draws nothing when there is none. Android only; Desktop never draws it.
 */
@Composable
expect fun ForkUpdateBanner(modifier: Modifier = Modifier)

/**
 * Asks for the fork's latest build right now, for the "Check for update" row in Settings. True
 * when a newer build exists ([ForkUpdateBanner] then shows it, even if it was put away before),
 * false when this build is the latest, null when the answer could not be had (offline, or a build
 * that never updates itself).
 */
expect suspend fun checkForkUpdateNow(): Boolean?

/** The commit this build was made from, shortened, or empty for a build that never updates itself. */
expect fun forkBuildCommit(): String
