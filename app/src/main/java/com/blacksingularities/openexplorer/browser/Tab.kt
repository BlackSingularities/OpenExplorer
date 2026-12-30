package com.blacksingularities.openexplorer.browser

import android.graphics.Bitmap
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/** Jedna karta. Widok WebView powstaje dopiero przy pierwszym wyświetleniu (leniwe przywracanie sesji). */
class Tab(
    val id: Long,
    val incognito: Boolean,
    url: String = "",
    title: String = "",
    /** Karta, z której otwarto tę kartę – wstecz na pierwszej stronie wraca do niej. */
    val parentId: Long? = null,
    /** Kontener karty (osobny profil WebView); puste = domyślny profil. Karty incognito nie mają kontenera. */
    val containerId: String = "",
    /** Klucz pliku z historią karty ([TabStates]). */
    val key: String = java.util.UUID.randomUUID().toString().replace("-", ""),
) {
    var url by mutableStateOf(url)
    var title by mutableStateOf(title)
    var progress by mutableIntStateOf(100)
    var loading by mutableStateOf(false)
    var favicon by mutableStateOf<Bitmap?>(null)
    var thumbnail by mutableStateOf<Bitmap?>(null)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var desktop by mutableStateOf(false)
    var blocked by mutableIntStateOf(0)
    var findIndex by mutableIntStateOf(0)
    var findCount by mutableIntStateOf(0)
    var readerMode by mutableStateOf(false)
    /** Zwiększane po odtworzeniu WebView (np. po awarii procesu strony). */
    var generation by mutableIntStateOf(0)

    /** Strona startowa (kafelki) zamiast WebView. */
    var showHome by mutableStateOf(url.isEmpty())

    /** Adres do wczytania, gdy WebView jeszcze nie istnieje. */
    var pendingUrl: String? = url.ifEmpty { null }

    /** Domena bieżącej strony (czytana także z wątku sieci przez bloker). */
    @Volatile
    var pageHost: String? = null

    /** Adres bieżącej strony dla wyjątków list filtrów (`@@…$document`) – też czytany z wątku sieci. */
    @Volatile
    var pageUrl: String? = null

    var webView: WebView? = null

    /** Adres http://, który „Tylko HTTPS” zamienił na https:// – do czasu wczytania strony. */
    var upgradedFrom: String? = null

    /** [upgradedFrom] pochodzi z adresu wpisanego bez protokołu, a nie z linku http://. */
    var typedAddress = false

    /** Połączenie z menedżerem haseł w bieżącym dokumencie (główna ramka) i jego domena. */
    var passReply: androidx.webkit.JavaScriptReplyProxy? = null
    var passHost: String? = null
    var passScheme: String? = null
    /** Skrypt haseł wstrzykiwany automatycznie na początku każdego dokumentu. */
    var passScriptAtStart = false
    /** Ta strona została już wypełniona automatycznie (nie powtarzaj po każdej zmianie formularza). */
    var autoFilled = false
    var container: SwipeRefreshLayout? = null

    /** W karcie otwarto stronę zapisaną offline – tylko takie karty mają dostęp do plików. */
    var fileAccess = false

    /** Strona działa mimo błędnego certyfikatu (użytkownik wybrał „Kontynuuj”) – połączenie nie jest bezpieczne. */
    var certError by mutableStateOf(false)

    /** Kanał plików tworzonych przez stronę w głównej ramce ([PageFiles]). */
    var fileReply: androidx.webkit.JavaScriptReplyProxy? = null
    var fileScriptAtStart = false

    /** Karta przypięta: na początku listy, bez zamykania zbiorczego i automatycznego. */
    var pinned by mutableStateOf(false)
    /** Nazwa grupy kart; pusta = bez grupy. */
    var group by mutableStateOf("")
    /** Kiedy ostatnio oglądano kartę (czas systemowy, przeżywa restart). */
    var usedAt = System.currentTimeMillis()
    /** Historia karty zmieniła się od ostatniego zapisu na dysk. */
    var stateDirty = false

    /** Strona się nie wczytała – zamiast niej widać ekran błędu. */
    var error by mutableStateOf<PageError?>(null)

    /** Zapisany stan uśpionej karty (historia wstecz/dalej i przewinięcie); WebView powstanie od nowa po powrocie. */
    var savedState: android.os.Bundle? = null

    /** Kiedy ostatnio karta była na ekranie (zegar od uruchomienia telefonu). */
    var lastShown = 0L

    /** Strona dwa razy z rzędu zatrzymała przeglądarkę – zamiast niej widać komunikat z przyciskiem. */
    var crashed by mutableStateOf(false)
    var crashUrl: String? = null
    var crashTime = 0L

    /** Skrypt Global Privacy Control wstrzykiwany na początku dokumentu (null = wyłączony). */
    var gpcScript: androidx.webkit.ScriptHandler? = null

    val secure: Boolean get() = url.startsWith("https://") && !certError

    val host: String
        get() = runCatching { android.net.Uri.parse(url).host?.removePrefix("www.") }.getOrNull() ?: url

    /** Tytuł do wyświetlenia; pusty dla nowej karty – interfejs pokazuje wtedy „Nowa karta”. */
    val displayTitle: String
        get() = when {
            showHome && url.isEmpty() -> ""
            title.isNotBlank() -> title
            else -> host.ifEmpty { url }
        }
}
