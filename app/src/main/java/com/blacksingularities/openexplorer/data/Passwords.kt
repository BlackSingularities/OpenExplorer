package com.blacksingularities.openexplorer.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.AEADBadTagException

/** Zapisany login. [origin] – „https://example.com”. */
data class Credential(
    val id: String = UUID.randomUUID().toString(),
    val origin: String,
    val username: String,
    val password: String,
    val note: String = "",
    val created: Long = System.currentTimeMillis(),
    val updated: Long = System.currentTimeMillis(),
    val lastUsed: Long = 0L,
    val uses: Int = 0,
) {
    val host: String get() = PasswordTools.hostOf(origin)
}

/**
 * Własny menedżer haseł (niezależny od Google, Edge i innych usług autouzupełniania).
 *
 * Hasła i lista stron „nigdy nie zapisuj” leżą w jednym pliku zaszyfrowanym AES-256-GCM.
 * Klucz powstaje w Android Keystore (sprzętowo, jeśli telefon to umożliwia) i nie da się go
 * odczytać ani wynieść z urządzenia – plik skopiowany gdzie indziej jest bezużyteczny.
 * Plik jest wyłączony z systemowej kopii zapasowej (reguły w res/xml).
 *
 * Android Keystore bywa chwilowo niedostępny. Dlatego błąd odczytu nie usuwa ani nie zastępuje pliku:
 * menedżer jest wtedy zablokowany ([locked]), sam ponawia próby i niczego nie zapisuje, dopóki hasła
 * nie wrócą albo użytkownik nie zacznie od nowa ([startFresh] odkłada plik na bok).
 */
class PasswordStore(context: Context) {
    private val app = context.applicationContext
    private val dir = File(context.filesDir, "data").apply { mkdirs() }
    private val safe = SafeFile(File(dir, "passwords.bin"))
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor()

    val items: SnapshotStateList<Credential> = mutableStateListOf()
    /** Domeny, dla których użytkownik nie chce zapisywać haseł. */
    val never: SnapshotStateList<String> = mutableStateListOf()

    /** Zapisanych haseł nie da się teraz odczytać; zmiany są wstrzymane, żeby nie nadpisać pliku. */
    var locked by mutableStateOf(false)
        private set

    /** Plik był uszkodzony – wczytano poprzednią wersję (może w niej brakować ostatniej zmiany). */
    var restoredPrevious by mutableStateOf(false)
        private set

    /** Obok leży odłożony plik, którego wcześniej nie udało się odczytać. */
    var hasSetAside by mutableStateOf(false)
        private set

    /** Ostatni zapis się nie udał – zmiany są tylko w pamięci. */
    var saveFailed by mutableStateOf(false)
        private set

    /** Wywoływane na głównym wątku, gdy zmiany nie udało się zapisać. */
    var onSaveError: (() -> Unit)? = null

    init {
        hasSetAside = setAsideFiles().isNotEmpty()
        runCatching { read() }.fold(::show) {
            locked = true
            RETRIES.forEach { delay -> main.postDelayed({ if (locked) retry {} }, delay) }
        }
    }

    private class Content(val items: List<Credential>, val never: List<String>, val fromPrevious: Boolean = false)

    private fun parse(file: File): Content {
        val o = JSONObject(String(decrypt(file.readBytes()), Charsets.UTF_8))
        val items = o.optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.toCredential() } }
        val never = o.optJSONArray("never")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }
        return Content(items.orEmpty(), never.orEmpty())
    }

    /** Treść pliku; wyjątek, gdy hasła są, ale nie da się ich teraz odczytać. */
    private fun read(): Content {
        val file = safe.file
        if (!file.exists() && !safe.previous.exists()) return Content(emptyList(), emptyList())
        var error: Exception? = null
        if (file.exists()) {
            for (attempt in 1..3) {
                try {
                    return parse(file)
                } catch (e: Exception) {
                    error = e
                    if (isDamaged(e)) break
                    Thread.sleep(50)
                }
            }
            // Kłopot z kluczem, a nie z plikiem: starsza wersja nie pomoże, a mogłaby cofnąć zmiany.
            error?.takeUnless { isDamaged(it) }?.let { throw it }
        }
        if (!safe.previous.exists()) throw error ?: UnrecoverableKeyException()
        val previous = parse(safe.previous)
        if (file.exists()) setAside(file)
        return Content(previous.items, previous.never, fromPrevious = true)
    }

    private fun isDamaged(e: Exception) = e is AEADBadTagException || e is JSONException ||
        e is IndexOutOfBoundsException || e is IllegalArgumentException

    private fun show(c: Content) {
        items.clear()
        items.addAll(c.items)
        never.clear()
        never.addAll(c.never)
        locked = false
        restoredPrevious = c.fromPrevious
        hasSetAside = setAsideFiles().isNotEmpty()
    }

    private fun retry(done: (Boolean) -> Unit) = writer.execute {
        val result = runCatching { read() }
        main.post {
            if (locked) result.onSuccess(::show)
            done(!locked)
        }
    }

    private fun setAsideFiles(): List<File> =
        dir.listFiles()?.filter { it.name.startsWith(SET_ASIDE) && it.name.endsWith(".bin") }.orEmpty()

    private fun setAside(file: File) {
        val target = File(dir, SET_ASIDE + System.currentTimeMillis() + "-" + file.name.length + ".bin")
        check(file.renameTo(target)) { "rename" }
    }

    /**
     * Ponowna próba odczytu: zablokowanego pliku, a gdy menedżer działa – plików odłożonych wcześniej.
     * Wynik to liczba odzyskanych loginów albo null, gdy nadal nie da się ich odczytać.
     */
    fun recover(done: (Int?) -> Unit) {
        if (locked) return retry { ok -> done(if (ok) items.size else null) }
        writer.execute {
            val readable = setAsideFiles().mapNotNull { f -> runCatching { f to parse(f) }.getOrNull() }
            main.post {
                if (readable.isEmpty()) return@post done(null)
                var n = 0
                readable.forEach { (_, c) ->
                    c.items.forEach { old ->
                        val same = find(old.origin, old.username)
                        if (same == null) {
                            items.add(old)
                            n++
                        } else if (old.updated > same.updated && old.password != same.password) {
                            items[items.indexOf(same)] = old.copy(id = same.id)
                            n++
                        }
                    }
                    c.never.filter { it !in never }.forEach { never.add(it) }
                }
                // Odłożony plik znika dopiero, gdy jego hasła są bezpiecznie zapisane.
                persist {
                    readable.forEach { (f, _) -> f.delete() }
                    hasSetAside = setAsideFiles().isNotEmpty()
                    done(n)
                }
            }
        }
    }

    /** Pusty menedżer mimo nieodczytanych haseł. Ich plik zostaje odłożony i można go później odzyskać. */
    fun startFresh() {
        if (!locked) return
        writer.execute {
            val ok = runCatching { listOf(safe.file, safe.previous).filter { it.exists() }.forEach(::setAside) }.isSuccess
            main.post { if (ok) show(Content(emptyList(), emptyList())) else onSaveError?.invoke() }
        }
    }

    /** Trwałe usunięcie odłożonych plików, których nie udało się odczytać. */
    fun deleteSetAside() {
        setAsideFiles().forEach { it.delete() }
        hasSetAside = setAsideFiles().isNotEmpty()
    }

    /** Ponowienie nieudanego zapisu. */
    fun saveAgain(onSaved: () -> Unit) = persist(onSaved = onSaved)

    /** Zmiany są możliwe tylko przy odczytanym pliku. */
    private fun canChange(): Boolean {
        if (locked) onSaveError?.invoke()
        return !locked
    }

    /** Zapis w tle; [onSaved] dopiero po udanym zapisie. [forget] – usunięte hasło ma zniknąć też z poprzedniej wersji pliku. */
    private fun persist(forget: Boolean = false, onSaved: () -> Unit = {}) {
        if (locked) return
        val json = JSONObject()
            .put("v", 1)
            .put("items", JSONArray(items.map { it.toJson() }))
            .put("never", JSONArray(never.toList()))
            .toString()
        writer.execute {
            val ok = runCatching {
                val plain = json.toByteArray(Charsets.UTF_8)
                val data = encrypt(plain)
                // Plik, którego nie da się odczytać, nie może zastąpić dobrego.
                check(decrypt(data).contentEquals(plain)) { "verify" }
                safe.write(data, forget)
            }.isSuccess
            main.post {
                saveFailed = !ok
                if (ok) onSaved() else onSaveError?.invoke()
            }
        }
    }

    // ---------------- Wyszukiwanie ----------------

    /** Loginy dla domeny: najpierw dokładnie ta domena, potem jej subdomeny i domena główna. */
    fun forHost(host: String): List<Credential> {
        val h = host.lowercase().removePrefix("www.")
        val base = PasswordTools.baseDomain(h)
        return items.filter { it.host == h || PasswordTools.baseDomain(it.host) == base }
            .sortedWith(compareByDescending<Credential> { it.host == h }.thenByDescending { it.lastUsed }.thenBy { it.username.lowercase() })
    }

    /** Login dla adresu „https://example.com:8443” (z dokładnie tym portem). */
    fun find(origin: String, username: String): Credential? {
        val h = PasswordTools.hostOf(origin)
        return items.firstOrNull { it.host == h && it.username == username && PasswordTools.samePort(it.origin, origin) }
    }

    fun byId(id: String): Credential? = items.firstOrNull { it.id == id }

    /** Liczba wpisów z tym samym hasłem (do ostrzeżenia o powtórzonych hasłach). */
    fun reuseCount(password: String): Int = items.count { it.password == password }

    // ---------------- Zmiany ----------------

    fun save(c: Credential, onSaved: () -> Unit = {}) {
        if (!canChange()) return
        val i = items.indexOfFirst { it.id == c.id }
        if (i >= 0) items[i] = c.copy(updated = System.currentTimeMillis()) else items.add(c)
        persist(onSaved = onSaved)
    }

    /** Nowy login albo nowe hasło dla istniejącego (ta sama domena i nazwa użytkownika). */
    fun upsert(origin: String, username: String, password: String, onSaved: () -> Unit = {}) {
        val existing = find(origin, username)
        val c = existing?.copy(password = password, updated = System.currentTimeMillis())
            ?: Credential(origin = origin, username = username, password = password)
        save(c, onSaved)
    }

    fun remove(id: String, onSaved: () -> Unit = {}) {
        if (!canChange()) return
        items.removeAll { it.id == id }
        persist(forget = true, onSaved)
    }

    fun markUsed(id: String) {
        val i = items.indexOfFirst { it.id == id }
        if (i < 0) return
        items[i] = items[i].copy(lastUsed = System.currentTimeMillis(), uses = items[i].uses + 1)
        persist()
    }

    fun isNever(host: String) = host.lowercase().removePrefix("www.") in never

    fun addNever(host: String) {
        if (!canChange()) return
        val h = host.lowercase().removePrefix("www.")
        if (h !in never) never.add(h)
        persist()
    }

    fun removeNever(host: String) {
        if (!canChange()) return
        never.remove(host)
        persist()
    }

    fun clear() {
        if (!canChange()) return
        items.clear()
        persist(forget = true)
    }

    // ---------------- Import i eksport ----------------

    /** Import z CSV (Chrome, Edge, Firefox, Bitwarden…). [onSaved] dostaje liczbę dodanych lub zmienionych loginów. */
    fun importCsv(text: String, onSaved: (Int) -> Unit) {
        if (!canChange()) return
        var n = 0
        PasswordTools.readLogins(text).forEach { l ->
            val existing = find(l.origin, l.username)
            if (existing == null) {
                items.add(Credential(origin = l.origin, username = l.username, password = l.password, note = l.note))
                n++
            } else if (existing.password != l.password) {
                items[items.indexOf(existing)] = existing.copy(password = l.password, updated = System.currentTimeMillis())
                n++
            }
        }
        if (n > 0) persist { onSaved(n) } else onSaved(0)
    }

    /** Eksport w formacie Chrome (zrozumiałym dla większości menedżerów haseł). */
    fun exportCsv(): String = PasswordTools.writeCsv(
        listOf(listOf("name", "url", "username", "password", "note")) +
            items.sortedBy { it.host }.map { listOf(it.host, it.origin, it.username, it.password, it.note) },
    )

    /** Hasła do pełnej, zaszyfrowanej kopii; null, gdy nie da się ich teraz odczytać. */
    fun exportJson(): JSONObject? = if (locked) null else JSONObject()
        .put("items", JSONArray(items.map { it.toJson() })).put("never", JSONArray(never.toList()))

    /** Dołącza hasła z kopii; przy tym samym koncie wygrywa nowsza zmiana. [onSaved] – liczba dodanych i zmienionych. */
    fun importJson(o: JSONObject, onSaved: (Int) -> Unit) {
        if (!canChange()) return
        var n = 0
        val incoming = o.optJSONArray("items")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.toCredential() } }.orEmpty()
        val ids = items.map { it.id }.toHashSet()
        incoming.filter { it.origin.isNotBlank() && it.password.isNotEmpty() }.forEach { c ->
            val same = find(c.origin, c.username)
            if (same == null) {
                val fresh = if (ids.add(c.id)) c else c.copy(id = UUID.randomUUID().toString()).also { ids.add(it.id) }
                items.add(fresh)
                n++
            } else if (c.password != same.password && c.updated > same.updated) {
                items[items.indexOf(same)] = c.copy(id = same.id)
                n++
            }
        }
        val hosts = o.optJSONArray("never")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            .filter { it.isNotBlank() && it !in never }.distinct()
        never.addAll(hosts)
        if (n > 0 || hosts.isNotEmpty()) persist { onSaved(n) } else onSaved(0)
    }

    // ---------------- Szyfrowanie ----------------

    private fun existingKey(): SecretKey? {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        return (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    /** Klucz do zapisu; nowy powstaje tylko tutaj – odczyt starego pliku nowym kluczem i tak by się nie udał. */
    private fun keyForWriting(): SecretKey {
        existingKey()?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    /** [długość IV][IV][szyfrogram z tagiem GCM] */
    private fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.ENCRYPT_MODE, keyForWriting())
        val iv = c.iv
        return byteArrayOf(iv.size.toByte()) + iv + c.doFinal(plain)
    }

    private fun decrypt(data: ByteArray): ByteArray {
        val n = data[0].toInt()
        val iv = data.copyOfRange(1, 1 + n)
        val c = Cipher.getInstance(TRANSFORMATION)
        c.init(Cipher.DECRYPT_MODE, existingKey() ?: throw UnrecoverableKeyException(), GCMParameterSpec(128, iv))
        return c.doFinal(data, 1 + n, data.size - 1 - n)
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "openexplorer.passwords.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val SET_ASIDE = "passwords.unreadable-"
        /** Kolejne próby odczytu po starcie (ms). */
        val RETRIES = longArrayOf(1_000, 5_000, 20_000)
    }
}

private fun Credential.toJson() = JSONObject()
    .put("id", id).put("origin", origin).put("username", username).put("password", password).put("note", note)
    .put("created", created).put("updated", updated).put("lastUsed", lastUsed).put("uses", uses)

private fun JSONObject.toCredential() = Credential(
    id = optString("id").ifEmpty { UUID.randomUUID().toString() },
    origin = optString("origin"),
    username = optString("username"),
    password = optString("password"),
    note = optString("note"),
    created = optLong("created"),
    updated = optLong("updated"),
    lastUsed = optLong("lastUsed"),
    uses = optInt("uses"),
)
