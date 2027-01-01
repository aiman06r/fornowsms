package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Detail.Parcel.Stage
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.RuleIntel
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The same messages give the same reminders, in whatever order they are read. */
class OrderTest : DataTest() {
    private class Text(val sender: String, val body: String, val at: Long)

    private val facts = HashMap<String, Pair<MessageKind, Detail>>()
    private fun day(day: Int, hour: Int = 0, minute: Int = 0, month: Int = 12, year: Int = 2026) =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()

    private fun says(sender: String, body: String, at: Long, detail: Detail): Text {
        facts[body] = when (detail) { is Detail.Trip -> MessageKind.TRAVEL; is Detail.Parcel -> MessageKind.ORDER; is Detail.Bill -> MessageKind.BILL; else -> MessageKind.APPOINTMENT } to detail
        intel.facts = facts::get
        return Text(sender, body, at)
    }
    private fun parcel(stage: Stage, item: String? = null, tracking: String? = null, code: String? = null) = Detail.Parcel(item, null, tracking, stage, null, code, dayOnly = true)
    private fun bill(rupees: Int?, due: Long? = null, ending: String? = null, minimum: Int? = null, paid: Boolean = false, by: String = "Airtel", currency: String = "INR") =
        Detail.Bill(by, rupees?.let { Money(it * 100L, currency) }, minimum?.let { Money(it * 100L) }, due, ending, "bills", paid)
    private fun train(status: String?, departs: Long? = null, number: String? = null, seats: List<String> = emptyList(), from: String? = null, dayOnly: Boolean = false) =
        Detail.Trip(Detail.Trip.Mode.TRAIN, number, null, from, from?.let { "Mumbai" }, departs, null, seats, "4512345678", status, dayOnly)
    private fun paid(body: String, at: Long) = Text("VM-HDFCBK-S", body, at)

    private suspend fun all() = data.reminders.reminders(ReminderFilter.ALL).first()
    private suspend fun body(id: MessageId?) = id?.let { data.messages.message(it).first()?.body }

    /** Everything a person sees of the reminders; ids are left out. */
    private suspend fun shown(): String = all().map { r ->
        listOf(r.title, r.kind, r.at, r.allDay, r.amount, r.minimumDue, r.note, r.done, r.doneAt, r.over, r.waitlist, r.alerts, r.detail, body(r.sourceMessageId), body(r.paidByMessageId), body(r.maybePaidByMessageId)).joinToString(" | ")
    }.sorted().joinToString("\n")

    private fun empty() { close(); context.deleteDatabase(dbName); phone.db.delete("sms", null, null); start() }

    /** Reads [texts] in many orders, and gives the reminders after the oldest-first one. */
    private suspend fun inEveryOrder(texts: List<Text>): List<Reminder> {
        clock.time = maxOf(NOW, texts.maxOf { it.at })
        val old = texts.sortedBy { it.at }
        suspend fun oneByOne(list: List<Text>): String { empty(); for (t in list) data.arrival(Ref(0, phone.sms(t.sender, t.body, t.at))); return shown() }
        val expected = oneByOne(old)
        empty()
        texts.forEach { phone.sms(it.sender, it.body, it.at) }
        data.syncer.sync()
        assertEquals(expected, shown(), "the first read")
        data.rebuildIndex()
        assertEquals(expected, shown(), "a rebuild")
        assertEquals(expected, oneByOne(old.reversed()), "newest first")
        for (seed in 1..6) assertEquals(expected, oneByOne(old.shuffled(Random(seed))), "mixed, $seed")
        assertEquals(expected, oneByOne(old))
        return all()
    }

    private val parcels by lazy {
        listOf(
            says("VM-DLVRY-S", "shoes sent", NOW - 5 * DAY, parcel(Stage.SHIPPED, "Shoes", "A1")),
            says("VM-DLVRY-S", "delivered", NOW - DAY, parcel(Stage.DELIVERED)),
            // Two on the way: the code and the end belong to the one that is still open.
            says("VM-MYNTRA-S", "lamp sent", NOW - 9 * DAY, parcel(Stage.SHIPPED, "Lamp", "B2")),
            says("VM-MYNTRA-S", "shirt sent", NOW - 6 * DAY, parcel(Stage.SHIPPED, "Shirt", "C3")),
            says("VM-MYNTRA-S", "one of them came", NOW - 5 * DAY, parcel(Stage.DELIVERED)),
            says("VM-MYNTRA-S", "lamp came", NOW - 4 * DAY, parcel(Stage.DELIVERED, tracking = "B2")),
            says("VM-MYNTRA-S", "code", NOW - 2 * DAY, parcel(Stage.OUT_FOR_DELIVERY, code = "4821")),
            // An end without a parcel.
            says("VM-SHOPX-S", "something came", NOW - 3 * DAY, parcel(Stage.DELIVERED)),
        )
    }

    @Test fun aDeliveredThatIsReadBeforeItsParcelIsNotLost() = test {
        val list = inEveryOrder(parcels)
        assertEquals(mapOf("Shoes" to true, "Lamp" to true, "Shirt" to false), list.associate { it.title to it.done })
        assertEquals("4821", (list.first { it.title == "Shirt" }.detail as Detail.Parcel).deliveryCode)
        assertEquals(NOW - DAY, list.first { it.title == "Shoes" }.doneAt)
    }

    private fun order(stage: Stage, order: String? = null, tracking: String? = null) = Detail.Parcel(null, null, tracking, stage, null, null, dayOnly = true, orderId = order, amount = order?.let { Money(49900) })

    /** The order number comes first, the courier's number later. One message has both, so it is one parcel; another order is another one. */
    @Test fun theNumberOfTheOrderAndOfTheCourierAreOneParcel() = test {
        val list = inEveryOrder(listOf(
            says("VM-SHOPX-S", "order 1", NOW - 6 * DAY, order(Stage.ORDERED, "OD1")),
            says("VM-SHOPX-S", "order 2", NOW - 5 * DAY, order(Stage.ORDERED, "OD2")),
            says("VM-SHOPX-S", "order 1 sent", NOW - 4 * DAY, order(Stage.SHIPPED, "OD1", "T1")),
            says("VM-SHOPX-S", "T1 came", NOW - DAY, order(Stage.DELIVERED, tracking = "T1")),
        ))
        assertEquals(mapOf<String?, Triple<String?, Money?, Boolean>>("OD1" to Triple("T1", Money(49900), true), "OD2" to Triple(null, Money(49900), false)), list.associate { r -> (r.detail as Detail.Parcel).let { it.orderId to Triple(it.trackingId, it.amount, r.done) } })
    }

    /** The courier's number, then the order number, and only then a message with both. */
    @Test fun aLaterMessageWithBothNumbersMakesThemOneParcel() = test {
        val apart = listOf(
            says("VM-SHOPX-S", "T1 sent", NOW - 6 * DAY, order(Stage.SHIPPED, tracking = "T1")),
            says("VM-SHOPX-S", "order 1 packed", NOW - 5 * DAY, order(Stage.ORDERED, "OD1")),
        )
        val both = says("VM-SHOPX-S", "order 1 is T1", NOW - 4 * DAY, order(Stage.SHIPPED, "OD1", "T1"))
        assertEquals(2, inEveryOrder(apart).size)
        val one = inEveryOrder(apart + both).single().detail as Detail.Parcel
        assertEquals("OD1" to "T1", one.orderId to one.trackingId)
        // What the user did with one of the two stays, whichever it was.
        for (mine in listOf("T1", "OD1")) for (what in listOf("done", "name", "gone")) {
            empty()
            for (t in apart) data.arrival(Ref(0, phone.sms(t.sender, t.body, t.at)))
            val old = all().single { r -> (r.detail as Detail.Parcel).let { it.trackingId ?: it.orderId } == mine }
            when (what) { "done" -> data.reminders.setDone(old.id, true); "name" -> data.reminders.save(old.copy(title = "Gift")); else -> data.reminders.delete(old.id) }
            data.arrival(Ref(0, phone.sms(both.sender, both.body, both.at)))
            if (what == "gone") { assertEquals(emptyList(), all(), mine); continue }
            val now = all().single()
            assertEquals(listOf(old.id, what == "done", if (what == "name") "Gift" else old.title), listOf(now.id, now.done, now.title), "$mine $what")
        }
    }

    /** One order in two boxes stays two parcels. */
    @Test fun twoCourierNumbersOfOneOrderAreTwoParcels() = test {
        val list = inEveryOrder(listOf(
            says("VM-SHOPX-S", "box 1", NOW - 6 * DAY, order(Stage.SHIPPED, "OD1", "T1")),
            says("VM-SHOPX-S", "box 2", NOW - 5 * DAY, order(Stage.SHIPPED, "OD1", "T2")),
        ))
        assertEquals(setOf<String?>("T1", "T2"), list.map { (it.detail as Detail.Parcel).trackingId }.toSet())
    }

    /** A detail is stored and read again as it was; a row from before the new fields still opens. */
    @Test fun ordersAndBalancesAreStored() {
        for (d in listOf(order(Stage.SHIPPED, "OD1", "T1"), Detail.Balance(Money(511050), "4821", NOW), Detail.Balance(Money(100, "USD"), null))) assertEquals(d, detailOf(detailText(d)))
        assertEquals(order(Stage.SHIPPED, tracking = "T1"), detailOf("{\"type\":\"parcel\",\"tracking\":\"T1\",\"stage\":\"SHIPPED\",\"day\":true}"))
    }

    /**
     * Shops that use a number or a name twice, have many parcels on the way, and often do not say which one came. [seed]
     * makes the store; the times go over the whole 120 days.
     */
    private fun shops(seed: Int): List<Text> {
        val random = Random(seed)
        return (0 until 3).flatMap { shop ->
            (0 until 40).map { i ->
                val tracking = "T${random.nextInt(7)}".takeIf { random.nextInt(3) > 0 }
                val order = "OD${random.nextInt(5)}".takeIf { random.nextInt(4) == 0 }
                val item = listOf("Shoes", "Lamp", "Shirt")[random.nextInt(3)].takeIf { random.nextInt(4) == 0 }
                val stage = Stage.entries[random.nextInt(Stage.entries.size)]
                val at = NOW - random.nextLong(118 * DAY / MIN) * MIN
                says("VM-SHOP${"ABC"[shop]}-S", "$seed $shop $i", at, Detail.Parcel(item, null, tracking, stage, (at + 3 * DAY).takeIf { random.nextBoolean() }, "4821".takeIf { random.nextInt(9) == 0 }, dayOnly = true, orderId = order))
            }
        }
    }

    /** Everything about the parcels, with the ids. */
    private suspend fun exact() = all().map { r -> listOf(r.id.value, r.title, r.at, r.allDay, r.done, r.doneAt, r.over, r.snoozedUntil, r.edited, r.doneByHand, r.detail, body(r.sourceMessageId)).joinToString(" | ") }.sorted().joinToString("\n")
    private fun put(list: List<Text>) = list.mapTo(ArrayList()) { phone.sms(it.sender, it.body, it.at) }

    /** The same messages are the same parcels, with the same ids: read at once, one by one, in parts, and after some left the phone and came back. */
    @Test fun parcelsDoNotDependOnTheOrderOfReading() = test(seconds = 300) {
        for (seed in 1..3) {
            val texts = shops(seed)
            empty()
            val ids = put(texts)
            data.syncer.sync()
            val expected = exact()
            assertTrue(all().size > 20 && all().any { it.done })
            data.rebuildIndex()
            assertEquals(expected, exact(), "$seed: a rebuild")
            for (round in 1..2) {
                val gone = texts.indices.shuffled(Random(seed * 10 + round)).take(texts.size / round / 2)
                gone.forEach { phone.remove(ids[it]) }
                data.syncer.sync()
                // They come back in two parts, as a restore writes them.
                for (part in gone.chunked(gone.size / 2 + 1)) { put(part.map { texts[it] }).forEachIndexed { i, id -> ids[part[i]] = id }; data.syncer.sync() }
                assertEquals(expected, exact(), "$seed: away and back, $round")
            }
            for (round in 1..2) {
                empty()
                for (t in texts.shuffled(Random(seed * 100 + round))) data.arrival(Ref(0, phone.sms(t.sender, t.body, t.at)))
                assertEquals(expected, exact(), "$seed: one by one, $round")
            }
        }
    }

    /** What the user did stays with its parcel, whatever is read after it and in whatever order. */
    @Test fun whatTheUserDidWithAParcelStaysInEveryOrder() = test(seconds = 300) {
        for (seed in 1..3) {
            val texts = shops(seed)
            val (first, later) = texts.shuffled(Random(seed)).chunked(texts.size / 2)
            var expected: String? = null
            for (round in 1..4) {
                empty()
                val ids = put(first)
                data.syncer.sync()
                val (done, open, time, gone, later1) = all().sortedBy { it.id.value }.let { list -> listOf(list.first { !it.done || it.over }, list.first { it.done && !it.over }, list[5], list[9], list[12]) }
                val chosen = NOW + 40 * DAY + 7 * MIN
                data.reminders.setDone(done.id, true)
                data.reminders.setDone(open.id, false)
                data.reminders.save(data.reminders.reminder(time.id).first()!!.copy(at = chosen, allDay = false, title = "Mine"))
                data.reminders.snooze(later1.id, NOW + DAY)
                data.reminders.delete(gone.id)
                val goneBody = body(gone.sourceMessageId)
                fun check(text: String, list: List<Reminder>) {
                    val now = list.associateBy { it.id }
                    assertEquals(listOf(true, false), listOf(now.getValue(done.id).done, now.getValue(open.id).let { it.done && !it.over }), text)
                    assertEquals(chosen to "Mine", now.getValue(time.id).let { it.at to it.title }, text)
                    assertEquals(NOW + DAY, now.getValue(later1.id).snoozedUntil, text)
                    assertNull(now[gone.id], text)
                }
                check("$seed at once", all())
                when (round) {
                    1 -> { put(later); data.syncer.sync() }
                    2 -> { ids.shuffled(Random(seed)).take(20).forEach { phone.remove(it) }; data.syncer.sync(); put(later); data.syncer.sync(); put(first); data.syncer.sync() }
                    else -> for (t in later.shuffled(Random(seed * 100 + round))) data.arrival(Ref(0, phone.sms(t.sender, t.body, t.at)))
                }
                check("$seed, round $round", all())
                assertTrue(data.reminders.forMessage(all().first().sourceMessageId!!).first() != null && goneBody != null)
                if (expected == null) expected = exact() else assertEquals(expected, exact(), "$seed, round $round")
                data.rebuildIndex()
                assertEquals(expected, exact(), "$seed, round $round: a rebuild")
            }
        }
    }

    /** The backup is read before the messages: the parcel that the user changed must not be written over by its own first message. */
    @Test fun aParcelFromABackupIsNotReplaced() = test {
        val texts = listOf(says("VM-DLVRY-S", "T1 sent", NOW - 5 * DAY, parcel(Stage.SHIPPED, tracking = "T1")), says("VM-DLVRY-S", "T1 today", NOW - DAY, parcel(Stage.OUT_FOR_DELIVERY, tracking = "T1")))
        put(texts); data.syncer.sync()
        data.reminders.save(all().single().copy(title = "Mine"))
        val kept = data.reminders.ofUser().single().first
        empty()
        data.reminders.keep(kept, null, null)
        for (t in texts) { data.arrival(Ref(0, phone.sms(t.sender, t.body, t.at))); assertEquals(listOf(1, 1), all().partition { it.title == "Mine" }.toList().map { it.size }) }
        assertEquals(2, all().size)
        assertEquals(kept.id, all().single { it.title == "Mine" }.id)
    }

    private val bills by lazy {
        listOf(
            // One bill, with and without its date.
            says("VM-AIRTEL-S", "airtel 799", NOW - 12 * DAY, bill(799)),
            says("VM-AIRTEL-S", "airtel 799 by 28", NOW - 9 * DAY, bill(799, day(28, 9))),
            says("VM-AIRTEL-S", "airtel 799 again", NOW - DAY, bill(799)),
            // Two accounts, the same amount.
            says("VM-WATER-S", "water 1111", NOW - 9 * DAY, bill(500, day(27, 9), "1111", by = "Water")),
            says("VM-WATER-S", "water 2222", NOW - 8 * DAY, bill(500, day(29, 9), "2222", by = "Water")),
            says("VM-WATER-S", "water 2222 again", NOW - 2 * DAY, bill(500, ending = "2222", by = "Water")),
            says("VM-WATER-S", "water which", NOW - 2 * DAY + MIN, bill(500, by = "Water")),
        )
    }

    @Test fun aBillWithAndWithoutItsDateIsOneBill() = test {
        val list = inEveryOrder(bills)
        assertEquals(listOf(Triple("Water", day(27, 9), "1111"), Triple("Airtel", day(28, 9), null), Triple("Water", day(29, 9), "2222")), list.sortedBy { it.at }.map { Triple(it.title, it.at, it.note) })
        assertEquals("airtel 799 again", body(list.first { it.title == "Airtel" }.sourceMessageId))
    }

    @Test fun anotherAmountOrAnotherMonthStaysItsOwnBill() = test {
        val list = inEveryOrder(
            listOf(
                says("VM-AIRTEL-S", "799 by 28", NOW - 9 * DAY, bill(799, day(28, 9))),
                says("VM-AIRTEL-S", "broadband 1178", NOW - 8 * DAY, bill(1178)),
                says("VM-WATER-S", "water in October", NOW - 70 * DAY, bill(500, by = "Water")),
                says("VM-WATER-S", "water by 28", NOW - 2 * DAY, bill(500, day(28, 9), by = "Water")),
            ),
        )
        assertEquals(4, list.size)
    }

    /** The payment lies between the two: it was for the bill of the month before, and the new one must not count as paid. */
    @Test fun aPaymentForTheLastBillDoesNotPayTheNextOne() = test {
        val list = inEveryOrder(
            listOf(
                says("VM-AIRTEL-S", "november", NOW - 25 * DAY, bill(799)),
                paid("Rs.799 debited XX1234 to Airtel", NOW - 20 * DAY),
                says("VM-AIRTEL-S", "december by 28", NOW - 10 * DAY, bill(799, day(28, 9))),
            ),
        )
        assertEquals(listOf(null to true, day(28, 9) to false), list.sortedBy { it.at ?: 0 }.map { it.at to it.done })
    }

    private val payments by lazy {
        listOf(
            // The minimum of a card is a part of its bill, which stays open.
            says("VM-ICICIB-S", "card statement", NOW - 10 * DAY, bill(20_000, day(30, 9), "7777", minimum = 1_000, by = "ICICI")),
            paid("Rs.1,000 debited XX1234 to ICICI", NOW - 3 * DAY),
            // The biller itself says that it is paid, and still sends a reminder later.
            says("VM-AIRTEL-S", "799 by 28", NOW - 9 * DAY, bill(799, day(28, 9))),
            says("VM-AIRTEL-S", "thank you", NOW - 4 * DAY, bill(799, paid = true)),
            says("VM-AIRTEL-S", "799 by 28, if not paid", NOW - 2 * DAY, bill(799, day(28, 9))),
            // Two months of one biller, two payments.
            says("VM-WATER-S", "water november", NOW - 40 * DAY, bill(500, day(28, 9, month = 11), by = "Water")),
            paid("Rs.500 debited XX1234 to Water", NOW - 30 * DAY),
            says("VM-WATER-S", "water december", NOW - 10 * DAY, bill(500, day(28, 9), by = "Water")),
            paid("Rs.500 debited XX5555 to Water", NOW - DAY),
            // The same amount to somebody else is only a question.
            says("VM-GASCO-S", "gas", NOW - 6 * DAY, bill(640, day(29, 9), by = "Gas")),
            paid("Rs.640 debited XX1234 to Ravi", NOW - 5 * DAY),
        )
    }

    @Test fun aPaymentThatIsReadBeforeItsBillPaysIt() = test {
        val list = inEveryOrder(payments)
        assertEquals(listOf("Water", "Airtel", "Water", "Gas", "ICICI"), list.sortedBy { it.at }.map { it.title })
        assertEquals(
            listOf("Rs.500 debited XX1234 to Water", "thank you", "Rs.500 debited XX5555 to Water", null, null),
            list.sortedBy { it.at }.map { body(it.paidByMessageId) },
        )
        assertEquals("Rs.1,000 debited XX1234 to ICICI", body(list.first { it.title == "ICICI" }.maybePaidByMessageId))
        assertEquals("Rs.640 debited XX1234 to Ravi", body(list.first { it.title == "Gas" }.maybePaidByMessageId))
    }

    /** Two bills of one biller with the same sum. One payment fits both, so the app asks, first about the older one. */
    @Test fun aPaymentThatFitsTwoBillsIsAQuestion() = test {
        val texts = listOf(
            says("VM-AIRTEL-S", "599 by 10", NOW - 30 * DAY, bill(599, day(10, 9))),
            says("VM-AIRTEL-S", "599 by 28", NOW - 10 * DAY, bill(599, day(28, 9))),
            paid("Rs.599 debited XX1234 to Airtel", NOW - 8 * DAY),
        )
        suspend fun check(list: List<Reminder>, vararg asked: String?) {
            assertEquals(listOf(false, false), list.map { it.done })
            assertEquals(asked.toList(), list.sortedBy { it.at }.map { body(it.maybePaidByMessageId) })
        }
        check(inEveryOrder(texts), "Rs.599 debited XX1234 to Airtel", null)
        check(inEveryOrder(texts + paid("Rs.599 debited XX5555 to Airtel", NOW - DAY)), "Rs.599 debited XX1234 to Airtel", "Rs.599 debited XX5555 to Airtel")
        // The older one can no longer be meant: exactly one is left.
        clock.time = NOW + 6 * DAY
        data.arrival(Ref(0, phone.sms("VM-HDFCBK-S", "Rs.599 debited XX7777 to Airtel", clock.time)))
        assertEquals(listOf(false, true), all().sortedBy { it.at }.map { it.done })
    }

    /** The number of the account says which bill it is, whatever the dates say. */
    @Test fun theNumberOfTheAccountDecidesBeforeTheDate() = test {
        val water = listOf(
            says("VM-WATER-S", "water 1111", NOW - 9 * DAY, bill(500, day(27, 9), "1111", by = "Water")),
            says("VM-WATER-S", "water 2222", NOW - 8 * DAY, bill(500, day(29, 9), "2222", by = "Water")),
        )
        suspend fun paid(list: List<Reminder>) = list.associate { it.note to it.done }
        val second = mapOf<String?, Boolean>("1111" to false, "2222" to true)
        assertEquals(second, paid(inEveryOrder(water + paid("Rs.500 debited XX1234 to Water for consumer 90002222", NOW - DAY))))
        assertEquals(second, paid(inEveryOrder(water + says("VM-WATER-S", "thanks 2222", NOW - DAY, bill(500, ending = "2222", paid = true, by = "Water")))))
        val asked = inEveryOrder(water + says("VM-WATER-S", "thanks", NOW - DAY, bill(500, paid = true, by = "Water")))
        assertEquals(mapOf<String?, String?>("1111" to "thanks", "2222" to null), asked.associate { it.note to body(it.maybePaidByMessageId) })
    }

    /** The bank, a wallet and the biller write about one payment. After the user's answer the other bill must not count as paid. */
    @Test fun threeMessagesAboutOnePaymentAreOnePayment() = test {
        val list = inEveryOrder(
            listOf(
                says("VM-AIRTEL-S", "599 by 20", NOW - 30 * DAY, bill(599, day(20, 9))),
                says("VM-AIRTEL-S", "599 by 28", NOW - 10 * DAY, bill(599, day(28, 9))),
                paid("Rs.599 debited XX1234 to Airtel", NOW - 3 * DAY),
                Text("VM-PAYTMB-S", "Rs.599 debited to Airtel", NOW - 3 * DAY + MIN),
                says("VM-AIRTEL-S", "thanks", NOW - 2 * DAY, bill(599, paid = true)),
            ),
        ).sortedBy { it.at }
        assertEquals(listOf("Rs.599 debited XX1234 to Airtel", null), list.map { body(it.maybePaidByMessageId) })
        data.reminders.setDone(list.first().id, true)
        data.rebuildIndex()
        assertEquals(listOf(true, false), all().sortedBy { it.at }.map { it.done })
        assertNull(all().single { !it.done }.maybePaidByMessageId)
    }

    @Test fun aThankYouThatFitsTwoBillsIsAQuestion() = test {
        val list = inEveryOrder(
            listOf(
                says("VM-AIRTEL-S", "599 by 10", NOW - 30 * DAY, bill(599, day(10, 9))),
                says("VM-AIRTEL-S", "599 by 28", NOW - 10 * DAY, bill(599, day(28, 9))),
                says("VM-AIRTEL-S", "thanks", NOW - 8 * DAY, bill(599, paid = true)),
            ),
        )
        assertEquals(listOf("thanks", null), list.sortedBy { it.at }.map { body(it.maybePaidByMessageId) })
        assertTrue(list.none { it.done })
    }

    private val trips by lazy {
        listOf(
            says("VM-IRCTCI-S", "waiting 24", NOW - 6 * DAY, train("Waitlist 24", day(27, 7, 15), "12124", from = "Pune")),
            says("VM-IRCTCI-S", "waiting 3", NOW - 4 * DAY, train("Waitlist 3")),
            says("AD-IRCTCI-S", "another train", NOW - 3 * DAY, train("Confirmed", day(27, 9), "22106", from = "Dadar")),
            says("VM-IRCTCI-S", "seat", NOW - DAY, train("Confirmed", day(27), seats = listOf("C2 41"), dayOnly = true)),
        )
    }

    @Test fun aTicketIsTheSameInEveryOrder() = test {
        val trip = inEveryOrder(trips).single()
        assertEquals(train("Confirmed", day(27, 9), "22106", listOf("C2 41"), "Dadar"), trip.detail)
        assertEquals(listOf(24, 3), trip.waitlist)
    }

    private val events by lazy {
        listOf(
            says("VM-CLINIC-S", "doctor on 28", NOW - 3 * DAY, Detail.Event("Dr Rao", "Clinic", day(28, 9), emptyList(), null, dayOnly = true)),
            says("VM-CLINIC-S", "doctor on 28 at 17", NOW - 2 * DAY, Detail.Event("Dr Rao", null, day(28, 17), emptyList(), null)),
            says("VM-CLINIC-S", "doctor, do not forget", NOW - DAY, Detail.Event("Dr Rao", null, day(28, 9), emptyList(), null, dayOnly = true)),
            says("VM-SALON-S", "salon on 30", NOW - DAY, Detail.Event("Salon visit", null, day(30, 9), emptyList(), null, dayOnly = true)),
            says("VM-SALON-S", "salon, some day", NOW - DAY + MIN, Detail.Event("Salon visit", null, null, emptyList(), null, dayOnly = true)),
        )
    }

    @Test fun anEventWithoutATimeIsAWholeDay() = test {
        val list = inEveryOrder(events).sortedBy { it.at }
        assertEquals(listOf(Triple("Dr Rao", day(28, 17), false), Triple("Salon visit", day(30, 9), true)), list.map { Triple(it.title, it.at, it.allDay) })
        assertTrue(data.reminders.alertsBetween(day(30), day(31)).isNotEmpty())
    }

    /** "Confirmed at 5:30 PM" names no day: the day that another message of the same booking names counts, whichever came first. */
    @Test fun aNamedDayWinsOverAGuessedOne() = test {
        fun visit(text: String, at: Long, time: Long, guessed: Boolean) =
            says("VM-CLINIC-S", text, at, Detail.Event("Dr Rao", null, time, emptyList(), "B77", dayOnly = !guessed, dayGuessed = guessed))
        val visits = listOf(visit("B77 at 18", NOW - 3 * DAY, day(23, 18), true), visit("B77 on 28", NOW - 2 * DAY, day(28, 9), false), visit("B77 at 17:30", NOW - DAY, day(25, 17, 30), true))
        val reminder = inEveryOrder(visits).single()
        assertEquals(day(28, 17, 30) to false, reminder.at to reminder.allDay)
        assertEquals(false, (reminder.detail as Detail.Event).dayGuessed)
    }

    /** Everything at once. */
    @Test fun allKindsTogether() = test(seconds = 120) { assertEquals(3 + 5 + 1 + 2, inEveryOrder(parcels + payments + trips + events).size) }

    /** The real engine, not the one with fixed sentences. */
    @Test fun theRealEngineGivesAWholeDayOnlyForASureDate() = test {
        close(); start(RuleIntel())
        suspend fun read(text: String): Reminder? {
            val m = data.arrival(Ref(0, phone.sms("AD-APOLLO-S", text, NOW)))!!.message
            return data.reminders.forMessage(m.id).first()
        }
        val whole = read("Your appointment with Dr Rao is confirmed for 28 Dec 2026. Apollo Clinic")!!
        assertEquals(ReminderKind.DOCTOR to true, whole.kind to whole.allDay)
        assertEquals(LocalDate.of(2026, 12, 28), java.time.Instant.ofEpochMilli(whole.at!!).atZone(ZoneId.of(clock.zone)).toLocalDate())
        assertNull(read("Your appointment with Dr Mehta is confirmed. Apollo Clinic"))
    }

    // ---- A bill of a card, paid in parts

    private fun card(rupees: Int = 10_000, minimum: Int = 500, ending: String = "7777", name: String = "card statement") =
        says("VM-ICICIB-S", name, NOW - 10 * DAY, bill(rupees, day(30, 9), ending, minimum = minimum, by = "ICICI"))

    /** 9,500 are still to pay, so the bill stays open with its whole amount and the page asks. The rest closes it. */
    @Test fun theMinimumOfACardDoesNotPayTheWholeBill() = test(seconds = 120) {
        val minimum = paid("Rs.500 debited XX1234 to ICICI", NOW - 5 * DAY)
        val open = inEveryOrder(listOf(card(), minimum)).single()
        assertEquals(listOf(false, Money(1_000_000), Money(50_000), null), listOf(open.done, open.amount, open.minimumDue, open.paidByMessageId))
        assertEquals(minimum.body, body(open.maybePaidByMessageId))
        val more = inEveryOrder(listOf(card(), minimum, paid("Rs.3,000 debited XX1234 to ICICI", NOW - 4 * DAY))).single()
        assertEquals(false to "Rs.3,000 debited XX1234 to ICICI", more.done to body(more.maybePaidByMessageId))
        val whole = inEveryOrder(listOf(card(), minimum, paid("Rs.3,000 debited XX1234 to ICICI", NOW - 4 * DAY), paid("Rs.6,500 debited XX1234 to ICICI", NOW - 3 * DAY))).single()
        assertEquals(true to "Rs.6,500 debited XX1234 to ICICI", whole.done to body(whole.paidByMessageId))
    }

    /** The bank and the card company write about one payment: it counts once. */
    @Test fun theMinimumThatTheCardCompanyConfirmsIsOnlyAPart() = test(seconds = 120) {
        val thanks = says("VM-ICICIB-S", "thanks for 5,000", NOW - 5 * DAY + MIN, bill(5_000, ending = "7777", paid = true, by = "ICICI"))
        val one = inEveryOrder(listOf(card(), thanks)).single()
        assertEquals(false to "thanks for 5,000", one.done to body(one.maybePaidByMessageId))
        assertEquals(false, inEveryOrder(listOf(card(), paid("Rs.5,000 debited XX1234 to ICICI", NOW - 5 * DAY), thanks)).single().done)
    }

    /** A bank can write twice about one payment. Two payments of the same sum have two references. */
    @Test fun onePaymentThatTheBankTellsTwiceIsOnePartOfABill() = test(seconds = 120) {
        fun bank(body: String, at: Long, reference: String): Text {
            facts[body] = MessageKind.TRANSACTION to Detail.Transaction(Money(500_000), false, "ICICI", "6943", "UPI", null, null, "other", reference)
            return paid(body, at)
        }
        val first = bank("5,000 went out", NOW - 5 * DAY, "416311002629")
        val again = bank("5,000 went out, again", NOW - 5 * DAY + MIN, "416311002629")
        val part = inEveryOrder(listOf(card(), first, again)).single()
        assertEquals(false to first.body, part.done to body(part.maybePaidByMessageId))
        val whole = inEveryOrder(listOf(card(), first, again, bank("5,000 more", NOW - 4 * DAY, "416311002777"))).single()
        assertEquals(true to "5,000 more", whole.done to body(whole.paidByMessageId))
        // Also when the user has already said that it paid another bill.
        val two = listOf(card(5_000, 500), card(5_000, 500, "8888", "second card"))
        empty()
        (two + first).forEach { data.arrival(Ref(0, phone.sms(it.sender, it.body, it.at))) }
        val asked = all().single { it.maybePaidByMessageId != null }
        data.reminders.setDone(asked.id, true)
        data.arrival(Ref(0, phone.sms(again.sender, again.body, again.at)))
        val other = all().single { it.id != asked.id }
        assertEquals(false to null, other.done to other.maybePaidByMessageId)
    }

    /** 100 dollars are not 100 rupees. */
    @Test fun aPaymentInAnotherCurrencyPaysNoBill() = test {
        val list = inEveryOrder(listOf(
            says("VM-WATER-S", "water 1111", NOW - 9 * DAY, bill(100, day(28, 9), "1111", by = "Water")),
            says("VM-WATER-S", "thanks for 100 dollars", NOW - DAY, bill(100, ending = "1111", paid = true, by = "Water", currency = "USD")),
        ))
        assertEquals(false to null, list.single().let { it.done to it.maybePaidByMessageId })
    }

    // ---- One booking, several journeys

    private fun flight(number: String?, from: String?, to: String?, departs: Long?, status: String? = "Confirmed", seats: List<String> = emptyList(), dayOnly: Boolean = false) =
        Detail.Trip(Detail.Trip.Mode.FLIGHT, number, null, from, to, departs, null, seats, "QX7T2A", status, dayOnly)
    private fun air(name: String, at: Long, detail: Detail) = says("VM-SKYAIR-S", name, at, detail)
    private fun List<Reminder>.legs() = sortedBy { it.at }.map { it.title to it.at }
    private val out by lazy { air("there", NOW - 9 * DAY, flight("6E 101", "Pune", "Delhi", day(28, 7))) }
    private val back by lazy { air("back", NOW - 8 * DAY, flight("6E 202", "Delhi", "Pune", day(30, 19))) }

    @Test fun theWayBackDoesNotReplaceTheWayThere() = test(seconds = 120) {
        assertEquals(listOf("Pune → Delhi" to day(28, 7), "Delhi → Pune" to day(30, 19)), inEveryOrder(listOf(out, back)).legs())
        val list = inEveryOrder(listOf(out, back, air("seat back", NOW - DAY, flight("6E-202", null, null, null, seats = listOf("12A"))), air("seat there", NOW - DAY + MIN, flight(null, null, null, day(28), seats = listOf("3C"), dayOnly = true))))
        assertEquals(listOf("6E 101, 3C", "6E-202, 12A"), list.sortedBy { it.at }.map { it.note })
        assertEquals(listOf("Pune → Delhi" to day(28, 7), "Delhi → Pune" to day(30, 19)), list.legs())
    }

    @Test fun connectingFlightsOfOneDayAreTwoJourneys() = test {
        val on = air("on", NOW - 8 * DAY, flight("6E 303", "Delhi", "Leh", day(28, 12)))
        assertEquals(listOf("Pune → Delhi" to day(28, 7), "Delhi → Leh" to day(28, 12)), inEveryOrder(listOf(out, on)).legs())
    }

    /** Another time, day or number for the same way is a change of that journey, and no new one. */
    @Test fun aJourneyThatIsMovedStaysOneJourney() = test(seconds = 120) {
        val later = air("later", NOW - 3 * DAY, flight("6E 101", null, null, day(29, 9), "Rescheduled"))
        assertEquals(listOf("Pune → Delhi" to day(29, 9), "Delhi → Pune" to day(30, 19)), inEveryOrder(listOf(out, back, later)).legs())
        val other = air("another flight", NOW - 2 * DAY, flight("6E 909", "Pune", "Delhi", day(29, 11), "Rescheduled"))
        assertEquals(listOf("Pune → Delhi" to day(29, 11), "Delhi → Pune" to day(30, 19)), inEveryOrder(listOf(out, back, later, other)).legs())
    }

    /** With the number it is one journey, without anything it is the whole booking. A seat without a journey says nothing. */
    @Test fun aCancellationFindsItsJourney() = test(seconds = 120) {
        suspend fun states(vararg more: Text) = inEveryOrder(listOf(out, back) + more).sortedBy { it.at }.map { (it.detail as Detail.Trip).status }
        assertEquals(listOf<String?>("Confirmed", "Cancelled"), states(air("back is off", NOW - 2 * DAY, flight("6E 202", null, null, null, "Cancelled"))))
        assertEquals(listOf<String?>("Cancelled", "Cancelled"), states(air("all is off", NOW - 2 * DAY, flight(null, null, null, null, "Cancelled"))))
        val seat = inEveryOrder(listOf(out, back, air("seat 9F", NOW - 2 * DAY, flight(null, null, null, null, seats = listOf("9F")))))
        assertEquals(listOf("6E 101", "6E 202"), seat.sortedBy { it.at }.map { it.note })
    }

    @Test fun restoringTheReturnFlightWhenTheOutwardFlightHasItsOldId() = test {
        suspend fun insert(text: Text) = Ref(0, phone.sms(text.sender, text.body, text.at)).also { data.arrival(it) }
        val source = insert(back)
        val only = all().single()
        data.reminders.save(only.copy(title = "Home"))
        data.ignored.ignore(only.id)
        val saved = data.userData.reminders().single()
        val mark = data.userData.marks(listOf(source)).getValue(source)
        for (marksFirst in listOf(true, false)) {
            empty()
            insert(out)
            val here = insert(back)
            assertEquals(only.id, all().single { it.at == day(28, 7) }.id)
            val restored = saved.copy(source = here, reminder = saved.reminder.copy(detail = null, byApp = false))
            if (marksFirst) data.userData.keepMarks(mapOf(here to mark))
            data.userData.keepReminders(listOf(restored))
            if (!marksFirst) data.userData.keepMarks(mapOf(here to mark))
            data.userData.keepReminders(listOf(restored))
            assertEquals(listOf("Pune → Delhi" to day(28, 7)), all().legs())
            data.ignored.bringBack(data.messageId(here))
            assertEquals(listOf("Pune → Delhi" to day(28, 7), "Home" to day(30, 19)), all().legs())
        }
    }

    /** The message of the journey was not in the file, or could not be stored: nothing says which journey of the booking it was. */
    @Test fun anIgnoredJourneyWithoutItsMessageHidesNoOtherJourney() = test(seconds = 120) {
        suspend fun insert(text: Text) = Ref(0, phone.sms(text.sender, text.body, text.at)).also { data.arrival(it) }
        insert(back)
        data.reminders.save(all().single().copy(title = "Home"))
        data.ignored.ignore(all().single().id)
        val saved = data.userData.reminders().single().let { it.copy(source = null, reminder = it.reminder.copy(detail = null, byApp = false)) }
        for (messageFirst in listOf(true, false)) {
            empty()
            if (messageFirst) insert(out)
            repeat(2) { data.userData.keepReminders(listOf(saved)) }
            if (!messageFirst) insert(out)
            assertEquals(listOf("Pune → Delhi" to day(28, 7)), all().legs(), "message first = $messageFirst")
            data.rebuildIndex()
            assertEquals(listOf("Pune → Delhi" to day(28, 7)), all().legs(), "message first = $messageFirst")
            data.ignored.bringBack(data.ignored.ignored.first().single())
            data.rebuildIndex()
            assertEquals(listOf("Pune → Delhi" to day(28, 7), "Home" to day(30, 19)), all().legs(), "message first = $messageFirst")
        }
    }

    @Test fun ignoringASharedCancellationOnlyMarksItsMessage() = test {
        val off = air("all cancelled", NOW - 2 * DAY, flight(null, null, null, null, "Cancelled"))
        val ids = listOf(out, back, off).associateWith { data.arrival(Ref(0, phone.sms(it.sender, it.body, it.at)))!!.message.id }
        val before = all().legs()
        assertEquals(2, before.size)
        repeat(2) { data.ignored.ignore(ids.getValue(off)) }
        assertEquals(before, all().legs())
        assertEquals(ids.getValue(off), data.ignored.ignored.first().single().message?.id)
        for (text in ids.keys) assertEquals(text == off, data.ignored.isIgnored(ids.getValue(text)).first())
        data.undo.undo(data.undo.pending.value!!.id)
        assertTrue(data.ignored.ignored.first().isEmpty())
        assertEquals(before, all().legs())
    }

    /** What the user did with one journey does not touch the other. */
    @Test fun ignoringOneJourneyDoesNotFollowASharedCancellation() = test(seconds = 120) {
        val off = air("whole booking cancelled", NOW - 2 * DAY, flight(null, null, null, null, "Cancelled"))
        val texts = listOf(out, back, off)
        for (first in texts) for (second in texts - first) {
            empty()
            val order = listOf(first, second) + (texts - first - second)
            val ids = order.associateWith { data.arrival(Ref(0, phone.sms(it.sender, it.body, it.at)))!!.message.id }
            val before = all().legs()
            data.ignored.ignore(all().single { it.at == day(28, 7) }.id)
            assertEquals(listOf("Delhi → Pune" to day(30, 19)), all().legs(), order.map { it.body }.toString())
            assertEquals("Cancelled", (all().single().detail as Detail.Trip).status)
            assertEquals(false, data.ignored.isIgnored(ids.getValue(off)).first())
            assertEquals(ids.getValue(out), data.ignored.ignored.first().single().message?.id)
            data.rebuildIndex()
            assertEquals(listOf("Delhi → Pune" to day(30, 19)), all().legs())
            data.ignored.ignore(all().single().id)
            val ignored = data.ignored.ignored.first()
            assertEquals(2, ignored.size)
            data.ignored.bringBack(ignored.single { it.message?.id == ids.getValue(out) })
            assertEquals(listOf("Pune → Delhi" to day(28, 7)), all().legs())
            data.ignored.bringBack(ids.getValue(back))
            assertEquals(before, all().legs())
        }
    }

    @Test fun aRemovedJourneyDoesNotHideTheWayBack() = test {
        data.arrival(Ref(0, phone.sms(out.sender, out.body, out.at)))
        data.reminders.delete(all().single().id)
        data.arrival(Ref(0, phone.sms(back.sender, back.body, back.at)))
        assertEquals(listOf("Delhi → Pune" to day(30, 19)), all().legs())
        data.rebuildIndex()
        assertEquals(listOf("Delhi → Pune" to day(30, 19)), all().legs())
    }

    // ---- Booked long ago

    @Test fun aJourneyBookedLongAgoIsThere() = test(seconds = 120) {
        val booked = air("booked long ago", NOW - 150 * DAY, flight("6E 101", "Pune", "Delhi", day(20, 7, month = 1, year = 2027)))
        val show = says("VM-SHOWS-S", "show long ago", NOW - 150 * DAY, Detail.Event("Winter concert", "Arena", day(22, 19, month = 1, year = 2027), emptyList(), "S9"))
        val past = says("VM-SHOWS-S", "an old show", NOW - 150 * DAY, Detail.Event("Rain concert", "Arena", NOW - 140 * DAY, emptyList(), "S8"))
        val bill = says("VM-WATER-S", "an old bill", NOW - 150 * DAY, bill(500, day(28, 9), by = "Water"))
        assertEquals(listOf("Pune → Delhi", "Winter concert"), inEveryOrder(listOf(booked, show, past, bill)).sortedBy { it.at }.map { it.title })
        // It was cancelled long ago too: it must not stand there as if it goes.
        val off = air("cancelled long ago", NOW - 130 * DAY, flight(null, null, null, null, "Cancelled"))
        assertEquals("Cancelled", (inEveryOrder(listOf(booked, off)).single().detail as Detail.Trip).status)
        val moved = air("moved long ago", NOW - 130 * DAY, flight("6E 101", null, null, NOW - 125 * DAY, "Rescheduled"))
        assertEquals(emptyList(), inEveryOrder(listOf(booked, moved)))
    }

    // ---- The courier says that the order of the shop came

    private fun sent(courier: String?, tracking: String) = Detail.Parcel("Shoes", courier, tracking, Stage.SHIPPED, null, null, dayOnly = true)

    @Test fun theCourierEndsTheOrderOfTheShop() = test(seconds = 120) {
        val shop = says("VM-MYNTRA-S", "shoes sent", NOW - 5 * DAY, sent(null, "FM9000011122"))
        val lamp = says("VM-MYNTRA-S", "lamp sent", NOW - 5 * DAY + MIN, parcel(Stage.SHIPPED, "Lamp", "FM9000033344"))
        val came = says("VM-DLVRY-S", "FM9000011122 came", NOW - DAY, Detail.Parcel("shipment", null, "FM9000011122", Stage.DELIVERED, null, null, dayOnly = true))
        val list = inEveryOrder(listOf(shop, lamp, came))
        assertEquals(mapOf("Shoes" to true, "Lamp" to false), list.associate { it.title to it.done })
        val shoes = list.first { it.done }
        assertEquals(NOW - DAY, shoes.doneAt)
        // The card belongs to the shop, also for the lock of its chat.
        assertEquals("shoes sent", body(shoes.sourceMessageId))
        // The next message of the shop finds it again.
        data.arrival(Ref(0, phone.sms("VM-MYNTRA-S", says("VM-MYNTRA-S", "rate it", NOW, sent(null, "FM9000011122")).body, NOW)))
        assertEquals(2, all().size)
        assertTrue(all().first { it.title == "Shoes" }.done)
    }

    /** A short number can be in two shops by chance. Then the name of the courier must agree. */
    @Test fun aShortOrForeignNumberEndsNothing() = test(seconds = 120) {
        val came = says("VM-DLVRY-S", "K77 came", NOW - DAY, order(Stage.DELIVERED, tracking = "K77"))
        assertEquals(false, inEveryOrder(listOf(says("VM-MYNTRA-S", "K77 sent", NOW - 5 * DAY, sent(null, "K77")), came)).single().done)
        assertEquals(true, inEveryOrder(listOf(says("VM-MYNTRA-S", "K77 sent by Delivery", NOW - 5 * DAY, sent("Delivery", "K77")), came)).single().done)
        val long = says("VM-DLVRY-S", "long number came", NOW - DAY, Detail.Parcel(null, "Bluedart", "FM9000011122", Stage.DELIVERED, null, null, dayOnly = true))
        assertEquals(false, inEveryOrder(listOf(says("VM-MYNTRA-S", "sent by Ekart", NOW - 5 * DAY, sent("Ekart", "FM9000011122")), long)).single().done)
        // The number came back to another parcel after that.
        val before = says("VM-DLVRY-S", "came before", NOW - 9 * DAY, order(Stage.DELIVERED, tracking = "FM9000011122"))
        assertEquals(false, inEveryOrder(listOf(says("VM-MYNTRA-S", "sent after", NOW - 5 * DAY, sent(null, "FM9000011122")), before)).single().done)
    }

    // ---- What the user did stays

    @Test fun whatTheUserChangedStaysWhenTheDateComesLater() = test {
        val first = says("VM-AIRTEL-S", "airtel 799", NOW - 3 * DAY, bill(799))
        val second = says("VM-AIRTEL-S", "airtel 799 by 28", NOW, bill(799, day(28, 9)))
        data.arrival(Ref(0, phone.sms(first.sender, first.body, first.at)))
        data.reminders.save(all().single().copy(title = "Phone", repeat = Repeat.MONTHLY))
        val id = all().single().id
        data.arrival(Ref(0, phone.sms(second.sender, second.body, second.at)))
        assertEquals(listOf(id, "Phone", day(28, 9), Repeat.MONTHLY), all().single().let { listOf(it.id, it.title, it.at, it.repeat) })
        data.reminders.delete(id)
        data.rebuildIndex()
        assertTrue(all().isEmpty(), "a removed reminder must not come back")
    }

    @Test fun aParcelThatTheUserClosedTakesNoLaterMessage() = test {
        for (t in parcels.filter { it.body in setOf("lamp sent", "shirt sent") }) data.arrival(Ref(0, phone.sms(t.sender, t.body, t.at)))
        data.reminders.setDone(all().single { it.title == "Lamp" }.id, true)
        clock.time += MIN
        says("VM-MYNTRA-S", "came", clock.time, parcel(Stage.DELIVERED)).let { data.arrival(Ref(0, phone.sms(it.sender, it.body, it.at))) }
        assertTrue(all().all { it.done })
        assertEquals(Stage.SHIPPED, (all().single { it.title == "Lamp" }.detail as Detail.Parcel).stage)
    }

    /** The same thing bought twice, without a number. The older message is read after the user changed the newer parcel. */
    @Test fun anOldParcelDoesNotJoinAMuchNewerOne() = test {
        suspend fun read(t: Text) = data.arrival(Ref(0, phone.sms(t.sender, t.body, t.at)))
        read(says("VM-DLVRY-S", "shoes in December", NOW - 5 * DAY, parcel(Stage.SHIPPED, "Shoes")))
        data.reminders.save(all().single().copy(title = "Birthday"))
        read(says("VM-DLVRY-S", "shoes in October", NOW - 60 * DAY, parcel(Stage.SHIPPED, "Shoes")))
        assertEquals(setOf("Birthday", "Shoes"), all().map { it.title }.toSet())
        // Ten days before is still the same parcel.
        read(says("VM-DLVRY-S", "shoes packed", NOW - 15 * DAY, parcel(Stage.SHIPPED, "Shoes")))
        assertEquals(2, all().size)
    }

    /** The message left the phone. What it said stays. */
    @Test fun aReminderOutlivesItsMessages() = test {
        val ids = (parcels.take(1) + payments.filter { it.sender == "VM-AIRTEL-S" }.take(2)).map { phone.sms(it.sender, it.body, it.at) }
        data.syncer.sync()
        assertEquals(setOf("Shoes" to false, "Airtel" to true), all().map { it.title to it.done }.toSet())
        ids.forEach { phone.remove(it) }
        data.syncer.sync()
        assertEquals(0, total())
        data.arrival(Ref(0, phone.sms("VM-DLVRY-S", "delivered", NOW - DAY).also { parcels }))
        data.arrival(Ref(0, phone.sms("VM-AIRTEL-S", "799 by 28, if not paid", NOW)))
        assertEquals(setOf("Shoes" to true, "Airtel" to true), all().map { it.title to it.done }.toSet())
    }
}
