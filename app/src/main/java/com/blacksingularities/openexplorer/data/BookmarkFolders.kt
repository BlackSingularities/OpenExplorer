package com.blacksingularities.openexplorer.data

/**
 * Foldery zakładek zapisane jako ścieżka „Praca/Klienci” w polu [Bookmark.folder]; pusta = poza folderami.
 * Bez zależności od Androida – testowane w BookmarksTest.
 */
object BookmarkFolders {
    /** Ścieżka bez pustych części i zbędnych odstępów. */
    fun clean(path: String): String = path.split('/').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("/")

    /** Nazwa folderu bez znaku, który rozdziela ścieżkę. */
    fun segment(name: String): String = name.replace('/', '-').trim()

    fun name(path: String): String = path.substringAfterLast('/')

    fun parent(path: String): String = path.substringBeforeLast('/', "")

    private fun isIn(folder: String, path: String) = path.isEmpty() || folder == path || folder.startsWith("$path/")

    /** Zakładki w [path] razem z podfolderami. */
    fun inside(all: List<Bookmark>, path: String): List<Bookmark> = all.filter { isIn(it.folder, path) }

    /** Bezpośrednie podfoldery [path] w kolejności alfabetycznej. */
    fun children(all: List<Bookmark>, path: String): List<String> {
        val prefix = if (path.isEmpty()) "" else "$path/"
        return all.map { it.folder }.filter { it.isNotEmpty() && it != path && it.startsWith(prefix) }
            .map { prefix + it.removePrefix(prefix).substringBefore('/') }.distinct().sortedBy { it.lowercase() }
    }

    /** Wszystkie foldery, także pośrednie. */
    fun all(all: List<Bookmark>): List<String> = all.map { it.folder }.distinct().filter { it.isNotEmpty() }
        .flatMap { f -> f.split('/').runningReduce { a, b -> "$a/$b" } }.distinct().sortedBy { it.lowercase() }

    /** Zmiana ścieżki folderu [from] na [to] razem z podfolderami. */
    fun rename(all: List<Bookmark>, from: String, to: String): List<Bookmark> =
        if (from.isEmpty()) all
        else all.map { b -> if (isIn(b.folder, from)) b.copy(folder = clean(to + b.folder.removePrefix(from))) else b }

    /** Kolejność listy: new / old / title / site. */
    fun sorted(list: List<Bookmark>, order: String): List<Bookmark> = when (order) {
        "old" -> list.sortedBy { it.created }
        "title" -> list.sortedBy { it.title.ifBlank { it.url }.lowercase() }
        "site" -> list.sortedWith(compareBy({ PasswordTools.hostOf(it.url) }, { it.title.lowercase() }))
        else -> list.sortedByDescending { it.created }
    }
}
