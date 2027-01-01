package com.dhananjaytech.messages.intel

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Senders, replies, the model's vote, and safety on any input. */
class EngineTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2026, 12, 25, 9, 32).atZone(zone).toInstant().toEpochMilli()
    private val intel = RuleIntel()

    private fun read(sender: String, body: String, saved: Boolean = false, engine: RuleIntel = intel) = engine.analyze(SmsInput(sender, body, now, saved, "IN"))

    @Test fun one_company_has_one_key() {
        val keys = listOf("VM-HDFCBK-T", "AD-HDFCBK-S", "JD-HDFCBK", "HDFCBK").map { read(it, "Hello").sender.groupKey }
        assertEquals(1, keys.toSet().size, "$keys")
        assertNotEquals(keys[0], read("VM-ICICIB-S", "Hello").sender.groupKey)
        assertEquals(read("+91 98765 00001", "Hi").sender.groupKey, read("9876500001", "Hi").sender.groupKey)
    }

    @Test fun an_unknown_sender_gets_a_clean_name() {
        val want = mapOf(
            "AK-SCHOOL-S" to "School", "AD-MYAPPS" to "Myapps", "SCHOOL-S" to "School", "VM-HDFCBK-S" to "HDFC Bank", "JD-VJCMPT-S" to "VJCMPT", "NHS" to "NHS",
            "easyJet" to "easyJet", "+919000000001" to null, "56161" to null,
        )
        for ((sender, name) in want) assertEquals(name, read(sender, "Hello").sender.name, sender)
        assertNull(read("AK-SCHOOL-S", "Hello").sender.brand)
    }

    @Test fun a_number_without_a_country_code_belongs_to_the_country_of_the_sim() {
        fun key(sender: String, region: String) = intel.analyze(SmsInput(sender, "Hi", now, false, region)).sender.groupKey
        assertEquals("tel:+919000000001", key("9000000001", "IN"))
        assertEquals("tel:+19000000001", key("9000000001", "US"))
        assertEquals("tel:9000000001", key("9000000001", "ZZ"))
        assertEquals("tel:+919000000001", key("919000000001", "ZZ"))
        for (region in listOf("IN", "US", "ZZ")) assertEquals("tel:+919000000001", key("+91 90000 00001", region))
    }

    @Test fun a_bank_has_no_wallet_only_because_the_text_names_one() {
        fun payment(sender: String) = read(sender, "Rs 500 paid to your wallet by UPI on 24 Dec. Ref 635912004417.").detail as Detail.Transaction
        assertNotEquals("Wallet", payment("VM-HDFCBK-S").instrument)
    }

    /** WordLists writes words.bin. Without this test a changed list would have no effect in the app. */
    @Test fun the_word_file_is_up_to_date() {
        val packed = javaClass.getResourceAsStream("/sms-intel/words.bin")!!.readBytes()
        assertTrue(WordLists.pack(File("src/main/lists")).contentEquals(packed), "Run WordLists: docs/build/INTEL.md")
    }

    @Test fun a_wrong_direction_is_worse_than_not_sure() {
        fun payment(body: String) = read("VM-HDFCBK-S", body).detail as Detail.Transaction
        for (body in listOf("खाता x5520 से ₹700 कटे। खाता x5520 में ₹9,300 शेष।", "₹700 का भुगतान किया। खाता x5520 में ₹9,300 शेष।")) assertFalse(payment(body).incoming, body)
        assertTrue(payment("खाता x5520 में ₹700 जमा। शेष ₹9,300।").let { it.incoming && it.directionSure })
        // Nobody can tell the direction, so there is no payment to count.
        assertEquals(null, read("VM-HDFCBK-S", "Cash of Rs 4,400 put in at Karve Road branch for x5520.").detail)
        assertTrue(payment("Rs 700 debited from A/c XX5520 on 24 Dec.").directionSure)
    }

    @Test fun the_seat_of_a_train_is_read_with_the_word_berth() {
        fun seats(body: String) = (read("JM-IRCTCI-S", body).detail as? Detail.Trip)?.seats
        assertEquals(listOf("B2 34"), seats("PNR 4418820917, Train 12627 Karnataka Express, 28 Dec, NDLS to SBC, Coach B2 Berth 34, CNF. Fare Rs 2140"))
        assertEquals(listOf("B2 34"), seats("PNR 4418820917, Train 12627, 28 Dec, NDLS to SBC, Coach: B2, Berth No: 34, CNF"))
        assertEquals(listOf("B2 34"), seats("PNR 4418820917, Train 12627, 28 Dec, NDLS to SBC, Coach B2 Seat 34, CNF"))
        assertEquals(listOf("S4 22"), seats("PNR 4418820917: train 12627 NDLS to SBC, coach S4, berth 22. Leaves at 6:10 am on 28 Dec."))
        assertEquals(listOf("S7 33", "S7 36"), seats("PNR 4418820917, train 12627, 28 Dec, NDLS to SBC. Coach S7 berth no 33, S7 berth 36. Confirmed"))
        assertEquals(listOf("B2 34", "B2 35"), seats("PNR 4418820917, Train 12627, 28 Dec, NDLS to SBC, Coach B2 Seats 34, 35. CNF"))
        assertEquals(listOf("B2 34", "B2 35"), seats("PNR 4418820917, Train 12627, 28 Dec, NDLS to SBC, Coach B2 berths 34 and 35, 2 passengers"))
        assertEquals(listOf("E1 34A"), seats("PNR 4418820917, Train 12627, 28 Dec, NDLS to SBC, Coach E1 Seat 34A, CNF"))
        assertEquals(listOf("B2 34"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Berth 34, 28 Dec, CNF"))
        assertEquals(listOf("B2 34", "B2 35LB", "B2 36UB"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Seats 34, 35LB, 36UB"))
        assertEquals(listOf("C1 34", "C1 35WS", "C1 36AS"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach C1 Seats 34, 35WS, 36AS"))
        assertEquals(listOf("B2 34", "B2 35"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Berths 34,35,6 p.m."))
        assertEquals(listOf("B2 34", "B2 35L", "B2 36U"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Seats 34, 35L, 36U"))
        assertEquals((34..43).map { "B2 $it" }, seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Seats ${(34..43).joinToString()}"))
        // The same list behind the coach alone, without the word berth or seat.
        assertEquals(listOf("S5 23", "S5 24", "S5 25"), seats("PNR 4418820917, Train 12627, NDLS to SBC, S5 23,24,25 DOJ 02-01"))
        assertEquals(listOf("B2 45", "B2 46"), seats("PNR 4418820917, Train 12627, NDLS to SBC, B2-45,46/LB"))
        assertEquals(listOf("B2 34A", "B2 35B"), seats("PNR 4418820917, Train 12627, NDLS to SBC, B2 34A,35B"))
        for (end in listOf(", 28 Dec", ", 28-12", " 500 paid", ", 2 adults", ", 3A", ", 06:10", ", 2 days left")) assertEquals(listOf("B2 34"), seats("PNR 4418820917, Train 12627, NDLS to SBC, B2 34$end"), end)
        assertEquals(listOf("B2 34", "B2 35"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Seats 34, 35, 2 days left"))
        for (end in listOf("6 p.m.", "450/-", "450 INR", "2 passengers")) assertEquals(listOf("B2 34", "B2 35"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Berths 34, 35, $end"), end)
        for (end in listOf("3A class, DOJ 28 Dec, CNF", "28/12 06:00 hrs, CNF", "3 tier AC, CNF")) assertEquals(listOf("B2 34"), seats("PNR 4418820917, Train 12627, 1 passenger, Coach B2 Berth 34, $end"), end)
        assertEquals(listOf("B2 34", "B2 35"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Berths 34/35, 28/12 06:00 hrs"))
        for (end in listOf("2S, 28/12 06:00 hrs", "28-12 06:00 hrs", "3-tier AC", "3E class", "2 children", "3 AC", "3-AC", "2S, 2 adults")) assertEquals(listOf("B2 34"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Berth 34, $end"), end)
        assertEquals(listOf("B2 34", "B2 35"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Berths 34/35/3A class"))
        assertEquals(listOf("B2 34", "B2 35"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Seats 34, 35, 2 children"))
        assertEquals(listOf("B2 34", "B2 35", "B2 36"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Berths 34,35/36"))
        assertEquals(listOf("34", "35"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Seats 34, 35, 2 passengers"))
        assertEquals(listOf("34"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Seat 34, 2S, 28/12 06:00 hrs"))
        for (end in listOf(" Class 3A", " Passenger Asha", " AC 3 tier")) assertEquals(listOf("B2 34"), seats("PNR 4418820917, Train 12627, NDLS to SBC, Coach B2 Berth 34$end"), end)
        for (body in listOf("Coach B2 Seat 6:10 pm known.", "Coach B2 Seat 28 Dec chart.")) assertEquals(emptyList<String>(), seats("PNR 4418820917, Train 12627, NDLS to SBC, $body"), body)
        // A number of a train, a day, a price or a time gives no seat, in a message that is read as a trip.
        for (body in listOf("PNR 4418820917, Train 12627, 28 Dec, NDLS to SBC, class 3A, fare 2140. Berth after the chart.", "PNR 4418820917, Train 12627 NDLS to SBC. Coach B2, berth 28 Dec chart.", "PNR 4418820917, Train 12627 on 28 Dec, NDLS to SBC. Coach S4 berth 6:10 pm known."))
            assertEquals(emptyList<String>(), seats(body), body)
    }

    @Test fun a_day_without_a_time_is_marked() {
        fun payment(body: String) = read("VM-HDFCBK-S", body).detail as Detail.Transaction
        assertTrue(payment("Rs 700 debited from A/c XX5520 on 24 Dec.").dayOnly)
        assertFalse(payment("Rs 700 debited from A/c XX5520 on 24 Dec at 18:20.").dayOnly)
        assertFalse(payment("Rs 700 debited from A/c XX5520.").dayOnly)
        assertEquals(true, (read("AX-IRCTCI-S", "PNR 4418827731, Train 12127, 28 Dec, Mumbai to Pune, S4 22, 24.").detail as Detail.Trip).dayOnly)
        val parcel = read("VM-AMAZON-S", "Your package has been shipped and will be delivered by 27 Dec.").detail as Detail.Parcel
        assertEquals(true, parcel.dayOnly)
        val timed = read("VM-AMAZON-S", "Your package is out for delivery today by 7 PM.").detail as Detail.Parcel
        assertEquals(false, timed.dayOnly)
        val offer = read("VM-AMAZON-P", "Flat 40% off on shoes. Use code SHOE40. Valid till 31 Dec.").detail as Detail.Offer
        assertEquals(true, offer.dayOnly)
        assertNotEquals(null, offer.expiresAt)
    }

    /** "CR" behind a sum with paise, or behind a balance, is a credit. A loan and a flat are still told in crore. */
    @Test fun a_credit_is_no_crore() {
        fun paid(body: String) = read("VM-HDFCBK-S", body).detail as Detail.Transaction
        for (balance in listOf("Total Bal:Rs.5110.50CR", "Avl Bal Rs 5,110.50 CR", "Bal in A/c XX4079 is INR 5110.50 Cr."))
            assertEquals(511050L, paid("Rs.1276 credited to A/c XX4079 by UPI. $balance").balance?.minor, balance)
        assertEquals(511000L, paid("Rs.1276 debited from A/c XX4079 by UPI. Avl Bal: Rs 5110 CR").run { assertFalse(incoming); balance?.minor })
        assertEquals(200000L to true, paid("A/c XX4079: Rs.2000.00CR on 24 Dec by NEFT").let { it.amount.minor to it.incoming })
        fun first(body: String) = Message(SmsInput("VM-HDFCBK-S", body, 0L), Readers.data, Readers.senders.read("VM-HDFCBK-S", "IN"), Readers.money).amounts.first().money.minor
        for ((body, crore) in listOf("Home loan up to Rs 5 CR" to 5.0, "Flats from Rs 1.2 Cr" to 1.2, "Plots at ₹1.25Cr in Pune" to 1.25, "Balance transfer up to Rs 2 cr" to 2.0, "Sum insured Rs 1 Cr" to 1.0)) assertEquals((crore * 1_000_000_000).toLong(), first(body), body)
    }

    @Test fun a_shop_number_is_no_tracking_number() {
        fun parcel(sender: String, body: String) = (read(sender, body).detail as Detail.Parcel).let { it.orderId to it.trackingId }
        assertEquals("OD4417782" to null, parcel("VM-FLPKRT-S", "Your order OD4417782 has been shipped and will be delivered by 27 Dec."))
        assertEquals(null to "77120934410", parcel("VM-BLUDRT-S", "Your shipment AWB 77120934410 has been picked up and is in transit."))
        assertEquals(null to "79188751", parcel("BP-SWIFTX-S", "Shipment 79188751 has been picked up and is in transit."))
        assertEquals("OD4417782" to "77120934410", parcel("VM-FLPKRT-S", "Your order OD4417782 has been shipped. Tracking ID 77120934410."))
    }

    @Test fun a_balance_alone_is_no_payment() {
        val d = read("VM-HDFCBK-S", "Avl Bal in A/c XX4821 is Rs 12,400.50 as on 24 Dec. Call 18001234 for help.").detail
        assertEquals(Money(1240050), (d as Detail.Balance).balance); assertEquals("4821", d.accountEnding)
        assertEquals(null, read("VM-HDFCBK-S", "NetBanking was opened from a new phone at 09:01. If this was not you, call us at once. Avl Bal Rs 25,408.").detail)
        for (body in listOf("Please maintain a balance of Rs 10,000 in A/c XX4821.", "Dear customer, keep sufficient balance of Rs 590 in A/c XX4821.", "পর্যাপ্ত ব্যালেন্স না থাকায় ₹350 পেমেন্ট ব্যর্থ হয়েছে।")) assertFalse(read("VM-HDFCBK-S", body).detail is Detail.Balance, body)
    }

    @Test fun endings_are_read() {
        val want = mapOf("P" to SenderSuffix.PROMOTIONAL, "S" to SenderSuffix.SERVICE, "T" to SenderSuffix.TRANSACTIONAL, "G" to SenderSuffix.GOVERNMENT)
        for ((letter, suffix) in want) assertEquals(suffix, read("BZ-ABCDEF-$letter", "Hello").sender.suffix)
        assertEquals(SenderSuffix.NONE, read("BZ-ABCDEF", "Hello").sender.suffix)
    }

    @Test fun a_brand_comes_only_from_the_header() {
        assertNull(read("+919000000001", "HDFC Bank: your account needs KYC").sender.brand)
        assertNull(read("VM-QXZWPL-S", "Welcome to HDFC Bank").sender.brand)
        assertEquals("HDFC Bank", read("VM-HDFCBK-S", "Hello").sender.brand)
    }

    @Test fun people_get_three_different_replies() {
        val chats = listOf("Reach by 1", "Kab aaoge?", "Happy birthday!", "घर कब आओगे?", "तू कुठे आहेस?", "ক্যামন আছো?", "எங்கே இருக்கிறாய்?", "ఎక్కడ ఉన్నావు?", "ನೀನು ಎಲ್ಲಿದ್ದೀಯ?", "നീ എവിടെയാണ്?", "ਤੂੰ ਕਿੱਥੇ ਹੈਂ?", "તું ક્યાં છે?", "👍", "")
        for (text in chats) {
            val replies = read("+919000000002", text, saved = true).quickReplies
            assertEquals(3, replies.size, text)
            assertEquals(3, replies.toSet().size, text)
        }
        assertTrue(read("VM-HDFCBK-S", "Rs 500 debited from A/c XX1234").quickReplies.isEmpty())
    }

    @Test fun reach_by_1_reminds_at_a_quarter_past_twelve() {
        val hint = read("+919000000002", "Reach by 1", saved = true).reminderHint!!
        assertEquals(LocalDateTime.of(2026, 12, 25, 12, 15).atZone(zone).toInstant().toEpochMilli(), hint.at)
    }

    @Test fun the_engine_joins_rules_and_model() {
        val input = SmsInput("QL-XURPIA-S", "The blue one is now with Kiran", now)
        val engine = RuleIntel()
        val rules = engine.analyze(input)
        fun model(kind: MessageKind) = ModelReading(ModelAnswer(kind, 0.9f, true, true), ModelAnswer(ModelMoney.NONE, 0.9f, true, true), ModelAnswer(ModelDirection.NONE, 0.9f, true, true), emptyList(), veto = false, cut = false)
        assertTrue(rules.confidence < 0.6f)
        assertEquals(MessageKind.ORDER, engine.join(input, rules, model(MessageKind.ORDER)).kind)
        assertNotEquals(MessageKind.SCAM, engine.join(input, rules, model(MessageKind.SCAM)).kind)
        assertTrue(rules === engine.join(input, rules, null))
    }

    /** The day of an event is one thing, what it is another. "Appointment" alone does not say it. */
    @Test fun says_what_a_booking_is() {
        val wrong = ArrayList<String>()
        for (line in javaClass.getResourceAsStream("/intel/events.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val (want, sender, body) = line.split('~', limit = 3)
            val got = read(sender, body)
            val type = (got.detail as? Detail.Event)?.type
            if (type?.name != want) wrong += "$type (${got.kind}), not $want | $sender | $body"
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test fun an_italian_account_has_a_direction() = assertEquals(true, (read("NOVABANCA", "Bonifico di EUR 250,00 accreditato sul tuo conto il 24/12/2026.").detail as? Detail.Transaction)?.incoming)

    /** "Tell me the code to stop it": whoever wants a code is not telling the user about a payment. */
    @Test fun a_request_for_a_code_is_never_surely_a_payment() {
        val rows = javaClass.getResourceAsStream("/intel/code_requests.txt")!!.bufferedReader().readLines().filter { '~' in it }.map { it.split('~', limit = 2) }
        val wrong = rows.flatMap { (want, body) ->
            // A header can be false too, so the rule does not depend on the sender.
            (if (want == "ASKS") listOf("+919000000901", "VM-ORCHBK-S") else listOf("VM-ORCHBK-S")).mapNotNull { sender ->
                val got = read(sender, body)
                val sure = got.kind == MessageKind.TRANSACTION && got.confidence >= 0.6f
                if (sure == (want == "PAID")) null else "$want $sender ${got.kind} ${got.confidence} $body"
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n", "\n"))
    }

    /** "Sign in with 771208", "Aadhaar check: 660142": the place in the sentence says that it is a code. A wrong code on the ticket is worse than none. */
    @Test fun a_code_is_found_by_its_place_in_the_sentence() {
        var codes = 0; var exact = 0
        val wrong = ArrayList<String>()
        for (set in listOf("codes_bills_seen", "codes_dev", "codes_dev2", "codes_dev3")) javaClass.getResourceAsStream("/intel/$set.txt")!!.bufferedReader().readLines().filter { '~' in it }.forEach { line ->
            val (kind, sender, checks, body) = line.split('~', limit = 4)
            val got = read(sender, body.replace("\\n", "\n"))
            val shown = (got.detail as? Detail.Otp)?.code
            val want = checks.takeIf { it.startsWith("code=") }?.drop(5)?.takeIf { it != "-" }
            if (kind == "OTP" && want != null) { codes++; if (got.kind == MessageKind.OTP && shown == want) exact++ }
            if (shown != null && shown != want) wrong += "$shown shown | $body"
        }
        assertTrue(exact >= codes * 0.97, "only $exact of $codes codes")
        assertTrue(wrong.size <= 1, wrong.joinToString("\n", "\n"))
    }

    @Test fun the_two_forms_that_apps_read_are_codes() {
        for (body in listOf("<#> 617284 Medify\nk3Jq0s8Zx1P", "Portlx\n@portlx.com #617284", "Hello, 617284.\n\n@portlx.com #617284")) {
            val got = read("VM-PORTLX-S", body)
            assertEquals("617284", (got.detail as? Detail.Otp)?.code, body)
            assertTrue(got.confidence >= 0.9f, body)
        }
    }

    @Test fun a_friend_who_writes_a_number_stays_a_friend() {
        for (body in listOf("type 482913 to open the door, I'm late", "hey enter 4417 at the gate, see you there")) assertEquals(MessageKind.PERSONAL, read("+919000000901", body).kind, body)
    }

    @Test fun every_span_lies_inside_the_message() {
        for (text in awkward()) for (sender in SENDERS) {
            val got = read(sender, text)
            assertTrue(got.confidence in 0f..1f)
            for (span in got.scamSpans) assertTrue(span.first >= 0 && span.last < text.length && !span.isEmpty(), "$span in ${text.length}")
            got.reminderHint?.let { assertTrue(it.spanStart in 0..text.length && it.spanEnd in it.spanStart..text.length) }
            assertFalse(got.why.any { it.code == WhyCode.ENGINE_ERROR }, "The engine failed on: ${text.take(120)}")
        }
    }

    /** Also guards against patterns that take ever longer on long input: 10,000 characters must stay quick. */
    @Test fun long_messages_stay_quick() {
        read("VM-HDFCBK-S", "warm up".repeat(50))
        val slow = awkward().filter { it.length >= 5_000 }.map { text -> text.take(30) to (1..2).minOf { val t = System.nanoTime(); read("VM-HDFCBK-S", text); (System.nanoTime() - t) / 1_000_000 } }.filter { it.second > 400 }
        assertTrue(slow.isEmpty(), "$slow")
    }

    /** The phone limit is 1 ms. A phone is several times slower than this computer, so the limit here is lower. */
    @Test fun a_normal_message_takes_a_fraction_of_a_millisecond() {
        val texts = javaClass.getResourceAsStream("/intel/english_and_world.txt")!!.bufferedReader().readLines().filter { it.count { c -> c == '~' } >= 3 }.map { it.split('~', limit = 4) }
        repeat(8) { for ((_, sender, _, body) in texts) read(sender, body) }
        val best = (1..5).minOf { val t = System.nanoTime(); for ((_, sender, _, body) in texts) read(sender, body); System.nanoTime() - t }
        val micros = best / 1_000 / texts.size
        println("Mean time for one message: $micros µs")
        assertTrue(micros < 400, "$micros µs")
    }

    private fun awkward(): List<String> {
        val random = Random(7)
        val alphabet = "abcXYZ 0123456789.,:/-@#%&*()₹$\n\t\u200B\u0964🎉अआकिংকதிతిಕിਕૅ"
        val pieces = listOf("OTP ", "Rs. ", "₹1,", "A/c XX", "http://a.b/", "due on ", "1234 ", "25-12-26 ", "PNR ", "seats A1, ", "from ", " to ", "Dr ", "code ", "आपका ", "ओटीपी ", "!!", "won lottery ")
        return listOf("", " ", "\n\n", "\u0000", "\uD83C", "\uDF89\uD83C", "🎉".repeat(3_000), "a".repeat(10_000), "1".repeat(10_000), "1,".repeat(5_000), "1 ".repeat(5_000), "A ".repeat(5_000), "a.".repeat(5_000), "X".repeat(10_000),
            ".".repeat(10_000), " ".repeat(10_000), "क".repeat(10_000), "\u200B".repeat(5_000), "a-".repeat(5_000), "@".repeat(5_000), "(".repeat(5_000), "http://".repeat(1_500), "Rs ".repeat(3_000), "OTP ".repeat(2_500), "99999999999999999999 INR", "31-02-2026 00:00", "₹0.0000001", "32:99 PM") +
            pieces.map { it.repeat(10_000 / it.length) } +
            List(400) { buildString { repeat(random.nextInt(1, 160)) { append(alphabet[random.nextInt(alphabet.length)]) } } } +
            List(400) { buildString { repeat(random.nextInt(1, 12)) { append(pieces[random.nextInt(pieces.size)]) } } } +
            List(6) { buildString { while (length < 10_000) append(pieces[random.nextInt(pieces.size)]) } } +
            List(200) { String(CharArray(random.nextInt(1, 80)) { random.nextInt(0, 0x10000).toChar() }) }
    }

    private companion object { val SENDERS = listOf("", "VM-HDFCBK-S", "+919000000003", "AD-OFFERS-P", "🎉", "12345") }
}
