package com.dhananjaytech.messages.intel

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Which account a message is about, and of what type. All messages and numbers are invented. */
class AccountTest {
    private val now = LocalDateTime.of(2026, 12, 26, 9, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private val intel = RuleIntel()
    private fun read(body: String, sender: String) = intel.read(SmsInput(sender, body, now))
    private fun ending(i: SmsInsight) = when (val d = i.detail) { is Detail.Transaction -> d.accountEnding; is Detail.Balance -> d.accountEnding; is Detail.Bill -> d.accountEnding; else -> null }
    private fun balance(i: SmsInsight) = when (val d = i.detail) { is Detail.Transaction -> d.balance; is Detail.Balance -> d.balance; else -> null }

    /** "BAL" there is a word to send, and the number is the bank's phone. */
    @Test fun a_phone_number_after_bal_is_no_balance() {
        val i = read("INR 500.00 debited\nA/c no. XX7755\n26-12-26, 08:15:10\nUPI/P2A/601234500000/RAVI\nNot you? SMS BLOCKUPI Cust ID to 919900000000\nAxis Bank\nWhatsApp BAL to 917000000000", "VM-AXISBK-S")
        assertNull(balance(i))
        assertEquals("7755", ending(i))
        assertEquals(1_234_50L, balance(read("INR 500.00 debited from A/c no. XX7755 on 26-12-26. Avl Bal INR 1,234.50. WhatsApp BAL to 917000000000 - Axis Bank", "VM-AXISBK-S"))!!.minor)
    }

    /** The app's own account, never the mobile number that was linked or the person who was added. */
    @Test fun a_number_of_somebody_else_is_no_account() {
        for (body in listOf(
            "Dear Customer, your mobile number XXXXXX6655 is registered for UPI on iMobile. If not done by you, call the bank. ICICI Bank",
            "Beneficiary account XX6655 of Asha is added for transfers. Not you? Call the bank at once. ICICI Bank",
        )) read(body, "VM-ICICIB-S").let { i -> assertTrue(ending(i) != "6655" && i.account?.ending != "6655", body) }
    }

    @Test fun the_message_says_the_type() {
        fun type(body: String, sender: String = "VM-ICICIB-S") = read(body, sender).account?.type
        assertEquals(AccountType.SAVINGS, type("Your savings account XX7755 is debited with Rs 900.00 on 26-Dec-26. Avl Bal Rs 8,000.00. ICICI Bank"))
        assertEquals(AccountType.CREDIT_CARD, type("Rs 900.00 spent on ICICI Bank Card XX6644 on 26-Dec-26 at DMART. Avl Lmt: Rs 80,000.00."))
        assertEquals(AccountType.CREDIT_CARD, type("Rs 900.00 spent using ICICI Bank Credit Card XX6644 on 26-Dec-26 at DMART."))
        assertEquals(AccountType.DEBIT_CARD, type("Rs 900.00 spent using ICICI Bank Debit Card XX5533 on 26-Dec-26 at DMART."))
        assertEquals(AccountType.ACCOUNT, type("ICICI Bank Acct XX7755 debited for Rs 900.00 on 26-Dec-26; RAVI credited. UPI:601234500001."))
    }

    @Test fun what_a_card_may_still_spend() {
        val hint = read("Rs 900.00 spent on ICICI Bank Card XX6644 on 26-Dec-26 at DMART. Avl Lmt: Rs 80,000.00.", "VM-ICICIB-S").account!!
        assertEquals(80_000_00L, hint.available!!.minor)
        assertNull(read("ICICI Bank Acct XX7755 debited for Rs 900.00 on 26-Dec-26; RAVI credited. UPI:601234500001.", "VM-ICICIB-S").account!!.available)
    }

    @Test fun a_closed_account() {
        val hint = read("Your Axis Bank A/c no. XX7755 has been closed as per your request.", "VM-AXISBK-S").account
        assertEquals("7755" to true, hint?.let { it.ending to it.closed })
        assertEquals(false, read("INR 500.00 debited from A/c no. XX7755 on 26-12-26. Avl Bal INR 1,234.50 - Axis Bank", "VM-AXISBK-S").account?.closed)
    }
}
