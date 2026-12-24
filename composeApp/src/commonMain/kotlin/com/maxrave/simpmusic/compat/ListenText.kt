/*
 * SimpMusic - https://github.com/maxrave-dev/SimpMusic
 * Copyright (C) 2023-present maxrave-dev and contributors
 *
 * Licensed under the GNU General Public License v3.0 with additional terms
 * under section 7 (see the LICENSE file). In short:
 * - Do not use this code in closed-source or non-GPL software. Any software
 *   that includes it and is distributed must be released, with its full
 *   source code, under the GPL v3.
 * - Keep this notice intact and show "Based on SimpMusic by maxrave-dev"
 *   in the app's About or Credits screen.
 * - Give modified versions a different name, application ID and icon, and do
 *   not use the SimpMusic name or logo.
 * - Do not use this code to train, fine-tune or evaluate AI models.
 *
 * Violations will be reported, including DMCA takedown notices to the
 * hosting service or app store.
 */

package com.maxrave.simpmusic.compat

import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import okio.ByteString.Companion.toByteString
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

// Fork: text, address and digest helpers for Listen's own code on every platform
// (java.net.URLEncoder, java.security and java.util.Base64 do not exist on iOS).

/** [text] made safe for one part of a web address query, a space becoming "+", as forms send it. */
fun urlEncode(text: String): String = text.encodeURLParameter(spaceToPlus = true)

/** The reverse of [urlEncode]; text that is not validly encoded comes back as it is. */
fun urlDecode(text: String): String = runCatching { text.decodeURLQueryComponent(plusIsSpace = true) }.getOrDefault(text)

fun sha256(bytes: ByteArray): ByteArray = bytes.toByteString().sha256().toByteArray()

fun sha1(bytes: ByteArray): ByteArray = bytes.toByteString().sha1().toByteArray()

fun md5Hex(text: String): String = text.encodeToByteArray().toByteString().md5().hex()

fun hmacSha1(
    key: ByteArray,
    message: ByteArray,
): ByteArray = message.toByteString().hmacSha1(key.toByteString()).toByteArray()

fun hmacSha256(
    key: ByteArray,
    message: ByteArray,
): ByteArray = message.toByteString().hmacSha256(key.toByteString()).toByteArray()

fun ByteArray.toHex(): String = toByteString().hex()

/** Base64 for web addresses: "-" and "_", no "=" at the end. */
@OptIn(ExperimentalEncodingApi::class)
fun base64Url(bytes: ByteArray): String = Base64.UrlSafe.encode(bytes).trimEnd('=')

@OptIn(ExperimentalEncodingApi::class)
fun base64(bytes: ByteArray): String = Base64.Default.encode(bytes)

@OptIn(ExperimentalEncodingApi::class)
fun base64Decode(text: String): ByteArray? =
    runCatching { Base64.Default.decode(text) }.getOrNull()
        ?: runCatching { Base64.UrlSafe.decode(text.padEnd((text.length + 3) / 4 * 4, '=')) }.getOrNull()

/** [count] bytes nobody can guess, from the platform's secure generator (the one random UUIDs use). */
@OptIn(ExperimentalUuidApi::class)
fun secureRandomBytes(count: Int): ByteArray {
    val out = ByteArray(count)
    var filled = 0
    while (filled < count) {
        // A random UUID carries 122 random bits; the bytes holding its fixed version bits are left out.
        val bytes = Uuid.random().toByteArray()
        for (i in intArrayOf(0, 1, 2, 3, 4, 5, 9, 10, 11, 12, 13, 14, 15)) {
            if (filled == count) break
            out[filled++] = bytes[i]
        }
    }
    return out
}

/** A whole number with a thin separator between thousands: 1234567 gives "1,234,567". */
fun grouped(value: Long): String {
    val digits = kotlin.math.abs(value).toString()
    val out = StringBuilder()
    digits.forEachIndexed { index, c ->
        if (index > 0 && (digits.length - index) % 3 == 0) out.append(',')
        out.append(c)
    }
    return if (value < 0) "-$out" else out.toString()
}

/** [value] with exactly [decimals] digits after the point, as "%.2f" gave. */
fun fixed(
    value: Double,
    decimals: Int,
): String {
    if (value.isNaN() || value.isInfinite()) return value.toString()
    var scale = 1L
    repeat(decimals) { scale *= 10 }
    val rounded = kotlin.math.round(kotlin.math.abs(value) * scale).toLong()
    val whole = rounded / scale
    val sign = if (value < 0 && rounded != 0L) "-" else ""
    if (decimals == 0) return "$sign$whole"
    return "$sign$whole.${(rounded % scale).toString().padStart(decimals, '0')}"
}

/** A number at least [width] digits wide, zeros in front, as "%02d" gave. */
fun padded(
    value: Long,
    width: Int,
): String = if (value < 0) "-" + (-value).toString().padStart(width, '0') else value.toString().padStart(width, '0')

fun padded(
    value: Int,
    width: Int,
): String = padded(value.toLong(), width)

/** Bytes as text one to one (each byte one character), so nothing is lost whatever the real encoding is. */
fun ByteArray.latin1(): String {
    val out = StringBuilder(size)
    for (b in this) out.append((b.toInt() and 0xFF).toChar())
    return out.toString()
}

/** The reverse of [latin1]. */
fun String.latin1Bytes(): ByteArray = ByteArray(length) { this[it].code.toByte() }

/** The host of a web address in lower case, or null when there is none. */
fun hostOf(url: String): String? =
    Regex("^[A-Za-z][A-Za-z0-9+.-]*://([^/?#]*)")
        .find(url.trim())
        ?.groupValues
        ?.get(1)
        ?.substringAfterLast('@')
        ?.let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() }

/** [ref] as a full address, read against [base] when it is a relative one. Null when [base] is not an address. */
fun resolveUrl(
    base: String,
    ref: String,
): String? {
    val r = ref.trim()
    if (Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(r)) return r
    val m = Regex("^([A-Za-z][A-Za-z0-9+.-]*):(//[^/?#]*)?([^?#]*)(\\?[^#]*)?").find(base.trim()) ?: return null
    val scheme = m.groupValues[1]
    val authority = m.groupValues[2]
    val basePath = m.groupValues[3]
    val baseQuery = m.groupValues[4]
    if (r.isEmpty()) return "$scheme:$authority$basePath$baseQuery"
    if (r.startsWith("//")) return "$scheme:$r"
    if (r.startsWith("#")) return "$scheme:$authority$basePath$baseQuery$r"
    if (r.startsWith("?")) return "$scheme:$authority$basePath$r"
    val tail = r.indexOfFirst { it == '?' || it == '#' }.let { if (it < 0) "" else r.substring(it) }
    val refPath = if (tail.isEmpty()) r else r.substring(0, r.length - tail.length)
    val joined = if (refPath.startsWith("/")) refPath else basePath.substringBeforeLast('/', "") + "/" + refPath
    val parts = ArrayList<String>()
    for (part in joined.split('/')) {
        when (part) {
            "." -> Unit
            ".." -> if (parts.size > 1) parts.removeAt(parts.size - 1)
            else -> parts += part
        }
    }
    var path = parts.joinToString("/")
    if (joined.endsWith("/.") || joined.endsWith("/..")) path += "/"
    if (!path.startsWith("/")) path = "/$path"
    return "$scheme:$authority$path$tail"
}

/** The character with Unicode number [code], as text (two code units above U+FFFF). */
fun codePointText(code: Int): String =
    if (code < 0x10000) {
        code.toChar().toString()
    } else {
        val v = code - 0x10000
        charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
    }
