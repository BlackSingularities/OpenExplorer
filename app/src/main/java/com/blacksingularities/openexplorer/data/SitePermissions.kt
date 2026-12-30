package com.blacksingularities.openexplorer.data

import org.json.JSONArray
import org.json.JSONObject

/** Uprawnienie, które użytkownik może dać albo zabrać jednej stronie. [key] – nazwa w pliku. */
enum class SitePermission(val key: String) {
    CAMERA("camera"), MICROPHONE("microphone"), LOCATION("location"), AUTOPLAY("autoplay"), POPUPS("popups");

    /** Strona pyta o zgodę; autoodtwarzanie i okna mają zamiast pytania ustawienie ogólne. */
    val asks: Boolean get() = this == CAMERA || this == MICROPHONE || this == LOCATION
}

/** Decyzja dla strony; [ASK] – brak własnej (pytanie albo ustawienie ogólne). */
enum class Decision { ASK, ALLOW, DENY }

/**
 * Zapamiętane zgody stron. Kluczem jest dokładna domena – zgoda dla `example.com` nie przechodzi
 * na `cokolwiek.example.com`. Bez zależności od Androida – testowane w SitePermissionsTest.
 */
data class SitePermissions(val host: String, val values: Map<SitePermission, Decision> = emptyMap()) {
    operator fun get(p: SitePermission): Decision = values[p] ?: Decision.ASK

    fun with(p: SitePermission, d: Decision) = copy(values = if (d == Decision.ASK) values - p else values + (p to d))

    fun toJson(): JSONObject = JSONObject().put("host", host).also { o -> values.forEach { (p, d) -> o.put(p.key, d.name.lowercase()) } }

    companion object {
        fun key(host: String): String = host.trim().trimEnd('.').lowercase().removePrefix("www.")

        fun fromJson(o: JSONObject): SitePermissions? {
            val host = key(o.optString("host")).ifEmpty { return null }
            val values = SitePermission.entries.mapNotNull { p ->
                when (o.optString(p.key)) {
                    "allow" -> p to Decision.ALLOW
                    "deny" -> p to Decision.DENY
                    else -> null
                }
            }.toMap()
            return if (values.isEmpty()) null else SitePermissions(host, values)
        }

        fun listToJson(all: Collection<SitePermissions>) = JSONArray(all.map { it.toJson() })

        /**
         * Odpowiedź na prośbę o [asked] bez pytania użytkownika. Odmowa jednego uprawnienia odrzuca całą prośbę
         * (WebView nie umie przyznać jej części). Zapamiętana zgoda działa tylko na zaufanym połączeniu [trusted]:
         * https, dobry certyfikat i strona otwarta wprost, a nie w ramce innej witryny.
         */
        fun decide(saved: SitePermissions?, asked: List<SitePermission>, trusted: Boolean): Decision = when {
            asked.isEmpty() -> Decision.ASK
            asked.any { saved?.get(it) == Decision.DENY } -> Decision.DENY
            trusted && asked.all { saved?.get(it) == Decision.ALLOW } -> Decision.ALLOW
            else -> Decision.ASK
        }
    }
}
