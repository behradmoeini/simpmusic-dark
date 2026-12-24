package com.maxrave.simpmusic.podcast

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** The list of followed shows as OPML, the file every podcast app imports and exports. */
internal object Opml {
    fun write(shows: List<OpenPodcastShow>): String =
        buildString {
            appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
            appendLine("""<opml version="2.0">""")
            appendLine("""  <head><title>Podcasts</title></head>""")
            appendLine("""  <body>""")
            for (show in shows) {
                appendLine("""    <outline type="rss" text="${escape(show.title)}" title="${escape(show.title)}" xmlUrl="${escape(show.feedUrl)}"/>""")
            }
            appendLine("""  </body>""")
            appendLine("""</opml>""")
        }

    /** The shows of an OPML file, folders or not. Empty when [bytes] is something else. */
    fun read(bytes: ByteArray): List<OpenPodcastShow> =
        runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply { isExpandEntityReferences = false }
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            val nodes = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).getElementsByTagName("outline")
            (0 until nodes.length)
                .mapNotNull { nodes.item(it) as? Element }
                .mapNotNull { outline ->
                    val url = outline.getAttribute("xmlUrl").trim().replace(Regex("^(feed|podcast|itpc|pcast)://"), "https://")
                    if (!url.startsWith("http")) return@mapNotNull null
                    val title = outline.getAttribute("title").ifBlank { outline.getAttribute("text") }.ifBlank { url }
                    OpenPodcastShow(feedUrl = url, title = title, author = "", imageUrl = null)
                }.distinctBy { it.feedUrl }
        }.getOrDefault(emptyList())

    private fun escape(text: String) =
        text
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
}
