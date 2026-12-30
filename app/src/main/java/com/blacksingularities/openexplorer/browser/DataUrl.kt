package com.blacksingularities.openexplorer.browser

import java.io.ByteArrayOutputStream
import java.util.Base64

/** Plik zapisany w samym adresie: `data:[typ][;base64],treść`. */
class DataUrl(val mime: String, val bytes: ByteArray) {
    companion object {
        fun parse(url: String): DataUrl? {
            if (!url.startsWith("data:", ignoreCase = true)) return null
            val comma = url.indexOf(',')
            if (comma < 0) return null
            val meta = url.substring(5, comma)
            val body = percentDecode(url, comma + 1)
            val bytes = if (meta.trim().endsWith(";base64", ignoreCase = true)) {
                runCatching { Base64.getMimeDecoder().decode(body) }.getOrNull() ?: return null
            } else body
            return DataUrl(meta.substringBefore(';').trim().lowercase().ifEmpty { "text/plain" }, bytes)
        }

        private fun percentDecode(text: String, from: Int): ByteArray {
            val out = ByteArrayOutputStream(text.length - from)
            var i = from
            while (i < text.length) {
                val c = text[i]
                val code = if (c == '%' && i + 2 < text.length) hex(text[i + 1]) * 16 + hex(text[i + 2]) else -1
                if (code >= 0) {
                    out.write(code)
                    i += 3
                } else if (c.code < 0x80) {
                    out.write(c.code)
                    i++
                } else {
                    val n = Character.charCount(text.codePointAt(i))
                    out.write(text.substring(i, i + n).toByteArray())
                    i += n
                }
            }
            return out.toByteArray()
        }

        /** Wartość cyfry; -1000 dla innych znaków, żeby suma pary była ujemna. */
        private fun hex(c: Char): Int = Character.digit(c, 16).takeIf { it >= 0 } ?: -1000

        /** Bezpieczna nazwa podana przez stronę: bez folderów, znaków sterujących i niedozwolonych; pusta → null. */
        fun safeName(name: String?): String? = name?.substringAfterLast('/')?.substringAfterLast('\\')
            ?.filter { it.code >= 32 && it !in "\"*:<>?|\u007f" && it !in '\u202a'..'\u202e' && it !in '\u2066'..'\u2069' }
            ?.trim()?.trimStart('.')?.takeLast(120)?.takeIf { it.isNotBlank() }
    }
}
