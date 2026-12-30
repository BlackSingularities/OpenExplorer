package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.browser.DataUrl
import com.blacksingularities.openexplorer.browser.ResumeRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadRulesTest {
    @Test
    fun readsContentRange() {
        assertEquals(ResumeRules.Range(100, 500), ResumeRules.contentRange("bytes 100-499/500"))
        assertEquals(ResumeRules.Range(100, -1), ResumeRules.contentRange("bytes 100-499/*"))
        assertEquals(ResumeRules.Range(-1, 500), ResumeRules.contentRange("bytes */500"))
        assertNull(ResumeRules.contentRange(null))
        assertNull(ResumeRules.contentRange("bajty 1-2/3"))
    }

    @Test
    fun onlyStrongEtagIdentifiesVersion() {
        assertEquals("\"abc\"", ResumeRules.validator("\"abc\"", "Mon"))
        assertEquals("Mon", ResumeRules.validator("W/\"abc\"", "Mon"))
        assertNull(ResumeRules.validator("W/\"abc\"", null))
    }

    @Test
    fun appendsOnlyToSameFile() {
        val h = "bytes 100-499/500"
        assertTrue(ResumeRules.continues(100, 500, "\"a\"", h, "\"a\""))
        assertTrue(ResumeRules.continues(100, 500, null, h, "\"a\""))
        assertFalse("inna wersja", ResumeRules.continues(100, 500, "\"a\"", h, "\"b\""))
        assertFalse("inny rozmiar", ResumeRules.continues(100, 600, null, h, null))
        assertFalse("inne miejsce", ResumeRules.continues(90, 500, null, h, null))
        assertFalse("brak nagłówka", ResumeRules.continues(100, 500, null, null, null))
    }

    @Test
    fun rangeNotSatisfiableMeansCompleteOnlyForSameSize() {
        assertTrue(ResumeRules.complete(500, 500, "bytes */500"))
        assertTrue(ResumeRules.complete(500, 500, null))
        assertFalse(ResumeRules.complete(500, 500, "bytes */400"))
        assertFalse(ResumeRules.complete(300, 500, null))
        assertFalse(ResumeRules.complete(300, -1, null))
    }

    @Test
    fun decodesDataUrls() {
        fun text(url: String) = DataUrl.parse(url)?.let { it.mime + "|" + String(it.bytes) }
        assertEquals("text/plain|Zażółć", text("data:text/plain;charset=utf-8;base64,WmHFvMOzxYLEhw=="))
        assertEquals("text/csv|a,b\n1 zł", text("data:text/csv,a,b%0A1%20z%C5%82"))
        assertEquals("text/plain|zł 100% ok", text("data:,zł 100% ok"))
        assertNull(text("data:text/plain"))
        assertNull(text("https://a.pl"))
    }

    @Test
    fun cleansNamesFromPages() {
        assertEquals("faktura 12.pdf", DataUrl.safeName("faktura 12.pdf"))
        assertEquals("passwd", DataUrl.safeName("../../etc/passwd"))
        assertEquals("a.txt", DataUrl.safeName("C:\\x\\a.txt"))
        assertEquals("fdp.exe", DataUrl.safeName("\u202Efdp.exe"))
        assertNull(DataUrl.safeName("  "))
        assertNull(DataUrl.safeName(null))
    }
}
