package com.blacksingularities.openexplorer.data

import com.blacksingularities.openexplorer.browser.UrlPolicy
import org.json.JSONArray
import org.json.JSONObject

/** Co jest w pliku kopii – pokazywane przed przywróceniem. */
data class BackupSummary(
    val tiles: Int,
    val bookmarks: Int,
    val containers: Int,
    val sites: Int,
    /** Domeny, dla których kopia dodaje własny JavaScript. */
    val scriptHosts: List<String>,
    /** Zakładki i kafelki uruchamiające kod (`javascript:`). */
    val scriptLinks: Int,
    /** Klucze zabezpieczeń, które kopia wyłącza, a teraz są włączone. */
    val weakened: List<String>,
    /** Domena wyszukiwarki z kopii, gdy różni się od obecnej; null – bez zmiany. */
    val search: String?,
    /** Pełna, zaszyfrowana kopia zawiera też hasła i historię. */
    val passwords: Int = 0,
    val history: Int = 0,
) {
    val hasScripts: Boolean get() = scriptHosts.isNotEmpty() || scriptLinks > 0
}

/** Kontrola pliku kopii przed przywróceniem. Bez zależności od Androida – testowane w BackupImportTest. */
object BackupImport {
    /** Zabezpieczenia i wartość, która je osłabia. */
    val PROTECTIONS = linkedMapOf(
        "ad_block" to false, "https_only" to false, "safe_browsing" to false,
        "block_popups" to false, "third_party_cookies" to true, "do_not_track" to false,
        "incognito_lock" to false, "incognito_hide" to false,
    )

    fun summary(backup: JSONObject, currentSearchUrl: String, current: (String) -> Any?): BackupSummary {
        val settings = backup.optJSONObject("settings") ?: JSONObject()
        val data = backup.optJSONObject("data") ?: JSONObject()
        val sites = data.optJSONArray("sites").objects()
        return BackupSummary(
            tiles = data.optJSONArray("tiles").objects().size,
            bookmarks = data.optJSONArray("bookmarks").objects().size,
            containers = data.optJSONArray("containers").objects().size,
            sites = sites.size,
            scriptHosts = sites.filter { it.optString("js").isNotBlank() }.map { it.optString("host") },
            scriptLinks = LINKS.sumOf { k -> data.optJSONArray(k).objects().count { isScript(it.optString("url")) } },
            weakened = PROTECTIONS.filter { (k, weak) -> settings.opt(k) == weak && current(k) != weak }.keys.toList(),
            search = searchHost(settings)?.takeIf { it != host(currentSearchUrl) },
            passwords = backup.optJSONObject("passwords")?.optJSONArray("items").objects().size,
            history = backup.optJSONArray("history").objects().size,
        )
    }

    /** Kopia bez części, na które użytkownik się nie zgodził. Oryginał zostaje bez zmian. */
    fun filtered(backup: JSONObject, scripts: Boolean, weaken: Boolean): JSONObject {
        val out = JSONObject(backup.toString())
        if (!weaken) out.optJSONObject("settings")?.let { s ->
            PROTECTIONS.forEach { (k, weak) -> if (s.opt(k) == weak) s.remove(k) }
        }
        if (!scripts) out.optJSONObject("data")?.let { d ->
            d.optJSONArray("sites").objects().forEach { it.remove("js") }
            LINKS.forEach { k ->
                d.optJSONArray(k)?.let { a -> d.put(k, JSONArray(a.objects().filterNot { isScript(it.optString("url")) })) }
            }
        }
        return out
    }

    /** Wartość z kopii w typie ustawienia; null, gdy typ się nie zgadza albo adres jest niedozwolony. */
    fun coerce(key: String, default: Any?, value: Any?): Any? = when (default) {
        is Boolean -> value as? Boolean
        is Int -> (value as? Number)?.toInt()
        is Long -> (value as? Number)?.toLong()
        is String -> (value as? String)?.takeIf { v ->
            when (key) {
                "custom_search_url" -> v.isEmpty() || UrlPolicy.isWeb(v)
                "homepage_url" -> !UrlPolicy.hasScheme(v) || UrlPolicy.isWeb(v)
                else -> true
            }
        }
        else -> null
    }

    private val LINKS = listOf("tiles", "bookmarks")

    private fun isScript(url: String) = UrlPolicy.hasScheme(url) && !UrlPolicy.isWeb(url)

    private fun searchHost(s: JSONObject): String? {
        val id = s.optString("search_engine").ifEmpty { return null }
        if (id == "custom") return host(s.optString("custom_search_url"))
        return SEARCH_ENGINES.firstOrNull { it.id == id }?.let { host(it.query) }
    }

    private fun host(url: String): String? = PasswordTools.hostOf(url).takeIf { UrlPolicy.isWeb(url) && it.isNotEmpty() }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
}
