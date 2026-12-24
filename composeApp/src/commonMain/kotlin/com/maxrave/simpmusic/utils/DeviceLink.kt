package com.maxrave.simpmusic.utils

import com.eygraber.uri.Uri

/**
 * A code shown by Listen on a TV or a computer, opened as a link: that is what the phone's own camera
 * makes of it. [code] is what the matching sheet connects with, or null when that sheet should scan
 * for itself instead.
 */
data class DeviceLink(
    val kind: Kind,
    val code: String?,
) {
    enum class Kind { SIGN_IN, LIBRARY }

    companion object {
        /**
         * `listen://sign-in?…` and `listen://sync-pair?…`, and the names builds before 2026-12-24 wrote.
         * Any web page can open such a link, so one that points outside the home network is not followed:
         * its sheet opens with the camera, as if it had been tapped in Settings.
         */
        fun of(uri: Uri): DeviceLink? {
            if (uri.scheme != "listen" && uri.scheme != "simpmusic") return null
            val kind =
                when (uri.host) {
                    "sign-in", "login-sync" -> Kind.SIGN_IN
                    "sync-pair" -> Kind.LIBRARY
                    else -> return null
                }
            val hosts = uri.getQueryParameter("h").orEmpty().split(',').filter { it.isNotBlank() }
            return DeviceLink(kind, uri.toString().takeIf { hosts.isNotEmpty() && hosts.all(::isNearby) })
        }

        /** The addresses of a home network, of a link between two devices, and of Tailscale. */
        internal fun isNearby(address: String): Boolean {
            val ip = address.lowercase()
            if (':' in ip) return ip.startsWith("fe80:") || ip.startsWith("fc") || ip.startsWith("fd")
            val part = ip.split('.').map { it.toIntOrNull() ?: return false }
            if (part.size != 4 || part.any { it !in 0..255 }) return false
            return when (part[0]) {
                10 -> true
                192 -> part[1] == 168
                172 -> part[1] in 16..31
                169 -> part[1] == 254
                100 -> part[1] in 64..127
                else -> false
            }
        }
    }
}
