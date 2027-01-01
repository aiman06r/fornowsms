package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Money
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Every name and number is invented. */
class AmountTextTest {
    private fun balance(minor: Long, currency: String = "INR") = Detail.Balance(Money(minor, currency), "2468")
    private fun String.hidden(detail: Detail?) = withoutAmounts("X", detail)
    private fun hides(expected: String, text: String, detail: Detail?) = assertEquals(expected, text.hidden(detail))
    private fun stays(text: String, detail: Detail?) = assertEquals(text, text.hidden(detail))

    @Test fun aNumberWithACurrencyIsHiddenWithoutFactsToo() {
        hides("X paid, X left", "Rs 1,856.00 paid, ₹500 left", null)
        hides("Bill ofX, due", "Bill ofRs.500, due", null)
        stays("Open 24 hours 5 days, ends 48,210", null)
        hides("Due X, X or X", "Due USD 48.20, €9 or AED 1,250", null)
        hides("Due X, X, X, X", "Due JPY 1250, ¥1,250, KWD 1.250, S\$12.50", null)
        hides("Due X, X, X; paid in 2026 X", "Due 1250 JPY, 1.250 KWD, 1250 €; paid in 2026 USD 50", null)
        hides("Pay X, X, X, X or X.", "Pay 1250 ₹, 1,250 INR, 1250Rs, 500 rupees or 40 rs.", null)
        hides("Pay X X days early, X", "Pay 500 rupees 2 days early, rupees 700", null)
        val call = "Pay 500 rupees\n90000 01234"
        assertEquals("Pay X\n90000 01234", call.withoutAmounts("X", null) { listOf(call.indexOf("90000") until call.length) })
        hides("Row X X", "Row 12 rupees 500", null)
        hides("At gate 5 X", "At gate 5 Rs.500", null)
        hides("Row 12 X", "Row 12 INR 500", null)
        stays("Flight IndusD 48 to gate 5, php 8, try 5 times", null)
    }

    @Test fun anAmountOfTheFactsIsHiddenInEveryForm() {
        val sum = balance(127_314_450)
        for (said in listOf("12,73,144.50", "1,273,144.50", "1273144.50", "1273144.5", "१२,७३,१४४.५०", "১২,৭৩,১৪৪.৫০", "௧௨,௭௩,௧௪௪.௫௦", "INR 12,73,144.50"))
            hides("Avl bal X.", "Avl bal $said.", sum)
        val round = balance(4_821_000)
        for (said in listOf("48,210", "48210", "48,210.00", "४८,२१०", "૪૮૨૧૦")) hides("Bal:X on 24-12-2026", "Bal:$said on 24-12-2026", round)
        hides("BalX left", "Bal48,210.00 left", round)
        hides("Bal-X, X/-, X only", "Bal-48210, 48210/-, 48210 only", round)
        hides("X", "48,210", balance(-4_821_000))
        hides("Bal X", "Bal USD 48.20", balance(4_820, "USD"))
        hides("Bal X", "Bal \$48.20", balance(4_820, "USD"))
    }

    @Test fun everyFactCounts() {
        hides("X debited. Bal X", "459 debited. Bal 12,345", Detail.Transaction(Money(45_900), false, null, null, null, Money(1_234_500), null, "other", null))
        hides("Due X, minimum X", "Due 8642, minimum 432.10", Detail.Bill(null, Money(864_200), Money(43_210), null, null, "bills"))
        hides("Pay X at the door", "Pay 1249 at the door", Detail.Parcel(null, null, null, Detail.Parcel.Stage.SHIPPED, null, null, amount = Money(124_900)))
        // Another number is not a fact.
        stays("Block 700, ward 48,211", balance(4_821_000))
    }

    @Test fun aCodeStays() {
        hides("X at Shop: 4821 is the code", "Rs 4821 at Shop: 4821 is the code", Detail.Otp("4821", null, Money(482_100), null))
        stays("Code 482 916 or 482-916", Detail.Otp("482916", null, Money(48_200), null))
        hides("Give 6071, pay X", "Give 6071, pay 500", Detail.Parcel(null, null, null, Detail.Parcel.Stage.SHIPPED, null, "6071", amount = Money(50_000)))
        stays("Give 6071", Detail.Parcel(null, null, null, Detail.Parcel.Stage.SHIPPED, null, "6071", amount = Money(607_100)))
    }

    @Test fun aDateAndATimeStay() {
        for (text in listOf("on 28 Dec", "on 28-12-2026", "28/12", "28.12.2026", "28th December", "28Dec26", "Dec 28, 2026", "28 दिसंबर को", "28 डिसेंबर", "28 ડિસેમ્બર", "28 டிசம்பர்", "12:28 today")) stays(text, balance(2_800))
        for (text in listOf("28 Dec 2026", "Dec 28, 2026", "Dec 2026", "28 दिसंबर 2026", "28-Dec-2026")) stays(text, balance(202_600))
        for (text in listOf("by 7 PM", "at 7:15", "7am")) stays(text, balance(700))
        hides("28 Dec: X", "28 Dec: 28.00", balance(2_800))
        hides("on 28 Dec X left", "on 28 Dec 2,026 left", balance(202_600))
    }

    @Test fun aPhoneNumberAnAccountAndAnIdStay() {
        stays("Call 1800 123 500 or 1800-123-5000", balance(12_300))
        stays("Call 98765 43210", balance(9_876_500))
        stays("+91 22 5550 0142", balance(555_000))
        stays("Call 1930", balance(193_000))
        stays("A/c XX2468, *2468, #2468, OD-551-2468", balance(246_800))
    }

    @Test fun whatIsKeptStays() {
        val text = "Rs 500 paid, see example.org/500?a=Rs500"
        assertEquals("X paid, see example.org/500?a=Rs500", text.withoutAmounts("X", balance(50_000)) { listOf(text.indexOf("example")..text.lastIndex) })
    }

    @Test fun thePlaceOfAnAmount() {
        val text = "Ref 1240.50, Rs 1,240.50 paid"
        assertEquals("Rs 1,240.50", text.placeOf(Money(124_050))?.let(text::substring))
        assertEquals("48,210", "Bal 48,210 left".let { it.placeOf(Money(4_821_000))?.let(it::substring) })
        assertNull(text.placeOf(Money(124_000)))
    }
}
