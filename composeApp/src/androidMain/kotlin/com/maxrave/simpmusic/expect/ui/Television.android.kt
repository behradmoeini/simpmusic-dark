package com.maxrave.simpmusic.expect.ui

import android.provider.Settings
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun isTelevision(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            // A development build can show the TV's screens on a phone emulator:
            // adb shell settings put global listen_tv 1
            (
                context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
                    context.packageName.endsWith(".dev") &&
                    Settings.Global.getInt(context.contentResolver, "listen_tv", 0) == 1
            )
    }
}
