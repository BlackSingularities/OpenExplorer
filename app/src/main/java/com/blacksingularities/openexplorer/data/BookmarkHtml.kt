package com.blacksingularities.openexplorer.data

import com.blacksingularities.openexplorer.browser.UrlPolicy

/**
 * Plik zakładek HTML (Netscape Bookmark File), którego używają Chrome, Firefox, Edge i Safari.
 * Bez zależności od Androida – testowane w BookmarksTest.
 */
object BookmarkHtml {
    /** [skipped] – pozycje inne niż strony http(s), np. zakładki uruchamiające skrypt. */
    class Imported(val bookmarks: List<Bookmark>, val skipped: Int)

    fun looksLike(text: String): Boolean = text.take(4096).contains("NETSCAPE-Bookmark-file", ignoreCase = true) ||
        text.contains("<DT>", ignoreCase = true) && text.contains("<A ", ignoreCase = true)

    fun parse(text: String, now: Long = System.currentTimeMillis()): Imported {
        val out = ArrayList<Bookmark>()
        var skipped = 0
        // Nazwa z <H3> obowiązuje w następnym <DL>; lista bez nagłówka (główna) nie tworzy folderu.
        val path = ArrayList<String?>()
        var heading: String? = null
        var i = 0
        while (true) {
            val open = text.indexOf('<', i)
            if (open < 0) break
            if (text.startsWith("<!--", open)) {
                i = text.indexOf("-->", open).takeIf { it >= 0 }?.plus(3) ?: break
                continue
            }
            val end = tagEnd(text, open)
            if (end < 0) break
            i = end + 1
            val nameEnd = (open + 1 until end).firstOrNull { text[it].isWhitespace() } ?: end
            when (text.substring(open + 1, nameEnd).uppercase()) {
                "H3" -> {
                    val close = closing(text, i, "h3")
                    heading = BookmarkFolders.segment(plain(text.substring(i, close)))
                    i = close
                }
                "DL" -> {
                    path += heading
                    heading = null
                }
                "/DL" -> path.removeLastOrNull()
                "A" -> {
                    val close = closing(text, i, "a")
                    val attrs = text.substring(nameEnd, end)
                    val url = unescape(attribute(attrs, "href").orEmpty()).trim()
                    if (UrlPolicy.isWeb(url)) {
                        val added = attribute(attrs, "add_date")?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.let(::millis)
                        out += Bookmark(
                            title = plain(text.substring(i, close)).ifEmpty { url }, url = url,
                            folder = path.filterNot { it.isNullOrEmpty() }.joinToString("/"),
                            created = added?.takeIf { it <= now } ?: now,
                        )
                    } else skipped++
                    i = close
                }
            }
        }
        return Imported(out, skipped)
    }

    fun write(all: List<Bookmark>): String = buildString {
        append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
        append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        append("<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n")
        folder(all, "", 0)
    }

    private fun StringBuilder.folder(all: List<Bookmark>, path: String, depth: Int) {
        val pad = "    ".repeat(depth)
        append(pad).append("<DL><p>\n")
        BookmarkFolders.children(all, path).forEach { f ->
            append(pad).append("    <DT><H3>").append(escape(BookmarkFolders.name(f))).append("</H3>\n")
            folder(all, f, depth + 1)
        }
        all.filter { it.folder == path }.forEach { b ->
            append(pad).append("    <DT><A HREF=\"").append(escape(b.url)).append("\" ADD_DATE=\"").append(b.created / 1000)
                .append("\">").append(escape(b.title)).append("</A>\n")
        }
        append(pad).append("</DL><p>\n")
    }

    /** ADD_DATE to sekundy; niektóre programy zapisują milisekundy albo mikrosekundy. */
    private fun millis(v: Long): Long = when {
        v < 100_000_000_000L -> v * 1000
        v < 100_000_000_000_000L -> v
        else -> v / 1000
    }

    /** Koniec znacznika z pominięciem „>” w wartościach w cudzysłowie. */
    private fun tagEnd(s: String, from: Int): Int {
        var quote = 0.toChar()
        for (k in from until s.length) {
            val c = s[k]
            when {
                quote != 0.toChar() -> if (c == quote) quote = 0.toChar()
                c == '"' || c == '\'' -> quote = c
                c == '>' -> return k
            }
        }
        return -1
    }

    private fun closing(s: String, from: Int, tag: String): Int =
        s.indexOf("</$tag", from, ignoreCase = true).takeIf { it >= 0 } ?: s.length

    private fun attribute(attrs: String, name: String): String? {
        var i = 0
        while (i < attrs.length) {
            while (i < attrs.length && (attrs[i].isWhitespace() || attrs[i] == '/')) i++
            val start = i
            while (i < attrs.length && attrs[i] != '=' && !attrs[i].isWhitespace()) i++
            val key = attrs.substring(start, i)
            while (i < attrs.length && attrs[i].isWhitespace()) i++
            var value = ""
            if (i < attrs.length && attrs[i] == '=') {
                i++
                while (i < attrs.length && attrs[i].isWhitespace()) i++
                if (i < attrs.length && (attrs[i] == '"' || attrs[i] == '\'')) {
                    val close = attrs.indexOf(attrs[i], i + 1).takeIf { it >= 0 } ?: attrs.length
                    value = attrs.substring(i + 1, close)
                    i = close + 1
                } else {
                    val v = i
                    while (i < attrs.length && !attrs[i].isWhitespace()) i++
                    value = attrs.substring(v, i)
                }
            }
            if (key.equals(name, ignoreCase = true)) return value
            if (key.isEmpty()) i++
        }
        return null
    }

    private val TAG = Regex("<[^>]*>")
    private val SPACE = Regex("\\s+")
    private val ENTITY = Regex("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,6});")

    private fun plain(html: String) = unescape(html.replace(TAG, "")).replace(SPACE, " ").trim()

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun unescape(s: String): String = if ('&' !in s) s else ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        val code = when {
            e.startsWith("#x", ignoreCase = true) -> e.drop(2).toInt(16)
            e.startsWith("#") -> e.drop(1).toInt()
            else -> when (e.lowercase()) {
                "amp" -> 38; "lt" -> 60; "gt" -> 62; "quot" -> 34; "apos" -> 39; "nbsp" -> 160; else -> -1
            }
        }
        if (Character.isValidCodePoint(code) && code !in 0xD800..0xDFFF) String(Character.toChars(code)) else m.value
    }
}
