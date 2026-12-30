package com.blacksingularities.openexplorer.ui

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Największy wczytywany plik kopii lub haseł. */
private const val MAX_TEXT = 32 * 1024 * 1024

/** Tekst z pliku wybranego przez użytkownika (w tle – plik może leżeć w chmurze); null, gdy pusty lub niedostępny. */
internal suspend fun readText(ctx: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    ctx.contentResolver.openInputStream(uri)?.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_TEXT) throw IOException("> 32 MB")
        }
        out.toByteArray().decodeToString().removePrefix("\uFEFF")
    }?.takeIf { it.isNotBlank() }
}

/** Zapis w tle. „wt” obcina starszą, dłuższą zawartość – bez tego zostałaby jej końcówka. */
internal suspend fun writeText(ctx: Context, uri: Uri, text: String) = withContext(Dispatchers.IO) {
    val out = runCatching { ctx.contentResolver.openOutputStream(uri, "wt") }.getOrNull()
        ?: ctx.contentResolver.openOutputStream(uri) ?: throw IOException(uri.authority)
    out.use { it.write(text.toByteArray()) }
}

/** Kopia obrazu w tle; niedokończony plik nie zastępuje poprzedniego. */
internal suspend fun copyImage(ctx: Context, uri: Uri, target: File): Boolean = withContext(Dispatchers.IO) {
    val tmp = File(target.path + ".tmp")
    runCatching {
        val copied = ctx.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: 0L
        copied > 0 && tmp.renameTo(target)
    }.getOrDefault(false).also { if (!it) tmp.delete() }
}
