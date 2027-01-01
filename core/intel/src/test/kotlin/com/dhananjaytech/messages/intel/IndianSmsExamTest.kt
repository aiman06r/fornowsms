package com.dhananjaytech.messages.intel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Report every difference, including unresolved ones. A newly missed field fails the test. */
class IndianSmsExamTest {
    private val intel = RuleIntel()

    @Test fun exam() = checkMessages("indian-sms", 400)
    @Test fun fresh() = checkMessages("indian-fresh", 100)
    @Test fun blind() = checkMessages("indian-blind", 100)

    private fun checkMessages(name: String, count: Int) {
        val rows = javaClass.getResourceAsStream("/exam/$name.txt")!!.bufferedReader().useLines { lines ->
            lines.filterNot { it.isBlank() || it.startsWith('#') }.map { it.split('|') }.toList()
        }
        assertEquals(count, rows.map { it[5] }.distinct().size)
        val unexpected = mutableListOf<Int>()
        rows.forEachIndexed { index, row ->
            val input = SmsInput(row[4], row[5], 1_798_171_860_000L)
            val result = intel.analyze(input)
            assertFalse(result.why.any { it.code == WhyCode.ENGINE_ERROR }, input.body)
            val detail = result.detail
            val topic = (detail as? Detail.Transaction)?.spendCategory ?: result.topic ?: "-"
            val amount = when (detail) {
                is Detail.Transaction -> detail.amount
                is Detail.Bill -> detail.amount
                is Detail.Parcel -> detail.amount
                is Detail.Otp -> detail.amount
                else -> null
            }
            val merchant = when (detail) {
                is Detail.Transaction -> detail.counterparty
                is Detail.Bill -> detail.biller
                else -> null
            } ?: "-"
            val expected = row[2].takeUnless { it == "-" }?.let { Money(it.toBigDecimal().movePointRight(2).longValueExact()) }
            val misses = buildString {
                if (topic != row[1]) append('C')
                if (amount != expected) append('A')
                if (!merchant.equals(row[3], ignoreCase = true)) append('M')
            }
            if (misses.isNotEmpty()) {
                println("$name|${index + 1}|$misses|${result.kind}|$topic|${amount?.minor}|$merchant|${row[1]}|${row[2]}|${row[3]}|${input.body}")
            }
            if (misses.any { it !in row.getOrNull(6).orEmpty() }) unexpected += index + 1
        }
        assertEquals(emptyList(), unexpected, "$name unexpected topic, amount or merchant misses")
    }
}
