package com.maxrave.simpmusic

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.maxrave.logger.Logger
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps what a crash leaves behind where the App log's short report can pick it up.
 *
 * An uncaught exception never passes through [Logger], and the log writer has its own thread that
 * dies with the process, so the stack trace is written straight to `logs/crash.log` before the
 * crash screen takes over. What no handler sees (a native crash, an ANR, the system killing the
 * app for memory) is read at the next start from the system's own record of how the process ended.
 */
object CrashRecorder {
    const val FILE_NAME = "crash.log"
    private const val MAX_BYTES = 96 * 1024L
    private const val TAG = "Crash"

    /** Call after any other crash handler is installed: this one runs first, then hands over. */
    fun install(context: Context) {
        val file = File(File(context.filesDir, "logs"), FILE_NAME)
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                file.parentFile?.mkdirs()
                if (file.length() > MAX_BYTES) file.writeText(file.readText().takeLast((MAX_BYTES / 2).toInt()))
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                file.appendText(
                    "===== ${stamp(System.currentTimeMillis())} · ${BuildConfig.VERSION_NAME} · " +
                        "Android ${Build.VERSION.RELEASE} · ${Build.MODEL} · thread ${thread.name}\n$trace\n",
                )
            }
            next?.uncaughtException(thread, error)
        }
    }

    /** Logs how the last few runs of the app ended, when the system kept a record of it. */
    fun logLastExits(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 5).forEach { exit ->
                // Leaving the app and being swept from recents are not worth a line.
                if (exit.reason == ApplicationExitInfo.REASON_USER_REQUESTED || exit.reason == ApplicationExitInfo.REASON_EXIT_SELF) return@forEach
                Logger.w(
                    TAG,
                    "Earlier run ended ${stamp(exit.timestamp)}: ${reasonName(exit.reason)}" +
                        ", ${exit.description ?: "no description"}, process ${exit.processName}" +
                        ", memory ${exit.rss / 1024} MB",
                )
            }
        }
    }

    private fun reasonName(reason: Int): String =
        when (reason) {
            ApplicationExitInfo.REASON_CRASH -> "crash"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
            ApplicationExitInfo.REASON_ANR -> "not responding (ANR)"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "killed for memory"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "killed for using too much"
            ApplicationExitInfo.REASON_SIGNALED -> "killed by a signal"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "a dependency died"
            ApplicationExitInfo.REASON_OTHER -> "killed by the system"
            else -> "reason $reason"
        }

    private fun stamp(millis: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(millis))
}
