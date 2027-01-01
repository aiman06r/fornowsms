package com.dhananjaytech.messages.intel

import kotlin.test.Test
import kotlin.test.assertEquals

/** A bill that is still open must never read as paid, and a receipt should close its bill. `receipts.txt`: state, sender, text. MISSED = a receipt that the engine does not know yet; its bill stays open. */
class ReceiptsTest {
    private val intel = RuleIntel()

    @Test fun openBillsStayOpenAndReceiptsClose() {
        val wrong = javaClass.getResourceAsStream("/intel/receipts.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() }.mapNotNull { line ->
            val (state, sender, text) = line.split('|', limit = 3)
            val detail = intel.read(SmsInput(sender, text, 1_798_171_860_000L)).detail
            // Money that comes in on a credit card pays its bill.
            val paid = detail is Detail.Bill && detail.paid || detail is Detail.Transaction && detail.status == Detail.Transaction.Status.DONE && (!detail.incoming || detail.instrument == "Credit Card")
            if (state == "MISSED" || paid == (state == "PAID")) null else "$state $sender $text -> $detail"
        }
        assertEquals("", wrong.joinToString("\n"))
    }
}
