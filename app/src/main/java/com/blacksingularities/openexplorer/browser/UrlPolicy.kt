package com.blacksingularities.openexplorer.browser

import java.net.URL

/** Reguły bezpieczeństwa dla adresów. Bez zależności od Androida – testowane w UrlPolicyTest. */
object UrlPolicy {
    private val WEB = Regex("^https?://[^\\s/?#]+\\S*$", RegexOption.IGNORE_CASE)
    private val SCHEME = Regex("^(https?|about|data|file|content|blob|javascript|intent|view-source|ftp|wss?):.*", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val HOST_LIKE = Regex("^\\S+\\.\\p{L}{2,}([:/?#]\\S*)?$")
    private val LOCAL_LIKE = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3}|\\[[0-9a-f:]+])([:/?#]\\S*)?$", RegexOption.IGNORE_CASE)

    /** Pełny adres strony http lub https – jedyny rodzaj, jaki wolno podać z zewnątrz (inna aplikacja, intencja ze strony). */
    fun isWeb(url: String?): Boolean = url != null && WEB.matches(url)

    /** Tekst zaczyna się od schematu adresu (także `javascript:` i `file:`). */
    fun hasScheme(text: String): Boolean = SCHEME.matches(text.trim())

    /**
     * Tekst wygląda jak adres, a nie zapytanie. Adresy zawierają prywatne ścieżki i tokeny,
     * więc nie wolno ich wysyłać do podpowiedzi wyszukiwarki.
     */
    fun looksLikeAddress(text: String): Boolean {
        val t = text.trim()
        return t.contains("://") || hasScheme(t) || HOST_LIKE.matches(t) || LOCAL_LIKE.matches(t)
    }

    /** Adres w sieci lokalnej, gdzie zwykle nie ma HTTPS: localhost, adres IP albo domena .local. */
    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase()
        return h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || Regex("^\\d+(\\.\\d+){3}$").matches(h)
    }

    /**
     * Następny adres po przekierowaniu; null, gdy nie wolno za nim iść: inny schemat niż http(s)
     * albo zejście z połączenia szyfrowanego na nieszyfrowane.
     */
    fun redirect(from: URL, location: String): URL? {
        val next = runCatching { URL(from, location) }.getOrNull() ?: return null
        val scheme = next.protocol.lowercase()
        if (scheme != "https" && scheme != "http" || next.host.isNullOrEmpty()) return null
        if (from.protocol.equals("https", ignoreCase = true) && scheme != "https") return null
        return next
    }

    /**
     * Nagłówek Referer jak w przeglądarkach (strict-origin-when-cross-origin): pełny adres w tej samej
     * domenie, sama domena dla innej, nic przy zejściu z https na http.
     */
    fun referer(page: String?, target: URL): String? {
        if (!isWeb(page)) return null
        val from = runCatching { URL(page) }.getOrNull() ?: return null
        if (from.protocol.equals("https", ignoreCase = true) && !target.protocol.equals("https", ignoreCase = true)) return null
        if (origin(from) == origin(target)) return "${origin(from)}${from.file.ifEmpty { "/" }}"
        return origin(from) + "/"
    }

    /** Schemat, domena i port (tylko niestandardowy) – bez loginu i hasła z adresu. */
    private fun origin(u: URL): String {
        val port = u.port.takeIf { it > 0 && it != u.defaultPort }
        return u.protocol.lowercase() + "://" + u.host.lowercase() + (port?.let { ":$it" } ?: "")
    }
}
