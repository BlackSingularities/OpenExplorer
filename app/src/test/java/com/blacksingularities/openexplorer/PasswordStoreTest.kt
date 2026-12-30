package com.blacksingularities.openexplorer

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.blacksingularities.openexplorer.data.Credential
import com.blacksingularities.openexplorer.data.PasswordStore
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Hasła nie mogą zniknąć przez chwilowy błąd klucza, uszkodzony plik ani nieudany zapis. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PasswordStoreTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()
    private val dir get() = File(context.filesDir, "data")
    private val file get() = File(dir, "passwords.bin")
    private val previous get() = File(dir, "passwords.bin.bak")

    @Before
    fun setUp() {
        FakeKeys.key = null
        FakeKeys.available = true
        Security.addProvider(FakeKeys)
    }

    @After
    fun tearDown() = Security.removeProvider(FakeKeys.name)

    private fun login(user: String, password: String = "hasło-$user") = Credential(origin = "https://a.pl", username = user, password = password)
    private fun PasswordStore.names() = items.map { it.username }.sorted()

    /** Czeka na zapis w tle i jego wynik na głównym wątku. */
    private fun until(what: String, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Brak: $what" }
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun PasswordStore.saveNow(c: Credential) {
        var saved = false
        save(c) { saved = true }
        until("zapis") { saved }
    }

    private fun storeWith(vararg users: String) = PasswordStore(context).apply { users.forEach { saveNow(login(it)) } }

    @Test
    fun backupMergesAndNewerPasswordWins() {
        val now = System.currentTimeMillis()
        val backup = storeWith("a", "b").exportJson()!!
        val items = backup.getJSONArray("items")
        items.getJSONObject(0).put("password", "nowsze").put("updated", now + 60_000)
        items.getJSONObject(1).put("password", "starsze").put("updated", 1L)
        items.put(org.json.JSONObject(items.getJSONObject(0).toString()).put("username", "c"))
        val store = PasswordStore(context)
        var changed: Int? = null
        store.importJson(backup) { changed = it }
        until("import") { changed != null }
        assertEquals(2, changed)
        val back = PasswordStore(context)
        assertEquals(listOf("a", "b", "c"), back.names())
        assertEquals(listOf("nowsze", "hasło-b", "nowsze"), back.items.sortedBy { it.username }.map { it.password })
        assertEquals(3, back.items.map { it.id }.distinct().size)
    }

    @Test
    fun savedLoginsComeBack() {
        storeWith("a", "b")
        assertEquals(listOf("a", "b"), PasswordStore(context).names())
        assertFalse(String(file.readBytes()).contains("hasło"))
    }

    @Test
    fun unavailableKeyKeepsFileAndBlocksChanges() {
        storeWith("a", "b")
        val before = file.readBytes()
        FakeKeys.available = false
        val store = PasswordStore(context)
        assertTrue(store.locked)
        var errors = 0
        store.onSaveError = { errors++ }
        store.save(login("c"))
        store.clear()
        assertEquals(2, errors)
        assertArrayEquals(before, file.readBytes())

        FakeKeys.available = true
        var recovered: Int? = null
        store.recover { recovered = it }
        until("odzyskanie") { recovered != null }
        assertEquals(2, recovered)
        assertFalse(store.locked)
        assertEquals(listOf("a", "b"), store.names())
    }

    @Test
    fun lockedStoreRetriesByItself() {
        storeWith("a")
        FakeKeys.available = false
        val store = PasswordStore(context)
        FakeKeys.available = true
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        until("samoczynny odczyt") { !store.locked }
        assertEquals(listOf("a"), store.names())
    }

    @Test
    fun damagedFileUsesPreviousVersion() {
        storeWith("a", "b")
        file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        val store = PasswordStore(context)
        assertTrue(store.restoredPrevious)
        assertFalse(store.locked)
        assertEquals(listOf("a"), store.names())
        store.saveNow(login("c"))
        assertEquals(listOf("a", "c"), PasswordStore(context).names())
    }

    @Test
    fun startingFreshKeepsOldFileForLater() {
        storeWith("a", "b")
        val oldKey = FakeKeys.key
        FakeKeys.key = null
        val store = PasswordStore(context)
        assertTrue(store.locked)
        store.startFresh()
        until("nowa lista") { !store.locked }
        assertTrue(store.hasSetAside)
        store.saveNow(login("c"))

        var result: Int? = 0
        var done = false
        store.recover { result = it; done = true }
        until("próba") { done }
        assertEquals(null, result)
        assertTrue(store.hasSetAside)

        // Klucz wrócił (np. po naprawie systemu): stare loginy dołączają do nowych.
        FakeKeys.key = oldKey
        done = false
        store.recover { result = it; done = true }
        until("odzyskanie") { done }
        assertEquals(2, result)
        assertFalse(store.hasSetAside)
        assertEquals(listOf("a", "b", "c"), PasswordStore(context).names())
    }

    @Test
    fun failedSaveIsReportedAndKeepsOldFile() {
        val store = storeWith("a")
        val before = file.readBytes()
        // Folder w miejscu pliku tymczasowego – zapis się nie uda.
        val obstacle = File(dir, "passwords.bin.tmp").apply { mkdirs() }
        var errors = 0
        var saved = false
        store.onSaveError = { errors++ }
        store.save(login("b")) { saved = true }
        until("błąd zapisu") { errors > 0 }
        assertTrue(store.saveFailed)
        assertFalse(saved)
        assertArrayEquals(before, file.readBytes())

        obstacle.delete()
        store.saveAgain { saved = true }
        until("ponowny zapis") { saved }
        assertFalse(store.saveFailed)
        assertEquals(listOf("a", "b"), PasswordStore(context).names())
    }

    @Test
    fun removedLoginIsNotLeftInPreviousVersion() {
        val store = storeWith("a", "b")
        var removed = false
        store.remove(store.items.first { it.username == "a" }.id) { removed = true }
        until("usunięcie") { removed }
        assertArrayEquals(file.readBytes(), previous.readBytes())
        assertEquals(listOf("b"), PasswordStore(context).names())
    }
}

/** Namiastka Android Keystore: jeden klucz, który może być chwilowo niedostępny albo zniknąć. */
private object FakeKeys : Provider("AndroidKeyStore", 1.0, "test") {
    @Volatile var key: SecretKey? = null
    @Volatile var available = true

    init {
        put("KeyStore.AndroidKeyStore", FakeStore::class.java.name)
        put("KeyGenerator.AES", FakeGenerator::class.java.name)
    }
}

class FakeGenerator : KeyGeneratorSpi() {
    override fun engineInit(random: SecureRandom?) = Unit
    override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
    override fun engineInit(size: Int, random: SecureRandom?) = Unit
    override fun engineGenerateKey(): SecretKey =
        SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "AES").also { FakeKeys.key = it }
}

class FakeStore : KeyStoreSpi() {
    override fun engineGetEntry(alias: String?, protection: KeyStore.ProtectionParameter?): KeyStore.Entry? {
        if (!FakeKeys.available) throw KeyStoreException("Keystore niedostępny")
        return FakeKeys.key?.let { KeyStore.SecretKeyEntry(it) }
    }
    override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    override fun engineGetKey(alias: String?, password: CharArray?): Key? = FakeKeys.key
    override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
    override fun engineGetCertificate(alias: String?): Certificate? = null
    override fun engineGetCreationDate(alias: String?): Date? = null
    override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
    override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
    override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
    override fun engineDeleteEntry(alias: String?) = Unit
    override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
    override fun engineContainsAlias(alias: String?) = FakeKeys.key != null
    override fun engineSize() = 1
    override fun engineIsKeyEntry(alias: String?) = true
    override fun engineIsCertificateEntry(alias: String?) = false
    override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
}
