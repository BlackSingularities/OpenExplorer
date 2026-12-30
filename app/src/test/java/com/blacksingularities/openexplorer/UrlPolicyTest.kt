package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.browser.UrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class UrlPolicyTest {
    @Test
    fun onlyWebAddressesFromOutside() {
        listOf("https://example.com", "HTTP://example.com/a?b=c", "http://192.168.0.1:8080/").forEach { assertTrue(it, UrlPolicy.isWeb(it)) }
        listOf(
            null, "", "javascript:alert(1)", " javascript:alert(1)", "JavaScript:alert('https://a.pl')", "file:///data/data/x",
            "content://x/y", "data:text/html,<script>", "intent://a#Intent;end", "https://", "https:///sciezka", "javascript:x\nhttps://a.pl",
        ).forEach { assertFalse("$it", UrlPolicy.isWeb(it)) }
    }

    @Test
    fun schemes() {
        listOf("javascript:alert(1)", " FILE:///x", "data:,x", "javascript:a\nb").forEach { assertTrue(it, UrlPolicy.hasScheme(it)) }
        listOf("pogoda", "przepis: ciasto", "example.com").forEach { assertFalse(it, UrlPolicy.hasScheme(it)) }
    }

    @Test
    fun addressesAreNotSentToSuggestions() {
        listOf(
            "https://bank.pl/reset?token=abc", "https:", "bank.pl", "bank.pl/reset?token=abc", "bank.pl?x=1", "localhost:8080/x",
            "192.168.0.1/admin", "zobacz https://bank.pl/x", "jan@example.com", "javascript:alert(1)",
        ).forEach { assertTrue(it, UrlPolicy.looksLikeAddress(it)) }
        listOf("pogoda", "pogoda kraków", "c#", "ile to 3.14", "ac/dc", "co to jest bank.pl").forEach { assertFalse(it, UrlPolicy.looksLikeAddress(it)) }
    }

    @Test
    fun redirects() {
        val from = URL("https://a.pl/x/y")
        assertEquals("https://a.pl/z", UrlPolicy.redirect(from, "/z").toString())
        assertEquals("https://b.pl/z", UrlPolicy.redirect(from, "https://b.pl/z").toString())
        assertEquals("https://b.pl/z", UrlPolicy.redirect(from, "//b.pl/z").toString())
        assertNull(UrlPolicy.redirect(from, "http://a.pl/z"))
        assertNull(UrlPolicy.redirect(from, "file:///etc/hosts"))
        assertNull(UrlPolicy.redirect(from, "javascript:alert(1)"))
        assertEquals("https://a.pl/", UrlPolicy.redirect(URL("http://a.pl/"), "https://a.pl/").toString())
    }

    @Test
    fun referer() {
        val page = "https://user:tajne@a.pl/konto?token=1#x"
        assertEquals("https://a.pl/konto?token=1", UrlPolicy.referer(page, URL("https://a.pl/plik")))
        assertEquals("https://a.pl/", UrlPolicy.referer(page, URL("https://cdn.a.pl/plik")))
        assertEquals("https://a.pl/", UrlPolicy.referer(page, URL("https://a.pl:8443/plik")))
        assertNull(UrlPolicy.referer(page, URL("http://a.pl/plik")))
        assertNull(UrlPolicy.referer(null, URL("https://a.pl/")))
        assertNull(UrlPolicy.referer("file:///x.mht", URL("https://a.pl/")))
    }
}
