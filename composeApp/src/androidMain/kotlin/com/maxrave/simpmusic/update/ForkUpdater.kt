package com.maxrave.simpmusic.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.net.toUri
import com.maxrave.logger.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Where the update stands. Shared by the row ([com.maxrave.simpmusic.expect.ForkUpdateBanner]) and the wall. */
enum class ForkUpdatePhase {
    IDLE,

    /** On mobile data: the listener is asked before the download starts. */
    ASK_METERED,
    DOWNLOADING,

    /** Downloaded and checked; the system installer is one tap away. */
    READY,
    NEEDS_PERMISSION,
    NO_SPACE,
    FAILED,

    /** Nothing on this device opens an APK. */
    CANNOT_INSTALL,
}

data class ForkUpdateState(
    val manifest: ForkUpdateManifest? = null,
    val need: ForkUpdateNeed = ForkUpdateNeed.NONE,
    val phase: ForkUpdatePhase = ForkUpdatePhase.IDLE,
    val progress: Float = 0f,
    val size: Long = 0,
    /** The row was put away for this build. */
    val dismissed: Boolean = false,
    /**
     * What changed, in plain words: what the offered update brings, or, with nothing to offer, what the
     * update installed last brought, until that was put away.
     */
    val changes: List<String> = emptyList(),
)

/**
 * Updates for this fork. CI replaces the `latest` pre-release when app code changes on main, with a
 * small [ForkUpdateManifest] beside the APKs that says which build it is. A newer build is offered in
 * a row the listener can put away; only a build older than the manifest's minimum gets the wall, and
 * that from the next start on, never in the middle of a song.
 *
 * The repo must be public: a phone has no GitHub login, and a private repo answers 404.
 *
 * Builds from before the manifest read the release itself (target commit, first APK that fits) and
 * keep working: the script that publishes keeps both.
 */
object ForkUpdater {
    private const val TAG = "ForkUpdate"
    private const val RELEASE_FILES = "https://github.com/behradmoeini/simpmusic-dark/releases/download/latest/"
    private const val MANIFEST = "listen-update.json"
    private const val PREFS = "fork_update"
    private const val KEY_MANIFEST = "manifest"
    private const val KEY_CHECKED_AT = "checked_at"
    private const val KEY_DISMISSED_BUILD = "dismissed_build"
    private const val KEY_DISMISSED_AT = "dismissed_at"
    /** The build that made the last check. An update asks again at once: what it changed may not be here yet. */
    private const val KEY_CHECKED_BY = "checked_by"
    /** The newest build whose changes were put away after it was installed, by this app or any other way. */
    private const val KEY_CHANGES_SEEN = "changes_seen"
    private const val BUILD_META_DATA = "com.maxrave.simpmusic.FORK_BUILD_NUMBER"
    /** The file is under 1 kB; four hours, as it was, kept a published update out of sight for that long. */
    private const val CHECK_INTERVAL_MS = 10 * 60_000L
    /** "Not now" is for the build it was said to: the next one shows at once. */
    private const val QUIET_MS = 0L

    /** Room the installer needs beside the APK itself. */
    private const val SPARE_BYTES = 100L * 1024 * 1024
    private const val MAX_MANIFEST_CHARS = 64 * 1024

    /** Set by MainActivity from BuildConfig. Empty means a local or branch build: never updated. */
    @Volatile
    var currentCommit: String = ""

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var opened = false

    private val _state = MutableStateFlow(ForkUpdateState())
    val state: StateFlow<ForkUpdateState> = _state.asStateFlow()

    /** Whether this process started on a build that may no longer be used. Set once, by [open]. */
    var wallAtStart = false
        private set

    /** This build's number, written into the manifest by the build file; 0 for a local or branch build. */
    private fun currentBuild(context: Context): Long =
        try {
            @Suppress("DEPRECATION")
            context.packageManager
                .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
                .metaData
                ?.getInt(BUILD_META_DATA, 0)
                ?.toLong() ?: 0L
        } catch (e: Exception) {
            Logger.w(TAG, "No build number: ${e.message}")
            0L
        }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun directory(context: Context) = File(context.cacheDir, "fork-update")

    /** Reads what an earlier launch learned and clears what it left behind. Once per process, no network. */
    fun open(context: Context) {
        if (opened) return
        opened = true
        rememberWhereChangesStart(context)
        val remembered = prefs(context).getString(KEY_MANIFEST, null)?.let { parseForkUpdateManifest(it) }
        show(context, remembered)
        wallAtStart = _state.value.need == ForkUpdateNeed.REQUIRED
        scope.launch { cleanUp(context) }
    }

    /** A fresh install has no changes to show; one that was updated from a build before this has its own. */
    private fun rememberWhereChangesStart(context: Context) {
        val prefs = prefs(context)
        val build = currentBuild(context)
        if (build <= 0 || prefs.contains(KEY_CHANGES_SEEN)) return
        prefs.edit { putLong(KEY_CHANGES_SEEN, if (prefs.contains(KEY_CHECKED_AT)) build - 1 else build) }
    }

    private fun show(
        context: Context,
        manifest: ForkUpdateManifest?,
    ) {
        val running = currentBuild(context)
        val need = manifest?.needFor(currentCommit, running) ?: ForkUpdateNeed.NONE
        val file = manifest?.fileFor(Build.SUPPORTED_ABIS.toList())
        if (manifest == null || file == null || need == ForkUpdateNeed.NONE) {
            val seen = prefs(context).getLong(KEY_CHANGES_SEEN, running)
            _state.value = ForkUpdateState(changes = manifest?.changesSince(seen, upTo = running).orEmpty())
            return
        }
        val prefs = prefs(context)
        val due =
            forkUpdateRowDue(
                build = manifest.build,
                dismissedBuild = prefs.getLong(KEY_DISMISSED_BUILD, 0),
                dismissedAt = prefs.getLong(KEY_DISMISSED_AT, 0),
                now = System.currentTimeMillis(),
                quiet = QUIET_MS,
            )
        _state.update { old ->
            // The same build again keeps its place: a check never resets a download.
            val same = old.manifest?.build == manifest.build
            ForkUpdateState(
                manifest = manifest,
                need = need,
                phase = if (same) old.phase else ForkUpdatePhase.IDLE,
                progress = if (same) old.progress else 0f,
                size = file.size,
                dismissed = !due,
                changes = manifest.changesSince(running),
            )
        }
    }

    /** Drops the APK this app was updated with, and half downloads of builds that are gone. */
    private suspend fun cleanUp(context: Context) =
        withContext(Dispatchers.IO) {
            val wanted =
                _state.value.manifest
                    ?.fileFor(Build.SUPPORTED_ABIS.toList())
                    ?.sha256
            directory(context).listFiles()?.forEach { if (wanted == null || !it.name.startsWith(wanted)) it.delete() }
        }

    /** The check made when the app comes to the front: at most one request every ten minutes. */
    fun checkIfDue(context: Context) {
        if (currentCommit.isBlank()) return
        val prefs = prefs(context)
        val justUpdated = prefs.getLong(KEY_CHECKED_BY, 0) != currentBuild(context)
        if (!justUpdated && !forkUpdateCheckDue(System.currentTimeMillis(), prefs.getLong(KEY_CHECKED_AT, 0), CHECK_INTERVAL_MS)) return
        scope.launch { check(context) }
    }

    /** Null when the answer could not be had. While a download runs its build stays the one shown. */
    private suspend fun check(context: Context): ForkUpdateManifest? {
        val latest = fetchLatest() ?: return null
        prefs(context).edit {
            // What builds from before the manifest kept here.
            remove("commit")
            remove("url")
            remove("size")
            putString(KEY_MANIFEST, latest.toText())
            putLong(KEY_CHECKED_AT, System.currentTimeMillis())
            putLong(KEY_CHECKED_BY, currentBuild(context))
        }
        if (job?.isActive != true) {
            show(context, latest)
            cleanUp(context)
        }
        return latest
    }

    /**
     * A check for a person who asked: true when a newer build exists, false when this one is the
     * latest, null when GitHub could not be reached or this build never updates itself.
     */
    suspend fun checkNow(context: Context): Boolean? =
        withContext(Dispatchers.Main.immediate) {
            val build = currentBuild(context)
            if (currentCommit.isBlank() || build <= 0) return@withContext null
            open(context)
            val latest = check(context) ?: return@withContext null
            Logger.i(TAG, "Checked by hand: this build $build, latest ${latest.build}")
            val newer = latest.needFor(currentCommit, build) != ForkUpdateNeed.NONE
            // They asked for it, so the row comes back even after "Not now".
            if (newer) {
                prefs(context).edit {
                    remove(KEY_DISMISSED_BUILD)
                    remove(KEY_DISMISSED_AT)
                }
                _state.update { it.copy(dismissed = false) }
            }
            newer
        }

    fun dismiss(context: Context) {
        val build = _state.value.manifest?.build ?: return
        prefs(context).edit {
            putLong(KEY_DISMISSED_BUILD, build)
            putLong(KEY_DISMISSED_AT, System.currentTimeMillis())
        }
        _state.update { it.copy(dismissed = true) }
    }

    /** The changes of the update that is installed were read. */
    fun dismissChanges(context: Context) {
        prefs(context).edit { putLong(KEY_CHANGES_SEEN, currentBuild(context)) }
        _state.update { it.copy(changes = emptyList()) }
    }

    private suspend fun fetchLatest(): ForkUpdateManifest? =
        withContext(Dispatchers.IO) {
            try {
                val conn = connect(RELEASE_FILES + MANIFEST, connectMs = 10_000, readMs = 15_000)
                try {
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                        Logger.w(TAG, "Update check answered ${conn.responseCode}")
                        return@withContext null
                    }
                    val text = conn.inputStream.bufferedReader().use { it.readText().take(MAX_MANIFEST_CHARS) }
                    parseForkUpdateManifest(text).also { if (it == null) Logger.w(TAG, "The update file cannot be read") }
                } finally {
                    conn.disconnect()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Update check failed: ${e.message}")
                null
            }
        }

    private fun connect(
        url: String,
        connectMs: Int,
        readMs: Int,
    ): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = connectMs
            readTimeout = readMs
            setRequestProperty("User-Agent", "simpmusic-dark")
            // The body must be the file's own bytes: a transparent gzip would break sizes and resuming.
            setRequestProperty("Accept-Encoding", "identity")
        }

    /**
     * Takes the update one step further: asks first on mobile data, then downloads in the background
     * while the app stays usable. A finished download waits for a second tap ([ForkUpdatePhase.READY]),
     * since installing closes the app and stops the music; [installWhenDone] skips that wait, for the
     * wall, where nothing else is going on. Safe to call again at any time.
     */
    fun advance(
        context: Context,
        allowMetered: Boolean = false,
        installWhenDone: Boolean = false,
    ) {
        val app = context.applicationContext
        if (_state.value.manifest == null || job?.isActive == true) return
        job =
            scope.launch {
                try {
                    val (apk, downloadedNow) = obtain(app, allowMetered) ?: return@launch
                    if (downloadedNow && !installWhenDone) phase(ForkUpdatePhase.READY) else install(app, apk)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w(TAG, "Update failed: ${e::class.simpleName} ${e.message}")
                    phase(ForkUpdatePhase.FAILED)
                }
            }
    }

    /** Back from the "install unknown apps" screen: carries on when the permission is there now. */
    fun resume(context: Context) {
        if (_state.value.phase == ForkUpdatePhase.NEEDS_PERMISSION && canInstall(context)) advance(context, allowMetered = true, installWhenDone = true)
    }

    private fun phase(phase: ForkUpdatePhase) = _state.update { it.copy(phase = phase) }

    /**
     * The checked APK and whether it was downloaded just now, or null when something has to be
     * settled first (the phase says what).
     */
    private suspend fun obtain(
        context: Context,
        allowMetered: Boolean,
    ): Pair<File, Boolean>? {
        // Twice at most: the release may have been replaced since the last check, and then the file
        // asked for is gone. The second round goes by a fresh manifest.
        repeat(2) { round ->
            val manifest = _state.value.manifest ?: return null
            val file = manifest.fileFor(Build.SUPPORTED_ABIS.toList()) ?: return null
            val directory = directory(context)
            val target = File(directory, "${file.sha256}.apk")
            val part = File(directory, "${file.sha256}.part")
            val haveIt = withContext(Dispatchers.IO) { target.length() == file.size && sha256(target) == file.sha256 }
            if (haveIt) return target to false
            val missing = file.size - part.length()
            if (!allowMetered && isMetered(context)) {
                phase(ForkUpdatePhase.ASK_METERED)
                return null
            }
            if (context.cacheDir.usableSpace < missing + file.size + SPARE_BYTES) {
                phase(ForkUpdatePhase.NO_SPACE)
                return null
            }
            _state.update { it.copy(phase = ForkUpdatePhase.DOWNLOADING, progress = 0f) }
            try {
                download(RELEASE_FILES + file.name, file, part, target)
                return target to true
            } catch (e: ReplacedException) {
                Logger.w(TAG, "The update was not the file expected: ${e.message}")
                val latest = if (round == 0) fetchLatest() else null
                if (latest == null || latest.build == manifest.build) throw e
                prefs(context).edit { putString(KEY_MANIFEST, latest.toText()) }
                show(context, latest)
            }
        }
        return null
    }

    /** The file is gone from the release, or is not the one the manifest describes. */
    private class ReplacedException(
        message: String,
    ) : Exception(message)

    /**
     * A dropped download keeps its partial file and the next attempt resumes it (HTTP Range). GitHub's
     * storage ignores If-Range, so what guards against a splice is that both file names carry the
     * build, and that the whole file must match its SHA-256 before anything opens it. One that does
     * not match is deleted, so the next attempt starts over.
     */
    private suspend fun download(
        url: String,
        file: ForkUpdateFile,
        part: File,
        target: File,
    ) = withContext(Dispatchers.IO) {
        part.parentFile?.mkdirs()
        if (part.length() > file.size) part.delete()
        val already = part.length()
        if (already < file.size) {
            val conn = connect(url, connectMs = 15_000, readMs = 30_000)
            if (already > 0) conn.setRequestProperty("Range", "bytes=$already-")
            try {
                val code = conn.responseCode
                val resumed = code == HttpURLConnection.HTTP_PARTIAL
                if (code == HttpURLConnection.HTTP_NOT_FOUND || code == HTTP_RANGE_REFUSED) {
                    part.delete()
                    throw ReplacedException("HTTP $code")
                }
                if (code != HttpURLConnection.HTTP_OK && !resumed) error("HTTP $code")
                if (resumed && conn.getHeaderField("Content-Range")?.startsWith("bytes $already-") != true) {
                    part.delete()
                    error("The server resumed at another place")
                }
                // A 200 to a Range request means the server sent the whole file again.
                var done = if (resumed) already else 0L
                var shown = -1
                conn.inputStream.use { input ->
                    FileOutputStream(part, resumed).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            done += read
                            if (done > file.size) break
                            val percent = (done * 100 / file.size).toInt()
                            if (percent != shown) {
                                shown = percent
                                _state.update { it.copy(progress = percent / 100f) }
                            }
                        }
                    }
                }
                if (done < file.size) error("Incomplete download: $done of ${file.size} bytes")
            } finally {
                conn.disconnect()
            }
        }
        if (part.length() != file.size || sha256(part) != file.sha256) {
            part.delete()
            throw ReplacedException("the checksum differs")
        }
        target.delete()
        if (!part.renameTo(target)) error("Could not move the download into place")
    }

    private const val HTTP_RANGE_REFUSED = 416

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    private fun isMetered(context: Context): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.isActiveNetworkMetered == true

    /** Whether Android lets this app open the package installer (Android 8+ asks per app). */
    private fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** False when this device has no such screen, as some TVs do not. */
    private fun openInstallPermissionSettings(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
        ).any { start(context, it) }
    }

    private fun start(
        context: Context,
        intent: Intent,
    ): Boolean =
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: Exception) {
            Logger.w(TAG, "Could not open ${intent.action}: ${e.message}")
            false
        }

    /** Hands the APK to the system installer, which replaces this app in place (same signing key). */
    private fun install(
        context: Context,
        apk: File,
    ) {
        // Without the settings screen the installer is tried all the same: it asks by itself.
        if (!canInstall(context) && openInstallPermissionSettings(context)) {
            phase(ForkUpdatePhase.NEEDS_PERMISSION)
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.FileProvider", apk)
        val opened =
            start(
                context,
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        phase(if (opened) ForkUpdatePhase.READY else ForkUpdatePhase.CANNOT_INSTALL)
    }
}
