package com.blacksingularities.openexplorer.browser

import android.os.Handler
import android.os.Looper
import android.webkit.MimeTypeMap
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.blacksingularities.openexplorer.R
import org.json.JSONObject
import java.util.Base64
import java.util.UUID

/**
 * Pliki tworzone przez samą stronę (faktury, eksporty, wykresy): adresy `blob:` i `data:`.
 *
 * `blob:` istnieje tylko w pamięci strony, więc jej treść przekazuje skrypt ([Scripts.PAGE_FILES]) po kawałku;
 * następny idzie dopiero po zapisaniu poprzedniego. Strona może wysłać tylko plik, o który aplikacja poprosiła
 * (losowy [Transfer.id]) po decyzji użytkownika o pobraniu.
 */
class PageFiles(private val browser: BrowserState, private val engine: DownloadEngine) {
    private val main = Handler(Looper.getMainLooper())

    /** Plik ogłoszony przez stronę w chwili dotknięcia linku: nazwa i ramka, która go ma. */
    private class Source(val tab: Tab, val reply: JavaScriptReplyProxy, val name: String?)

    private class Transfer(val id: String, val tab: Tab, val reply: JavaScriptReplyProxy, val file: DownloadEngine.LocalFile) {
        var received = 0L
        var size = -1L
        var step = 0
    }

    private val sources = LinkedHashMap<String, Source>()
    private val transfers = HashMap<String, Transfer>()

    fun attach(wv: WebView, tab: Tab) {
        if (!DownloadEngine.supported || !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
        val ok = runCatching {
            WebViewCompat.addWebMessageListener(wv, Scripts.FILE_BRIDGE, setOf("*")) { _, message, _, isMainFrame, reply ->
                message.data?.let { data -> runCatching { JSONObject(data) }.getOrNull()?.let { onMessage(tab, it, isMainFrame, reply) } }
            }
        }.isSuccess
        if (ok && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(wv, Scripts.PAGE_FILES, setOf("*"))
                tab.fileScriptAtStart = true
            }
        }
    }

    /** Starsze WebView nie wstrzykują skryptu na początku dokumentu – wtedy po wczytaniu strony. */
    fun onPageFinished(view: WebView, tab: Tab) {
        if (!tab.fileScriptAtStart) view.evaluateJavascript(Scripts.PAGE_FILES, null)
    }

    /** Karta zniknęła. */
    fun forget(tab: Tab) {
        onPageStarted(tab)
        tab.fileReply = null
    }

    /**
     * Strona odeszła – jej pliki przestały istnieć. [Tab.fileReply] zostaje: nowy dokument zastąpi go swoim,
     * czasem jeszcze przed tym wywołaniem.
     */
    fun onPageStarted(tab: Tab) {
        sources.values.removeAll { it.tab === tab }
        transfers.values.filter { it.tab === tab }.forEach { fail(it) }
    }

    /** Karta wysyła właśnie plik – nie wolno jej uśpić. */
    fun isBusy(tab: Tab) = transfers.values.any { it.tab === tab }

    /** Nazwa z atrybutu `download` albo wymyślona z typu pliku. */
    fun nameFor(url: String, mime: String?): String {
        val type = mime?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: url.takeIf { it.startsWith("data:", true) }?.substring(5)?.substringBefore(',')?.substringBefore(';')?.lowercase()
        val ext = type?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val given = DataUrl.safeName(sources[key(url)]?.name)
        return when {
            given == null -> browser.str(R.string.download_page_file) + "." + (ext ?: "bin")
            ext != null && !given.contains('.') -> "$given.$ext"
            else -> given
        }
    }

    fun start(d: BrowserDialog.Download, fileName: String) {
        if (!DownloadEngine.supported) return browser.toast(browser.str(R.string.download_unsupported))
        val file = engine.localFile(fileName, d.mimeType, d.referer, d.incognito)
        if (d.url.startsWith("data:", ignoreCase = true)) return file.writeAll({ DataUrl.parse(d.url)?.bytes }) { ok -> if (!ok) failed() }
        val source = sources[key(d.url)]
        val tab = source?.tab ?: d.tab ?: browser.current
        val reply = source?.reply ?: tab?.fileReply
        if (tab == null || reply == null) return failed()
        val t = Transfer(UUID.randomUUID().toString(), tab, reply, file)
        transfers[t.id] = t
        browser.snack(browser.str(R.string.download_started, fileName))
        reply.postMessage(JSONObject().put("t", "get").put("url", d.url).put("id", t.id).toString())
        watch(t)
    }

    private fun onMessage(tab: Tab, o: JSONObject, isMainFrame: Boolean, reply: JavaScriptReplyProxy) {
        when (o.optString("t")) {
            "hello" -> if (isMainFrame) tab.fileReply = reply
            "name" -> {
                val url = o.optString("url").take(MAX_KEY)
                sources.remove(url)
                sources[url] = Source(tab, reply, o.optString("name").take(300))
                while (sources.size > 20) sources.remove(sources.keys.first())
            }
            else -> {
                val t = transfers[o.optString("id")]?.takeIf { it.tab === tab } ?: return
                t.step++
                when (o.optString("t")) {
                    "start" -> {
                        t.size = o.optLong("size", -1)
                        if (t.size !in 0..MAX_SIZE) fail(t) else next(t)
                    }
                    "data" -> {
                        val bytes = runCatching { Base64.getDecoder().decode(o.optString("b")) }.getOrNull() ?: return fail(t)
                        t.received += bytes.size
                        if (t.received > t.size) return fail(t)
                        t.file.write(bytes) { ok -> if (transfers[t.id] === t) if (ok) next(t) else fail(t) }
                    }
                    "end" -> {
                        if (t.received != t.size) return fail(t)
                        transfers.remove(t.id)
                        t.file.finish { ok -> if (!ok) failed() }
                    }
                    else -> fail(t)
                }
            }
        }
    }

    private fun next(t: Transfer) {
        t.step++
        t.reply.postMessage(JSONObject().put("t", "next").put("id", t.id).toString())
        watch(t)
    }

    /** Strona milczy – pobieranie nie może wisieć bez końca. */
    private fun watch(t: Transfer) {
        val step = t.step
        main.postDelayed({ if (transfers[t.id] === t && t.step == step) fail(t) }, 60_000)
    }

    private fun fail(t: Transfer) {
        if (transfers.remove(t.id) == null) return
        t.file.abort()
        failed()
    }

    private fun failed() = browser.toast(browser.str(R.string.download_page_failed))

    companion object {
        private const val MAX_SIZE = 1L shl 30
        private const val MAX_KEY = 400

        /** Skrót długiego adresu `data:` – taki sam liczy skrypt strony. */
        fun key(url: String) = if (url.length > 300) "${url.length}:${url.take(200)}" else url
    }
}
