package com.blacksingularities.openexplorer.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.blacksingularities.openexplorer.OpenExplorerApp
import com.blacksingularities.openexplorer.R
import com.blacksingularities.openexplorer.browser.BrowserState
import com.blacksingularities.openexplorer.data.BackupCrypto
import com.blacksingularities.openexplorer.data.BackupImport
import com.blacksingularities.openexplorer.data.BackupSummary
import com.blacksingularities.openexplorer.data.FullBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/** Strona ustawień „Kopia zapasowa”: pełna szyfrowana, automatyczna, zwykła i przywracanie. */
@Composable
fun BackupPage(state: BrowserState) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as OpenExplorerApp
    val scope = rememberCoroutineScope()
    val s = state.settings
    val auto = app.autoBackup
    /** Hasło ustalane przed wyborem pliku (full) albo folderu (auto). */
    var newPassword by remember { mutableStateOf<String?>(null) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var encrypted by remember { mutableStateOf<JSONObject?>(null) }
    var review by remember { mutableStateOf<Pair<JSONObject, BackupSummary>?>(null) }

    fun failed(e: Throwable) = state.toast(
        if (e is FullBackup.PasswordsLocked) ctx.getString(R.string.backup_passwords_locked)
        else ctx.getString(R.string.settings_backup_save_error, e.message.orEmpty()),
    )
    fun save(uri: Uri, build: suspend () -> String) {
        busy = true
        scope.launch {
            runCatching { writeText(ctx, uri, build()) }
                .onSuccess { state.snack(ctx.getString(R.string.settings_backup_saved)) }.onFailure(::failed)
            busy = false
        }
    }
    val fullFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val p = password
        password = ""
        if (uri != null) save(uri) {
            check(p.isNotEmpty()) { ctx.getString(R.string.backup_password_lost) }
            val o = app.fullBackup.full()
            withContext(Dispatchers.Default) { BackupCrypto.encrypt(o, BackupCrypto.newKey(p)).toString() }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val p = password
        password = ""
        if (uri != null && p.isNotEmpty()) {
            busy = true
            scope.launch {
                runCatching { auto.enable(uri, p) }
                    .onSuccess { state.snack(ctx.getString(R.string.backup_auto_on)) }.onFailure(::failed)
                busy = false
            }
        }
    }
    val plainFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) save(uri) { app.fullBackup.plain().toString(2) }
    }
    fun show(o: JSONObject) {
        review = o to BackupImport.summary(o, s.searchUrl(""), s::value)
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val o = JSONObject(readText(ctx, uri) ?: error(ctx.getString(R.string.settings_backup_empty_file)))
                if (BackupCrypto.isEncrypted(o)) encrypted = o else show(o)
            }.onFailure { state.toast(ctx.getString(R.string.settings_backup_invalid, it.message.orEmpty())) }
        }
    }

    // Pełna kopia zawiera hasła, więc – jak ich eksport – wymaga potwierdzenia tożsamości.
    fun start(kind: String) {
        if (busy) return
        state.authenticate(ctx.getString(R.string.backup_auth)) { ok -> if (ok) newPassword = kind }
    }
    val working = if (busy) stringResource(R.string.backup_working) else null
    ClickRow(stringResource(R.string.backup_full), working ?: stringResource(R.string.backup_full_hint)) { start("full") }
    ToggleRow(
        stringResource(R.string.backup_auto),
        if (auto.folder == null) stringResource(R.string.backup_auto_hint) else stringResource(R.string.backup_auto_folder, auto.folderName),
        auto.folder != null,
    ) { on -> if (on) start("auto") else auto.disable() }
    if (auto.folder != null) {
        val last = if (auto.lastTime > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(auto.lastTime)) else "–"
        ClickRow(stringResource(R.string.backup_auto_now), working ?: stringResource(R.string.backup_auto_last, last)) {
            if (!busy) {
                busy = true
                scope.launch {
                    if (auto.run()) state.snack(ctx.getString(R.string.settings_backup_saved)) else state.toast(ctx.getString(R.string.backup_auto_failed))
                    busy = false
                }
            }
        }
        if (auto.failed) Text(
            stringResource(R.string.backup_auto_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
    }
    ClickRow(stringResource(R.string.settings_backup_export), stringResource(R.string.settings_backup_export_hint)) { plainFile.launch("OpenExplorer-kopia.json") }
    ClickRow(stringResource(R.string.settings_backup_import), stringResource(R.string.backup_import_hint)) { importer.launch(arrayOf("application/json", "*/*")) }

    newPassword?.let { kind ->
        NewBackupPassword(onDismiss = { newPassword = null }) {
            newPassword = null
            password = it
            if (kind == "full") fullFile.launch("OpenExplorer-pelna-kopia.json") else folder.launch(null)
        }
    }
    encrypted?.let { file ->
        AskBackupPassword(file, onDismiss = { encrypted = null }, onInvalid = {
            encrypted = null
            state.toast(ctx.getString(R.string.settings_backup_invalid, it.message.orEmpty()))
        }) {
            encrypted = null
            runCatching { show(it) }.onFailure { e -> state.toast(ctx.getString(R.string.settings_backup_invalid, e.message.orEmpty())) }
        }
    }
    review?.let { (backup, info) ->
        ImportDialog(info, onDismiss = { review = null }) { choice ->
            review = null
            scope.launch { restore(ctx, state, backup, choice) }
        }
    }
}

private suspend fun restore(ctx: Context, state: BrowserState, backup: JSONObject, choice: ImportChoice) {
    runCatching {
        val o = withContext(Dispatchers.Default) { BackupImport.filtered(backup, choice.scripts, choice.weaken) }
        o.optJSONObject("settings")?.let { state.settings.import(it) }
        o.optJSONObject("data")?.let { state.store.import(it) }
        if (choice.history) o.optJSONArray("history")?.let { state.store.importHistory(it) }
        state.applySettingsToAll()
        val done = { state.snack(ctx.getString(R.string.settings_backup_restored)) }
        val passwords = o.optJSONObject("passwords")
        // Komunikat o haśle dopiero po udanym zapisie; błąd zapisu ma własny komunikat.
        if (choice.passwords && passwords != null) state.passwords.importJson(passwords) { done() } else done()
    }.onFailure { state.toast(ctx.getString(R.string.settings_backup_invalid, it.message.orEmpty())) }
}

@Composable
private fun NewBackupPassword(onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    val short = first.length < BackupCrypto.MIN_PASSWORD
    val differs = second.isNotEmpty() && first != second
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.backup_password_text, BackupCrypto.MIN_PASSWORD))
                PasswordField(first, { first = it }, stringResource(R.string.backup_password))
                PasswordField(second, { second = it }, stringResource(R.string.backup_password_repeat))
                if (differs) Text(stringResource(R.string.backup_password_differs), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = !short && first == second, onClick = { onDone(first) }) { Text(stringResource(R.string.backup_next)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun AskBackupPassword(file: JSONObject, onDismiss: () -> Unit, onInvalid: (Throwable) -> Unit, onDone: (JSONObject) -> Unit) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_open_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PasswordField(password, { password = it; wrong = false }, stringResource(R.string.backup_password))
                if (wrong) Text(stringResource(R.string.backup_password_wrong), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                if (busy) Text(stringResource(R.string.backup_working), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = password.isNotEmpty() && !busy, onClick = {
                busy = true
                scope.launch {
                    val result = withContext(Dispatchers.Default) { runCatching { BackupCrypto.decrypt(file, password) } }
                    busy = false
                    result.onSuccess(onDone).onFailure { if (it is BackupCrypto.WrongPassword) wrong = true else onInvalid(it) }
                }
            }) { Text(stringResource(R.string.backup_next)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
