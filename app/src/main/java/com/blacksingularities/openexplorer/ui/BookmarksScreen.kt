package com.blacksingularities.openexplorer.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.blacksingularities.openexplorer.R
import com.blacksingularities.openexplorer.browser.BrowserState
import com.blacksingularities.openexplorer.browser.TabRules
import com.blacksingularities.openexplorer.data.Bookmark
import com.blacksingularities.openexplorer.data.BookmarkFolders
import com.blacksingularities.openexplorer.data.BookmarkHtml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BookmarksScreen(state: BrowserState, onBack: () -> Unit, onOpen: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = state.store
    var query by remember { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Bookmark?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    val all = store.bookmarks.toList()
    // Folder istnieje, dopóki coś w nim jest – po usunięciu ostatniej zakładki wracamy wyżej.
    val here = generateSequence(folder) { BookmarkFolders.parent(it) }.first { f -> f.isEmpty() || all.any { it.folder == f || it.folder.startsWith("$f/") } }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { uri ->
        if (uri != null) scope.launch {
            runCatching { writeText(ctx, uri, withContext(Dispatchers.Default) { BookmarkHtml.write(all) }) }
                .onSuccess { state.snack(ctx.getString(R.string.library_bookmarks_exported)) }
                .onFailure { state.toast(ctx.getString(R.string.settings_backup_save_error, it.message.orEmpty())) }
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val text = readText(ctx, uri).orEmpty()
                withContext(Dispatchers.Default) { if (BookmarkHtml.looksLike(text)) BookmarkHtml.parse(text) else null }
            }.onSuccess { found ->
                if (found == null) return@onSuccess state.toast(ctx.getString(R.string.library_bookmarks_bad_file))
                val n = store.addBookmarks(found.bookmarks)
                val left = found.bookmarks.size - n + found.skipped
                val added = ctx.resources.getQuantityString(R.plurals.library_bookmarks_added, n, n)
                state.snack(if (left == 0) added else added + " " + ctx.getString(R.string.library_bookmarks_left, left))
            }.onFailure { state.toast(ctx.getString(R.string.library_bookmarks_bad_file)) }
        }
    }

    BackHandler(enabled = here.isNotEmpty()) { folder = BookmarkFolders.parent(here) }
    LibraryScaffold(
        if (here.isEmpty()) stringResource(R.string.library_bookmarks) else BookmarkFolders.name(here),
        { if (here.isEmpty()) onBack() else folder = BookmarkFolders.parent(here) }, query, { query = it },
        actions = {
            Box {
                RoundIcon(Icons.Filled.MoreVert, stringResource(R.string.library_more)) { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    listOf(
                        "new" to R.string.library_sort_new, "old" to R.string.library_sort_old,
                        "title" to R.string.library_sort_title, "site" to R.string.library_sort_site,
                    ).forEach { (id, label) ->
                        DropdownMenuItem(
                            { Text(stringResource(label)) }, { state.settings.bookmarkSort = id; menu = false },
                            leadingIcon = { if (state.settings.bookmarkSort == id) Icon(Icons.Filled.Check, null) },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem({ Text(stringResource(R.string.library_import_html)) }, { menu = false; importer.launch(arrayOf("text/html", "*/*")) })
                    DropdownMenuItem({ Text(stringResource(R.string.library_export_html)) }, { menu = false; exporter.launch("OpenExplorer-zakladki.html") }, enabled = all.isNotEmpty())
                }
            }
        },
    ) { m ->
        // Wyszukiwanie obejmuje też podfoldery.
        val searching = query.isNotBlank()
        val folders = if (searching) emptyList() else BookmarkFolders.children(all, here)
        val list = BookmarkFolders.sorted(
            if (searching) BookmarkFolders.inside(all, here).filter { TabRules.matches(query, it.title, it.url) } else all.filter { it.folder == here },
            state.settings.bookmarkSort,
        )
        if (list.isEmpty() && folders.isEmpty()) Empty(stringResource(if (searching) R.string.common_nothing_found else R.string.library_bookmarks_empty), m)
        else LazyColumn(m) {
            items(folders, key = { "f:$it" }) { f ->
                FolderRow(BookmarkFolders.name(f), BookmarkFolders.inside(all, f).size, { folder = f }, { renaming = f }, { deleting = f })
            }
            items(list, key = { it.id }) { b ->
                SiteRow(b.url, b.title, if (searching && b.folder.isNotEmpty()) hostOf(b.url) + " · " + b.folder else hostOf(b.url), { onOpen(b.url) }) {
                    IconButton(onClick = { editing = b }) { Icon(Icons.Filled.Edit, stringResource(R.string.common_edit)) }
                    IconButton(onClick = {
                        store.removeBookmark(b.id)
                        state.snack(ctx.getString(R.string.menu_bookmark_removed), ctx.getString(R.string.common_undo)) { store.saveBookmark(b) }
                    }) { Icon(Icons.Filled.Close, stringResource(R.string.common_delete)) }
                }
            }
        }
    }

    editing?.let { b -> EditBookmark(b, BookmarkFolders.all(all), onDismiss = { editing = null }) { store.saveBookmark(it); editing = null } }
    renaming?.let { f ->
        var name by remember(f) { mutableStateOf(BookmarkFolders.name(f)) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.library_folder_rename)) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.library_name)) }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = BookmarkFolders.segment(name).isNotEmpty(), onClick = {
                    store.renameFolder(f, BookmarkFolders.clean(BookmarkFolders.parent(f) + "/" + BookmarkFolders.segment(name)))
                    renaming = null
                }) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    deleting?.let { f ->
        val inside = BookmarkFolders.inside(all, f)
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.library_folder_delete_title, BookmarkFolders.name(f))) },
            text = { Text(pluralStringResource(R.plurals.library_folder_delete_text, inside.size, inside.size)) },
            confirmButton = {
                TextButton(onClick = { store.removeBookmarks(inside.map { it.id }.toSet()); deleting = null }) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            // Sam folder bez zakładek: przechodzą poziom wyżej.
            dismissButton = {
                TextButton(onClick = { store.renameFolder(f, BookmarkFolders.parent(f)); deleting = null }) { Text(stringResource(R.string.library_folder_keep)) }
            },
        )
    }
}

@Composable
private fun FolderRow(name: String, count: Int, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Folder, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(pluralStringResource(R.plurals.library_folder_count, count, count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.library_folder_menu, name)) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.library_folder_rename)) }, { menu = false; onRename() })
                DropdownMenuItem({ Text(stringResource(R.string.common_delete)) }, { menu = false; onDelete() })
            }
        }
    }
}

@Composable
private fun EditBookmark(b: Bookmark, folders: List<String>, onDismiss: () -> Unit, onSave: (Bookmark) -> Unit) {
    var title by remember(b) { mutableStateOf(b.title) }
    var url by remember(b) { mutableStateOf(b.url) }
    var folder by remember(b) { mutableStateOf(b.folder) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_edit_bookmark)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.library_name)) }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.library_address)) }, singleLine = true)
                OutlinedTextField(
                    folder, { folder = it }, label = { Text(stringResource(R.string.library_folder)) }, singleLine = true,
                    supportingText = { Text(stringResource(R.string.library_folder_hint)) },
                )
                folders.filter { it != folder && it.contains(folder.trim(), ignoreCase = true) }.take(5).forEach { f ->
                    Row(Modifier.fillMaxWidth().clickable { folder = f }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Folder, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(f, Modifier.padding(start = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(b.copy(title = title, url = normalizeUrl(url), folder = BookmarkFolders.clean(folder))) }) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}
