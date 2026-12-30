package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.data.Bookmark
import com.blacksingularities.openexplorer.data.BookmarkFolders
import com.blacksingularities.openexplorer.data.BookmarkHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Foldery zakładek oraz import i eksport HTML. */
class BookmarksTest {
    private fun b(title: String, folder: String = "", created: Long = 1000L, url: String = "https://$title.pl/") =
        Bookmark(id = title, title = title, url = url, folder = folder, created = created)

    private val chrome = """<!DOCTYPE NETSCAPE-Bookmark-file-1>
        <!-- <A HREF="https://komentarz.pl/">nie</A> -->
        <H1>Bookmarks</H1>
        <DL><p>
            <DT><H3 ADD_DATE="1700000000" PERSONAL_TOOLBAR_FOLDER="true">Pasek zakładek</H3>
            <DL><p>
                <DT><A HREF="https://a.pl/?x=1&amp;y=2" ADD_DATE="1700000000" ICON="data:image/png;base64,AA>BB">A &lt;b&gt; &#322;</A>
                <DT><H3>Praca/Dom</H3>
                <DL><p>
                    <DT><A HREF="https://b.pl/">B</A>
                </DL><p>
                <DT><A HREF="javascript:alert(1)">skrypt</A>
            </DL><p>
            <DT><A HREF='http://c.pl/'></A>
        </DL><p>""".trimIndent()

    @Test
    fun importsChromeFile() {
        assertTrue(BookmarkHtml.looksLike(chrome))
        assertFalse(BookmarkHtml.looksLike("""{"app":"OpenExplorer"}"""))
        val r = BookmarkHtml.parse(chrome)
        assertEquals(1, r.skipped)
        assertEquals(listOf("https://a.pl/?x=1&y=2", "https://b.pl/", "http://c.pl/"), r.bookmarks.map { it.url })
        assertEquals(listOf("Pasek zakładek", "Pasek zakładek/Praca-Dom", ""), r.bookmarks.map { it.folder })
        assertEquals("A <b> ł", r.bookmarks[0].title)
        assertEquals(1_700_000_000_000L, r.bookmarks[0].created)
        assertEquals("http://c.pl/", r.bookmarks[2].title)
    }

    @Test
    fun firefoxDatesAndBrokenFiles() {
        val a = BookmarkHtml.parse("<DT><A HREF=\"https://a.pl\" ADD_DATE=\"1700000000000000\">A</A>").bookmarks.single()
        assertEquals(1_700_000_000_000L, a.created)
        assertEquals(1, BookmarkHtml.parse("<DL><DT><A HREF=\"https://a.pl\">bez końca").bookmarks.size)
        assertEquals(0, BookmarkHtml.parse("<A HREF=\"https://a.pl").bookmarks.size)
        assertEquals(0, BookmarkHtml.parse("</DL></DL><").bookmarks.size)
    }

    @Test
    fun exportImportRoundTrip() {
        val all = listOf(b("a & \"b\" <c>", "Praca/Klienci", 5000, "https://a.pl/?q=\"1\"&z=2"), b("d", "", 6000), b("e", "Praca", 7000))
        val back = BookmarkHtml.parse(BookmarkHtml.write(all)).bookmarks
        fun key(l: List<Bookmark>) = l.map { listOf(it.title, it.url, it.folder, it.created) }.toSet()
        assertEquals(key(all), key(back))
    }

    @Test
    fun largeFileIsQuick() {
        val html = BookmarkHtml.write((1..20_000).map { b("t$it", "F${it % 50}/G${it % 7}") })
        val start = System.nanoTime()
        assertEquals(20_000, BookmarkHtml.parse(html).bookmarks.size)
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000)
    }

    @Test
    fun folders() {
        val all = listOf(b("a", "Praca/Klienci"), b("b", "Praca"), b("c", "Pracownia"), b("d"))
        assertEquals(listOf("Praca", "Pracownia"), BookmarkFolders.children(all, ""))
        assertEquals(listOf("Praca/Klienci"), BookmarkFolders.children(all, "Praca"))
        assertEquals(listOf("a", "b"), BookmarkFolders.inside(all, "Praca").map { it.id })
        assertEquals(listOf("Praca", "Praca/Klienci", "Pracownia"), BookmarkFolders.all(all))
        assertEquals("Praca/Klienci", BookmarkFolders.clean(" /Praca// Klienci /"))
        assertEquals(listOf("Firma/Klienci", "Firma", "Pracownia", ""), BookmarkFolders.rename(all, "Praca", "Firma").map { it.folder })
        // Usunięcie samego folderu przenosi zawartość poziom wyżej.
        assertEquals(listOf("Klienci", "", "Pracownia", ""), BookmarkFolders.rename(all, "Praca", "").map { it.folder })
    }

    @Test
    fun sorting() {
        val all = listOf(b("b", created = 2), b("A", created = 3), b("c", created = 1))
        assertEquals(listOf("A", "b", "c"), BookmarkFolders.sorted(all, "new").map { it.id })
        assertEquals(listOf("c", "b", "A"), BookmarkFolders.sorted(all, "old").map { it.id })
        assertEquals(listOf("A", "b", "c"), BookmarkFolders.sorted(all, "title").map { it.id })
    }
}
