package com.blacksingularities.openexplorer.browser

import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/** Zapisany stan karty: strona [url], na której była, i dane WebView (historia wstecz/dalej, przewinięcie). */
class TabState(val url: String, val fileAccess: Boolean, val entries: Map<String, ByteArray>) {
    val size: Int get() = entries.values.sumOf { it.size }

    fun toBundle() = Bundle().also { b -> entries.forEach { (k, v) -> b.putByteArray(k, v) } }

    fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { d ->
            d.writeInt(MAGIC)
            val u = url.toByteArray()
            d.writeInt(u.size)
            d.write(u)
            d.writeBoolean(fileAccess)
            d.writeInt(entries.size)
            entries.forEach { (k, v) ->
                d.writeUTF(k)
                d.writeInt(v.size)
                d.write(v)
            }
        }
        return out.toByteArray()
    }

    companion object {
        /** Większy stan nie jest zapisywany – karta wróci z samym adresem. */
        const val MAX = 512 * 1024
        private const val MAGIC = 0x4F455431 // OET1

        /** Null, gdy plik jest uszkodzony. */
        fun decode(bytes: ByteArray): TabState? = runCatching {
            DataInputStream(ByteArrayInputStream(bytes)).use { d ->
                check(d.readInt() == MAGIC)
                fun block(): ByteArray {
                    val n = d.readInt()
                    check(n in 0..d.available())
                    return ByteArray(n).also { d.readFully(it) }
                }
                val url = block().decodeToString()
                val files = d.readBoolean()
                val n = d.readInt()
                check(n in 1..16)
                TabState(url, files, (0 until n).associate { d.readUTF() to block() })
            }
        }.getOrNull()

        @Suppress("DEPRECATION")
        fun of(url: String, fileAccess: Boolean, bundle: Bundle): TabState? {
            val entries = bundle.keySet().mapNotNull { k -> (bundle.get(k) as? ByteArray)?.let { k to it } }.toMap()
            return TabState(url, fileAccess, entries).takeIf { entries.isNotEmpty() && it.size <= MAX }
        }
    }
}

/**
 * Stany otwartych kart na dysku, żeby „Wstecz” działało po restarcie aplikacji. Karty incognito nigdy tu nie
 * trafiają, a katalog jest poza kopią systemową. Zapisy i usuwanie idą po kolei w tle.
 */
class TabStates(private val dir: File) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private fun file(key: String) = File(dir, key.filter { it.isLetterOrDigit() } + ".tab")

    fun save(key: String, state: TabState) {
        scope.launch {
            runCatching {
                dir.mkdirs()
                val tmp = File(dir, "write.tmp")
                tmp.writeBytes(state.encode())
                tmp.renameTo(file(key))
            }
        }
    }

    /** Stan karty, o ile zapisano go na tej samej stronie [url] – starszy cofnąłby kartę. */
    fun load(key: String, url: String): TabState? =
        runCatching { TabState.decode(file(key).readBytes()) }.getOrNull()?.takeIf { it.url == url }

    fun delete(key: String) {
        scope.launch { file(key).delete() }
    }

    /** Usuwa stany kart, których nie ma w [keys]. */
    fun keepOnly(keys: Set<String>) {
        val names = keys.map { file(it).name }.toSet()
        scope.launch { dir.listFiles()?.filter { it.name !in names }?.forEach { it.delete() } }
    }

    fun clear() = keepOnly(emptySet())
}
