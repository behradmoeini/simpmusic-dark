package com.maxrave.simpmusic.podcast

import com.maxrave.simpmusic.compat.Xml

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
            // Any element named "outline", at any depth: folders nest them.
            val root = Xml.parse(bytes)
            (listOfNotNull(root.takeIf { it.name == "outline" }) + root.descendants("outline"))
                .mapNotNull { outline ->
                    val url = outline.attr("xmlUrl").trim().replace(Regex("^(feed|podcast|itpc|pcast)://"), "https://")
                    if (!url.startsWith("http")) return@mapNotNull null
                    val title = outline.attr("title").ifBlank { outline.attr("text") }.ifBlank { url }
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
