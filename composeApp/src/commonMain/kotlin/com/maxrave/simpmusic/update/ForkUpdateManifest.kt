package com.maxrave.simpmusic.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `listen-update.json`, published beside the APKs of the `latest` release by
 * .github/scripts/publish-latest.sh. [build] only ever grows, so an older build is never offered;
 * a commit alone cannot say which of two builds is newer.
 */
@Serializable
data class ForkUpdateManifest(
    /** Full commit the APKs were built from. */
    val commit: String = "",
    /** The workflow's run number. */
    val build: Long = 0,
    /** Builds older than this one must update before they can be used (.github/minimum-build). */
    val minimumBuild: Long = 0,
    val files: List<ForkUpdateFile> = emptyList(),
    /** What the last builds changed, newest first (.github/whats-new.md at the time of each). */
    val notes: List<ForkUpdateNote> = emptyList(),
)

/** What one build changed, in words for the people who use the app. */
@Serializable
data class ForkUpdateNote(
    val build: Long = 0,
    val lines: List<String> = emptyList(),
)

@Serializable
data class ForkUpdateFile(
    /** "arm64-v8a", or "universal" for the one that runs anywhere. */
    val abi: String = "",
    /** The asset's name. It carries the commit, so the bytes behind it never change. */
    val name: String = "",
    val size: Long = 0,
    /** Lower-case hex, the same digest GitHub shows for the asset. */
    val sha256: String = "",
)

enum class ForkUpdateNeed {
    /** This build is the newest, or one that never updates itself. */
    NONE,

    /** A newer build exists; the listener decides. */
    OPTIONAL,

    /** This build is older than the oldest one still supported. */
    REQUIRED,
}

private val FULL_SHA = Regex("^[0-9a-f]{40}$")
private val SHA256 = Regex("^[0-9a-f]{64}$")
private val APK_NAME = Regex("^[A-Za-z0-9._-]+\\.apk$")
private val manifestJson = Json { ignoreUnknownKeys = true }

/** Null for anything that is not a complete manifest, so a broken file never offers an update. */
fun parseForkUpdateManifest(text: String): ForkUpdateManifest? {
    val manifest = runCatching { manifestJson.decodeFromString(ForkUpdateManifest.serializer(), text) }.getOrNull() ?: return null
    if (!FULL_SHA.matches(manifest.commit) || manifest.build <= 0) return null
    val files = manifest.files.filter { it.size > 0 && SHA256.matches(it.sha256) && APK_NAME.matches(it.name) }
    return if (files.isEmpty()) null else manifest.copy(files = files)
}

fun ForkUpdateManifest.toText(): String = manifestJson.encodeToString(ForkUpdateManifest.serializer(), this)

/** What a build has to do about [this]. A build with no commit or number (local, branch) never updates. */
fun ForkUpdateManifest.needFor(
    runningCommit: String,
    runningBuild: Long,
): ForkUpdateNeed =
    when {
        runningCommit.isBlank() || runningBuild <= 0 -> ForkUpdateNeed.NONE
        commit == runningCommit || build <= runningBuild -> ForkUpdateNeed.NONE
        runningBuild < minimumBuild -> ForkUpdateNeed.REQUIRED
        else -> ForkUpdateNeed.OPTIONAL
    }

/**
 * What changed after build [after], up to and including [upTo], newest first: everything a listener
 * who skipped a few updates gets with this one.
 */
fun ForkUpdateManifest.changesSince(
    after: Long,
    upTo: Long = build,
): List<String> =
    notes
        .filter { it.build in (after + 1)..upTo }
        .sortedByDescending { it.build }
        .flatMap { it.lines }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

/** The smallest file this device can run. */
fun ForkUpdateManifest.fileFor(supportedAbis: List<String>): ForkUpdateFile? =
    supportedAbis.firstNotNullOfOrNull { abi -> files.firstOrNull { it.abi == abi } }
        ?: files.firstOrNull { it.abi == "universal" }

/**
 * Whether it is time to ask again. A clock set back (the last check is in the future) counts as due,
 * or a device whose clock was wrong once would never ask again.
 */
fun forkUpdateCheckDue(
    now: Long,
    lastCheck: Long,
    interval: Long,
): Boolean = lastCheck <= 0 || now < lastCheck || now - lastCheck >= interval

/** Whether the row shows: not for the build that was dismissed, nor for any other within [quiet] of that. */
fun forkUpdateRowDue(
    build: Long,
    dismissedBuild: Long,
    dismissedAt: Long,
    now: Long,
    quiet: Long,
): Boolean = build > dismissedBuild && (dismissedAt <= 0 || now < dismissedAt || now - dismissedAt >= quiet)
