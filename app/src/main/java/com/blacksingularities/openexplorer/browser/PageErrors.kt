package com.blacksingularities.openexplorer.browser

import java.io.File

/** Dlaczego strona się nie wczytała. */
enum class PageErrorKind { OFFLINE, DNS, CONNECT, TIMEOUT, HTTPS, CERTIFICATE, OTHER }

/** Błąd wczytania strony pokazywany zamiast angielskiego komunikatu WebView. [detail] – opis techniczny. */
class PageError(val kind: PageErrorKind, val url: String, val detail: String, val time: Long)

/** Rozpoznawanie błędów i kopii offline. Bez zależności od Androida – testowane w PageErrorsTest. */
object PageErrors {
    /** Kod z WebViewClient.ERROR_*; null – zostaje ekran WebView (np. ostrzeżenie o groźnej stronie). */
    fun kind(code: Int, online: Boolean): PageErrorKind? = when (code) {
        UNSAFE_RESOURCE, UNSUPPORTED_SCHEME, AUTHENTICATION, PROXY_AUTHENTICATION -> null
        else -> when {
            !online -> PageErrorKind.OFFLINE
            code == HOST_LOOKUP -> PageErrorKind.DNS
            code == CONNECT || code == IO -> PageErrorKind.CONNECT
            code == TIMEOUT -> PageErrorKind.TIMEOUT
            code == SSL_HANDSHAKE -> PageErrorKind.HTTPS
            else -> PageErrorKind.OTHER
        }
    }

    /**
     * WebView zgłasza początek strony także dla własnego ekranu błędu, tuż po samym błędzie –
     * taki początek nie może go skasować.
     */
    fun survives(error: PageError, url: String, now: Long): Boolean = sameUrl(error.url, url) && now - error.time in 0..1500

    fun sameUrl(a: String, b: String): Boolean = normalized(a) == normalized(b)

    private fun normalized(url: String) = url.substringBefore('#').trimEnd('/')

    /** Adres strony zapisanej w pliku MHT (nagłówek `Snapshot-Content-Location`). */
    fun savedUrl(head: String): String? = head.lineSequence().takeWhile { it.isNotBlank() }
        .firstOrNull { it.startsWith(LOCATION, ignoreCase = true) }?.substring(LOCATION.length)?.trim()?.ifEmpty { null }

    /** Najnowsza zapisana kopia strony [url] w katalogu [dir]. */
    fun offlineCopy(dir: File, url: String): File? =
        dir.listFiles { f -> f.extension == "mht" }.orEmpty().sortedByDescending { it.lastModified() }.firstOrNull { f ->
            runCatching {
                val buf = ByteArray(8192)
                val n = f.inputStream().use { it.read(buf) }
                savedUrl(String(buf, 0, n.coerceAtLeast(0), Charsets.UTF_8))?.let { sameUrl(it, url) }
            }.getOrNull() == true
        }

    private const val LOCATION = "Snapshot-Content-Location:"
    private const val HOST_LOOKUP = -2
    private const val AUTHENTICATION = -4
    private const val PROXY_AUTHENTICATION = -5
    private const val CONNECT = -6
    private const val IO = -7
    private const val TIMEOUT = -8
    private const val UNSUPPORTED_SCHEME = -10
    private const val SSL_HANDSHAKE = -11
    private const val UNSAFE_RESOURCE = -16
}
