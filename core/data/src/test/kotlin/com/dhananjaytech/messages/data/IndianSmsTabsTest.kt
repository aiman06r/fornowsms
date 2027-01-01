package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.RuleIntel
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals

/** Check the actual stored tab with the default categories and no corrections, including the one-chat rule. */
class IndianSmsTabsTest : DataTest() {
    @Test fun exam() = checkTabs("indian-sms", 400)
    @Test fun fresh() = checkTabs("indian-fresh", 100)
    @Test fun blind() = checkTabs("indian-blind", 100)

    private fun checkTabs(name: String, count: Int) = test {
        close()
        start(RuleIntel())
        val messages = File("../intel/src/test/resources/exam/$name.txt").useLines { lines ->
            lines.filterNot { it.isBlank() || it.startsWith('#') }.map { it.split('|') }.toList()
        }
        val ids = messages.map { phone.sms(it[4], it[5], NOW) }
        data.syncer.sync()
        val stored = rows("SELECT providerId, category, kind FROM message").associate {
            val (id, tab, kind) = it.split('|')
            id.toLong() to (tab to kind)
        }
        assertEquals(count, stored.size)
        val unexpected = mutableListOf<Int>()
        messages.forEachIndexed { index, row ->
            val (tab, kind) = stored.getValue(ids[index])
            if (tab != row[0]) {
                println("$name|${index + 1}|T|$kind|$tab|${row[0]}|${row[5]}")
                if ('T' !in row.getOrNull(6).orEmpty()) unexpected += index + 1
            }
        }
        assertEquals(emptyList(), unexpected, "$name unexpected tab misses")
    }
}
