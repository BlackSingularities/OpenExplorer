package com.blacksingularities.openexplorer.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Treść kopii: ustawienia i dane, a w pełnej (zawsze szyfrowanej) także hasła i historia. */
class FullBackup(private val settings: Settings, private val store: Store, private val passwords: PasswordStore) {
    /** Zapisanych haseł nie da się teraz odczytać – kopia bez nich udawałaby pełną. */
    class PasswordsLocked : Exception()

    fun plain(): JSONObject = JSONObject().put("app", "OpenExplorer").put("version", 1)
        .put("settings", settings.export()).put("data", store.export())

    suspend fun full(): JSONObject {
        // Listy zmienia główny wątek, więc na nim powstaje ich kopia.
        val o = withContext(Dispatchers.Main) {
            plain().put("passwords", passwords.exportJson() ?: throw PasswordsLocked())
        }
        return o.put("history", store.exportHistory())
    }
}
