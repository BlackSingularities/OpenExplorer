package com.blacksingularities.openexplorer.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ContextThemeWrapper
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.blacksingularities.openexplorer.R
import com.blacksingularities.openexplorer.data.Container
import com.blacksingularities.openexplorer.data.Credential
import com.blacksingularities.openexplorer.data.Decision
import com.blacksingularities.openexplorer.data.Domains
import com.blacksingularities.openexplorer.data.PasswordStore
import com.blacksingularities.openexplorer.data.SavedTab
import com.blacksingularities.openexplorer.data.Settings
import com.blacksingularities.openexplorer.data.SiteIcons
import com.blacksingularities.openexplorer.data.SitePermission
import com.blacksingularities.openexplorer.data.SitePermissions
import com.blacksingularities.openexplorer.data.Store
import com.blacksingularities.openexplorer.data.deviceLanguage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONTokener
import java.io.ByteArrayInputStream

/** Usługi, które dostarcza aktywność (wybór plików, uprawnienia, komunikaty). */
interface BrowserHost {
    val activity: Activity
    fun pickFiles(intent: Intent, callback: ValueCallback<Array<Uri>>)
    fun requestPermissions(permissions: Array<String>, onResult: (Boolean) -> Unit)
    fun toast(message: String)
    fun isDarkTheme(): Boolean
    /** Potwierdzenie tożsamości (odcisk palca, twarz, PIN lub wzór blokady ekranu). */
    fun authenticate(title: String, onResult: (Boolean) -> Unit)
    /** Przejście do ekranu aplikacji (np. „downloads”). */
    fun showScreen(name: String)
    /** Telefon ma ustawioną blokadę ekranu. */
    val deviceSecure: Boolean
}

/** Propozycja zalogowania zapisanym kontem na stronie z formularzem logowania. */
class LoginOffer(val tabId: Long, val host: String, val accounts: List<Credential>)

/** Pytanie o zapisanie (albo zmianę) hasła po wysłaniu formularza. */
class SavePrompt(
    val tabId: Long,
    val host: String,
    val origin: String,
    val username: String,
    val password: String,
    /** Istniejący login – wtedy to aktualizacja hasła. */
    val existing: Credential?,
)

/** Okna dialogowe zgłaszane przez strony. */
sealed interface BrowserDialog {
    /** [canRemember] – decyzję można zapamiętać dla strony (https, wprost otwarta, nie w incognito). */
    data class Permission(
        val origin: String,
        val what: List<String>,
        val canRemember: Boolean,
        val onResult: (allow: Boolean, remember: Boolean) -> Unit,
    ) : BrowserDialog
    data class Download(
        val url: String,
        val fileName: String,
        val mimeType: String?,
        val size: Long,
        val userAgent: String,
        val incognito: Boolean,
        /** Profil WebView karty (ciasteczka do pobrania); null = domyślny. */
        val profile: String? = null,
        /** Strona, z której pobierano (niektóre serwery bez niej odmawiają). */
        val referer: String? = null,
        /** Karta, w której powstał plik blob:. */
        val tab: Tab? = null,
    ) : BrowserDialog
    /** [container] – kontener karty, z której otwarto menu (nowe karty z linku trafiają do niego). */
    data class LinkMenu(val link: String?, val image: String?, val incognito: Boolean, val container: String = "") : BrowserDialog
    data class Ssl(val tab: Tab, val url: String, val error: String, val handler: SslErrorHandler) : BrowserDialog
    /** „Tylko HTTPS” nie powiodło się – [httpUrl] to oryginalny, nieszyfrowany adres. */
    data class HttpsFallback(val tab: Tab, val httpUrl: String, val reason: String) : BrowserDialog
    /** Serwer [host] wymaga loginu i hasła (HTTP Basic/Digest); [secure] – połączenie jest szyfrowane. */
    data class HttpAuth(val host: String, val realm: String, val secure: Boolean, val handler: HttpAuthHandler) : BrowserDialog
    /** Strona [site] chce otworzyć inną aplikację. */
    data class OpenApp(val site: String, val app: String, val onResult: (Boolean) -> Unit) : BrowserDialog
    data class Qr(val url: String, val title: String) : BrowserDialog
    data class SiteInfo(val tab: Tab) : BrowserDialog
    data class PageZoom(val tab: Tab) : BrowserDialog
}

/** Zamknięta karta do przywrócenia; [state] – jej historia wstecz/dalej. */
class ClosedTab(val tab: SavedTab, val state: TabState?, val time: Long = System.currentTimeMillis())

/** Krótki komunikat na dole ekranu z opcjonalną akcją (np. „Cofnij”). */
class Snack(val message: String, val action: String? = null, val onAction: (() -> Unit)? = null) {
    val id = System.nanoTime()
}

/** Okno zgłoszone przez stronę w karcie [tab]; [cancel] odpowiada stronie, gdy okno znika bez decyzji. */
private class PageDialog(val tab: Tab, val dialog: BrowserDialog, val key: Any?, val cancel: () -> Unit) {
    val pageHost = tab.pageHost
}

class FullscreenView(val view: View, val callback: WebChromeClient.CustomViewCallback)

@SuppressLint("SetJavaScriptEnabled")
class BrowserState(
    private val host: BrowserHost,
    val settings: Settings,
    val store: Store,
    val adBlocker: AdBlocker,
    val passwords: PasswordStore,
) {
    private val context: Context get() = host.activity

    /** Napis z zasobów – także dla klas pomocniczych (hasła, pobieranie, narzędzia strony). */
    internal fun str(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)
    private val main = Handler(Looper.getMainLooper())
    private var nextId = 1L

    val tabs = mutableStateListOf<Tab>()
    var currentId by mutableStateOf(-1L)
        private set

    /** Okno otwarte przez użytkownika (menu, informacje o stronie). */
    private var ownDialog by mutableStateOf<BrowserDialog?>(null)
    /** Okna zgłoszone przez strony – po kolei i tylko w karcie, której dotyczą. */
    private val pageDialogs = mutableStateListOf<PageDialog>()

    /** Okno do pokazania. Ustawienie null zamyka bieżące i odsłania następne z kolejki. */
    var dialog: BrowserDialog?
        get() = ownDialog ?: visiblePageDialog()?.dialog
        set(value) {
            if (value != null || ownDialog != null) ownDialog = value
            else visiblePageDialog()?.let { pageDialogs.remove(it) }
        }

    private fun visiblePageDialog(): PageDialog? =
        if (currentLocked) null else pageDialogs.firstOrNull { it.tab.id == currentId }

    private fun ask(tab: Tab, dialog: BrowserDialog, key: Any? = null, cancel: () -> Unit = {}) {
        // Karta zdążyła się zamknąć – strona od razu dostaje odmowę.
        if (tabs.none { it.id == tab.id }) return cancel()
        pageDialogs += PageDialog(tab, dialog, key, cancel)
    }

    /** Pytanie o pobranie pliku zgłoszone przez stronę. Zostaje także po zamknięciu pustej karty pobierania. */
    internal fun askDownload(tab: Tab, request: BrowserDialog.Download) {
        val owner = if (tab.webView?.url == null) tabs.firstOrNull { it.id == tab.parentId } ?: tab else tab
        ask(owner, request)
    }

    private fun cancelDialogs(which: (PageDialog) -> Boolean) {
        val gone = pageDialogs.filter(which)
        pageDialogs.removeAll(gone)
        gone.forEach { runCatching { it.cancel() } }
    }

    /** Domeny, dla których użytkownik mimo błędu certyfikatu wybrał „Kontynuuj” (WebView pamięta to do końca procesu). */
    private val badCertHosts = HashSet<String>()

    /** Odrzucony certyfikat: zamiast pustej strony zostaje wyjaśnienie. */
    fun rejectSsl(d: BrowserDialog.Ssl) {
        d.handler.cancel()
        // Zły certyfikat dodatku (obrazka, skryptu) nie zasłania samej strony.
        if (PageErrors.sameUrl(d.url, d.tab.pageUrl.orEmpty())) {
            d.tab.error = PageError(PageErrorKind.CERTIFICATE, d.url, d.error, SystemClock.elapsedRealtime())
        }
    }

    fun proceedSsl(d: BrowserDialog.Ssl) {
        Uri.parse(d.url).host?.let { badCertHosts += it.lowercase() }
        d.tab.certError = true
        d.handler.proceed()
    }

    /** Pary „strona|aplikacja”, na które użytkownik się zgodził (do zamknięcia aplikacji, nie w incognito). */
    private val allowedApps = HashSet<String>()
    var fullscreen by mutableStateOf<FullscreenView?>(null)
    var findMode by mutableStateOf(false)

    /**
     * Przesunięcie pasków w pikselach: 0 = widoczne, [barMax] = schowane. Paski jadą razem
     * z przewijaną treścią (jak w Chrome), a WebView nie zmienia przy tym rozmiaru – stąd płynność.
     */
    var barShift by mutableFloatStateOf(0f)
        private set
    /** Wysokość chowanych pasków (ustawiana przez interfejs; 0 = paski nie chowają się). */
    var barMax = 0f
    private var barAnim: android.animation.ValueAnimator? = null
    private val settleBarsTask = Runnable { settleBars() }

    /** Przycisk „do góry” po przewinięciu daleko w dół i ruchu w górę. */
    var showScrollTop by mutableStateOf(false)
        private set

    /** Ekran haseł odblokowany odciskiem / PIN-em (blokuje się po wyjściu z aplikacji). */
    var passwordsUnlocked by mutableStateOf(false)
    /** Tekst wpisywany w pasku adresu (podpowiedzi). */
    var suggestQuery by mutableStateOf("")

    val current: Tab? get() = tabs.firstOrNull { it.id == currentId }

    /** Menedżer haseł na stronach. */
    val logins = PasswordBridge(this, host, settings, passwords)
    /** Zapis offline, czytanie na głos, zrzuty ekranu. */
    val tools = PageTools(this, host, settings)
    val downloads = Downloads(this, host, settings, store)
    /** Podgląd kodu strony. */
    val source = SourceViewer(this)

    init {
        passwords.onSaveError = { toast(str(if (passwords.locked) R.string.passwords_locked_change else R.string.passwords_save_failed)) }
        store.onSaveError = { main.post { toast(str(R.string.data_save_failed)) } }
    }

    internal val defaultUa: String by lazy {
        WebSettings.getDefaultUserAgent(context)
            .replace("; wv)", ")")
            .replace(Regex("Version/\\d+\\.\\d+ "), "")
    }

    private val desktopUa: String by lazy {
        val chrome = Regex("Chrome/([\\d.]+)").find(defaultUa)?.groupValues?.get(1) ?: "130.0.0.0"
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome Safari/537.36"
    }

    fun toast(message: String) = host.toast(message)

    val deviceSecure: Boolean get() = host.deviceSecure

    fun authenticate(title: String, onResult: (Boolean) -> Unit) = host.authenticate(title, onResult)

    var snack by mutableStateOf<Snack?>(null)

    /** Ustawiany, gdy z zewnątrz (skrót, widżet) trzeba otworzyć pasek adresu z klawiaturą; zerowany po obsłużeniu. */
    var requestSearch by mutableStateOf(false)

    fun snack(message: String, action: String? = null, onAction: (() -> Unit)? = null) {
        snack = Snack(message, action, onAction)
    }

    /** Ostatnio zamknięte karty (do przywrócenia). */
    val closed = mutableStateListOf<ClosedTab>()

    fun reopenClosed() {
        closed.removeLastOrNull()?.let { reopen(it) }
    }

    private fun reopen(c: ClosedTab, background: Boolean = false) {
        closed.remove(c)
        val tab = Tab(nextId++, false, c.tab.url, c.tab.title, containerId = validContainer(c.tab.container))
        tab.pinned = c.tab.pinned
        tab.group = c.tab.group
        c.state?.let {
            tab.fileAccess = it.fileAccess
            tab.savedState = it.toBundle()
            tab.pendingUrl = null
        }
        tabs += tab
        if (tab.pinned) pinnedFirst()
        if (!background) select(tab.id)
        saveSession()
    }

    /** Zapamiętuje zamykaną kartę razem z historią; null dla incognito i pustej karty. */
    private fun rememberClosed(tab: Tab): ClosedTab? {
        if (tab.incognito || tab.url.isEmpty()) return null
        // Stany zamkniętych kart są tylko w pamięci, więc ich łączny rozmiar jest ograniczony.
        val state = if (closed.sumOf { it.state?.size ?: 0 } < MAX_CLOSED_STATES) stateOf(tab) else null
        return ClosedTab(saved(tab), state).also {
            closed += it
            if (closed.size > MAX_CLOSED) closed.removeAt(0)
        }
    }

    // ---------- Historia kart po restarcie ----------

    private val tabStates = TabStates(java.io.File(host.activity.noBackupFilesDir, "tabs"))

    /** „Usuwaj dane po wyjściu” i wyłączone przywracanie kart: nic nie zostaje na dysku. */
    private val keepsStates: Boolean get() = settings.restoreTabs && !settings.clearOnExit

    private fun stateOf(tab: Tab): TabState? {
        if (tab.incognito || tab.url.isEmpty()) return null
        val wv = tab.webView
        val bundle = if (wv != null) android.os.Bundle().takeIf { b -> runCatching { wv.saveState(b) }.getOrNull() != null } else tab.savedState
        if (bundle != null) return TabState.of(tab.url, tab.fileAccess, bundle)
        // Karta z poprzedniego uruchomienia, której jeszcze nie otwarto.
        return if (wv == null) tabStates.load(tab.key, tab.url) else null
    }

    private fun saveState(tab: Tab) {
        if (!keepsStates || tab.incognito) return
        tab.stateDirty = false
        val state = stateOf(tab)
        if (state != null) tabStates.save(tab.key, state) else tabStates.delete(tab.key)
    }

    private fun saveStates() = tabs.filter { it.webView != null && !it.incognito && (it.stateDirty || it.id == currentId) }.forEach(::saveState)

    private fun forgetTabHistory(tab: Tab) {
        tab.webView?.clearHistory()
        // Uśpiona karta trzyma historię w zapisanym stanie.
        if (tab.savedState != null) {
            tab.savedState = null
            tab.pendingUrl = tab.url
        }
        tabStates.delete(tab.key)
    }

    // ---------- Blokada incognito ----------

    /** Karty incognito są zasłonięte do potwierdzenia tożsamości. */
    var incognitoLocked by mutableStateOf(false)
        private set

    val currentLocked: Boolean get() = incognitoLocked && current?.incognito == true

    /** Wyjście z aplikacji: przy włączonej blokadzie zasłania karty incognito. */
    fun lockIncognito() {
        if (!settings.incognitoLock || tabs.none { it.incognito }) return
        if (current?.incognito == true) {
            ownDialog = null
            fullscreen?.callback?.onCustomViewHidden()
            fullscreen = null
        }
        incognitoLocked = true
    }

    fun unlockIncognito() = host.authenticate(str(R.string.incognito_unlock)) { ok ->
        if (ok) {
            incognitoLocked = false
            current?.webView?.onResume()
        }
    }

    /** Z zasłoniętej karty do zwykłych kart. */
    fun leaveIncognito() {
        tabs.lastOrNull { !it.incognito }?.let { select(it.id) } ?: newTab()
    }

    /** Przełączenie na sąsiednią kartę tego samego rodzaju (gest na pasku adresu). */
    fun switchRelative(delta: Int) {
        val cur = current ?: return
        val list = tabs.filter { it.incognito == cur.incognito }
        val i = list.indexOf(cur) + delta
        list.getOrNull(i)?.let { select(it.id) }
    }

    // ---------- Karty ----------

    fun restoreSession() {
        // „Usuwaj dane po wyjściu”: nowe uruchomienie zaczyna się od czystej karty, także gdy system zamknął aplikację.
        if (settings.clearOnExit) {
            clearData(cache = true, cookies = true, history = true, storage = true, downloadList = true)
            store.saveSession(emptyList(), 0)
        }
        cleanupProfiles()
        if (!settings.locationMoved) {
            // Zgód zapisanych przez WebView nie da się pokazać ani cofnąć pojedynczo – strony zapytają jeszcze raz.
            profiles().forEach { runCatching { geolocationOf(it)?.clearAll() } }
            settings.locationMoved = true
        }
        if (keepsStates) {
            val (saved, active) = store.loadSession()
            saved.forEach {
                val tab = if (it.key.isEmpty()) Tab(nextId++, false, it.url, it.title, containerId = validContainer(it.container))
                else Tab(nextId++, false, it.url, it.title, containerId = validContainer(it.container), key = it.key)
                tab.pinned = it.pinned
                tab.group = it.group
                if (it.usedAt > 0) tab.usedAt = it.usedAt
                tabs += tab
            }
            tabStates.keepOnly(tabs.map { it.key }.toSet())
            if (tabs.isNotEmpty()) {
                currentId = tabs[active.coerceIn(0, tabs.lastIndex)].id
                closeExpired()
                return
            }
        } else tabStates.clear()
        newTab()
    }

    /** Zamyka karty nieoglądane od liczby dni z ustawień. Da się je przywrócić jak każdą zamkniętą kartę. */
    fun closeExpired() {
        val list = tabs.filter { !it.incognito }.map { TabRules.Info(it.id, it.usedAt, it.id == currentId || it.pinned || it.url.isEmpty()) }
        closeTabs(TabRules.expired(list, settings.autoCloseDays, System.currentTimeMillis()).toSet())
    }

    /** [container] – id kontenera; nieistniejący (albo w karcie incognito) oznacza kartę bez kontenera. */
    fun newTab(
        url: String = "",
        incognito: Boolean = false,
        background: Boolean = false,
        parent: Long? = null,
        container: String = "",
    ): Tab {
        // Bez osobnego profilu incognito dzieliłoby ciasteczka ze zwykłymi kartami, więc go nie udajemy.
        if (incognito && !multiProfile) {
            snack(str(R.string.incognito_unavailable))
            return current ?: newTab()
        }
        val tab = Tab(nextId++, incognito, parentId = parent, containerId = if (incognito) "" else validContainer(container))
        parent?.let { p -> tabs.firstOrNull { it.id == p && it.incognito == incognito } }?.let { tab.group = it.group }
        val index = parent?.let { p -> tabs.indexOfFirst { it.id == p } }?.takeIf { it >= 0 }?.plus(1) ?: tabs.size
        tabs.add(index.coerceAtMost(tabs.size), tab)
        if (url.isNotEmpty()) load(tab, url)
        if (!background) select(tab.id)
        saveSession()
        return tab
    }

    // ---------- Usypianie kart ----------

    private val liveLimit: Int by lazy {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        TabSleep.limit(am.memoryClass, am.isLowRamDevice)
    }

    /** Zwalnia pamięć najdawniej oglądanych kart ponad [keep]. Po powrocie strona wczyta się od nowa z historią karty. */
    private fun sleepOldTabs(keep: Int = liveLimit) {
        val live = tabs.filter { it.webView != null }
        if (live.size <= keep) return
        val ids = TabSleep.candidates(live.map { TabSleep.Live(it.id, it.lastShown, staysAwake(it)) }, keep)
        tabs.filter { it.id in ids }.forEach { tab ->
            val wv = tab.webView ?: return@forEach
            // Odtwarzany dźwięk i niewysłany formularz przepadłyby razem ze stroną.
            wv.evaluateJavascript(Scripts.IN_USE) { inUse ->
                if (inUse == "false" && tab.webView === wv && !staysAwake(tab)) sleep(tab, wv)
            }
        }
    }

    private fun staysAwake(tab: Tab) = tab.id == currentId || tab.loading || tab.url.isEmpty() ||
        pageDialogs.any { it.tab.id == tab.id } || downloads.pageFiles.isBusy(tab) ||
        tabs.any { it.parentId == tab.id && it.webView != null }

    private fun sleep(tab: Tab, wv: WebView) {
        val state = android.os.Bundle()
        val saved = runCatching { wv.saveState(state) }.getOrNull() != null
        if (tab.stateDirty) saveState(tab)
        destroy(tab)
        if (saved) tab.savedState = state else tab.pendingUrl = tab.url
    }

    /** System prosi o zwolnienie pamięci (poziomy z ComponentCallbacks2). */
    fun onTrimMemory(level: Int) {
        TabSleep.keepFor(level)?.let { sleepOldTabs(it) }
    }

    /** Ponowne wczytanie strony, która zatrzymała przeglądarkę. */
    fun retryCrashed(tab: Tab) {
        tab.crashed = false
        tab.generation++
    }

    fun select(id: Long) {
        if (id == currentId) return
        current?.let { old ->
            old.lastShown = SystemClock.elapsedRealtime()
            old.usedAt = System.currentTimeMillis()
            old.stateDirty = true
            captureThumbnail(old)
            old.webView?.onPause()
        }
        currentId = id
        findMode = false
        logins.onTabSelected()
        showScrollTop = false
        showBars(animate = false)
        current?.usedAt = System.currentTimeMillis()
        if (!currentLocked) current?.webView?.onResume()
        saveSession()
        sleepOldTabs()
    }

    fun close(id: Long) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index < 0) return
        val tab = tabs[index]
        if (id == currentId) {
            val next = tabs.firstOrNull { it.id == tab.parentId && it.incognito == tab.incognito }
                ?: tabs.getOrNull(index + 1)?.takeIf { it.incognito == tab.incognito }
                ?: tabs.getOrNull(index - 1)?.takeIf { it.incognito == tab.incognito }
                ?: tabs.getOrNull(index + 1) ?: tabs.getOrNull(index - 1)
            if (next != null) select(next.id)
        }
        rememberClosed(tab)?.let { c -> snack(str(R.string.browser_tab_closed), str(R.string.common_undo)) { reopen(c) } }
        tabs.removeAt(index)
        destroy(tab)
        tabStates.delete(tab.key)
        if (tab.incognito) incognitoClosed()
        if (tabs.isEmpty()) newTab()
        saveSession()
    }

    private fun incognitoClosed() {
        if (tabs.any { it.incognito }) return
        incognitoLocked = false
        clearIncognito()
    }

    /** Zamyka kilka kart naraz; zwykłe można cofnąć. */
    fun closeTabs(ids: Set<Long>) {
        val gone = tabs.filter { it.id in ids }
        if (gone.isEmpty()) return
        val undo = gone.mapNotNull(::rememberClosed)
        tabs.removeAll(gone)
        gone.forEach {
            destroy(it)
            tabStates.delete(it.key)
        }
        if (gone.any { it.incognito }) incognitoClosed()
        if (tabs.none { it.id == currentId }) {
            currentId = -1
            val kind = gone.first().incognito
            (tabs.lastOrNull { it.incognito == kind } ?: tabs.lastOrNull())?.let { select(it.id) } ?: newTab()
        }
        saveSession()
        if (undo.isNotEmpty()) {
            snack(context.resources.getQuantityString(R.plurals.tabs_closed, undo.size, undo.size), str(R.string.common_undo)) {
                undo.forEach { reopen(it, background = true) }
            }
        }
    }

    /** Przypięte karty stoją na początku, w dotychczasowej kolejności. */
    fun pin(ids: Set<Long>, on: Boolean) {
        tabs.filter { it.id in ids }.forEach { it.pinned = on }
        pinnedFirst()
        saveSession()
    }

    private fun pinnedFirst() {
        val sorted = tabs.sortedByDescending { it.pinned }
        tabs.clear()
        tabs.addAll(sorted)
    }

    /** Przenosi karty do grupy [name] (pusta = poza grupami). */
    fun setGroup(ids: Set<Long>, name: String) {
        val group = name.trim().take(TabRules.MAX_GROUP_NAME)
        tabs.filter { it.id in ids }.forEach { it.group = group }
        saveSession()
    }

    fun closeIncognito() = closeTabs(tabs.filter { it.incognito }.map { it.id }.toSet())

    private fun destroy(tab: Tab) {
        cancelDialogs { it.tab.id == tab.id }
        downloads.pageFiles.forget(tab)
        tab.gpcScript = null
        tab.savedState = null
        tab.webView?.let { wv ->
            (tab.container?.parent as? ViewGroup)?.removeView(tab.container)
            wv.stopLoading()
            wv.destroy()
        }
        tab.webView = null
        tab.container = null
    }

    fun saveSession() {
        val normal = tabs.filter { !it.incognito }
        val active = normal.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        store.saveSession(normal.map(::saved), active)
    }

    private fun saved(t: Tab) = SavedTab(t.url, t.title, t.containerId, t.pinned, t.group, t.usedAt, t.key)

    // ---------- Kontenery i profile WebView ----------

    /** WebView obsługuje osobne profile – bez tego kontenery są ukryte, a incognito niedostępne. */
    val multiProfile: Boolean by lazy { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }

    /** Id istniejącego kontenera albo puste (kontener usunięty lub profile nieobsługiwane). */
    private fun validContainer(id: String): String = id.takeIf { multiProfile && store.container(it) != null }.orEmpty()

    /** Profil WebView karty: incognito, kontener albo null (domyślny profil). */
    internal fun profileOf(tab: Tab?): String? = when {
        tab == null || !multiProfile -> null
        tab.incognito -> INCOGNITO_PROFILE
        tab.containerId.isNotEmpty() -> Container.profileName(tab.containerId)
        else -> null
    }

    /** Ciasteczka profilu (null = domyślny); null, gdy profil jeszcze nie powstał – wtedy nie ma też ciasteczek. */
    internal fun cookiesOf(profile: String?): CookieManager? =
        if (profile == null) CookieManager.getInstance()
        else runCatching { ProfileStore.getInstance().getProfile(profile)?.cookieManager }.getOrNull()

    private fun storageOf(profile: String?): WebStorage? =
        if (profile == null) WebStorage.getInstance()
        else runCatching { ProfileStore.getInstance().getProfile(profile)?.webStorage }.getOrNull()

    /** Usuwa nieużywane profile: incognito z poprzedniego uruchomienia i profile usuniętych kontenerów. */
    private fun cleanupProfiles() {
        if (!multiProfile) return
        runCatching {
            val ps = ProfileStore.getInstance()
            val keep = store.containers.map { it.profile }.toHashSet()
            ps.allProfileNames
                .filter { it == INCOGNITO_PROFILE || it.startsWith(Container.PROFILE_PREFIX) && it !in keep }
                .forEach { runCatching { ps.deleteProfile(it) } }
        }
    }

    /** Usunięcie kontenera: zamyka jego karty i kasuje ciasteczka oraz dane stron jego profilu. */
    fun deleteContainer(id: String) {
        val c = store.container(id) ?: return
        tabs.filter { it.containerId == id }.forEach { tabs.remove(it); destroy(it); tabStates.delete(it.key) }
        closed.removeAll { it.tab.container == id }
        store.removeContainer(id)
        if (tabs.none { it.id == currentId }) {
            currentId = -1
            (tabs.lastOrNull { !it.incognito } ?: tabs.lastOrNull())?.let { select(it.id) } ?: newTab()
        }
        saveSession()
        if (!multiProfile) return
        cookiesOf(c.profile)?.let { it.removeAllCookies(null); it.flush() }
        storageOf(c.profile)?.deleteAllData()
        // Profil da się usunąć dopiero, gdy żaden WebView go nie używa (niszczenie widoków kończy się asynchronicznie).
        // Jeśli się nie uda, usunie go cleanupProfiles() przy następnym uruchomieniu.
        main.postDelayed({ runCatching { ProfileStore.getInstance().deleteProfile(c.profile) } }, 500)
    }

    // ---------- Nawigacja ----------

    /** Tekst z paska adresu: adres albo zapytanie do wyszukiwarki. */
    fun resolveInput(input: String): String {
        val text = input.trim()
        if (text.isEmpty()) return ""
        val lower = text.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("about:") ||
            lower.startsWith("data:") || lower.startsWith("file:") || lower.startsWith("javascript:")
        ) return text
        val looksLikeHost = !text.contains(' ') && (
            Regex("^[\\w.-]+\\.[a-z]{2,}(:\\d+)?([/?#].*)?$", RegexOption.IGNORE_CASE).matches(text) ||
                Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?([/?#].*)?$").matches(text)
            )
        bang(text)?.let { return it }
        // Wpisany adres bez protokołu zawsze zaczyna od https; sieć lokalna i domeny otwarte świadomie bez niego – od http.
        if (looksLikeHost) return (if (plainHttp(text.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':'))) "http://" else "https://") + text
        return settings.searchUrl(text)
    }

    /**
     * Tekst z innej aplikacji: adres http(s), domena albo zapytanie. Inne schematy (`file:`, `javascript:`, `data:`…)
     * trafiają do wyszukiwarki jako zwykły tekst.
     */
    fun resolveExternal(input: String): String {
        val text = input.trim()
        return if (!UrlPolicy.isWeb(text) && UrlPolicy.hasScheme(text)) settings.searchUrl(text) else resolveInput(text)
    }

    private fun bang(text: String): String? = bangUrl(text, deviceLanguage())

    fun navigate(input: String, tab: Tab? = current) {
        if (input.trim().startsWith("view-source:", ignoreCase = true)) {
            return source.viewUrl(input.trim().substring("view-source:".length))
        }
        val url = resolveInput(input)
        if (url.isEmpty() || tab == null) return
        load(tab, url)
        // Gdy strona nie obsługuje https, zapytamy o wersję http.
        if (url == "https://" + input.trim()) {
            tab.upgradedFrom = "http://" + input.trim()
            tab.typedAddress = true
        }
    }

    private fun plainHttp(host: String) = UrlPolicy.isLocalHost(host) || host.lowercase() in httpAllowed

    fun load(tab: Tab, url: String) {
        tab.showHome = false
        tab.readerMode = false
        tab.crashed = false
        tab.error = null
        val target = upgrade(url)
        tab.upgradedFrom = url.takeIf { it != target }
        tab.typedAddress = false
        tab.url = target
        tab.pageHost = Uri.parse(target).host
        tab.pageUrl = target
        val wv = tab.webView
        wv?.let { applySettings(it, tab, tab.pageHost) }
        if (wv == null) tab.pendingUrl = target else wv.loadUrl(target, headers())
    }

    private fun headers(): Map<String, String> =
        if (settings.doNotTrack) mapOf("DNT" to "1", "Sec-GPC" to "1") else emptyMap()

    private fun upgrade(url: String): String {
        if (!settings.httpsOnly || !url.startsWith("http://")) return url
        val h = Uri.parse(url).host ?: return url
        if (plainHttp(h)) return url
        return "https://" + url.removePrefix("http://")
    }

    /** Domeny bez HTTPS, które użytkownik świadomie otworzył (do zamknięcia aplikacji). */
    private val httpAllowed = HashSet<String>()

    /** „Otwórz bez szyfrowania” w oknie [BrowserDialog.HttpsFallback]. */
    fun openInsecure(tab: Tab, httpUrl: String) {
        Uri.parse(httpUrl).host?.let { httpAllowed += it.lowercase() }
        load(tab, httpUrl)
    }

    /** Strona po zamianie na https:// nie odpowiada – zapytaj, zamiast pokazywać sam błąd. */
    private fun offerHttpFallback(tab: Tab, failedUrl: String, reason: String): Boolean {
        val from = tab.upgradedFrom ?: return false
        if (Uri.parse(from).host != Uri.parse(failedUrl).host) return false
        tab.upgradedFrom = null
        ask(tab, BrowserDialog.HttpsFallback(tab, from, reason))
        return true
    }

    fun goHome(tab: Tab? = current) {
        tab ?: return
        val home = settings.homepageUrl
        if (home.isNotBlank()) load(tab, resolveInput(home)) else {
            tab.showHome = true
            findMode = false
        }
    }

    /** Obsługa przycisku wstecz. Zwraca false, gdy nie ma dokąd wrócić. */
    fun back(): Boolean {
        val tab = current ?: return false
        if (fullscreen != null) {
            fullscreen?.callback?.onCustomViewHidden()
            fullscreen = null
            return true
        }
        if (findMode) {
            closeFind()
            return true
        }
        if (tab.showHome) {
            if ((tab.webView != null || tab.savedState != null) && tab.url.isNotEmpty()) {
                tab.showHome = false
                return true
            }
            if (tab.parentId != null || tabs.size > 1 && tab.incognito) {
                close(tab.id)
                return true
            }
            return false
        }
        val wv = tab.webView
        tab.error?.let { e ->
            tab.error = null
            // Odrzucony certyfikat: pod komunikatem została poprzednia strona.
            val under = wv?.url
            if (under != null && under != "about:blank" && !PageErrors.sameUrl(under, e.url)) {
                tab.url = under
                tab.title = wv.title.orEmpty()
                tab.pageUrl = under
                tab.pageHost = Uri.parse(under).host
                return true
            }
        }
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
            return true
        }
        if (!tab.pinned && tab.parentId != null && tabs.any { it.id == tab.parentId }) {
            close(tab.id)
            return true
        }
        tab.showHome = true
        return true
    }

    fun forward() {
        val tab = current ?: return
        val wv = tab.webView?.takeIf { it.canGoForward() } ?: return
        tab.error = null
        wv.goForward()
    }

    /** „Spróbuj ponownie” na ekranie błędu. */
    fun retry(tab: Tab) {
        val e = tab.error ?: return
        tab.error = null
        val wv = tab.webView ?: return load(tab, e.url)
        if (PageErrors.sameUrl(wv.url.orEmpty(), e.url)) wv.reload() else wv.loadUrl(e.url, headers())
    }

    private fun isOnline(): Boolean = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)

    fun reload() {
        val tab = current ?: return
        val wv = tab.webView
        if (wv == null || tab.showHome) return
        if (tab.error != null) return retry(tab)
        if (tab.loading) wv.stopLoading() else wv.reload()
    }

    // ---------- WebView ----------

    /** Kontener z WebView dla karty (tworzony przy pierwszym wyświetleniu). */
    fun containerFor(tab: Tab): SwipeRefreshLayout {
        tab.container?.let { return it }
        // Stan z dysku (po restarcie) – tylko gdy karta nie ma własnego i stoi na tej samej stronie.
        if (tab.savedState == null && !tab.incognito && tab.url.isNotEmpty() && tab.pendingUrl == tab.url) {
            tabStates.load(tab.key, tab.url)?.let {
                tab.fileAccess = it.fileAccess
                tab.savedState = it.toBundle()
                tab.pendingUrl = null
            }
        }
        val wv = createWebView(tab)
        val swipe = SwipeRefreshLayout(context).apply {
            addView(wv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            setOnChildScrollUpCallback { _, _ -> !settings.pullToRefresh || wv.scrollY > 0 }
            setOnRefreshListener {
                if (tab.error != null) retry(tab) else wv.reload()
                isRefreshing = false
            }
        }
        tab.container = swipe
        tab.savedState?.let { state ->
            tab.savedState = null
            // Nieudane odtworzenie: sam adres, bez historii karty.
            val restored = runCatching { wv.restoreState(state) }.getOrNull()
            if (restored == null && tab.pendingUrl == null) tab.pendingUrl = tab.url
        }
        tab.pendingUrl?.let {
            tab.pendingUrl = null
            wv.loadUrl(it, headers())
        }
        return swipe
    }

    private fun createWebView(tab: Tab, attach: Boolean = true): WebView {
        val themed = ContextThemeWrapper(context, if (host.isDarkTheme()) R.style.WebDark else R.style.WebLight)
        val wv = WebView(themed)
        // Osobny profil (incognito albo kontener) trzeba ustawić, zanim WebView cokolwiek wczyta.
        profileOf(tab)?.let { profile ->
            runCatching {
                ProfileStore.getInstance().getOrCreateProfile(profile)
                WebViewCompat.setProfile(wv, profile)
            }
        }
        guardServiceWorkers(profileOf(tab))
        tab.desktop = tab.desktop || settings.desktopDefault
        applySettings(wv, tab)
        wv.webViewClient = Client(tab)
        wv.webChromeClient = Chrome(tab)
        wv.setDownloadListener { url, ua, disposition, mime, length -> downloads.onDownload(tab, url, ua, disposition, mime, length) }
        wv.setOnLongClickListener { onLongPress(tab, wv) }
        wv.setFindListener { active, count, _ ->
            tab.findIndex = if (count == 0) 0 else active + 1
            tab.findCount = count
        }
        wv.setOnScrollChangeListener { v, _, y, _, oldY ->
            if (tab.id == currentId) onPageScroll(y, y - oldY, v.height)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.OFF_SCREEN_PRERASTER)) {
            // Rysowanie fragmentów strony tuż poza ekranem – mniej „białych plam” przy szybkim przewijaniu.
            WebSettingsCompat.setOffscreenPreRaster(wv.settings, true)
        }
        wv.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        logins.attach(wv, tab)
        downloads.pageFiles.attach(wv, tab)
        if (attach) tab.webView = wv
        return wv
    }

    /** Zapytania service workerów nie przechodzą przez WebViewClient – blokujemy je osobno w każdym profilu. */
    private fun guardServiceWorkers(profile: String?) {
        runCatching {
            val controller = if (profile == null) ServiceWorkerController.getInstance()
            else ProfileStore.getInstance().getProfile(profile)?.serviceWorkerController ?: return
            controller.serviceWorkerWebSettings.allowFileAccess = false
            controller.serviceWorkerWebSettings.allowContentAccess = false
            controller.setServiceWorkerClient(object : ServiceWorkerClient() {
                override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                    // Bez nagłówka Referer nie wiadomo, czyja to strona – wtedy nie blokujemy, żeby jej nie zepsuć.
                    val page = header(request, "Referer") ?: header(request, "Origin") ?: return null
                    val host = Uri.parse(page).host ?: return null
                    return if (isBlocked(request, host, page)) emptyResponse() else null
                }
            })
        }
    }

    private fun header(request: WebResourceRequest, name: String): String? =
        request.requestHeaders?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun isBlocked(request: WebResourceRequest, pageHost: String?, pageUrl: String?): Boolean =
        settings.adBlock && store.rule(pageHost)?.adBlock != false &&
            adBlocker.shouldBlock(request.url.toString(), pageHost, pageUrl, header(request, "Accept"))

    private fun emptyResponse() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    /** Włącza albo wyłącza sygnał Global Privacy Control dla skryptów (od następnego wczytania strony). */
    private fun applyGpc(wv: WebView, tab: Tab) {
        if (settings.doNotTrack == (tab.gpcScript != null) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        runCatching {
            tab.gpcScript?.remove()
            tab.gpcScript = if (settings.doNotTrack) WebViewCompat.addDocumentStartJavaScript(wv, Scripts.GPC, setOf("*")) else null
        }
    }

    fun applySettings(wv: WebView, tab: Tab, pageHost: String? = tab.pageHost) {
        val rule = store.rule(pageHost)
        val desktop = tab.desktop || rule?.desktop == true
        val allowed = store.permissionsOf(pageHost)
        wv.settings.apply {
            javaScriptEnabled = settings.javascript && rule?.javascript != false
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = allows(allowed, SitePermission.POPUPS)
            mediaPlaybackRequiresUserGesture = !allows(allowed, SitePermission.AUTOPLAY)
            loadsImagesAutomatically = settings.loadImages
            blockNetworkImage = !settings.loadImages
            textZoom = rule?.textZoom?.takeIf { it > 0 } ?: settings.textZoom
            // Pliki czyta tylko karta, w której otwarto stronę zapisaną offline (także po powrocie „Wstecz”).
            if (tools.isOffline(tab.url)) tab.fileAccess = true
            allowFileAccess = tab.fileAccess
            allowContentAccess = false
            mixedContentMode = if (settings.httpsOnly) WebSettings.MIXED_CONTENT_NEVER_ALLOW else WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            cacheMode = if (tab.incognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
            safeBrowsingEnabled = settings.safeBrowsing
            userAgentString = when {
                desktop -> desktopUa
                settings.customUserAgent.isNotBlank() -> settings.customUserAgent
                else -> defaultUa
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(wv.settings, settings.webDarkMode == "auto" && rule?.darkMode != false)
        }
        applyGpc(wv, tab)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, settings.thirdPartyCookies)
        // Systemowe autouzupełnianie (np. menedżer haseł Edge albo Google) tylko na życzenie –
        // domyślnie hasłami zajmuje się wbudowany menedżer.
        wv.importantForAutofill = if (settings.systemAutofill) View.IMPORTANT_FOR_AUTOFILL_AUTO
        else View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }

    /** Decyzja dla strony, a bez niej ustawienie ogólne. */
    private fun allows(site: SitePermissions?, p: SitePermission): Boolean = when (site?.get(p) ?: Decision.ASK) {
        Decision.ALLOW -> true
        Decision.DENY -> false
        Decision.ASK -> when (p) {
            SitePermission.POPUPS -> !settings.blockPopups
            SitePermission.AUTOPLAY -> !settings.blockAutoplay
            SitePermission.CAMERA -> settings.askCamera
            SitePermission.MICROPHONE -> settings.askMicrophone
            SitePermission.LOCATION -> settings.askLocation
        }
    }

    /** Zmiana zgody strony; działa od razu, a strona używająca kamery czy mikrofonu traci dostęp po przeładowaniu. */
    fun setPermission(host: String, p: SitePermission, d: Decision) {
        store.setPermission(host, p, d)
        applySettingsToAll()
    }

    /**
     * Prośba strony [origin] o [kinds]: odpowiedź z zapamiętanych zgód albo pytanie. [others] – dodatkowe rzeczy
     * bez własnego ustawienia (chronione treści), o które pytamy zawsze. [answer] musi zostać wywołane dokładnie raz.
     */
    private fun requestAccess(tab: Tab, origin: Uri, kinds: List<SitePermission>, others: List<String>, key: Any, answer: (Boolean) -> Unit) {
        val site = origin.host ?: origin.toString()
        val direct = origin.scheme == "https" && !tab.certError && !tab.incognito && site.equals(tab.pageHost, ignoreCase = true)
        val saved = store.permissionsOf(site)
        fun allow() {
            val system = kinds.flatMap {
                when (it) {
                    SitePermission.CAMERA -> listOf(Manifest.permission.CAMERA)
                    SitePermission.MICROPHONE -> listOf(Manifest.permission.RECORD_AUDIO)
                    SitePermission.LOCATION -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    else -> emptyList()
                }
            }
            if (system.isEmpty()) return answer(true)
            host.requestPermissions(system.toTypedArray()) { any ->
                // Do lokalizacji wystarczy przybliżona; kamera i mikrofon muszą być przyznane oba.
                answer(any && (SitePermission.LOCATION in kinds || system.all { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }))
            }
        }
        when (SitePermissions.decide(saved, kinds, direct)) {
            Decision.DENY -> return answer(false)
            Decision.ALLOW -> if (others.isEmpty()) return allow()
            Decision.ASK -> Unit
        }
        if (kinds.any { !allows(saved, it) }) return answer(false)
        val labels = kinds.map { str(permissionName(it)) } + others
        ask(tab, BrowserDialog.Permission(site, labels, canRemember = direct && kinds.isNotEmpty()) { yes, remember ->
            if (remember) kinds.forEach { store.setPermission(site, it, if (yes) Decision.ALLOW else Decision.DENY) }
            if (yes) allow() else answer(false)
        }, key = key) { answer(false) }
    }

    /** Ponowne zastosowanie ustawień do wszystkich otwartych kart. */
    fun applySettingsToAll() {
        tabs.forEach { t -> t.webView?.let { applySettings(it, t) } }
    }

    fun toggleDesktop() {
        val tab = current ?: return
        tab.desktop = !tab.desktop
        val wv = tab.webView ?: return
        applySettings(wv, tab)
        wv.reload()
    }

    private inner class Client(val tab: Tab) : WebViewClient() {
        /** Strona, do której karta właśnie przechodzi – jej ustawienia muszą działać od pierwszego zapytania. */
        private fun entering(view: WebView, uri: Uri) {
            tab.pageUrl = uri.toString()
            val h = uri.host
            if (h != tab.pageHost) {
                tab.pageHost = h
                applySettings(view, tab, h)
            }
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            val scheme = uri.scheme?.lowercase() ?: return false
            when (scheme) {
                "http" -> {
                    val up = upgrade(uri.toString())
                    if (up != uri.toString() && request.isForMainFrame) {
                        tab.upgradedFrom = uri.toString()
                        view.loadUrl(up, headers())
                        return true
                    }
                    if (request.isForMainFrame) entering(view, uri)
                    return false
                }
                "https" -> {
                    if (request.isForMainFrame) entering(view, uri)
                    return false
                }
                "about", "data", "blob", "javascript" -> return false
                // Strona nie otworzy plików telefonu ani danych innych aplikacji.
                "file" -> return !tools.isOffline(uri.toString())
                "content" -> return true
                "intent" -> {
                    // Ramka (np. reklama) może otworzyć aplikację tylko po dotknięciu i nigdy nie zmienia strony głównej.
                    if (!request.isForMainFrame && !request.hasGesture()) return true
                    try {
                        val intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                        intent.addCategory(Intent.CATEGORY_BROWSABLE)
                        intent.component = null
                        intent.selector = null
                        // Flagi pochodzą od strony i mogłyby np. nadać dostęp do plików.
                        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        intent.clipData = null
                        // Tylko http(s) – „javascript:” wykonałby się na bieżącej stronie.
                        val fallback = intent.getStringExtra("browser_fallback_url")?.takeIf { UrlPolicy.isWeb(it) }
                        fun openFallback() {
                            if (fallback != null && request.isForMainFrame) load(tab, fallback)
                        }
                        openApp(tab, intent, onDenied = ::openFallback) {
                            if (fallback != null) openFallback()
                            else intent.`package`?.let { openExternal(Uri.parse("market://details?id=$it")) }
                        }
                    } catch (_: Exception) {
                    }
                    return true
                }
                else -> {
                    if (request.hasGesture() || request.isForMainFrame) {
                        // Dotknięty numer lub e-mail otwiera telefon albo pocztę od razu; reszta wymaga zgody.
                        val contact = scheme in CONTACT_SCHEMES && request.hasGesture() && !tab.incognito
                        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        openApp(tab, intent, confirm = !contact) { host.toast(str(R.string.browser_no_app, scheme)) }
                    }
                    return true
                }
            }
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (!request.isForMainFrame && isBlocked(request, tab.pageHost, tab.pageUrl)) {
                main.post { tab.blocked++ }
                return emptyResponse()
            }
            return null
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            tab.error?.let { if (!PageErrors.survives(it, url, SystemClock.elapsedRealtime())) tab.error = null }
            tab.loading = true
            tab.url = url
            tab.favicon = favicon
            tab.blocked = 0
            tab.readerMode = false
            tab.pageHost = Uri.parse(url).host
            tab.pageUrl = url
            tab.autoFilled = false
            tab.certError = url.startsWith("https://") && tab.pageHost?.lowercase() in badCertHosts
            // Pytania poprzedniej strony nie mogą zostać nad nową; pobieranie i wersja http zostają.
            cancelDialogs {
                it.tab.id == tab.id && when (val d = it.dialog) {
                    is BrowserDialog.Permission -> true
                    is BrowserDialog.Ssl -> Uri.parse(d.url).host != tab.pageHost
                    is BrowserDialog.OpenApp -> it.pageHost != tab.pageHost
                    is BrowserDialog.HttpAuth -> d.host != tab.pageHost
                    else -> false
                }
            }
            logins.onPageStarted(tab)
            downloads.pageFiles.onPageStarted(tab)
            if (tab.id == currentId) {
                showScrollTop = false
                showBars()
            }
            updateNav(view)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            tab.upgradedFrom = null
            injectCss(view, tab)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            val failed = request.url.toString()
            val kind = PageErrors.kind(error.errorCode, isOnline())
            // Odrzucony certyfikat ma już swój ekran.
            val known = tab.error?.let { it.kind == PageErrorKind.CERTIFICATE && PageErrors.sameUrl(it.url, failed) } == true
            if (kind != null && !known) tab.error = PageError(kind, failed, error.description?.toString().orEmpty(), SystemClock.elapsedRealtime())
            val noHttps = error.errorCode == WebViewClient.ERROR_CONNECT || error.errorCode == WebViewClient.ERROR_FAILED_SSL_HANDSHAKE ||
                error.errorCode == WebViewClient.ERROR_TIMEOUT
            if (noHttps) offerHttpFallback(tab, request.url.toString(), str(R.string.https_no_response))
        }

        override fun onPageFinished(view: WebView, url: String) {
            tab.loading = false
            tab.progress = 100
            tab.url = url
            tab.stateDirty = true
            if (tab.error == null) view.title?.takeIf { it.isNotBlank() }?.let { tab.title = it }
            updateNav(view)
            injectCss(view, tab)
            if (settings.webDarkMode == "force" && store.rule(tab.pageHost)?.darkMode != false) view.evaluateJavascript(Scripts.FORCE_DARK, null)
            if (settings.forceZoom) view.evaluateJavascript(Scripts.FORCE_ZOOM, null)
            injectUserScript(view, tab)
            logins.onPageFinished(view, tab)
            downloads.pageFiles.onPageFinished(view, tab)
            if (!tab.incognito) saveSession()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            tab.url = url
            updateNav(view)
            tab.stateDirty = true
            tab.usedAt = System.currentTimeMillis()
            if (!tab.incognito && settings.saveHistory && !isReload && tab.error == null) store.addHistory(url, view.title ?: "")
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            val reason = when (error.primaryError) {
                SslError.SSL_EXPIRED -> str(R.string.ssl_expired)
                SslError.SSL_IDMISMATCH -> str(R.string.ssl_id_mismatch)
                SslError.SSL_UNTRUSTED -> str(R.string.ssl_untrusted)
                SslError.SSL_NOTYETVALID -> str(R.string.ssl_not_yet_valid)
                SslError.SSL_DATE_INVALID -> str(R.string.ssl_date_invalid)
                else -> str(R.string.ssl_other)
            }
            // Strona otwarta jako http:// i podniesiona do https:// – zwykle po prostu nie ma certyfikatu.
            // Przy adresie wpisanym bez protokołu to może być podszywanie się, więc zostaje zwykłe ostrzeżenie.
            if (!tab.typedAddress && offerHttpFallback(tab, error.url, str(R.string.https_bad_certificate, reason))) {
                handler.cancel()
                return
            }
            ask(tab, BrowserDialog.Ssl(tab, error.url, reason, handler)) { handler.cancel() }
        }

        override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
            val secure = tab.pageUrl?.startsWith("https://") == true && host.lowercase() !in badCertHosts
            ask(tab, BrowserDialog.HttpAuth(host, realm.take(100), secure, handler)) { handler.cancel() }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // Widok zastąpiony już nowym (np. karta uśpiona) – nie ma czego odtwarzać.
            if (tab.webView !== view) {
                view.destroy()
                return true
            }
            val url = tab.url
            destroy(tab)
            tab.pendingUrl = url.ifEmpty { null }
            tab.loading = false
            // Proces jest wspólny: karty w tle wczytają się po powrocie do nich, a liczy się tylko strona na ekranie.
            if (tab.id == currentId) {
                val now = SystemClock.elapsedRealtime()
                // Druga awaria tej samej strony w ciągu minuty: bez kolejnego wczytywania w kółko.
                if (tab.crashUrl == url && now - tab.crashTime < 60_000) tab.crashed = true
                else host.toast(str(R.string.browser_renderer_crashed))
                tab.crashUrl = url
                tab.crashTime = now
            }
            tab.generation++
            return true
        }
    }

    private fun injectCss(view: WebView, tab: Tab) {
        val rule = store.rule(tab.pageHost)
        val adOk = settings.adBlock && rule?.adBlock != false
        val cosmetic = if (adOk && settings.cosmeticFilter) adBlocker.cosmetic(tab.pageHost, tab.url) else null
        val css = buildString {
            if (adOk && settings.cosmeticFilter) append(Scripts.COSMETIC_CSS)
            if (cosmetic != null) append(cosmetic.specific)
            if (settings.hideCookieBanners) append(Scripts.COOKIE_CSS)
        }
        if (css.isNotEmpty()) view.evaluateJavascript(Scripts.injectStyle("__oe_filters", css), null)
        // Ogólny arkusz z list bywa duży – wysyłany raz na dokument, nie przy każdym wywołaniu.
        val generic = cosmetic?.generic.orEmpty()
        if (generic.isNotEmpty()) {
            view.evaluateJavascript("!!document.getElementById('__oe_generic')") { present ->
                if (present != "true") view.evaluateJavascript(Scripts.injectStyle("__oe_generic", generic), null)
            }
        }
        // Własne style domeny – osobny element, żeby nie mieszać ich z filtrami.
        rule?.css?.takeIf { it.isNotBlank() && !tab.incognito }?.let { view.evaluateJavascript(Scripts.injectStyle("__oe_user_css", it), null) }
    }

    /**
     * Własny skrypt domeny po wczytaniu strony. Nie w incognito: skrypt ma pełny dostęp do strony
     * (może zapisywać dane i wysyłać je dalej), a incognito ma zostawać czyste i niepowiązane
     * ze zwykłym przeglądaniem. Z tego samego powodu w incognito nie ma też własnych stylów.
     */
    private fun injectUserScript(view: WebView, tab: Tab) {
        if (tab.incognito || !view.settings.javaScriptEnabled) return
        val js = store.rule(tab.pageHost)?.js
        if (!js.isNullOrBlank()) view.evaluateJavascript(Scripts.userScript(js), null)
    }

    private fun updateNav(view: WebView) {
        val tab = tabs.firstOrNull { it.webView === view } ?: return
        tab.canGoBack = view.canGoBack()
        tab.canGoForward = view.canGoForward()
    }

    // ---------- Paski i przewijanie ----------

    private fun onPageScroll(y: Int, dy: Int, viewHeight: Int) {
        if (settings.scrollTopButton) {
            when {
                y < viewHeight -> showScrollTop = false
                dy < -6 && y > viewHeight * 3 -> showScrollTop = true
                dy > 6 -> showScrollTop = false
            }
        }
        if (barMax <= 0f) return
        barAnim?.cancel()
        var shift = (barShift + dy).coerceIn(0f, barMax)
        // U góry strony paski zawsze wracają.
        if (y < barMax) shift = shift.coerceAtMost(y.toFloat().coerceAtLeast(0f))
        barShift = shift
        main.removeCallbacks(settleBarsTask)
        main.postDelayed(settleBarsTask, 160)
    }

    /** Po zatrzymaniu przewijania paski dojeżdżają do pełnego schowania albo pokazania. */
    private fun settleBars() {
        val y = current?.webView?.scrollY ?: 0
        animateBars(if (barShift > barMax / 2 && y > barMax) barMax else 0f)
    }

    fun showBars(animate: Boolean = true) {
        main.removeCallbacks(settleBarsTask)
        if (animate) animateBars(0f) else {
            barAnim?.cancel()
            barShift = 0f
        }
    }

    private fun animateBars(target: Float) {
        barAnim?.cancel()
        if (barShift == target) return
        barAnim = android.animation.ValueAnimator.ofFloat(barShift, target).apply {
            duration = 220
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { barShift = it.animatedValue as Float }
            start()
        }
    }

    fun scrollToTop() {
        showScrollTop = false
        showBars()
        current?.webView?.evaluateJavascript(Scripts.SCROLL_TOP, null)
    }

    /** Domeny do uzupełniania adresu w pasku (liczone raz na otwarcie paska). */
    suspend fun completionHosts(): List<String> = Omnibox.rankHosts(
        store.hostVisits(3000),
        store.tiles.map { Omnibox.hostOf(it.url) } + store.bookmarks.map { Omnibox.hostOf(it.url) },
    )

    private inner class Chrome(val tab: Tab) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            tab.progress = newProgress
            if (newProgress >= 100) tab.loading = false
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            // Tytuł ekranu błędu WebView nie jest tytułem strony.
            if (!title.isNullOrBlank() && tab.error == null) {
                tab.title = title
                if (!tab.incognito) store.updateHistoryTitle(view.url ?: tab.url, title)
            }
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
            tab.favicon = icon
            val url = view.url
            if (icon != null && !tab.incognito && settings.saveHistory && UrlPolicy.isWeb(url)) {
                Uri.parse(url).host?.let { SiteIcons.save(context.applicationContext, it, icon) }
            }
        }

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture && !allows(store.permissionsOf(tab.pageHost), SitePermission.POPUPS)) {
                val site = tab.pageHost
                if (tab.incognito || site == null) host.toast(str(R.string.browser_popup_blocked))
                else snack(str(R.string.browser_popup_blocked), str(R.string.permission_popups_allow)) { setPermission(site, SitePermission.POPUPS, Decision.ALLOW) }
                return false
            }
            // Okno otwarte przez stronę musi mieć ten sam profil co strona (wspólne ciasteczka).
            val child = Tab(nextId++, tab.incognito, parentId = tab.id, containerId = tab.containerId)
            child.showHome = false
            child.group = tab.group
            val index = tabs.indexOf(tab) + 1
            tabs.add(index.coerceIn(0, tabs.size), child)
            containerFor(child)
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            transport.webView = child.webView
            resultMsg.sendToTarget()
            select(child.id)
            return true
        }

        override fun onCloseWindow(window: WebView) {
            tabs.firstOrNull { it.webView === window }?.let { close(it.id) }
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            fullscreen?.callback?.onCustomViewHidden()
            fullscreen = FullscreenView(view, callback)
        }

        override fun onHideCustomView() {
            fullscreen = null
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean {
            val intent = try {
                fileChooserParams.createIntent().apply {
                    if (fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            } catch (_: Exception) {
                Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
            }
            host.pickFiles(intent, filePathCallback)
            return true
        }

        override fun onPermissionRequest(request: PermissionRequest) {
            val kinds = request.resources.mapNotNull {
                when (it) {
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> SitePermission.CAMERA
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> SitePermission.MICROPHONE
                    else -> null
                }
            }
            val others = if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID in request.resources) listOf(str(R.string.permission_protected_media)) else emptyList()
            if (kinds.isEmpty() && others.isEmpty()) {
                request.deny()
                return
            }
            main.post {
                requestAccess(tab, request.origin, kinds, others, key = request) { if (it) request.grant(request.resources) else request.deny() }
            }
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest) {
            // Strona sama wycofała prośbę – nie wolno już na nią odpowiadać.
            main.post { pageDialogs.removeAll { it.key === request } }
        }

        override fun onGeolocationPermissionsHidePrompt() {
            pageDialogs.removeAll { it.tab.id == tab.id && it.key == GEOLOCATION }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            // Zgodę pamięta przeglądarka (z listą i cofaniem), a nie WebView.
            requestAccess(tab, Uri.parse(origin), listOf(SitePermission.LOCATION), emptyList(), key = GEOLOCATION) { callback.invoke(origin, it, false) }
        }

        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    /**
     * Otwarcie innej aplikacji na żądanie strony – po zgodzie użytkownika (zapamiętanej dla pary strona–aplikacja
     * do zamknięcia przeglądarki; w incognito pytanie pada za każdym razem). [onMissing] – brak takiej aplikacji.
     */
    private fun openApp(tab: Tab, intent: Intent, confirm: Boolean = true, onDenied: () -> Unit = {}, onMissing: () -> Unit) {
        fun go() {
            try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                onMissing()
            } catch (_: Exception) {
                // Aplikacja nie pozwala się otworzyć z zewnątrz.
            }
        }
        val target = intent.`package` ?: intent.data?.scheme.orEmpty()
        val site = (tab.pageHost ?: tabs.firstOrNull { it.id == tab.parentId }?.pageHost).orEmpty().removePrefix("www.")
        val key = "$site|$target"
        if (!confirm || !tab.incognito && key in allowedApps) return go()
        // Jedno pytanie naraz – strona nie zasypie użytkownika oknami.
        if (pageDialogs.any { it.tab.id == tab.id && it.dialog is BrowserDialog.OpenApp }) return
        val pm = context.packageManager
        // System nie zawsze ujawnia zainstalowane aplikacje – wtedy pokazujemy identyfikator albo protokół.
        val label = runCatching {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                ?.takeIf { it.activityInfo.packageName != "android" }?.loadLabel(pm)?.toString()
        }.getOrNull()
        ask(tab, BrowserDialog.OpenApp(site, label ?: target) { allow ->
            if (allow) {
                if (!tab.incognito) allowedApps += key
                go()
            } else onDenied()
        })
    }

    private fun openExternal(uri: Uri) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            host.toast(str(R.string.browser_no_app, uri.scheme.orEmpty()))
        }
    }

    // ---------- Menu kontekstowe ----------

    private fun onLongPress(tab: Tab, wv: WebView): Boolean {
        val r = wv.hitTestResult
        when (r.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> dialog = BrowserDialog.LinkMenu(r.extra, null, tab.incognito, tab.containerId)
            WebView.HitTestResult.IMAGE_TYPE -> dialog = BrowserDialog.LinkMenu(null, r.extra, tab.incognito, tab.containerId)
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val image = r.extra
                val handler = Handler(Looper.getMainLooper()) { msg ->
                    dialog = BrowserDialog.LinkMenu(msg.data.getString("url") ?: image, image, tab.incognito, tab.containerId)
                    true
                }
                wv.requestFocusNodeHref(handler.obtainMessage())
            }
            else -> return false
        }
        return true
    }

    // ---------- Narzędzia strony ----------

    fun find(query: String) {
        val wv = current?.webView ?: return
        if (query.isEmpty()) wv.clearMatches() else wv.findAllAsync(query)
    }

    fun findNext(forward: Boolean) {
        current?.webView?.findNext(forward)
    }

    fun closeFind() {
        current?.webView?.clearMatches()
        current?.let { it.findCount = 0; it.findIndex = 0 }
        findMode = false
    }

    fun readerMode() {
        val tab = current ?: return
        val wv = tab.webView ?: return
        if (tab.readerMode) {
            tab.readerMode = false
            wv.reload()
            return
        }
        wv.evaluateJavascript(Scripts.reader(host.isDarkTheme())) { result ->
            if (result?.contains("ok") == true) tab.readerMode = true
            else host.toast(str(R.string.browser_reader_unavailable))
        }
    }

    fun touchIcon(callback: (String) -> Unit) {
        val wv = current?.webView ?: return callback("")
        wv.evaluateJavascript(Scripts.TOUCH_ICON) { raw ->
            callback(runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: "")
        }
    }

    /** Rozmiar tekstu bieżącej strony (zapamiętywany dla domeny). */
    fun setPageZoom(tab: Tab, zoom: Int) {
        val h = tab.pageHost?.removePrefix("www.") ?: return
        val r = store.rule(h) ?: com.blacksingularities.openexplorer.data.SiteRule(h)
        store.saveRule(r.copy(textZoom = if (zoom == settings.textZoom) 0 else zoom))
        tab.webView?.settings?.textZoom = zoom
    }

    /** Zmiana wyjątku dla domeny bieżącej karty i ponowne wczytanie strony. */
    fun updateRule(tab: Tab, change: (com.blacksingularities.openexplorer.data.SiteRule) -> com.blacksingularities.openexplorer.data.SiteRule) {
        val h = tab.pageHost?.removePrefix("www.") ?: return
        val r = store.rule(h) ?: com.blacksingularities.openexplorer.data.SiteRule(h)
        store.saveRule(change(r))
        tab.webView?.let { applySettings(it, tab); it.reload() }
    }

    fun clearSiteData(tab: Tab) {
        val h = Uri.parse(tab.url).host ?: return
        store.forgetPermissions(h)
        clearSite(profileOf(tab), tab.url) {
            tab.webView?.let { applySettings(it, tab); it.reload() }
            snack(str(R.string.browser_site_data_cleared, h.removePrefix("www.")))
        }
    }

    /** Usuwa ciasteczka i dane witryny [url] w jednym profilu. */
    private fun clearSite(profile: String?, url: String, done: () -> Unit = {}) {
        val uri = Uri.parse(url)
        val h = uri.host ?: return
        val storage = storageOf(profile)
        // Nowszy WebView usuwa wszystko naraz: ciasteczka, pamięć podręczną i dane całej witryny.
        if (storage != null && WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            val ok = runCatching { WebStorageCompat.deleteBrowsingDataForSite(storage, url) { done() } }.isSuccess
            if (ok) return
        }
        val cm = cookiesOf(profile) ?: return
        SiteCookies.expire(cm.getCookie(url).orEmpty(), h, uri.scheme == "https").forEach { cm.setCookie(url, it) }
        cm.flush()
        storage?.deleteOrigin(uri.scheme + "://" + h + if (uri.port > 0) ":" + uri.port else "")
        done()
    }

    fun captureThumbnail(tab: Tab? = current) {
        val view = tab?.container ?: return
        if (tab.showHome || view.width <= 0 || view.height <= 0) return
        try {
            val scale = 0.35f
            val bmp = Bitmap.createBitmap((view.width * scale).toInt(), (view.height * scale).toInt(), Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            view.draw(canvas)
            tab.thumbnail = bmp
        } catch (_: Throwable) {
        }
    }

    // ---------- Dane przeglądania ----------

    private fun clearIncognito() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            main.postDelayed({ runCatching { ProfileStore.getInstance().deleteProfile(INCOGNITO_PROFILE) } }, 500)
        }
    }

    /** Domyślny profil i kontenery mają osobne ciasteczka, pamięć podręczną i dane stron. */
    private fun profiles(): List<String?> = listOf<String?>(null) + if (multiProfile) store.containers.map { it.profile } else emptyList()

    /**
     * [since] – tylko dane od tej chwili (0 = wszystko). WebView nie zna wieku ciasteczek, więc przy zakresie
     * znikają całe dane stron odwiedzonych w tym czasie, a pamięć podręczna zostaje. [container] – tylko ten
     * kontener ("" = karty bez kontenera, null = wszystkie); historia i pobrane są wspólne i wtedy zostają.
     */
    fun clearData(
        cache: Boolean, cookies: Boolean, history: Boolean, storage: Boolean, downloadList: Boolean = false,
        since: Long = 0L, container: String? = null,
    ) {
        val profiles = when (container) {
            null -> profiles()
            "" -> listOf(null)
            else -> listOf(Container.profileName(container))
        }
        val everywhere = container == null
        if (since > 0) {
            // Czyszczenie ma dojść do końca także po zamknięciu aktywności.
            CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                if (cookies || storage) {
                    val open = tabs.filter { !it.incognito && it.usedAt >= since }.map { it.url }
                    val urls = (store.visitedSince(since) + open).filter { UrlPolicy.isWeb(it) }.distinctBy { Uri.parse(it).host }
                    profiles.forEach { p -> urls.forEach { clearSite(p, it) } }
                }
                if (history && everywhere) clearBrowsingHistory(since)
            }
            return
        }
        profiles.forEach { p ->
            if (cache) clearCache(p)
            if (cookies) cookiesOf(p)?.let { it.removeAllCookies(null); it.flush() }
            if (storage) storageOf(p)?.deleteAllData()
            if (cookies || storage) geolocationOf(p)?.clearAll()
        }
        if (cookies && everywhere) {
            @Suppress("DEPRECATION")
            WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
        }
        if (!everywhere) return
        if (storage) store.clearPermissions()
        // Nazwy zapisanych ikon to odwiedzone domeny.
        if (cache) SiteIcons.clear(context.applicationContext)
        if (history) clearBrowsingHistory(0L)
        if (downloadList) downloads.clearList()
    }

    private fun clearBrowsingHistory(since: Long) {
        SiteIcons.clear(context.applicationContext)
        allowedApps.clear()
        httpAllowed.clear()
        closed.removeAll { it.time >= since || it.tab.usedAt >= since }
        // Lista „wstecz” nie ma dat – znika w kartach używanych w tym czasie.
        tabs.filter { since == 0L || it.id == currentId || it.usedAt >= since }.forEach(::forgetTabHistory)
        if (since > 0) store.clearHistorySince(since) else {
            store.clearHistory()
            tabStates.clear()
        }
    }

    private fun geolocationOf(profile: String?): GeolocationPermissions? =
        if (profile == null) GeolocationPermissions.getInstance()
        else runCatching { ProfileStore.getInstance().getProfile(profile)?.geolocationPermissions }.getOrNull()

    private fun clearCache(profile: String?) {
        tabs.firstOrNull { it.webView != null && profileOf(it) == profile }?.webView?.let { return it.clearCache(true) }
        // Profil jeszcze nie powstał – nie ma czego czyścić.
        if (profile != null && runCatching { ProfileStore.getInstance().getProfile(profile) }.getOrNull() == null) return
        runCatching {
            val wv = WebView(context)
            if (profile != null) WebViewCompat.setProfile(wv, profile)
            wv.clearCache(true)
            wv.destroy()
        }
    }

    fun onPause() {
        current?.usedAt = System.currentTimeMillis()
        saveStates()
        current?.webView?.onPause()
        CookieManager.getInstance().flush()
        saveSession()
    }

    fun onResume() {
        if (!currentLocked) current?.webView?.onResume()
        closeExpired()
    }

    fun onDestroy(finishing: Boolean) {
        tools.shutdown()
        if (finishing && settings.clearOnExit) clearData(cache = true, cookies = true, history = true, storage = true, downloadList = true)
        tabs.forEach { destroy(it) }
    }

    companion object {
        const val INCOGNITO_PROFILE = "incognito"
        private const val GEOLOCATION = "geolocation"
        private const val MAX_CLOSED = 100
        private const val MAX_CLOSED_STATES = 8 * 1024 * 1024

        /** Nazwa uprawnienia do pytań i list. */
        fun permissionName(p: SitePermission): Int = when (p) {
            SitePermission.CAMERA -> R.string.permission_camera
            SitePermission.MICROPHONE -> R.string.permission_microphone
            SitePermission.LOCATION -> R.string.permission_location
            SitePermission.AUTOPLAY -> R.string.permission_autoplay
            SitePermission.POPUPS -> R.string.permission_popups
        }
        private val CONTACT_SCHEMES = setOf("tel", "mailto", "sms", "smsto")

        val BANGS = mapOf(
            "g" to "https://www.google.com/search?q=%s",
            "d" to "https://duckduckgo.com/?q=%s",
            "b" to "https://www.bing.com/search?q=%s",
            "yt" to "https://www.youtube.com/results?search_query=%s",
            // {lang} – język telefonu (Wikipedia i tłumacz w tym języku).
            "w" to "https://{lang}.wikipedia.org/w/index.php?search=%s",
            "en" to "https://en.wikipedia.org/w/index.php?search=%s",
            "m" to "https://www.google.com/maps/search/%s",
            "i" to "https://www.google.com/search?tbm=isch&q=%s",
            "a" to "https://allegro.pl/listing?string=%s",
            "am" to "https://www.amazon.pl/s?k=%s",
            "r" to "https://www.reddit.com/search/?q=%s",
            "t" to "https://translate.google.com/?sl=auto&tl={lang}&text=%s",
            "so" to "https://stackoverflow.com/search?q=%s",
            "x" to "https://x.com/search?q=%s",
            "imdb" to "https://www.imdb.com/find/?q=%s",
        )

        /** Zamienniki sklepów dla telefonów w innym języku niż polski (Allegro i amazon.pl są lokalne). */
        private val BANGS_INTL = mapOf(
            "a" to "https://www.amazon.com/s?k=%s",
            "am" to "https://www.amazon.com/s?k=%s",
        )

        /** Skróty wyszukiwania: „!yt koty”, „!w Kraków”, „!gh compose”… [lang] – kod języka, np. „pl”. */
        fun bangUrl(text: String, lang: String): String? {
            if (!text.startsWith("!") || !text.contains(' ')) return null
            val key = text.substring(1).substringBefore(' ').lowercase()
            val q = java.net.URLEncoder.encode(text.substringAfter(' ').trim(), "UTF-8")
            val pattern = (if (lang == "pl") null else BANGS_INTL[key]) ?: BANGS[key] ?: return null
            return pattern.replace("%s", q).replace("{lang}", lang)
        }
    }
}
