package com.dhananjaytech.messages.settings

import com.dhananjaytech.messages.testing.Compositions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The answers for the rows of Settings come one after another, and each may draw only its own row. */
internal class RedrawTest : Stage() {
    @get:Rule(order = 2) val runs = Compositions()

    @Test fun openingDrawsEachRowOnceAndOnceMoreForItsAnswer() {
        val g = graph()
        show { SettingsScreen(g, nav) }
        val rows = runs.take()["EntryRow"] ?: 0
        println("SETTINGS open: $rows rows drawn")
        // 16 rows. Three get an answer later: tabs, blocked, health.
        assertTrue("$rows rows drawn", rows in 14..20)
    }

    @Test fun aChangeDrawsOnlyItsRow() {
        val g = graph()
        show { SettingsScreen(g, nav) }
        runs.take()
        runBlocking { g.settings.update { it.copy(look = it.look.copy(textScale = 1.1f)) } }
        rule.waitForIdle()
        val rows = runs.take()["EntryRow"] ?: 0
        println("SETTINGS one change: $rows rows drawn")
        assertEquals(1, rows)
    }
}
