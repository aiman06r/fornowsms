package com.dhananjaytech.messages.intel

import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What a payment, an order or an appointment is about: Health, Food and the others. All names and messages are invented. */
class SpendRulesTest {
    private val now = LocalDateTime.of(2026, 12, 25, 9, 32).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private val intel = RuleIntel()

    @Test fun every_message_of_the_table_gets_its_category() {
        val rows = javaClass.getResourceAsStream("/intel/spending.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() && it[0] != '#' }
        assertTrue(rows.size >= 60, "only ${rows.size}")
        val wrong = rows.mapNotNull { line ->
            val (kind, sender, want, body) = line.split('~', limit = 4)
            val got = intel.read(SmsInput(sender, body, now))
            val about = (got.detail as? Detail.Transaction)?.spendCategory ?: got.topic ?: "-"
            if (got.kind.name == kind && about == want) null else "${got.kind} $about, not $kind $want\n    $sender | $body"
        }
        assertEquals(0, wrong.size, "\n" + wrong.joinToString("\n"))
    }

    @Test fun the_name_of_a_payee_says_what_it_sells() = names(
        "Health" to "Sai Medical Store, City Hospital Canteen, Apollo, 1 MG, Dr Mehta, Dr. Rao, SAIHOSPITALPUNE, Ganesh Chemist & Druggist, Pristine Eyecare, Titan Hospital, Max Healthcare, Niva Bupa, Lotus Fitness, अस्पताल, Lenskart, LENSKARTCOM, Titan Eye Plus, Prism Opticals, Lotus Optician, Sahyadri Optics, Pristine Eyewear, लोटस चश्मा",
        "Food" to "Taco Bell Pune, Papa John's, Costa Coffee, School Canteen, Hotel Om Sai, Fitness Cafe, Uber Eats, Swiggy Limited, SWIGGYUPI, Barbeque Nation, HungerBox, Hotel Surya Veg, Sagar Restaurant and Bar, MCD, Burger Singh, Cafe near City School",
        "Travel" to "Sai Car Rental, Expedia, Hotel Taj, Hotel Residency Inn, OYO Rooms, Delhi Metro, DELHIMETRO, Sharma Travels, FASTag Recharge, City Bus Service, Blue Sky Airlines, Yatra",
        "Fuel" to "Hotel Om Petrol Pump, CITYPETROLPUMP, Shell Fuel Station, HP Petrol Pump",
        "Education" to "Sahyadri Medical College, Modern School Store, SAHYADRICOLLEGE, Bright Coaching, Chemistry Tuition, Vedantu, Institute of Design",
        "Bills" to "Adobe Systems, openai chatgpt, GoDaddy India, Metro Water, Torrent Power, City Electricity Board, Act, BSES Rajdhani, Hathway, FASTINTERNET, Delhi Jal Board, Credit Card Dues",
        "Groceries" to "Amazon Fresh, Flipkart Minutes, BigBasket, Blinkit, Kirana Hospital Road, More Retail, Shree Supermarket, Zepto Marketplace",
        "Shopping" to "Marks & Spencer, Skechers, Flipkart Internet, Myntra, Laxmi Traders, Om Emporium, Woodland, Titan, Lotus Book Store, Lotus Books, Pristine Stationers",
        "Entertainment" to "Netflix, JioSaavn, BookMyShow, Aha, District by Zomato",
        "SIP/Investment" to "Smallcase, Motilal Oswal, HDFC Securities, Zerodha",
        null to "Rohan Patil, Pristine Hospitality, Metropolitan Trading, Chemistry Lovers, Accidental Partners, Business Partners, Bundle of Joy, Aharon Works, Lotus Fibre Optics, Dr 500, Asha Boatwala, Current Works",
    )

    private fun names(vararg expected: Pair<String?, String>) {
        val wrong = expected.flatMap { (want, names) -> names.split(", ").map { want to it } }.filter { (want, name) -> SpendRules.ofName(name, Readers.data) != want }
        assertEquals(emptyList(), wrong.map { (want, name) -> "$name is ${SpendRules.ofName(name, Readers.data)}, not $want" })
    }

    @Test fun a_saved_contact_and_a_phone_number_get_no_topic() {
        val body = "Dear patient, your appointment with Dr. Rane is confirmed for 28 Dec 2026 at 5:15 PM at Sunrise Clinic."
        assertEquals("Health", intel.read(SmsInput("VM-SNRHSP-S", body, now)).topic)
        assertEquals(null, intel.read(SmsInput("+919000012345", body, now)).topic)
        assertEquals(null, intel.read(SmsInput("VM-SNRHSP-S", body, now, isSavedContact = true)).topic)
    }

    @Test fun the_topic_follows_the_model() {
        val input = SmsInput("VM-SNRHSP-S", "Dear patient, your appointment with Dr. Rane is confirmed for 28 Dec 2026 at 5:15 PM at Sunrise Clinic.", now)
        val offer = intel.read(input).copy(kind = MessageKind.OFFER, detail = null)
        assertEquals(null, SpendRules.again(input, offer).topic)
        assertEquals("Health", SpendRules.again(input, offer.copy(kind = MessageKind.SERVICE)).topic)
    }

    @Test fun theDotOfAnAmountBeginsNoName() {
        for (text in listOf(
            "We have received payment of Rs.5,000.00 via UPI & the same has been credited to your SBI Credit Card ending 4321.",
            "Payment of Rs.5,000.00 has been received via UPI and credited to your SBI Credit Card ending 4321.",
        )) {
            val read = intel.read(SmsInput("VM-SBICRD-S", text, now)).detail
            assertEquals(null, (read as? Detail.Transaction)?.counterparty, "$read")
            assertEquals(true, isCardPayment(text), text)
        }
    }

    @Test fun aReceiptStaysOneNextToACondition() {
        for ((sender, text) in listOf(
            "VM-LICIND-S" to "LIC premium of Rs 5,230 received with thanks. If you have questions, call us.",
            "VM-LICIND-S" to "LIC premium of Rs 5,230 received with thanks. Receipt will be sent when ready.",
            "VM-AIRTEL-S" to "Received Rs 799 towards your Airtel bill. If not done by you, call 121.",
            "VM-AIRTEL-S" to "Your payment of Rs 799 for Airtel bill is successful. Until next time! Thank you.",
            "VM-TATAPW-S" to "Bill payment of Rs 1,490 for CA 60012345678 received. In case of queries call us.",
        )) assertEquals(true, (intel.read(SmsInput(sender, text, now)).detail as? Detail.Bill)?.paid, text)
    }

    @Test fun moneyTowardsACardIsNotMoneySpentWithIt() {
        for (text in listOf(
            "Payment of Rs 4,000.00 received towards your Axis Bank Credit Card XX4321. Thank you.",
            "Dear Customer, payment of Rs 6,000.00 has been credited to your HDFC Bank Credit Card XX4321 on 24-12-2026.",
            "Payment of Rs 4,000.00 received towards your Axis Bank Credit Card XX4321. If it is not credited in 2 days, call us.",
            "Thank you for your payment of Rs 4,000 towards your HDFC Bank Credit Card XX4321. The limit is updated once it is processed.",
            "Payment of Rs. 4,000 has been received towards your HDFC Bank Credit Card XX4321. Please ignore any reminder if already paid. Thank you.",
        )) {
            assertEquals(true, isCardPayment(text), text)
            val read = intel.read(SmsInput("VM-HDFCBK-S", text, now)).detail
            assertEquals(true, read is Detail.Transaction && read.status == Detail.Transaction.Status.DONE || read is Detail.Bill && read.paid, "$text $read")
        }
        for (text in listOf(
            "Rs 900.00 spent on your HDFC Bank Credit Card XX4321 at Airtel on 24-12-2026.",
            "Your payment of Rs 900.00 to Airtel was made with Credit Card XX4321. Amount received by the merchant.",
            "Payment of Rs 12,000 made on your ICICI Bank Credit Card XX4321 on 24-Dec-26. Thank you for using your card.",
            "Payment of Rs 12,000 has not yet been received towards your HDFC Bank Credit Card XX4321.",
            "If payment of Rs 12,000 is not received towards your HDFC Bank Credit Card XX4321, late fees will apply.",
            "If payment of Rs 12,000.00 is not received towards your HDFC Bank Credit Card XX4321 by 05-01-2027, late fees will apply.",
            "If payment of Rs 12,000 is not received towards your HDFC Bank Credit Card XX4321, late fees will apply. Thank you.",
            "Dear Customer, late fees apply on your HDFC Bank Credit Card XX4321 if payment of Rs 12,000 is not received by 05-01-2027. Thank you for banking with us.",
            "Total due on your HDFC Bank Credit Card XX4321 must be paid by 05-01-2027. If payment of Rs 12,000 is not received towards your card, interest is charged. Thank you.",
            "Late fees apply unless payment of Rs. 12,000 is received towards your HDFC Bank Credit Card XX4321.",
            "Once your payment of Rs 12,000 is received towards your HDFC Bank Credit Card XX4321, your limit is free again.",
            "Refund of Rs 900.00 from Amazon has been credited to your HDFC Bank Credit Card XX4321.",
        )) {
            assertEquals(false, isCardPayment(text), text)
            assertEquals(false, (intel.read(SmsInput("VM-HDFCBK-S", text, now)).detail as? Detail.Bill)?.paid ?: false, text)
        }
    }
}
