package com.blacksingularities.openexplorer.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Nazwy plików automatycznej kopii. Bez zależności od Androida – testowane w BackupCryptoTest. */
object BackupFiles {
    const val KEEP = 5

    /** [device] – znacznik telefonu: w jednym folderze mogą leżeć kopie z kilku urządzeń. */
    fun name(device: String, time: Long): String =
        "OpenExplorer-auto-$device-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(time)) + ".json"

    /** Kopie tego telefonu ponad [keep] najnowszych. Pliki o innych nazwach nigdy tu nie trafiają. */
    fun toDelete(names: List<String>, device: String, keep: Int = KEEP): List<String> {
        val own = Regex("OpenExplorer-auto-" + Regex.escape(device) + "-\\d{8}-\\d{6}\\.json")
        return names.filter { own.matches(it) }.sortedDescending().drop(keep)
    }
}
