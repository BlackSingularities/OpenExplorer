package com.blacksingularities.openexplorer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.RestorePage
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blacksingularities.openexplorer.R
import com.blacksingularities.openexplorer.browser.BrowserState
import com.blacksingularities.openexplorer.browser.Tab
import com.blacksingularities.openexplorer.browser.TabRules
import com.blacksingularities.openexplorer.data.Bookmark
import com.blacksingularities.openexplorer.data.Container
import kotlinx.coroutines.launch
import kotlin.math.abs

@Composable
fun TabsScreen(state: BrowserState, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val current = state.current
    var incognito by remember { mutableStateOf(current?.incognito == true) }
    var confirm by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(emptySet<Long>()) }
    /** Karty, dla których wybierana jest grupa. */
    var grouping by remember { mutableStateOf<Set<Long>?>(null) }
    val containers = if (state.multiProfile) state.store.containers.toList() else emptyList()
    // Filtr kontenera zwykłych kart: null = wszystkie, "" = bez kontenera, inaczej id kontenera.
    var box by remember { mutableStateOf<String?>(null) }
    val boxFilter = if (incognito) null else box?.takeIf { id -> id.isEmpty() || containers.any { it.id == id } }
    val locked = incognito && state.incognitoLocked
    val list = if (locked) emptyList() else state.tabs.filter {
        it.incognito == incognito && (boxFilter == null || it.containerId == boxFilter) &&
            TabRules.matches(query, it.displayTitle, it.url, it.group)
    }
    val newIn = boxFilter?.let { id -> containers.firstOrNull { it.id == id } }
    // Zaznaczenie obejmuje tylko widoczne karty – żadna ukryta nie zamknie się przy okazji.
    val selection = list.map { it.id }.filter { it in picked }.toSet()
    val closable = list.filter { !it.pinned }.map { it.id }.toSet()
    val selecting = selection.isNotEmpty()

    fun toggle(id: Long) {
        picked = if (id in selection) selection - id else selection + id
    }
    fun closeAll() {
        state.closeTabs(closable)
        // Zostały przypięte albo inne karty niż pokazane – lista zostaje otwarta tylko wtedy, gdy zawężono ją wyszukiwaniem.
        if (query.isBlank()) onClose()
    }
    BackHandler(enabled = searching) { searching = false; query = "" }
    BackHandler(enabled = selecting) { picked = emptySet() }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
            when {
                selecting -> SelectionBar(state, list, selection, onDone = { picked = emptySet() }, onAll = { picked = list.map { it.id }.toSet() }) { grouping = selection }
                searching -> {
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            query, { query = it }, placeholder = { Text(stringResource(R.string.tabs_search)) }, singleLine = true,
                            shape = RoundedCornerShape(50), modifier = Modifier.weight(1f).focusRequester(focus),
                        )
                        RoundIcon(Icons.Rounded.Close, stringResource(R.string.common_close)) { searching = false; query = "" }
                    }
                }
                else -> Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundIcon(Icons.Rounded.Close, stringResource(R.string.common_close), onClick = onClose)
                    Row(
                        Modifier.weight(1f).padding(horizontal = 6.dp).clip(RoundedCornerShape(50))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp),
                    ) {
                        listOf(
                            false to stringResource(R.string.tabs_normal, state.tabs.count { !it.incognito }),
                            true to stringResource(R.string.tabs_incognito, state.tabs.count { it.incognito }),
                        ).forEach { (k, l) ->
                            val on = k == incognito
                            Text(
                                l, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(50))
                                    .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent)
                                    .clickable { incognito = k; picked = emptySet() }.padding(vertical = 8.dp),
                            )
                        }
                    }
                    if (!locked) RoundIcon(Icons.Rounded.Search, stringResource(R.string.tabs_search)) { searching = true }
                    if (state.closed.isNotEmpty() && !incognito) {
                        RoundIcon(Icons.Rounded.RestorePage, stringResource(R.string.tabs_restore_closed)) { state.reopenClosed() }
                    }
                    TextButton(
                        onClick = { if (state.settings.confirmCloseAll && closable.size > 1) confirm = true else closeAll() },
                        enabled = closable.isNotEmpty(),
                    ) { Text(stringResource(R.string.tabs_close_all_short), fontSize = 11.sp, textAlign = TextAlign.Center, lineHeight = 13.sp) }
                }
            }
            if (!incognito && containers.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val options = listOf<Pair<String?, String>>(null to stringResource(R.string.tabs_all), "" to stringResource(R.string.tabs_no_container)) +
                        containers.map { it.id to it.name }
                    options.forEach { (id, label) ->
                        val on = id == boxFilter
                        val c = containers.firstOrNull { it.id == id }
                        Row(
                            Modifier.clip(RoundedCornerShape(50))
                                .background(if (on) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                                .border(1.dp, if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
                                .clickable { box = id }.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (c != null) Box(Modifier.padding(end = 6.dp).size(8.dp).clip(RoundedCornerShape(50)).background(Color(c.color)))
                            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                        }
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                when {
                    locked -> IncognitoLock(onUnlock = { state.unlockIncognito() }, onLeave = null) { state.closeIncognito() }
                    list.isEmpty() -> Text(
                        stringResource(
                            when {
                                query.isNotBlank() -> R.string.common_nothing_found
                                incognito -> R.string.tabs_empty_incognito
                                else -> R.string.tabs_empty
                            },
                        ),
                        Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val sections = TabRules.sections(list, { it.pinned }, { it.group })
                LazyVerticalGrid(
                    GridCells.Adaptive(150.dp), contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 90.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    sections.forEach { section ->
                        val ids = section.tabs.map { it.id }.toSet()
                        when {
                            section.group != null -> item(key = "g:" + section.group, span = { GridItemSpan(maxLineSpan) }) {
                                GroupHeader(state, section.group, ids, onRename = { grouping = ids })
                            }
                            sections.size > 1 -> item(key = if (section.pinned) "h:pinned" else "h:rest", span = { GridItemSpan(maxLineSpan) }) {
                                SectionLabel(stringResource(if (section.pinned) R.string.tabs_pinned else R.string.tabs_other))
                            }
                        }
                        items(section.tabs, key = { it.id }) { t ->
                            TabCard(
                                t, t.id == current?.id, t.id in selection, containers.firstOrNull { it.id == t.containerId },
                                onClick = { if (selecting) toggle(t.id) else { state.select(t.id); onClose() } },
                                onLongClick = { toggle(t.id) }, onClose = { state.close(t.id) }, Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
        if (!selecting && !locked) ExtendedFloatingActionButton(
            onClick = { state.newTab(incognito = incognito, container = newIn?.id.orEmpty()); onClose() },
            icon = { Icon(if (incognito) Icons.Rounded.VisibilityOff else Icons.Rounded.Add, null) },
            text = {
                Text(
                    when {
                        incognito -> stringResource(R.string.tabs_new_incognito)
                        newIn != null -> stringResource(R.string.tabs_new_in_container, newIn.name)
                        else -> stringResource(R.string.menu_new_tab)
                    },
                )
            },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp),
        )
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.tabs_close_all_title)) },
            text = {
                Column {
                    Text(pluralStringResource(R.plurals.tabs_close_all_text, closable.size, closable.size))
                    if (closable.size < list.size) Text(stringResource(R.string.tabs_close_all_pinned), Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = { TextButton(onClick = { confirm = false; closeAll() }) { Text(stringResource(R.string.common_close)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    grouping?.let { ids ->
        val names = state.tabs.filter { it.incognito == incognito && it.group.isNotEmpty() }.map { it.group }.distinct()
        val now = state.tabs.filter { it.id in ids }.map { it.group }.distinct().singleOrNull().orEmpty()
        GroupDialog(names, now, onDismiss = { grouping = null }) { name ->
            state.setGroup(ids, name)
            grouping = null
            picked = emptySet()
            if (name.isNotEmpty()) state.snack(ctx.getString(R.string.tabs_grouped, name))
        }
    }
}

/** Działania na zaznaczonych kartach. */
@Composable
private fun SelectionBar(state: BrowserState, list: List<Tab>, selection: Set<Long>, onDone: () -> Unit, onAll: () -> Unit, onGroup: () -> Unit) {
    val ctx = LocalContext.current
    val tabs = list.filter { it.id in selection }
    val pinned = tabs.all { it.pinned }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundIcon(Icons.Rounded.Close, stringResource(R.string.common_cancel), onClick = onDone)
        Text(selection.size.toString(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 6.dp))
        RoundIcon(Icons.Rounded.SelectAll, stringResource(R.string.tabs_select_all), onClick = onAll)
        RoundIcon(Icons.Rounded.PushPin, stringResource(if (pinned) R.string.tabs_unpin else R.string.tabs_pin), active = pinned) {
            state.pin(selection, !pinned)
            onDone()
        }
        RoundIcon(Icons.Rounded.CreateNewFolder, stringResource(R.string.tabs_add_to_group), onClick = onGroup)
        RoundIcon(Icons.Rounded.Star, stringResource(R.string.menu_bookmark)) {
            val n = state.store.addBookmarks(tabs.filter { !it.showHome && it.url.isNotEmpty() }.map { Bookmark(title = it.displayTitle, url = it.url) })
            state.snack(ctx.resources.getQuantityString(R.plurals.library_bookmarks_added, n, n))
            onDone()
        }
        TextButton(onClick = { state.closeTabs(selection); onDone() }) { Text(stringResource(R.string.common_close)) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp, top = 6.dp))
}

@Composable
private fun GroupHeader(state: BrowserState, name: String, ids: Set<Long>, onRename: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Text(ids.size.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 8.dp))
        Box {
            RoundIcon(Icons.Rounded.MoreVert, stringResource(R.string.tabs_group_menu), size = 36.dp, iconSize = 18.dp) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.tabs_group_rename)) }, { menu = false; onRename() }, leadingIcon = { Icon(Icons.Rounded.Edit, null) })
                DropdownMenuItem({ Text(stringResource(R.string.tabs_ungroup)) }, { menu = false; state.setGroup(ids, "") }, leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) })
                DropdownMenuItem({ Text(stringResource(R.string.tabs_group_close)) }, { menu = false; state.closeTabs(ids) }, leadingIcon = { Icon(Icons.Rounded.Close, null) })
            }
        }
    }
}

/** Wybór istniejącej grupy albo wpisanie nowej nazwy. */
@Composable
private fun GroupDialog(names: List<String>, current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tabs_group_title)) },
        text = {
            Column {
                OutlinedTextField(name, { name = it.take(TabRules.MAX_GROUP_NAME) }, label = { Text(stringResource(R.string.tabs_group_name)) }, singleLine = true)
                if (names.isNotEmpty()) Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    names.forEach { n ->
                        Text(
                            n, style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                .clickable { name = n }.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(name.trim()) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.common_save)) } },
        dismissButton = {
            if (current.isNotEmpty()) TextButton(onClick = { onPick("") }) { Text(stringResource(R.string.tabs_ungroup)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}

/** Zasłona kart incognito do potwierdzenia tożsamości. [onLeave] – przejście do zwykłych kart (null = bez przycisku). */
@Composable
fun IncognitoLock(onUnlock: () -> Unit, onLeave: (() -> Unit)?, onCloseAll: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.Lock, null, Modifier.size(40.dp))
        Text(stringResource(R.string.incognito_locked_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.incognito_locked_text), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
        Button(onClick = onUnlock) { Text(stringResource(R.string.incognito_unlock_button)) }
        if (onLeave != null) TextButton(onClick = onLeave) { Text(stringResource(R.string.incognito_leave)) }
        TextButton(onClick = onCloseAll) { Text(stringResource(R.string.incognito_close_all)) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TabCard(
    tab: Tab, active: Boolean, picked: Boolean, container: Container?,
    onClick: () -> Unit, onLongClick: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    // Przesunięcie karty w bok zamyka ją (jak w Chrome); przypięta zostaje na miejscu.
    val drag = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Column(
        modifier
            .graphicsLayer {
                translationX = drag.value
                alpha = 1f - (abs(drag.value) / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f) * 0.85f
            }
            .pointerInput(tab.id, tab.pinned) {
                if (!tab.pinned) detectHorizontalDragGestures(
                    onDragEnd = {
                        scope.launch {
                            val w = size.width.toFloat()
                            if (abs(drag.value) > w * 0.35f) {
                                drag.animateTo(if (drag.value > 0) w * 1.2f else -w * 1.2f, tween(160))
                                onClose()
                            } else drag.animateTo(0f, spring(dampingRatio = 0.7f))
                        }
                    },
                    onDragCancel = { scope.launch { drag.animateTo(0f) } },
                ) { change, amount ->
                    change.consume()
                    scope.launch { drag.snapTo(drag.value + amount) }
                }
            }
            .fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(18.dp)).background(if (picked) colors.primaryContainer else colors.surfaceContainerHigh)
            .then(if (active || picked) Modifier.border(2.dp, colors.primary, RoundedCornerShape(18.dp)) else Modifier)
            .semantics { selected = picked }
            .combinedClickable(onLongClickLabel = stringResource(R.string.tabs_select), onLongClick = onLongClick, onClick = onClick),
    ) {
        Row(Modifier.padding(start = 10.dp).height(36.dp), verticalAlignment = Alignment.CenterVertically) {
            Favicon(tab, 15)
            Text(tab.displayTitle.ifEmpty { stringResource(R.string.menu_new_tab) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f).padding(start = 8.dp))
            when {
                picked -> Icon(Icons.Rounded.Check, null, Modifier.padding(horizontal = 8.dp).size(16.dp), tint = colors.primary)
                tab.pinned -> Icon(Icons.Rounded.PushPin, stringResource(R.string.tabs_pinned), Modifier.padding(horizontal = 8.dp).size(16.dp))
                else -> RoundIcon(Icons.Rounded.Close, stringResource(R.string.tabs_close_tab), size = 32.dp, iconSize = 16.dp, onClick = onClose)
            }
        }
        Box(Modifier.fillMaxSize().padding(start = 4.dp, end = 4.dp, bottom = 4.dp).clip(RoundedCornerShape(14.dp)).background(colors.surface)) {
            val thumb = tab.thumbnail
            if (thumb != null && !tab.showHome) {
                Image(thumb.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
            } else {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Favicon(tab, 34)
                    if (!tab.showHome) Text(tab.host, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 8.dp),
                        color = colors.onSurfaceVariant, maxLines = 1)
                }
            }
            if (container != null) ContainerLabel(container, Modifier.align(Alignment.BottomStart).padding(6.dp))
        }
    }
}
