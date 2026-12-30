package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.browser.SiteCookies
import com.blacksingularities.openexplorer.data.Domains
import com.blacksingularities.openexplorer.data.PasswordTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainsTest {
    @Test
    fun registeredDomain() {
        assertEquals("google.com", Domains.base("accounts.google.com"))
        assertEquals("sklep.com.pl", Domains.base("a.sklep.com.pl"))
        assertEquals("firma.co.kr", Domains.base("www.firma.co.kr"))
        assertEquals("github.io", Domains.base("github.io"))
        assertNotEquals(Domains.base("a.github.io"), Domains.base("b.github.io"))
        listOf("localhost", "192.168.1.1", "com.pl").forEach { assertEquals(it, Domains.base(it)) }
    }

    @Test
    fun passwordsStayOnTheirSite() {
        assertTrue(PasswordTools.canFill("https://example.com", "https://login.example.com"))
        assertTrue(PasswordTools.canFill("http://example.com", "https://example.com"))
        assertFalse(PasswordTools.canFill("https://example.com", "http://example.com"))
        assertFalse(PasswordTools.canFill("https://a.github.io", "https://b.github.io"))
        assertFalse(PasswordTools.canFill("https://example.com:8443", "https://example.com"))
        assertFalse(PasswordTools.canFill("https://example.com:8443", "https://example.com:9443"))
        assertTrue(PasswordTools.canFill("https://example.com:8443", "https://example.com:8443/login"))
        // Wpisy sprzed 1.9.3 nie mają portu: działają po dotknięciu, ale nie same.
        assertTrue(PasswordTools.canFill("https://example.com", "https://example.com:8443"))
        assertFalse(PasswordTools.samePort("https://example.com", "https://example.com:8443"))
        assertTrue(PasswordTools.samePort("https://example.com:443", "https://example.com"))
    }

    @Test
    fun portIsKept() {
        assertEquals("https://example.com:8443", PasswordTools.normalizeOrigin("example.com:8443/x"))
        assertEquals("https://example.com", PasswordTools.normalizeOrigin("https://example.com:443/x"))
        assertEquals("http://example.com", PasswordTools.normalizeOrigin("http://jan:tajne@www.example.com:80"))
    }

    @Test
    fun hostOnlyCookiesAreExpired() {
        val list = SiteCookies.expire("a=1; b=2=3; a=4", "www.sklep.com.pl", https = true)
        assertTrue("a=; Max-Age=0; Path=/; Secure" in list)
        assertTrue("b=; Max-Age=0; Path=/; Secure; Domain=www.sklep.com.pl" in list)
        assertTrue("b=; Max-Age=0; Path=/; Secure; Domain=sklep.com.pl" in list)
        assertEquals(6, list.size)
        assertEquals(listOf("a=; Max-Age=0; Path=/", "a=; Max-Age=0; Path=/; Domain=localhost"), SiteCookies.expire("a=1", "localhost", https = false))
    }
}
