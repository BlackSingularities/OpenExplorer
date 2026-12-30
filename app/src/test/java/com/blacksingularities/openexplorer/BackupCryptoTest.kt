package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.data.BackupCrypto
import com.blacksingularities.openexplorer.data.BackupFiles
import org.json.JSONObject
import org.junit.Assert.assertThrows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pełna kopia: bez hasła nieczytelna, a zmieniony plik jest odrzucany. */
class BackupCryptoTest {
    private val backup = JSONObject().put("app", "OpenExplorer").put("passwords", "tajne-hasło-ą")
    private val password = "długie hasło ó"
    // Najmniejsza liczba powtórzeń przyjmowana z pliku – szybszy test.
    private val key = BackupCrypto.newKey(password, 100_000)
    private fun file() = JSONObject(BackupCrypto.encrypt(backup, key).toString())

    @Test
    fun roundTrip() {
        val f = file()
        assertTrue(BackupCrypto.isEncrypted(f))
        assertFalse(BackupCrypto.isEncrypted(backup))
        assertFalse(f.toString().contains("tajne"))
        assertEquals(backup.toString(), BackupCrypto.decrypt(f, password).toString())
        // „ó” zapisane jako litera i osobny znak to nadal to samo hasło.
        assertEquals(backup.toString(), BackupCrypto.decrypt(f, "długie hasło o\u0301").toString())
    }

    @Test
    fun everyBackupHasNewIv() = assertFalse(file().getString("iv") == file().getString("iv"))

    @Test
    fun wrongPasswordAndTampering() {
        assertThrows(BackupCrypto.WrongPassword::class.java) { BackupCrypto.decrypt(file(), "inne hasło 123") }
        val data = file().getString("data")
        val changed = (if (data[0] == 'A') 'B' else 'A') + data.substring(1)
        assertThrows(BackupCrypto.WrongPassword::class.java) { BackupCrypto.decrypt(file().put("data", changed), password) }
        assertThrows(BackupCrypto.WrongPassword::class.java) { BackupCrypto.decrypt(file().put("iterations", 100_001), password) }
    }

    @Test
    fun refusesExtremeIterationsAndUnknownFormat() {
        listOf(0, 1000, 2_000_000_000).forEach { n ->
            assertThrows(IllegalArgumentException::class.java) { BackupCrypto.decrypt(file().put("iterations", n), password) }
        }
        assertThrows(IllegalArgumentException::class.java) { BackupCrypto.decrypt(file().put("v", 2), password) }
        assertThrows(IllegalArgumentException::class.java) { BackupCrypto.decrypt(backup, password) }
    }

    @Test
    fun prunesOnlyOwnFiles() {
        val own = (1..7).map { BackupFiles.name("abc123", it * 86_400_000L) }
        val foreign = listOf(BackupFiles.name("fff000", 0), "OpenExplorer-kopia.json", "zdjęcie.jpg", own[0].replace(".json", " (1).json"))
        assertEquals(own.take(2).toSet(), BackupFiles.toDelete((own + foreign).shuffled(), "abc123").toSet())
        assertTrue(BackupFiles.toDelete(own.take(5), "abc123").isEmpty())
    }
}
