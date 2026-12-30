package com.blacksingularities.openexplorer.data

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Plik, którego nie zepsuje przerwany zapis: dane trafiają najpierw do pliku tymczasowego i są utrwalane
 * na dysku, a dopiero potem zastępują poprzednie. Przy [keepPrevious] poprzednia wersja zostaje obok
 * (`.bak`) i zastępuje plik, którego nie da się odczytać.
 *
 * Zapisy jednego pliku muszą iść po kolei (jeden wątek) – pilnuje tego wywołujący.
 */
class SafeFile(val file: File, private val keepPrevious: Boolean = true) {
    val previous = File(file.path + ".bak")

    /**
     * Wynik [parse] dla pliku, a gdy jest uszkodzony lub go brak – dla poprzedniej wersji; null, gdy nic
     * się nie nadaje. Uszkodzony plik jest odkładany jako `.corrupt`, żeby następny zapis go nie skasował.
     */
    fun <T : Any> read(parse: (ByteArray) -> T): T? {
        if (file.exists()) {
            runCatching { parse(file.readBytes()) }.getOrNull()?.let { return it }
            setAside()
        }
        if (!keepPrevious || !previous.exists()) return null
        return runCatching { parse(previous.readBytes()) }.getOrNull()
    }

    fun setAside() {
        runCatching { move(file, File(file.path + ".corrupt")) }
    }

    /** Zapis; przy błędzie rzuca wyjątek, a dotychczasowe dane zostają. [forget] usuwa też treść z poprzedniej wersji. */
    fun write(bytes: ByteArray, forget: Boolean = false) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        writeSynced(tmp, bytes)
        if (keepPrevious && file.exists()) move(file, previous)
        move(tmp, file)
        if (keepPrevious && forget) {
            writeSynced(tmp, bytes)
            move(tmp, previous)
        }
    }

    private fun writeSynced(target: File, bytes: ByteArray) = FileOutputStream(target).use {
        it.write(bytes)
        it.fd.sync()
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
