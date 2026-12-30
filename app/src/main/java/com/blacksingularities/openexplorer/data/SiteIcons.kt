package com.blacksingularities.openexplorer.data

import android.content.Context
import android.graphics.Bitmap
import java.io.File
import java.util.concurrent.Executors

/**
 * Ikony odwiedzonych stron, zapisane z tego, co strona sama podała WebView. Listy (historia, hasła, karty)
 * korzystają tylko z nich, więc domeny użytkownika nie trafiają do zewnętrznych serwisów z ikonami.
 */
object SiteIcons {
    private const val DIR = "site-icons"
    /** Zapisy i czyszczenie po kolei – spóźniony zapis nie przywróci ikony po wyczyszczeniu danych. */
    private val io = Executors.newSingleThreadExecutor()

    private fun dir(context: Context) = File(context.cacheDir, DIR)

    /** Nazwa pliku dla domeny; null, gdy domena ma nietypowe znaki. */
    fun fileName(host: String): String? = host.lowercase().removePrefix("www.")
        .takeIf { h -> h.isNotEmpty() && h.length <= 200 && !h.startsWith('.') && h.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' || it == '_' } }
        ?.let { "$it.png" }

    /** Zapisana ikona domeny albo null. */
    fun find(context: Context, host: String): File? = fileName(host)?.let { File(dir(context), it) }?.takeIf { it.exists() }

    fun save(context: Context, host: String, icon: Bitmap) {
        val name = fileName(host) ?: return
        val dir = dir(context)
        io.execute {
            runCatching {
                dir.mkdirs()
                val tmp = File(dir, "$name.tmp")
                tmp.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
                tmp.renameTo(File(dir, name))
            }
        }
    }

    fun clear(context: Context) {
        val dir = dir(context)
        io.execute { dir.deleteRecursively() }
    }

    /** Usuwa dawną pamięć ikon, w której były też domeny z haseł i kart incognito (do wersji 1.9.2). */
    fun removeLegacyCache(context: Context) {
        val old = File(context.cacheDir, "icons")
        io.execute { if (old.exists()) old.deleteRecursively() }
    }
}
