package com.blacksingularities.openexplorer.browser

import com.blacksingularities.openexplorer.data.Domains

/** Usuwanie ciasteczek strony na starszym WebView, który nie potrafi wyczyścić danych jednej witryny. */
object SiteCookies {
    /**
     * Nagłówki Set-Cookie wygaszające ciasteczka z [cookies] („a=1; b=2”). Ciasteczko samego hosta usuwa tylko
     * wpis bez Domain, a ciasteczko domeny – wpis z dokładnie tą domeną, więc potrzebne są wszystkie warianty.
     */
    fun expire(cookies: String, host: String, https: Boolean): List<String> {
        val base = Domains.base(host)
        val domains = generateSequence(host) { h -> h.substringAfter('.', "").takeIf { h != base && it.isNotEmpty() } }.toList()
        val end = "=; Max-Age=0; Path=/" + if (https) "; Secure" else ""
        return cookies.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.distinct()
            .flatMap { name -> listOf(name + end) + domains.map { "$name$end; Domain=$it" } }
    }
}
