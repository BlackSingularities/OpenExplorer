package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.data.SafeFile
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SafeFileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val file get() = File(tmp.root, "data.json")
    private fun SafeFile.put(text: String, forget: Boolean = false) = write(text.toByteArray(), forget)
    private fun SafeFile.get() = read { JSONArray(String(it)).toString() }

    @Test
    fun keepsPreviousVersion() {
        val f = SafeFile(file)
        assertNull(f.get())
        f.put("[1]")
        f.put("[2]")
        assertEquals("[2]", f.get())
        assertEquals("[1]", f.previous.readText())
    }

    @Test
    fun damagedFileFallsBackAndIsNotOverwritten() {
        val f = SafeFile(file)
        f.put("[1]")
        f.put("[2]")
        file.writeText("[2")
        assertEquals("[1]", f.get())
        assertEquals("[2", File(file.path + ".corrupt").readText())
        // Kolejny zapis nie może zastąpić dobrej poprzedniej wersji uszkodzoną.
        f.put("[3]")
        assertEquals("[3]", f.get())
        assertEquals("[1]", f.previous.readText())
    }

    @Test
    fun interruptedReplaceUsesPrevious() {
        val f = SafeFile(file)
        f.put("[1]")
        f.put("[2]")
        assertTrue(file.delete())
        assertEquals("[1]", f.get())
    }

    @Test
    fun forgetRemovesOldContent() {
        val f = SafeFile(file)
        f.put("[1]")
        f.put("[]", forget = true)
        assertEquals("[]", f.get())
        assertEquals("[]", f.previous.readText())
    }

    @Test
    fun withoutPreviousLeavesNoCopy() {
        val f = SafeFile(file, keepPrevious = false)
        f.put("[1]")
        f.put("[2]")
        assertEquals("[2]", f.get())
        assertFalse(f.previous.exists())
    }
}
