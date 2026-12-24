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

// Fork: a small XML reader for podcast feeds and OPML lists, the same on every platform
// (javax.xml does not exist on iOS). It reads elements, attributes, text and CDATA, resolves
// namespace prefixes, and never follows a DOCTYPE or an entity declared by the document.

/** One element of a document. */
class XmlElement(
    /** The name as written, prefix included: "itunes:image". */
    val name: String,
    val attributes: Map<String, String>,
    /** The address its prefix (or the default namespace) stands for, when one was declared. */
    val namespace: String?,
) {
    internal val content = ArrayList<Any>()

    /** The name without its prefix: "image". */
    val local: String get() = name.substringAfter(':')

    val prefix: String? get() = name.substringBefore(':', "").takeIf { it.isNotEmpty() }

    val children: List<XmlElement> get() = content.filterIsInstance<XmlElement>()

    /** The attribute's value, or "" when the element has none by that name. */
    fun attr(name: String): String = attributes[name].orEmpty()

    /** All text inside, children's included, in document order. */
    val text: String
        get() {
            val out = StringBuilder()
            collect(out)
            return out.toString()
        }

    private fun collect(out: StringBuilder) {
        for (part in content) if (part is XmlElement) part.collect(out) else out.append(part as String)
    }

    /** Every element below this one, at any depth, whose name as written is [name]. */
    fun descendants(name: String): List<XmlElement> {
        val out = ArrayList<XmlElement>()

        fun walk(e: XmlElement) {
            for (c in e.children) {
                if (c.name == name) out += c
                walk(c)
            }
        }
        walk(this)
        return out
    }
}

object Xml {
    /** The root element of [bytes]. Throws when there is none. */
    fun parse(bytes: ByteArray): XmlElement = parse(decode(bytes))

    fun parse(source: String): XmlElement {
        val text = source.removePrefix("\uFEFF")
        var root: XmlElement? = null
        val stack = ArrayList<XmlElement>()
        val scopes = ArrayList<Map<String, String>>()
        var i = 0
        val n = text.length

        fun append(s: String) {
            if (s.isNotEmpty()) stack.lastOrNull()?.content?.add(s)
        }
        while (i < n) {
            val lt = text.indexOf('<', i)
            if (lt < 0) {
                append(unescape(text.substring(i)))
                break
            }
            if (lt > i) append(unescape(text.substring(i, lt)))
            i = lt
            when {
                text.startsWith("<!--", i) -> {
                    val end = text.indexOf("-->", i + 4)
                    i = if (end < 0) n else end + 3
                }

                text.startsWith("<![CDATA[", i) -> {
                    val end = text.indexOf("]]>", i + 9)
                    append(text.substring(i + 9, if (end < 0) n else end))
                    i = if (end < 0) n else end + 3
                }

                text.startsWith("<?", i) -> {
                    val end = text.indexOf("?>", i + 2)
                    i = if (end < 0) n else end + 2
                }

                text.startsWith("<!", i) -> {
                    // DOCTYPE: skipped whole, its bracketed part included. Nothing in it is acted on.
                    var depth = 0
                    var j = i + 2
                    while (j < n) {
                        val c = text[j]
                        if (c == '[') depth++ else if (c == ']') depth-- else if (c == '>' && depth <= 0) break
                        j++
                    }
                    i = if (j >= n) n else j + 1
                }

                text.startsWith("</", i) -> {
                    val end = text.indexOf('>', i + 2)
                    val name = text.substring(i + 2, if (end < 0) n else end).trim()
                    // A close tag with no open one is ignored; one that skips levels closes them all.
                    val at = stack.indexOfLast { it.name == name }
                    if (at >= 0) {
                        while (stack.size > at) {
                            stack.removeAt(stack.size - 1)
                            scopes.removeAt(scopes.size - 1)
                        }
                    }
                    i = if (end < 0) n else end + 1
                }

                else -> {
                    var j = i + 1
                    while (j < n && !text[j].isWhitespace() && text[j] != '>' && text[j] != '/') j++
                    val name = text.substring(i + 1, j)
                    val attributes = LinkedHashMap<String, String>()
                    var selfClosing = false
                    while (j < n) {
                        while (j < n && text[j].isWhitespace()) j++
                        if (j >= n) break
                        if (text[j] == '>') {
                            j++
                            break
                        }
                        if (text[j] == '/') {
                            selfClosing = true
                            j++
                            continue
                        }
                        val start = j
                        while (j < n && text[j] != '=' && text[j] != '>' && text[j] != '/' && !text[j].isWhitespace()) j++
                        val key = text.substring(start, j)
                        while (j < n && text[j].isWhitespace()) j++
                        var value = ""
                        if (j < n && text[j] == '=') {
                            j++
                            while (j < n && text[j].isWhitespace()) j++
                            if (j < n && (text[j] == '"' || text[j] == '\'')) {
                                val quote = text[j]
                                val end = text.indexOf(quote, j + 1).let { if (it < 0) n else it }
                                value = unescape(text.substring(j + 1, end))
                                j = minOf(n, end + 1)
                            } else {
                                val from = j
                                while (j < n && !text[j].isWhitespace() && text[j] != '>') j++
                                value = unescape(text.substring(from, j))
                            }
                        }
                        if (key.isNotEmpty()) attributes[key] = value
                    }
                    i = j
                    if (name.isEmpty()) continue
                    var scope = scopes.lastOrNull() ?: emptyMap()
                    if (attributes.keys.any { it == "xmlns" || it.startsWith("xmlns:") }) {
                        scope = scope +
                            attributes.filterKeys { it == "xmlns" || it.startsWith("xmlns:") }.mapKeys { it.key.substringAfter(':', "") }
                    }
                    val element = XmlElement(name, attributes, scope[name.substringBefore(':', "")])
                    stack.lastOrNull()?.content?.add(element)
                    if (root == null) root = element
                    if (!selfClosing) {
                        stack += element
                        scopes += scope
                    }
                }
            }
        }
        return root ?: error("Empty document")
    }

    private val named = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0")

    /** "&amp;", "&#8217;" and "&#x2019;" as the characters they stand for; anything else is left as written. */
    fun unescape(text: String): String {
        if ('&' !in text) return text
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val end = if (c == '&') text.indexOf(';', i + 1) else -1
            if (end < 0 || end - i > 10) {
                out.append(c)
                i++
                continue
            }
            val body = text.substring(i + 1, end)
            val code =
                when {
                    body.startsWith("#x") || body.startsWith("#X") -> body.drop(2).toIntOrNull(16)
                    body.startsWith("#") -> body.drop(1).toIntOrNull()
                    else -> null
                }
            val known = named[body]
            when {
                known != null -> out.append(known)
                code != null && code in 1..0x10FFFF -> appendCodePoint(out, code)
                else -> {
                    out.append(c)
                    i++
                    continue
                }
            }
            i = end + 1
        }
        return out.toString()
    }

    private fun appendCodePoint(
        out: StringBuilder,
        code: Int,
    ) {
        if (code < 0x10000) {
            out.append(code.toChar())
        } else {
            val v = code - 0x10000
            out.append((0xD800 + (v shr 10)).toChar())
            out.append((0xDC00 + (v and 0x3FF)).toChar())
        }
    }

    /** Bytes as text, by the byte order mark or the encoding the document declares; UTF-8 otherwise. */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            val a = bytes[0].toInt() and 0xFF
            val b = bytes[1].toInt() and 0xFF
            if (a == 0xFF && b == 0xFE) return utf16(bytes, 2, littleEndian = true)
            if (a == 0xFE && b == 0xFF) return utf16(bytes, 2, littleEndian = false)
        }
        val head = buildString { for (k in 0 until minOf(bytes.size, 200)) append((bytes[k].toInt() and 0x7F).toChar()) }
        val declared = Regex("encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']").find(head)?.groupValues?.get(1)?.lowercase()
        return when (declared) {
            "iso-8859-1", "latin1", "iso8859-1", "us-ascii", "windows-1252", "cp1252" -> latin(bytes)
            else -> bytes.decodeToString()
        }
    }

    private fun utf16(
        bytes: ByteArray,
        from: Int,
        littleEndian: Boolean,
    ): String {
        val out = StringBuilder((bytes.size - from) / 2)
        var k = from
        while (k + 1 < bytes.size) {
            val x = bytes[k].toInt() and 0xFF
            val y = bytes[k + 1].toInt() and 0xFF
            out.append((if (littleEndian) (y shl 8) or x else (x shl 8) or y).toChar())
            k += 2
        }
        return out.toString()
    }

    // Windows-1252 differs from Latin-1 only in 0x80..0x9F, where it holds quotes, dashes and the euro.
    private const val CP1252 = "\u20AC\u0081\u201A\u0192\u201E\u2026\u2020\u2021\u02C6\u2030\u0160\u2039\u0152\u008D\u017D\u008F" +
        "\u0090\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u02DC\u2122\u0161\u203A\u0153\u009D\u017E\u0178"

    private fun latin(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(if (v in 0x80..0x9F) CP1252[v - 0x80] else v.toChar())
        }
        return out.toString()
    }
}
