package com.blacksingularities.openexplorer.browser

/** Zasady wznawiania pobierania: dalszy ciąg można dopisać tylko do tej samej wersji pliku. */
object ResumeRules {
    /** Zakres z nagłówka Content-Range; [start] = -1 dla „bytes ∗/123”, [total] = -1, gdy nieznany. */
    data class Range(val start: Long, val total: Long)

    private val RANGE = Regex("^bytes\\s+(?:(\\d+)-\\d+|\\*)/(\\d+|\\*)$", RegexOption.IGNORE_CASE)

    fun contentRange(header: String?): Range? {
        val m = RANGE.find(header?.trim() ?: return null) ?: return null
        return Range(m.groupValues[1].toLongOrNull() ?: -1, m.groupValues[2].toLongOrNull() ?: -1)
    }

    /** Znacznik wersji do nagłówka If-Range: mocny ETag, a bez niego data zmiany. Słabego ETag nie wolno tak używać. */
    fun validator(etag: String?, lastModified: String?): String? =
        etag?.trim()?.takeIf { it.startsWith('"') } ?: lastModified?.trim()?.takeIf { it.isNotEmpty() }

    /** Czy odpowiedź 206 to dalszy ciąg pliku, z którego mamy już [offset] bajtów. */
    fun continues(offset: Long, total: Long, validator: String?, header: String?, newValidator: String?): Boolean {
        val r = contentRange(header) ?: return false
        return r.start == offset && (total <= 0 || r.total < 0 || r.total == total) &&
            (validator == null || newValidator == null || validator == newValidator)
    }

    /** Czy odpowiedź 416 znaczy, że mamy już cały plik (a nie że zmienił się na serwerze). */
    fun complete(offset: Long, total: Long, header: String?): Boolean {
        val size = contentRange(header)?.total?.takeIf { it >= 0 } ?: total
        return size > 0 && offset == size && (total <= 0 || total == size)
    }
}
