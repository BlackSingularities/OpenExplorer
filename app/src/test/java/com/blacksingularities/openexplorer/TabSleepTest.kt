package com.blacksingularities.openexplorer

import com.blacksingularities.openexplorer.browser.TabSleep
import com.blacksingularities.openexplorer.browser.TabSleep.Live
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TabSleepTest {
    private val tabs = listOf(Live(1, 10, false), Live(2, 50, true), Live(3, 5, false), Live(4, 30, false))

    @Test
    fun oldestSleepFirst() {
        assertEquals(emptyList<Long>(), TabSleep.candidates(tabs, 4))
        assertEquals(listOf(3L), TabSleep.candidates(tabs, 3))
        assertEquals(listOf(3L, 1L), TabSleep.candidates(tabs, 2))
    }

    @Test
    fun pinnedNeverSleep() = assertEquals(listOf(3L, 1L, 4L), TabSleep.candidates(tabs, 0))

    @Test
    fun reactsOnlyToRealMemoryPressure() {
        assertNull(TabSleep.keepFor(5))
        assertNull(TabSleep.keepFor(20))
        assertEquals(1, TabSleep.keepFor(15))
        assertEquals(2, TabSleep.keepFor(40))
        assertEquals(1, TabSleep.keepFor(80))
    }
}
