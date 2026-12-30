package com.blacksingularities.openexplorer.browser

/** Zasady porządkowania kart. Bez zależności od Androida – testowane w TabRulesTest. */
object TabRules {
    data class Info(val id: Long, val usedAt: Long, val keep: Boolean)

    /**
     * Karty nieoglądane od [days] dni (0 = wyłączone). [Info.keep] – bieżąca, przypięta albo pusta.
     * Czas z przyszłości (przestawiony zegar) i brak czasu nigdy nie zamykają karty.
     */
    fun expired(tabs: List<Info>, days: Int, now: Long): List<Long> {
        if (days <= 0) return emptyList()
        val limit = now - days * DAY
        return tabs.filter { !it.keep && it.usedAt in 1 until limit }.map { it.id }
    }

    /** Kolejność na liście: przypięte, potem grupy (razem, od pierwszej karty), na końcu karty bez grupy. */
    fun <T> sections(tabs: List<T>, pinned: (T) -> Boolean, group: (T) -> String): List<Section<T>> {
        val (top, rest) = tabs.partition(pinned)
        val grouped = rest.filter { group(it).isNotEmpty() }.groupBy(group)
        val loose = rest.filter { group(it).isEmpty() }
        return buildList {
            if (top.isNotEmpty()) add(Section(null, true, top))
            grouped.forEach { (name, list) -> add(Section(name, false, list)) }
            if (loose.isNotEmpty()) add(Section(null, false, loose))
        }
    }

    /** Fragment listy kart; [group] – nazwa grupy albo null. */
    class Section<T>(val group: String?, val pinned: Boolean, val tabs: List<T>)

    fun matches(query: String, vararg fields: String): Boolean {
        val q = query.trim().lowercase()
        return q.isEmpty() || fields.any { it.lowercase().contains(q) }
    }

    const val MAX_GROUP_NAME = 40
    private const val DAY = 24 * 60 * 60_000L
}
