package com.blacksingularities.openexplorer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.blacksingularities.openexplorer.R
import com.blacksingularities.openexplorer.browser.BrowserState
import com.blacksingularities.openexplorer.data.Decision
import com.blacksingularities.openexplorer.data.SitePermission

/** Czyszczenie danych z zakresem czasu i wyborem kontenera; [historyOnly] – okno otwarte z historii. */
@Composable
fun ClearDataDialog(state: BrowserState, historyOnly: Boolean = false, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var range by remember { mutableStateOf("all") }
    // "*" = wszystkie karty, "" = karty bez kontenera, inaczej id kontenera.
    var box by remember { mutableStateOf("*") }
    var history by remember { mutableStateOf(true) }
    var cache by remember { mutableStateOf(!historyOnly) }
    var cookies by remember { mutableStateOf(false) }
    var storage by remember { mutableStateOf(false) }
    var downloads by remember { mutableStateOf(false) }
    val containers = if (state.multiProfile && !historyOnly) state.store.containers.toList() else emptyList()
    val everywhere = box == "*"
    val ranged = range != "all"
    val any = history && everywhere || cookies || !ranged && (cache || storage || downloads && everywhere)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (historyOnly) R.string.library_clear_history else R.string.settings_clear_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ChipsRow(
                    stringResource(R.string.clear_range),
                    listOf("hour" to stringResource(R.string.clear_hour), "day" to stringResource(R.string.clear_day), "all" to stringResource(R.string.clear_all)),
                    range,
                ) { range = it }
                if (containers.isNotEmpty()) ChipsRow(
                    stringResource(R.string.clear_where),
                    listOf("*" to stringResource(R.string.tabs_all), "" to stringResource(R.string.tabs_no_container)) + containers.map { it.id to it.name },
                    box,
                ) { box = it }
                if (!historyOnly) {
                    if (everywhere) CheckRow(stringResource(R.string.settings_clear_history), history) { history = it }
                    if (ranged) {
                        CheckRow(stringResource(R.string.clear_visited), cookies) { cookies = it }
                        Hint(stringResource(R.string.clear_visited_hint))
                    } else {
                        CheckRow(stringResource(R.string.settings_clear_cache), cache) { cache = it }
                        CheckRow(stringResource(R.string.settings_clear_cookies), cookies) { cookies = it }
                        CheckRow(stringResource(R.string.settings_clear_storage), storage) { storage = it }
                        if (everywhere) CheckRow(stringResource(R.string.settings_clear_downloads), downloads) { downloads = it }
                    }
                    if (!everywhere) Hint(stringResource(R.string.clear_container_hint))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = any, onClick = {
                val since = when (range) {
                    "hour" -> System.currentTimeMillis() - 60 * 60_000L
                    "day" -> System.currentTimeMillis() - 24 * 60 * 60_000L
                    else -> 0L
                }
                state.clearData(
                    cache = cache && !ranged, cookies = cookies, history = history && everywhere, storage = storage && !ranged,
                    downloadList = downloads && everywhere && !ranged, since = since, container = box.takeIf { !everywhere },
                )
                onDismiss()
                state.snack(ctx.getString(R.string.settings_data_cleared))
            }) { Text(stringResource(R.string.library_clear)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
}

@Composable
internal fun CheckRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }, verticalAlignment = Alignment.CenterVertically) {
        Checkbox(value, onChange)
        Text(label)
    }
}

/** Decyzje dla jednej strony: pytaj (albo ustawienie ogólne) / zawsze / nigdy. */
@Composable
fun SitePermissionRows(state: BrowserState, host: String) {
    val saved = state.store.permissionsOf(host)
    SitePermission.entries.forEach { p ->
        ChipsRow(
            stringResource(BrowserState.permissionName(p)).replaceFirstChar { it.uppercase() },
            listOf(
                Decision.ASK.name to stringResource(if (p.asks) R.string.permission_ask else R.string.permission_default),
                Decision.ALLOW.name to stringResource(R.string.permission_allow),
                Decision.DENY.name to stringResource(R.string.permission_deny),
            ),
            (saved?.get(p) ?: Decision.ASK).name,
        ) { state.setPermission(host, p, Decision.valueOf(it)) }
    }
}

@Composable
fun SitePermissionsDialog(state: BrowserState, host: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(host) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { SitePermissionRows(state, host) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) } },
    )
}

/** Lista stron z zapamiętaną decyzją; dotknięcie otwiera zmianę, krzyżyk cofa wszystko. */
@Composable
fun SitePermissionsList(state: BrowserState) {
    var editing by remember { mutableStateOf<String?>(null) }
    val all = state.store.permissions.values.sortedBy { it.host }
    if (all.isNotEmpty()) SectionTitle(stringResource(R.string.permission_sites))
    all.forEach { s ->
        Row(
            Modifier.fillMaxWidth().clickable { editing = s.host }.padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(s.host, style = MaterialTheme.typography.bodyLarge)
                val rows = s.values.entries.sortedBy { it.key.ordinal }.map { (p, d) ->
                    stringResource(BrowserState.permissionName(p)) + ": " +
                        stringResource(if (d == Decision.ALLOW) R.string.permission_allow else R.string.permission_deny).lowercase()
                }
                Text(rows.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            RoundIcon(Icons.Rounded.Close, stringResource(R.string.permission_reset, s.host)) {
                state.store.forgetPermissions(s.host)
                state.applySettingsToAll()
            }
        }
    }
    editing?.let { host -> SitePermissionsDialog(state, host) { editing = null } }
}
