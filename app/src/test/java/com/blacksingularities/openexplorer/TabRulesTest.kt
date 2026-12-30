package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.browser.PageError
import com.blacksingularities.openexplorer.browser.PageErrorKind
import com.blacksingularities.openexplorer.browser.PageErrors
import com.blacksingularities.openexplorer.browser.TabRules
import com.blacksingularities.openexplorer.browser.TabState
import com.blacksingularities.openexplorer.data.SavedTab
import com.blacksingularities.openexplorer.data.sessionFromJson
import com.blacksingularities.openexplorer.data.sessionToJson
import org.json.JSONArray
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Porządkowanie kart, zapis ich historii i ekrany błędów. */
class TabRulesTest {
    @get:Rule
    val tmp = TemporaryFolder()
    private val day = 86_400_000L

    @Test
    fun expiredTabs() {
        val now = 100 * day
        val tabs = listOf(
            TabRules.Info(1, now - 8 * day, false), TabRules.Info(2, now - 6 * day, false), TabRules.Info(3, now - 50 * day, true),
            TabRules.Info(4, 0, false), TabRules.Info(5, now + 5 * day, false),
        )
        assertEquals(listOf(1L), TabRules.expired(tabs, 7, now))
        assertEquals(emptyList<Long>(), TabRules.expired(tabs, 0, now))
    }

    @Test
    fun sectionsKeepOrder() {
        val tabs = listOf("a" to "", "b" to "G", "c" to "P", "d" to "", "e" to "G")
        val s = TabRules.sections(tabs, { it.first == "c" }, { it.second })
        assertEquals(listOf("c", "be", "ad"), s.map { x -> x.tabs.joinToString("") { it.first } })
        assertEquals(listOf(null, "G", null), s.map { it.group })
        assertTrue(s[0].pinned)
    }

    @Test
    fun search() {
        assertTrue(TabRules.matches(" ŻÓŁ", "Żółw", "https://a.pl"))
        assertTrue(TabRules.matches("", "x"))
        assertFalse(TabRules.matches("b.pl", "Żółw", "https://a.pl"))
    }

    @Test
    fun stateRoundTripAndDamage() {
        val s = TabState("https://a.pl/ą", true, mapOf("WEBVIEW" to ByteArray(1000) { it.toByte() }))
        val bytes = s.encode()
        val back = TabState.decode(bytes)
        assertNotNull(back)
        assertEquals(s.url, back!!.url)
        assertTrue(back.fileAccess)
        assertTrue(s.entries.getValue("WEBVIEW").contentEquals(back.entries.getValue("WEBVIEW")))
        assertNull(TabState.decode(bytes.copyOf(bytes.size - 10)))
        assertNull(TabState.decode(ByteArray(0)))
        assertNull(TabState.decode(ByteArray(50) { 0x7F }))
    }

    @Test
    fun sessionKeepsNewFields() {
        val tabs = listOf(SavedTab("https://a.pl", "A", "", true, "Praca", 123L, "klucz"), SavedTab("https://b.pl", "B"))
        assertEquals(tabs to 1, sessionFromJson(JSONArray(sessionToJson(tabs, 1).toString())))
    }

    @Test
    fun errorKinds() {
        assertEquals(PageErrorKind.OFFLINE, PageErrors.kind(-2, online = false))
        assertEquals(PageErrorKind.DNS, PageErrors.kind(-2, online = true))
        assertEquals(PageErrorKind.HTTPS, PageErrors.kind(-11, online = true))
        assertEquals(PageErrorKind.OTHER, PageErrors.kind(-1, online = true))
        // Ostrzeżenie o groźnej stronie zostaje ekranem WebView.
        assertNull(PageErrors.kind(-16, online = true))
    }

    @Test
    fun errorSurvivesOnlyItsOwnScreen() {
        val e = PageError(PageErrorKind.DNS, "https://a.pl/", "", 1000)
        assertTrue(PageErrors.survives(e, "https://a.pl", 1100))
        assertFalse(PageErrors.survives(e, "https://b.pl/", 1100))
        assertFalse(PageErrors.survives(e, "https://a.pl/", 9000))
    }

    @Test
    fun findsNewestOfflineCopy() {
        fun save(name: String, url: String, time: Long) = File(tmp.root, name).apply {
            writeText("From: <Saved by Blink>\r\nSnapshot-Content-Location: $url\r\nSubject: x\r\n\r\nSnapshot-Content-Location: https://z.pl/\r\n")
            setLastModified(time)
        }
        save("stary.mht", "https://a.pl/x", 1_000_000)
        val fresh = save("nowy.mht", "https://a.pl/x", 2_000_000)
        save("inny.mht", "https://b.pl/", 3_000_000)
        File(tmp.root, "pusty.mht").createNewFile()
        assertEquals(fresh, PageErrors.offlineCopy(tmp.root, "https://a.pl/x#dalej"))
        assertNull(PageErrors.offlineCopy(tmp.root, "https://z.pl/"))
        assertNull(PageErrors.offlineCopy(File(tmp.root, "brak"), "https://a.pl/"))
    }
}
