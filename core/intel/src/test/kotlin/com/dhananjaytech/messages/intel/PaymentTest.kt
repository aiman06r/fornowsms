package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Transaction.Status
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the money page counts: a finished payment with a sure direction. A wrong one is worse than a missed one. */
class PaymentTest {
    private val now = LocalDateTime.of(2026, 12, 25, 9, 32).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private val intel = RuleIntel()

    private fun read(body: String, sender: String = "VM-HDFCBK-S") = intel.read(SmsInput(sender, body, now))
    private fun counted(i: SmsInsight) = (i.detail as? Detail.Transaction)?.takeIf { it.status == Status.DONE && it.directionSure }
    private fun event(body: String, sender: String = "VM-ORCHCL-S") = read(body, sender).detail as Detail.Event

    @Test fun counts_only_money_that_moved() {
        var payments = 0
        val wrong = ArrayList<String>()
        val missed = ArrayList<String>()
        for (line in javaClass.getResourceAsStream("/intel/payments.txt")!!.bufferedReader().readLines()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val (type, sender, want, body) = line.split('~', limit = 4)
            val insight = read(body.replace("\\n", "\n"), sender)
            val got = counted(insight)?.let { (if (it.incoming) "C " else "D ") + BigDecimal.valueOf(it.amount.minor, 2).stripTrailingZeros().toPlainString() }
            if (want != "N") payments++
            if (type == "lender" && (insight.detail as? Detail.Bill)?.paid == true) continue
            if (got == null && want != "N") missed += "$want | $sender | $body"
            if (got != null && got != want) wrong += "$got, not $want | $sender | $body"
        }
        assertEquals(0, wrong.size, wrong.joinToString("\n"))
        assertTrue(missed.size <= payments * 3 / 100, "${missed.size} of $payments missed\n" + missed.joinToString("\n"))
    }

    /** A message whose direction nobody can tell shows no payment. */
    @Test fun gives_no_payment_without_a_direction() = assertNull(read("Transaction alert for A/c XX4821: Rs.990.00 on 25-12-26. View details in the app.").detail)

    @Test fun says_when_the_day_is_a_guess() {
        assertTrue(event("Your appointment with Dr Mehta is confirmed at 5:30 PM.").let { it.dayGuessed && !it.dayOnly && it.at != null })
        assertFalse(event("Your appointment with Dr Mehta is confirmed on 28 Dec at 5:30 PM.").dayGuessed)
        assertFalse(event("Your appointment with Dr Mehta is confirmed on 28 Dec.").dayGuessed)
    }

    @Test fun reads_the_doctor_and_not_half_of_the_word() {
        assertEquals("Dr शर्मा", event("डॉक्टर शर्मा के साथ आपकी अपॉइंटमेंट 28 दिसंबर को शाम 5:30 बजे पक्की है।").title)
        for (body in listOf("તમારી ડૉક્ટરની એપોઇન્ટમેન્ટ 28 ડિસેમ્બરે સાંજે 5:30 વાગ્યે છે.", "आपकी डॉक्टर अपॉइंटमेंट 28 दिसंबर को 5:30 बजे है।", "আপনার ডাক্তারের অ্যাপয়েন্টমেন্ট 28 ডিসেম্বর 5:30 টায়।"))
            assertFalse(event(body).title.orEmpty().startsWith("Dr "), "${event(body).title}")
    }

    @Test fun cinema_seats_are_a_film() = assertEquals(listOf("D1", "D2"), event("Nova Cinema: seats D1 D2, show today 7:15 PM.", "VM-NOVACN-S").seats)
}
