package com.blacksingularities.openexplorer.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.blacksingularities.openexplorer.OpenExplorerApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Codzienna pełna kopia w folderze wybranym przez użytkownika. Hasła do kopii aplikacja nie zapisuje: zostaje
 * tylko wyprowadzony z niego klucz, zaszyfrowany kluczem z Android Keystore, poza kopią systemową.
 */
class AutoBackup(private val context: Context, private val backup: () -> FullBackup) {
    private val sp = context.getSharedPreferences("auto_backup", Context.MODE_PRIVATE)
    private val keyFile = File(context.noBackupFilesDir, "auto-backup.key")
    private val box = KeystoreBox("openexplorer.autobackup.v1")
    private val lock = Mutex()

    /** Folder kopii (adres drzewa dokumentów); null = wyłączona. */
    var folder by mutableStateOf(sp.getString("folder", null)?.let(Uri::parse))
        private set
    var lastTime by mutableStateOf(sp.getLong("time", 0L))
        private set
    /** Ostatnia próba się nie udała. */
    var failed by mutableStateOf(sp.getBoolean("failed", false))
        private set

    /** Nazwa folderu do pokazania. */
    val folderName: String
        get() = folder?.let { runCatching { DocumentsContract.getTreeDocumentId(it).substringAfterLast(':').substringAfterLast('/') }.getOrNull() }
            .orEmpty().ifEmpty { folder?.authority.orEmpty() }

    /** Włącza kopię; pierwsza powstaje od razu, a gdy się nie uda, kopia zostaje wyłączona i leci wyjątek. */
    suspend fun enable(tree: Uri, password: String) {
        val previous = folder
        context.contentResolver.takePersistableUriPermission(tree, FLAGS)
        try {
            withContext(Dispatchers.Default) {
                val key = BackupCrypto.newKey(password)
                val o = JSONObject().put("key", b64(key.bytes)).put("salt", b64(key.salt)).put("iterations", key.iterations)
                SafeFile(keyFile, keepPrevious = false).write(box.seal(o.toString().toByteArray()))
            }
            if (sp.getString("device", null) == null) sp.edit { putString("device", UUID.randomUUID().toString().take(6)) }
            write(tree)
        } catch (e: Exception) {
            if (previous != tree) release(tree)
            forget()
            if (previous != null && previous != tree) release(previous)
            throw e
        }
        if (previous != null && previous != tree) release(previous)
        folder = tree
        sp.edit { putString("folder", tree.toString()) }
        schedule()
    }

    /** Wyłącza kopię. Zapisane już pliki zostają w folderze. */
    fun disable() {
        folder?.let(::release)
        forget()
    }

    private fun forget() {
        folder = null
        failed = false
        sp.edit { remove("folder").remove("failed") }
        keyFile.delete()
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }

    private fun release(tree: Uri) {
        runCatching { context.contentResolver.releasePersistableUriPermission(tree, FLAGS) }
    }

    /** Kopia do ustawionego folderu; false, gdy się nie udała. */
    suspend fun run(): Boolean {
        val tree = folder ?: return true
        return try {
            write(tree)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
            sp.edit { putBoolean("failed", true) }
            false
        }
    }

    private suspend fun write(tree: Uri) = lock.withLock {
        withContext(Dispatchers.IO) {
            val o = JSONObject(box.open(keyFile.readBytes()).decodeToString())
            val key = BackupCrypto.Key(unb64(o.getString("key")), unb64(o.getString("salt")), o.getInt("iterations"))
            val bytes = BackupCrypto.encrypt(backup().full(), key).toString().toByteArray()
            val resolver = context.contentResolver
            val device = sp.getString("device", null).orEmpty()
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val now = System.currentTimeMillis()
            val doc = DocumentsContract.createDocument(resolver, parent, "application/json", BackupFiles.name(device, now))
                ?: throw IOException("create")
            try {
                (resolver.openOutputStream(doc) ?: throw IOException("open")).use { it.write(bytes) }
            } catch (e: Exception) {
                // Niedokończony plik nie może udawać kopii.
                runCatching { DocumentsContract.deleteDocument(resolver, doc) }
                throw e
            }
            // Starsze kopie znikają dopiero po udanym zapisie nowej.
            runCatching { prune(tree, device) }
            lastTime = now
            failed = false
            sp.edit { putLong("time", now).putBoolean("failed", false) }
        }
    }

    private fun prune(tree: Uri, device: String) {
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val files = HashMap<String, String>()
        resolver.query(children, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) files[c.getString(1) ?: continue] = c.getString(0)
        }
        BackupFiles.toDelete(files.keys.toList(), device).forEach { name ->
            runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, files.getValue(name))) }
        }
    }

    private fun schedule() {
        val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(1, TimeUnit.DAYS, 6, TimeUnit.HOURS)
            .setInitialDelay(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    private fun b64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String): ByteArray = Base64.getDecoder().decode(s)

    private companion object {
        const val NAME = "auto-backup"
        const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}

class AutoBackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when {
        (applicationContext as OpenExplorerApp).autoBackup.run() -> Result.success()
        runAttemptCount < 3 -> Result.retry()
        else -> Result.success()
    }
}
