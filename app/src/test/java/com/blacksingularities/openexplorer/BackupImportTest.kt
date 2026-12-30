package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.data.BackupImport
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupImportTest {
    private val backup = JSONObject(
        """{"settings":{"https_only":false,"ad_block":false,"theme":"dark","search_engine":"custom","custom_search_url":"https://zla.pl/?q=%s"},
        "data":{"sites":[{"host":"bank.pl","js":"alert(1)","css":"a{}"},{"host":"b.pl","desktop":true}],
        "bookmarks":[{"url":"javascript:alert(1)"},{"url":"https://a.pl"}],"tiles":[{"url":"https://b.pl"}]}}""",
    )
    private val google = "https://www.google.com/search?q=%s"

    @Test
    fun summaryShowsRisks() {
        val s = BackupImport.summary(backup, google) { it != "ad_block" }
        assertEquals(listOf("bank.pl"), s.scriptHosts)
        assertEquals(1, s.scriptLinks)
        // Blokowanie reklam jest już wyłączone, więc kopia niczego tu nie pogarsza.
        assertEquals(listOf("https_only"), s.weakened)
        assertEquals("zla.pl", s.search)
        assertEquals(listOf(1, 2, 0, 2), listOf(s.tiles, s.bookmarks, s.containers, s.sites))
    }

    @Test
    fun sameSearchEngineIsNotReported() {
        val o = JSONObject("""{"settings":{"search_engine":"google"}}""")
        assertNull(BackupImport.summary(o, google) { true }.search)
    }

    @Test
    fun rejectedPartsAreRemoved() {
        val out = BackupImport.filtered(backup, scripts = false, weaken = false)
        assertFalse(out.getJSONObject("settings").has("https_only"))
        assertEquals("dark", out.getJSONObject("settings").getString("theme"))
        val data = out.getJSONObject("data")
        assertFalse(data.getJSONArray("sites").getJSONObject(0).has("js"))
        assertEquals("a{}", data.getJSONArray("sites").getJSONObject(0).getString("css"))
        assertEquals(1, data.getJSONArray("bookmarks").length())
        assertTrue(backup.getJSONObject("settings").has("https_only"))
        assertEquals(backup.toString(), BackupImport.filtered(backup, scripts = true, weaken = true).toString())
    }

    @Test
    fun valuesMustMatchTheSettingType() {
        assertNull(BackupImport.coerce("theme", "system", 5))
        assertNull(BackupImport.coerce("amoled", true, "true"))
        assertEquals(5L, BackupImport.coerce("accent", 0L, 5))
        assertEquals(5, BackupImport.coerce("home_rows", 3, 5L))
        assertNull(BackupImport.coerce("homepage_url", "", "javascript:alert(1)"))
        assertEquals("example.com", BackupImport.coerce("homepage_url", "", "example.com"))
        assertNull(BackupImport.coerce("custom_search_url", "", "javascript:%s"))
    }
}
