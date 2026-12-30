package com.blacksingularities.openexplorer.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/** Domena rejestrowana według Public Suffix List (dołączonej do biblioteki OkHttp). */
object Domains {
    private const val MAX = 2000
    private val cache = ConcurrentHashMap<String, String>()

    /**
     * „accounts.google.com” → „google.com”, „a.sklep.com.pl” → „sklep.com.pl”, a „jan.github.io” zostaje w całości,
     * bo pod github.io każda poddomena należy do kogoś innego. Adres IP, localhost i sama końcówka – bez zmian.
     */
    fun base(host: String): String {
        cache[host]?.let { return it }
        // Bez listy każda domena jest osobna: hasła nie trafią wtedy do cudzej poddomeny.
        val base = runCatching { "https://$host/".toHttpUrlOrNull()?.topPrivateDomain() }.getOrNull() ?: host
        if (cache.size >= MAX) cache.clear()
        cache[host] = base
        return base
    }
}
