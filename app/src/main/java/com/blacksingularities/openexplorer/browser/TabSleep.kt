package com.blacksingularities.openexplorer.browser

/** Które karty uśpić, żeby otwarte strony nie zajęły całej pamięci. */
object TabSleep {
    /** Karta z żywym WebView; [pinned] – bieżąca, wysyłająca plik, z otwartym pytaniem albo stroną, którą otworzyła. */
    data class Live(val id: Long, val lastShown: Long, val pinned: Boolean)

    /** Najdawniej oglądane karty ponad [keep] (karty przypięte też zajmują miejsce, ale nigdy nie są usypiane). */
    fun candidates(tabs: List<Live>, keep: Int): List<Long> =
        tabs.filter { !it.pinned }.sortedBy { it.lastShown }.take((tabs.size - keep).coerceAtLeast(0)).map { it.id }

    /** Ile stron trzymać naraz przy [memoryMb] MB pamięci na aplikację. */
    fun limit(memoryMb: Int, lowRam: Boolean): Int = when {
        lowRam -> 3
        memoryMb < 192 -> 4
        memoryMb < 384 -> 7
        else -> 10
    }

    /** Ile stron zostawić na prośbę systemu o zwolnienie pamięci; null – nic nie robić. */
    fun keepFor(level: Int): Int? = when {
        level >= 80 || level in 15..19 -> 1 // TRIM_MEMORY_COMPLETE, TRIM_MEMORY_RUNNING_CRITICAL
        level >= 40 -> 2 // TRIM_MEMORY_BACKGROUND, TRIM_MEMORY_MODERATE
        else -> null
    }
}
