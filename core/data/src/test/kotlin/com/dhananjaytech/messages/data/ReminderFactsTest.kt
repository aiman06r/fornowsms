package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.Detail.Parcel.Stage
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What several messages say about one thing, and how it ends: review 3, 5.1 to 5.3, 5.6, 5.14 and the waiting list. */
class ReminderFactsTest : DataTest() {
    private fun at(day: Int, hour: Int = 0, minute: Int = 0, month: Int = 12, year: Int = 2026) =
        LocalDate.of(year, month, day).atTime(hour, minute).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private suspend fun upcoming() = data.reminders.reminders(ReminderFilter.UPCOMING).first()
    private suspend fun done() = data.reminders.reminders(ReminderFilter.DONE).first()
    private suspend fun undo() { data.undo.undo(assertNotNull(data.undo.pending.value).id) }

    /** Facts by the text of the message. */
    private val facts = HashMap<String, Pair<MessageKind, Detail>>()
    private fun says(text: String, detail: Detail, kind: MessageKind = when (detail) { is Detail.Trip -> MessageKind.TRAVEL; is Detail.Parcel -> MessageKind.ORDER; is Detail.Bill -> MessageKind.BILL; else -> MessageKind.APPOINTMENT }) {
        facts[text] = kind to detail
        intel.facts = facts::get
    }
    private suspend fun arrive(sender: String, text: String, time: Long): Message { clock.time = maxOf(clock.time, time); return data.arrival(Ref(0, phone.sms(sender, text, time)))!!.message }
    private fun train(status: String? = null, departs: Long? = null, dayOnly: Boolean = false, seats: List<String> = emptyList(), from: String? = null, to: String? = null, number: String? = null, name: String? = null, arrives: Long? = null) =
        Detail.Trip(Detail.Trip.Mode.TRAIN, number, name, from, to, departs, arrives, seats, "4512345678", status, dayOnly)
    private fun parcel(stage: Stage, item: String? = null, tracking: String? = null, code: String? = null, expected: Long? = null, courier: String? = null) =
        Detail.Parcel(item, courier, tracking, stage, expected, code, dayOnly = true)

    @Test fun aBookingWithSeatsIsAFilmAndNoDoctor() = test {
        says("film", Detail.Event("Nova Cinema", null, at(28, 19), listOf("D1", "D2"), null))
        says("doctor", Detail.Event("Dr Rao", "Clinic", at(29, 9), emptyList(), null))
        arrive("VM-NOVACN-S", "film", NOW)
        arrive("VM-CLINIC-S", "doctor", NOW + MIN)
        assertEquals(listOf(ReminderKind.FILM, ReminderKind.DOCTOR), upcoming().sortedBy { it.at }.map { it.kind })
    }

    /** A visit that is off reminds of nothing, whichever of the two messages is read first. Another visit of that day stays, and so does one that is booked again. */
    @Test fun aCancelledVisitTakesItsReminderAlong() = test {
        fun visit(name: String, hour: Int, off: Boolean = false) = Detail.Event(name, "Clinic", at(28, hour), emptyList(), null, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("rao", visit("Dr Rao", 9)); says("sen", visit("Dr Sen", 11)); says("rao off", visit("Dr Rao", 9, off = true))
        val clinic = "VM-CLINIC-S"
        arrive(clinic, "rao", NOW); arrive(clinic, "sen", NOW + MIN)
        assertEquals(2, upcoming().size)
        arrive(clinic, "rao off", NOW + 2 * MIN)
        assertEquals(listOf("Dr Sen"), upcoming().map { it.title })
        arrive(clinic, "rao", NOW + 3 * MIN)
        assertEquals(listOf("Dr Rao", "Dr Sen"), upcoming().map { it.title }.sorted())
        // From another sender, with the cancellation first.
        val other = "VM-HEALTH-S"
        arrive(other, "rao off", NOW + 5 * MIN); arrive(other, "rao", NOW + 4 * MIN)
        assertEquals(2, upcoming().size)
    }

    @Test fun aMovedVisitLeavesNoReminderOnItsOldDay() = test {
        fun visit(day: Int, from: Long? = null) = Detail.Event("Dr Rao", "Clinic", at(day, 9), emptyList(), null, type = Detail.Event.Type.DOCTOR, movedFrom = from)
        says("booked", visit(28)); says("moved", visit(30, at(28, 9)))
        arrive("VM-CLINIC-S", "booked", NOW); arrive("VM-CLINIC-S", "moved", NOW + MIN)
        assertEquals(listOf(at(30, 9)), upcoming().map { it.at })
        arrive("VM-HEALTH-S", "moved", NOW + 3 * MIN); arrive("VM-HEALTH-S", "booked", NOW + 2 * MIN)
        assertEquals(listOf(at(30, 9), at(30, 9)), upcoming().map { it.at })
    }

    /** A mother and her child have the same doctor on one day, and the clinic writes no numbers. */
    @Test fun twoTimesAtOneDoctorAreTwoVisits() = test {
        fun visit(hour: Int, dayOnly: Boolean = false, off: Boolean = false, from: Long? = null, guessed: Boolean = false) =
            Detail.Event("Dr Rao", "Clinic", at(28, hour), emptyList(), null, dayOnly, guessed, Detail.Event.Type.DOCTOR, off, from, movedFromDayOnly = false)
        says("at three", visit(15)); says("at five", visit(17)); says("see you on the 28th", visit(9, dayOnly = true)); says("the one at five is off", visit(17, off = true))
        says("the one at three has moved to four", visit(16, from = at(28, 15))); says("now at six", visit(18))
        var clinic = 0
        suspend fun hours() = upcoming().map { (it.at!! - at(28, 0)) / (60 * MIN) }.sorted()
        for (order in listOf(listOf(0, 1, 2), listOf(2, 1, 0), listOf(1, 2, 0), listOf(2, 0, 1))) {
            val texts = listOf("at three", "at five", "see you on the 28th")
            val sender = "VM-CLN${'A' + clinic++}XX-S"
            for (i in order) { phone.sms(sender, texts[i], NOW - (90 - i) * MIN); data.syncer.sync() }
            assertEquals(listOf(15L, 17L), hours(), "$order")
            arrive(sender, "the one at three has moved to four", NOW + clinic * MIN)
            assertEquals(listOf(16L, 17L), hours(), "$order: moved")
            data.rebuildIndex()
            assertEquals(listOf(16L, 17L), hours(), "$order: read again")
            arrive(sender, "the one at five is off", NOW + clinic * MIN + 1)
            assertEquals(listOf(16L), hours(), "$order: off")
            arrive(sender, "now at six", NOW + clinic * MIN + 2)
            assertEquals(listOf(18L), hours(), "$order: the only one has another time")
            for (left in upcoming()) data.reminders.delete(left.id)
        }
    }

    /** What the user wrote on one visit stays with it when a second one comes. */
    @Test fun aSecondVisitLeavesTheChangedOneAsItWas() = test {
        fun visit(hour: Int) = Detail.Event("Dr Rao", "Clinic", at(28, hour), emptyList(), null, type = Detail.Event.Type.DOCTOR)
        says("at three", visit(15)); says("at five", visit(17))
        arrive("VM-CLINIC-S", "at three", NOW)
        data.reminders.save(upcoming().single().copy(title = "Mother"))
        arrive("VM-CLINIC-S", "at five", NOW + MIN); arrive("VM-CLINIC-S", "at three", NOW + 2 * MIN)
        assertEquals(listOf("Mother" to at(28, 15), "Dr Rao" to at(28, 17)), upcoming().map { it.title to it.at }.sortedBy { it.second })
        data.rebuildIndex()
        assertEquals(listOf("Mother" to at(28, 15), "Dr Rao" to at(28, 17)), upcoming().map { it.title to it.at }.sortedBy { it.second })
    }

    /** Until 0.3.4 both times were one reminder. When the user changed that one, the other visit still comes back. */
    @Test fun twoVisitsInOneChangedReminderComeApart() = test {
        fun visit(hour: Int) = Detail.Event("Dr Rao", "Clinic", at(28, hour), emptyList(), null, type = Detail.Event.Type.DOCTOR)
        says("at three", visit(15)); says("at five", visit(17))
        arrive("VM-CLINIC-S", "at three", NOW); arrive("VM-CLINIC-S", "at five", NOW + MIN)
        val (one, other) = upcoming().sortedBy { it.at }.map { data.db.reminders().byId(it.id.value)!! }
        data.db.reminders().remove(one.id); data.db.reminders().remove(other.id)
        data.db.reminders().put(other.copy(id = one.id, title = "Mother", edited = true, parts = one.parts!!.dropLast(1) + "," + other.parts!!.drop(1)))
        repeat(2) {
            data.rebuildIndex()
            assertEquals(listOf("Dr Rao" to at(28, 15), "Mother" to at(28, 17)), upcoming().map { it.title to it.at }.sortedBy { it.second })
        }
    }

    /** "See you on the 28th" and the page of a cancelled message are about the visit that is still on. */
    @Test fun aCancelledVisitDoesNotComeBackAndIsNotTheOtherOne() = test {
        fun visit(hour: Int, dayOnly: Boolean = false, off: Boolean = false) = Detail.Event("Dr Rao", "Clinic", at(28, hour), emptyList(), null, dayOnly, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("at three", visit(15)); says("at five", visit(17)); says("the one at five is off", visit(17, off = true)); says("see you on the 28th", visit(9, dayOnly = true))
        val clinic = "VM-CLINIC-S"
        val three = arrive(clinic, "at three", NOW); val five = arrive(clinic, "at five", NOW + MIN)
        val off = arrive(clinic, "the one at five is off", NOW + 2 * MIN)
        val day = arrive(clinic, "see you on the 28th", NOW + 3 * MIN)
        repeat(2) {
            assertEquals(listOf(at(28, 15)), upcoming().map { it.at })
            val shown = data.reminders.forMessages(setOf(three.id, five.id, off.id, day.id)).first()
            assertEquals(setOf(three.id, day.id), shown.keys)
            data.rebuildIndex()
        }
        // It is booked again.
        arrive(clinic, "at five", NOW + 4 * MIN)
        assertEquals(listOf(at(28, 15), at(28, 17)), upcoming().map { it.at })
    }

    /** A visit of last summer from a backup: the row knows its message, but not what it said. */
    @Test fun anOldVisitFromABackupStopsNothing() = test {
        fun visit(day: Int, month: Int) = Detail.Event("Dr Rao", "Clinic", at(day, 15, month = month), emptyList(), null, type = Detail.Event.Type.DOCTOR)
        says("in june", visit(28, 6)); says("in december", visit(28, 12)); says("the day after", visit(29, 12))
        arrive("VM-CLINIC-S", "in december", NOW)
        val now = upcoming().single()
        val old = phone.sms("VM-CLINIC-S", "in june", NOW - 200 * DAY)
        data.syncer.sync()
        val summer = now.copy(id = ReminderId(now.id.value.replace("2026-12-28", "2026-06-28")), title = "Mother", at = at(28, 15, month = 6), detail = null, edited = true, sourceMessageId = null)
        data.userData.keepReminders(listOf(com.dhananjaytech.messages.data.repo.UserData.LinkedReminder(summer, Ref(0, old), null)))
        arrive("VM-CLINIC-S", "the day after", NOW + MIN)
        data.rebuildIndex()
        assertEquals(listOf(at(28, 15), at(29, 15)), upcoming().map { it.at })
        assertEquals(listOf("Mother"), done().map { it.title })
    }

    /** The user gave the one reminder of two visits the time of the first one. */
    @Test fun twoVisitsComeApartByTheTimeThatTheUserChose() = test {
        fun visit(hour: Int) = Detail.Event("Dr Rao", "Clinic", at(28, hour), emptyList(), null, type = Detail.Event.Type.DOCTOR)
        says("at three", visit(15)); says("at five", visit(17))
        arrive("VM-CLINIC-S", "at three", NOW); arrive("VM-CLINIC-S", "at five", NOW + MIN)
        val (one, other) = upcoming().sortedBy { it.at }.map { data.db.reminders().byId(it.id.value)!! }
        data.db.reminders().remove(one.id); data.db.reminders().remove(other.id)
        data.db.reminders().put(other.copy(id = one.id, title = "Mother", at = at(28, 15), edited = true, parts = one.parts!!.dropLast(1) + "," + other.parts!!.drop(1)))
        repeat(2) {
            data.rebuildIndex()
            assertEquals(listOf("Mother" to at(28, 15), "Dr Rao" to at(28, 17)), upcoming().map { it.title to it.at }.sortedBy { it.second })
        }
    }

    /** "See you on the 28th" books nothing, but a new booking without a time does. */
    @Test fun aReminderDoesNotBringBackACancelledVisit() = test {
        fun visit(dayOnly: Boolean = false, off: Boolean = false) = Detail.Event("Dr Rao", "Clinic", at(28, if (dayOnly) 9 else 17), emptyList(), null, dayOnly, type = Detail.Event.Type.DOCTOR, cancelled = off)
        val again = "Your appointment with Dr Rao is booked for 28 Dec"
        says("at five", visit()); says("off", visit(off = true)); says("Reminder for your appointment with Dr Rao on 28 Dec", visit(dayOnly = true)); says(again, visit(dayOnly = true))
        val clinic = "VM-CLINIC-S"
        arrive(clinic, "at five", NOW); arrive(clinic, "off", NOW + MIN)
        arrive(clinic, "Reminder for your appointment with Dr Rao on 28 Dec", NOW + 2 * MIN); arrive(clinic, "Reminder for your appointment with Dr Rao on 28 Dec", NOW + 3 * MIN)
        assertEquals(emptyList(), upcoming())
        data.rebuildIndex()
        assertEquals(emptyList(), upcoming())
        arrive(clinic, again, NOW + 4 * MIN)
        assertEquals(1, upcoming().size)
        data.rebuildIndex()
        assertEquals(1, upcoming().size)
    }

    /** The message about the move is read and its reminder changed, before the first message of the visit is there. */
    @Test fun aChangedVisitTakesTheMessagesFromBeforeItsMove() = test {
        fun visit(hour: Int) = Detail.Event("Dr Rao", "Clinic", at(28, hour), emptyList(), null, type = Detail.Event.Type.DOCTOR)
        says("rescheduled to five", visit(17)); says("at three", visit(15)); says("at eleven", visit(11))
        val clinic = "VM-CLINIC-S"
        arrive(clinic, "rescheduled to five", NOW)
        data.reminders.save(upcoming().single().copy(title = "Mother"))
        arrive(clinic, "at three", NOW - DAY)
        repeat(2) {
            assertEquals(listOf("Mother" to at(28, 17)), upcoming().map { it.title to it.at })
            data.rebuildIndex()
        }
        // With a third visit nobody knows which one was moved.
        val other = "VM-HEALTH-S"
        arrive(other, "rescheduled to five", NOW)
        data.reminders.save(upcoming().single { it.title != "Mother" }.copy(title = "Father"))
        arrive(other, "at three", NOW - DAY); arrive(other, "at eleven", NOW - DAY + MIN)
        data.rebuildIndex()
        assertEquals(listOf(at(28, 11), at(28, 15), at(28, 17), at(28, 17)), upcoming().map { it.at }.sortedBy { it })
    }

    /** The message of the visit was deleted before the backup. The next message about it finds the user's reminder by its time. */
    @Test fun aRestoredVisitWithoutItsMessageStaysOne() = test {
        fun visit(hour: Int) = Detail.Event("Dr Rao", "Clinic", at(28, hour), emptyList(), null, type = Detail.Event.Type.DOCTOR)
        says("at three", visit(15)); says("at five", visit(17))
        arrive("VM-CLINIC-S", "at three", NOW)
        data.reminders.save(upcoming().single().copy(title = "Mother"))
        val saved = data.userData.reminders().map { it.copy(source = null) }
        phone.db.execSQL("DELETE FROM sms"); close(); context.deleteDatabase(dbName); start()
        intel.facts = facts::get
        data.userData.keepReminders(saved)
        arrive("VM-CLINIC-S", "at three", NOW + MIN); arrive("VM-CLINIC-S", "at five", NOW + 2 * MIN)
        repeat(2) {
            assertEquals(listOf("Mother" to at(28, 15), "Dr Rao" to at(28, 17)), upcoming().map { it.title to it.at }.sortedBy { it.second })
            data.rebuildIndex()
        }
    }

    /** Here is another visit of that doctor and day already. */
    @Test fun aRestoredVisitDoesNotTakeThePlaceOfAnother() = test {
        fun visit(hour: Int) = Detail.Event("Dr Rao", "Clinic", at(28, hour), emptyList(), null, type = Detail.Event.Type.DOCTOR)
        says("at three", visit(15)); says("at five", visit(17))
        arrive("VM-CLINIC-S", "at three", NOW)
        data.reminders.save(upcoming().single().copy(title = "Mother"))
        val saved = data.userData.reminders().map { it.copy(source = null) }
        phone.db.execSQL("DELETE FROM sms"); close(); context.deleteDatabase(dbName); start()
        intel.facts = facts::get
        arrive("VM-CLINIC-S", "at five", NOW + 2 * MIN)
        repeat(2) { data.userData.keepReminders(saved) }
        repeat(2) {
            assertEquals(listOf("Mother" to at(28, 15), "Dr Rao" to at(28, 17)), upcoming().map { it.title to it.at }.sortedBy { it.second })
            data.rebuildIndex()
        }
    }

    /** The backup knows only the day, this phone knows the time. */
    @Test fun aRestoredDayHidesNoVisitWithATime() = test {
        fun visit(hour: Int?) = Detail.Event("Dr Rao", "Clinic", at(28, hour ?: 0), emptyList(), null, dayOnly = hour == null, type = Detail.Event.Type.DOCTOR)
        says("that day", visit(null)); says("at four", visit(16))
        for (closed in listOf(true, false)) {
            arrive("VM-CLINIC-S", "that day", NOW)
            val old = upcoming().single()
            data.reminders.save(old.copy(note = "Bring the papers"))
            if (closed) data.reminders.delete(old.id) else data.reminders.setDone(old.id, true)
            val saved = data.userData.reminders().map { it.copy(source = null) }
            assertEquals(1, saved.size)
            phone.db.execSQL("DELETE FROM sms"); close(); context.deleteDatabase(dbName); start()
            intel.facts = facts::get
            arrive("VM-CLINIC-S", "at four", NOW + 2 * MIN)
            repeat(2) { data.userData.keepReminders(saved) }
            repeat(2) {
                assertEquals(listOf<Long?>(at(28, 16)), upcoming().filter { !it.done }.map { it.at })
                data.rebuildIndex()
            }
            phone.db.execSQL("DELETE FROM sms"); close(); context.deleteDatabase(dbName); start()
            intel.facts = facts::get
        }
    }

    @Test fun aReminderIsNoBooking() {
        for (only in listOf("Dear Patient, we would like to remind you that your appointment with Dr. Rao is scheduled for 28 December.", "We remind you that your appointment with Dr. A. K. Rao is scheduled for 28 December, 4 p.m. sharp", "This is to remind you about your confirmed visit on 28 December", "Dear Patient, this is a reminder for your scheduled appointment with Dr Rao on 28 December.", "Dear Asha, Lotus Clinic: gentle reminder of your scheduled visit on 28 December", "We would like to remind you of your scheduled appointment on 28 December", "Reminder for your appointment with Dr Rao on 28 December", "Gentle reminder: your appointment is scheduled for 28 December", "Dr Rao: see you on 28 December", "We remind you of your visit on 28 December"))
            assertTrue(com.dhananjaytech.messages.data.index.onlyReminds(only), only)
        for (books in listOf("Your visit is booked for 28 December, we remind you of the fee", "Your visit on 28 December is confirmed. We remind you that reports are needed", "Dear Patient, your visit is booked for 28 December, reminder follows", "Visit booked for 28 December: reminder will be sent", "Your appointment with Dr Rao is scheduled for 28 December. See you", "Your appointment with Dr Rao is booked for 28 December. We will send you a reminder.", "Dr Rao on 28 December. We'll remind you a day before", "Your visit is confirmed for 28 December. See you", "Your visit was moved to 28 December. Reminder follows", "Appointment with Dr Rao on 28 December"))
            assertFalse(com.dhananjaytech.messages.data.index.onlyReminds(books), books)
    }

    @Test fun onlyAChangeThatHappenedMovesAVisit() {
        for (moved in listOf("Your appointment with Dr Rao has been rescheduled to 5 PM on 28 December.", "The doctor is not available, so your visit was moved to 5 PM", "Your new time is 5 PM", "Dr Rao: now at 5 PM", "Dr Rao cannot come, moved to 5 PM", "Your visit was cancelled and rescheduled to 5 PM", "आपकी अपॉइंटमेंट का समय बदल गया है"))
            assertTrue(com.dhananjaytech.messages.data.index.isMoved(moved), moved)
        for (same in listOf("Your appointment with Dr Rao is confirmed for 5 PM on 28 December. Appointments cannot be rescheduled.", "It can be changed until 27 December", "If you want it changed, call us", "To book a new slot, call 90000 00000", "The time will not be changed", "Confirmed for 5 PM. Appointments cannot be cancelled or rescheduled.", "It can't be cancelled, changed or moved", "It may not be cancelled/rescheduled", "Appointments can neither be cancelled nor rescheduled.", "It can no longer be changed", "अपॉइंटमेंट बदलता येणार नाही", "See you at 5 PM"))
            assertFalse(com.dhananjaytech.messages.data.index.isMoved(same), same)
    }

    /** The card and the text to share show the day that the user chose, and a later message still leaves it alone. */
    @Test fun aTripHasTheTimeThatTheUserGaveIt() = test {
        val trip = Detail.Trip(Detail.Trip.Mode.TRAIN, "12124", null, "Pune", "Mumbai", at(28, 7), at(28, 11), listOf("C2 41"), "PN1234", null)
        says("ticket", trip); says("chart", trip.copy(seats = listOf("C3 12")))
        arrive("VM-IRCTCI-S", "ticket", NOW)
        data.reminders.save(upcoming().single().copy(title = "Home"))
        assertEquals(trip, upcoming().single().detail)
        data.reminders.save(upcoming().single().copy(at = at(29, 8)))
        for (seat in listOf("C2 41", "C3 12")) {
            assertEquals(trip.copy(departsAt = at(29, 8), arrivesAt = null, seats = listOf(seat)), upcoming().single().detail)
            data.reminders.save(upcoming().single().copy(title = seat))
            arrive("VM-IRCTCI-S", "chart", NOW + MIN)
        }
        assertEquals("C3 12" to at(29, 8), upcoming().single().let { it.title to it.at })
    }

    /** Two visits of one doctor on one day: only the one that is meant goes, by its number or its time. When neither is said, both stay. */
    @Test fun onlyTheVisitThatIsMeantGoes() = test {
        fun visit(hour: Int, number: String?, day: Int = 28, from: Long? = null, off: Boolean = false, dayOnly: Boolean = false) =
            Detail.Event("Dr Rao", "Clinic", at(day, hour), emptyList(), number, dayOnly, type = Detail.Event.Type.DOCTOR, cancelled = off, movedFrom = from)
        says("one", visit(15, "NV1111")); says("two", visit(17, "NV2222")); says("one moves", visit(16, "NV1111", 29, at(28, 9)))
        arrive("VM-CLINIC-S", "one", NOW); arrive("VM-CLINIC-S", "two", NOW + MIN); arrive("VM-CLINIC-S", "one moves", NOW + 2 * MIN)
        assertEquals(listOf(at(28, 17), at(29, 16)), upcoming().map { it.at }.sortedBy { it })
        // The newest first, as after an update of the app.
        for ((i, text) in listOf("one moves", "two", "one").withIndex()) arrive("VM-HEALTH-S", text, NOW + (5 - i) * MIN)
        assertEquals(listOf(at(28, 17), at(28, 17), at(29, 16), at(29, 16)), upcoming().map { it.at }.sortedBy { it })

        says("at three", visit(15, null)); says("at three is off", visit(15, null, off = true)); says("some visit is off", visit(9, null, off = true, dayOnly = true))
        says("table at eight", Detail.Event("Dr Rao", "Clinic", at(28, 20), emptyList(), "NV3333", type = Detail.Event.Type.DOCTOR))
        val before = upcoming().size
        arrive("VM-NOVACN-S", "at three", NOW + 6 * MIN); arrive("VM-NOVACN-S", "table at eight", NOW + 7 * MIN)
        arrive("VM-NOVACN-S", "some visit is off", NOW + 8 * MIN)
        assertEquals(before + 2, upcoming().size, "nobody knows which one")
        arrive("VM-NOVACN-S", "at three is off", NOW + 9 * MIN)
        assertEquals(before + 1, upcoming().size)
    }

    /** Two of a family have the same doctor at the same minute. The cancellation has no number, so both stay. */
    @Test fun twoBookingsAtTheSameMinuteStayWhenNobodyKnowsWhichOneIsOff() = test {
        fun visit(number: String?, off: Boolean = false) = Detail.Event("Dr Rao", "Clinic", at(28, 16), emptyList(), number, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("one", visit("NV1111")); says("two", visit("NV2222")); says("off", visit(null, off = true)); says("two is off", visit("NV2222", off = true))
        for ((i, text) in listOf("one", "two", "off").withIndex()) arrive("VM-CLINIC-S", text, NOW + i * MIN)
        assertEquals(2, upcoming().size)
        // All at once, as in a new start of the app.
        for ((i, text) in listOf("one", "two", "off").withIndex()) phone.sms("VM-HEALTH-S", text, NOW + (3 + i) * MIN)
        data.syncer.sync()
        assertEquals(4, upcoming().size)
        arrive("VM-CLINIC-S", "two is off", NOW + 6 * MIN)
        assertEquals(3, upcoming().size)
        // The second one was booked after the first was called off.
        for ((i, text) in listOf("one", "off", "two").withIndex()) phone.sms("VM-NOVACN-S", text, NOW + (7 + i) * MIN)
        data.syncer.sync()
        assertEquals(4, upcoming().size)
    }

    /** The user changed the reminder of one of them. It stays in any case, and still counts: the other one is not the only one that can be meant. */
    @Test fun aChangedReminderStillCountsWhenNobodyKnowsWhichVisitIsOff() = test {
        fun visit(number: String?, off: Boolean = false) = Detail.Event("Dr Rao", "Clinic", at(28, 16), emptyList(), number, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("one", visit("NV1111")); says("two", visit("NV2222")); says("off", visit(null, off = true)); says("two is off", visit("NV2222", off = true))
        arrive("VM-CLINIC-S", "one", NOW)
        data.reminders.save(upcoming().single().copy(alerts = listOf(ReminderAlert(1, 600))))
        arrive("VM-CLINIC-S", "two", NOW + MIN); arrive("VM-CLINIC-S", "off", NOW + 2 * MIN)
        assertEquals(2, upcoming().size)
        arrive("VM-CLINIC-S", "two is off", NOW + 3 * MIN)
        assertEquals(listOf(listOf(ReminderAlert(1, 600))), upcoming().map { it.alerts })
    }

    /** The cancellation has the number of one visit, whose time is not known. The other one of that day stays, whichever message is read first. */
    @Test fun aNumberSaysWhichVisitIsOff() = test {
        fun visit(number: String?, off: Boolean = false, dayOnly: Boolean = false) = Detail.Event("Dr Rao", "Clinic", at(28, 16), emptyList(), number, dayOnly, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("one", visit("NV1111", dayOnly = true)); says("two", visit(null)); says("one is off", visit("NV1111", off = true))
        for ((i, text) in listOf("one", "two", "one is off").withIndex()) arrive("VM-CLINIC-S", text, NOW + i * MIN)
        assertEquals(1, upcoming().size)
        // The clinic says it again.
        arrive("VM-CLINIC-S", "one is off", NOW + 10 * MIN)
        assertEquals(1, upcoming().size)
        for ((i, text) in listOf("one", "two", "one is off").withIndex()) phone.sms("VM-HEALTH-S", text, NOW + (3 + i) * MIN)
        data.syncer.sync()
        assertEquals(2, upcoming().size)
    }

    /** The visit was booked half a year ahead. */
    @Test fun aNumberFromLongAgoSaysWhichVisitIsOff() = test {
        fun visit(number: String?, off: Boolean = false, dayOnly: Boolean = false) = Detail.Event("Dr Rao", "Clinic", at(28, 16), emptyList(), number, dayOnly, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("one", visit("NV1111", dayOnly = true)); says("two", visit(null)); says("one is off", visit("NV1111", off = true))
        for (clinic in listOf("VM-CLINIC-S", "VM-HEALTH-S")) phone.sms(clinic, "one", NOW - 180 * DAY)
        data.syncer.sync()
        arrive("VM-CLINIC-S", "two", NOW)
        repeat(2) { arrive("VM-CLINIC-S", "one is off", NOW + (1 + it) * MIN) }
        assertEquals(2, upcoming().size)
        phone.sms("VM-HEALTH-S", "two", NOW + 3 * MIN)
        for (i in 4..5) phone.sms("VM-HEALTH-S", "one is off", NOW + i * MIN)
        data.syncer.sync()
        assertEquals(2, upcoming().size)
    }

    /** The first read takes the newest messages first, in parts: the booking with the number comes long after its cancellation. */
    @Test fun theFirstReadKnowsAllMessagesBeforeAVisitIsOff() = test {
        fun visit(number: String?, off: Boolean = false, dayOnly: Boolean = false) = Detail.Event("Dr Rao", "Clinic", at(28, 16), emptyList(), number, dayOnly, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("one", visit("NV1111", dayOnly = true)); says("two", visit(null)); says("one is off", visit("NV1111", off = true))
        phone.sms("VM-CLINIC-S", "one", NOW - 180 * DAY); phone.sms("VM-HEALTH-S", "one", NOW - 2 * DAY)
        for (i in 1..900) phone.sms("VM-LAKESD-S", "Hello $i", NOW - DAY - i * 3 * 60 * MIN)
        for (clinic in listOf("VM-CLINIC-S", "VM-HEALTH-S")) { phone.sms(clinic, "two", NOW - 2 * MIN); phone.sms(clinic, "one is off", NOW - MIN) }
        for (i in 1..200) phone.sms("VM-LAKESD-S", "Hi $i", NOW - 3 * MIN - i * MIN)
        data.syncer.sync()
        assertEquals(listOf(at(28, 16), at(28, 16)), upcoming().map { it.at })
    }

    /** The clinic has one visit in the list, but the doctor and the time that are off are others. */
    @Test fun anotherDoctorOfTheClinicIsNotCalledOff() = test {
        fun visit(name: String, hour: Int, off: Boolean) = Detail.Event(name, "Clinic", at(28, hour), emptyList(), null, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("rao", visit("Dr Rao", 15, false)); says("sen off", visit("Dr Sen", 18, true))
        arrive("VM-CLINIC-S", "rao", NOW); arrive("VM-CLINIC-S", "sen off", NOW + MIN)
        assertEquals(listOf("Dr Rao"), upcoming().map { it.title })
    }

    /** A read can stop anywhere and go on later, so each message can come at any time: the visits that are left are always the same. */
    @Test fun theOrderOfTheMessagesDoesNotSayWhichVisitIsOff() = test {
        fun visit(number: String?, name: String = "Dr Rao", off: Boolean = false, dayOnly: Boolean = false) = Detail.Event(name, "Clinic", at(28, 16), emptyList(), number, dayOnly, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("one", visit("NV1111", dayOnly = true)); says("two", visit(null)); says("one is off", visit("NV1111", off = true))
        says("sen", visit(null, "Dr Sen")); says("rao is off", visit(null, off = true)); says("a visit is off", visit(null, off = true).copy(title = null))
        fun orders(list: List<String>): List<List<String>> = if (list.isEmpty()) listOf(emptyList()) else list.flatMap { first -> orders(list - first).map { listOf(first) + it } }
        val cases = listOf(listOf("one", "two", "one is off") to 1, listOf("two", "sen", "rao is off") to 1, listOf("two", "sen", "a visit is off") to 2, listOf("two", "one", "a visit is off") to 1)
        var clinic = 0
        var left = 0
        for ((texts, stays) in cases) for (order in orders(texts)) {
            for (text in order) { phone.sms("VM-CLN${'A' + clinic / 26}${'A' + clinic % 26}X-S", text, NOW - (9 - texts.indexOf(text)) * MIN); data.syncer.sync() }
            clinic++
            left += stays
            assertEquals(left, upcoming().size, "$order")
        }
    }

    /** The cancellation was not meant for the user: with Ignore the visit is there again, and with Undo it is off again. */
    @Test fun anIgnoredCancellationBringsTheVisitBack() = test {
        fun visit(off: Boolean) = Detail.Event("Dr Rao", "Clinic", at(28, 15), emptyList(), null, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("rao", visit(false)); says("rao is off", visit(true))
        arrive("VM-CLINIC-S", "rao", NOW)
        val off = arrive("VM-CLINIC-S", "rao is off", NOW + MIN)
        assertEquals(emptyList(), upcoming())
        data.ignored.ignore(off.id)
        assertEquals(listOf("Dr Rao" to at(28, 15)), upcoming().map { it.title to it.at })
        undo()
        assertEquals(emptyList(), upcoming())
        // A reminder that the user took away stays away.
        says("sen", visit(false).copy(title = "Dr Sen")); says("sen is off", visit(true).copy(title = "Dr Sen"))
        arrive("VM-HEALTH-S", "sen", NOW + 2 * MIN)
        data.ignored.ignore(upcoming().single().id)
        data.ignored.ignore(arrive("VM-HEALTH-S", "sen is off", NOW + 3 * MIN).id)
        assertEquals(emptyList(), upcoming())
    }

    /** What is said about one visit takes no other one along: another time, another doctor with a similar name, a number that no visit here has. */
    @Test fun aVisitThatIsNotMeantStays() = test {
        fun visit(hour: Int, name: String = "Dr Rao", day: Int = 28, number: String? = null, off: Boolean = false, from: Long? = null, fromDayOnly: Boolean = true) =
            Detail.Event(name, "Clinic", at(day, hour), emptyList(), number, type = Detail.Event.Type.DOCTOR, cancelled = off, movedFrom = from, movedFromDayOnly = fromDayOnly)
        says("at five", visit(17)); says("the one at four moves", visit(18, day = 29, from = at(28, 16), fromDayOnly = false)); says("the one at five moves", visit(18, day = 29, from = at(28, 17), fromDayOnly = false))
        arrive("VM-CLINIC-S", "at five", NOW); arrive("VM-CLINIC-S", "the one at four moves", NOW + MIN)
        assertEquals(listOf(at(28, 17), at(29, 18)), upcoming().map { it.at }.sortedBy { it })
        restart()
        arrive("VM-CLINIC-S", "the one at five moves", NOW + 2 * MIN)
        assertEquals(listOf(at(29, 18)), upcoming().map { it.at })

        says("devika", visit(17, "Dr Devika")); says("dev is off", visit(17, "Dr Dev", off = true)); says("devika rao is off", visit(17, "Dr Devika Rao", off = true)); says("a number is off", visit(17, "Dr Devika", number = "NV7777", off = true))
        for ((i, text) in listOf("devika", "dev is off", "a number is off").withIndex()) arrive("VM-HEALTH-S", text, NOW + (3 + i) * MIN)
        assertEquals(listOf("Dr Devika", "Dr Rao"), upcoming().map { it.title }.sorted())
        arrive("VM-HEALTH-S", "devika rao is off", NOW + 6 * MIN)
        assertEquals(listOf("Dr Rao"), upcoming().map { it.title })
    }

    /** The version before did not know what a cancellation is. After the update the booking is read again too, and stays off. */
    @Test fun anUpdateDoesNotBringACancelledVisitBack() = test {
        fun visit(off: Boolean) = Detail.Event("Dr Rao", "Clinic", at(28, 15), emptyList(), null, type = Detail.Event.Type.DOCTOR, cancelled = off)
        says("rao", visit(false)); says("rao is off", visit(false))
        arrive("VM-CLINIC-S", "rao", NOW); arrive("VM-CLINIC-S", "rao is off", NOW + MIN)
        assertEquals(1, upcoming().size)
        says("rao is off", visit(true))
        intel.version++
        restart()
        data.syncer.sync()
        assertEquals(emptyList(), upcoming())
    }

    /** A technician is no doctor. A later message that does not say what it is leaves that as it was. */
    @Test fun whatABookingIsStaysKnown() = test {
        fun visit(type: Detail.Event.Type) = Detail.Event("Fan repair", null, at(28, 11), emptyList(), "B77", type = type)
        says("technician", visit(Detail.Event.Type.SERVICE))
        says("see you", visit(Detail.Event.Type.OTHER))
        arrive("VM-URBANC-S", "technician", NOW)
        arrive("VM-URBANC-S", "see you", NOW + MIN)
        restart()
        val reminder = upcoming().single()
        assertEquals(ReminderKind.EVENT to Detail.Event.Type.SERVICE, reminder.kind to (reminder.detail as Detail.Event).type)
    }

    // ---- 5.1

    @Test fun anUnpaidBillIsNeverCalledPaid() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW)
        arrive("VM-DLVRY-S", "Your parcel A1234 comes on 2026-12-27", NOW)
        clock.time = at(12, month = 1, year = 2027)
        restart()
        val list = done()
        assertEquals(setOf(ReminderKind.BILL, ReminderKind.PARCEL), list.map { it.kind }.toSet())
        assertTrue(list.all { it.over && it.done })
        val bill = list.first { it.kind == ReminderKind.BILL }
        // A backup and a form must not turn "its day passed" into "paid".
        assertFalse(data.reminders.ofUser().any { it.first.done })
        data.reminders.save(bill.copy(title = "Phone"))
        assertTrue(done().single { it.title == "Phone" }.over)
        assertEquals(listOf(false), data.reminders.ofUser().map { it.first.done })
        data.reminders.setDone(bill.id, true)
        assertFalse(done().single { it.title == "Phone" }.over)
        undo()
        assertTrue(done().single { it.title == "Phone" }.over)
    }

    @Test fun whatWasPaidOrTravelledIsNotOver() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW - 2 * DAY)
        arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW - DAY)
        arrive("VM-IRCTCI-S", "PNR 4512345678 confirmed on 2026-12-26", NOW)
        clock.time = at(12, month = 1, year = 2027)
        restart()
        assertEquals(listOf(false, false), done().map { it.over })
    }

    // ---- 5.2

    @Test fun aCancelledTrainStaysUntilItsDayEndsAndDoesNotRing() = test {
        says("booked", train("Confirmed", at(27, 7, 15), from = "Pune", to = "Mumbai"))
        says("off", train("Cancelled"))
        arrive("VM-IRCTCI-S", "booked", NOW)
        assertTrue(data.reminders.alertsBetween(NOW, NOW + 5 * DAY).isNotEmpty())
        arrive("VM-IRCTCI-S", "off", NOW + MIN)
        val trip = upcoming().single()
        assertEquals("Cancelled", (trip.detail as Detail.Trip).status)
        assertEquals("Pune → Mumbai", trip.title)
        assertTrue(data.reminders.alertsBetween(NOW, NOW + 5 * DAY).isEmpty())
        clock.time = at(28, 0, 5)
        restart()
        assertTrue(upcoming().isEmpty())
        assertEquals("Cancelled", (done().single().detail as Detail.Trip).status)
    }

    @Test fun aCancelledTrainWithoutADateStaysUntilTheNextDay() = test {
        says("off", train("Cancelled"))
        arrive("VM-IRCTCI-S", "off", NOW)
        assertEquals(1, upcoming().size)
        clock.time = NOW + DAY
        restart()
        assertEquals(1, upcoming().size)
        clock.time = NOW + 2 * DAY
        restart()
        assertEquals(1, done().size)
    }

    @Test fun aReturnedParcelKeepsItsStage() = test {
        says("sent", parcel(Stage.SHIPPED, item = "Shoes", tracking = "A1"))
        says("back", parcel(Stage.RETURNED, tracking = "A1"))
        arrive("VM-DLVRY-S", "sent", NOW)
        arrive("VM-DLVRY-S", "back", NOW + MIN)
        assertEquals(Stage.RETURNED, (done().single().detail as Detail.Parcel).stage)
        assertFalse(done().single().over)
    }

    // ---- 5.3

    /** The booking has all, the chart only coach and seat. In both orders, and also in the first read, which begins with the newest. */
    @Test fun aShortSecondMessageLeavesTheTicketWhole() = test {
        says("booking", train("Waitlist 12", at(27, 7, 15), seats = listOf("WL 12"), from = "Pune", to = "Mumbai", number = "12124", name = "Deccan Queen", arrives = at(27, 10, 25)))
        says("chart", train("Confirmed", at(27), dayOnly = true, seats = listOf("C2 41")))
        val expected = train("Confirmed", at(27, 7, 15), seats = listOf("C2 41"), from = "Pune", to = "Mumbai", number = "12124", name = "Deccan Queen", arrives = at(27, 10, 25))
        fun check(one: Reminder) {
            assertEquals(expected, one.detail)
            assertEquals(listOf("Pune → Mumbai", at(27, 7, 15), false, "12124, C2 41"), listOf(one.title, one.at, one.allDay, one.note))
        }
        val first = arrive("VM-IRCTCI-S", "booking", NOW - DAY)
        val second = arrive("VM-IRCTCI-S", "chart", NOW)
        check(upcoming().single())
        assertEquals(second.id, upcoming().single().sourceMessageId)
        // Both messages lead to the ticket.
        assertEquals(upcoming().single().id, data.reminders.forMessage(first.id).first()?.id)
        assertEquals(upcoming().single().id, data.reminders.forMessage(second.id).first()?.id)
        data.db.reminders().remove(upcoming().single().id.value)
        data.rebuildIndex()
        check(upcoming().single())
        data.db.reminders().remove(upcoming().single().id.value)
        clock.time = NOW
        arrive("VM-IRCTCI-S", "chart", NOW - 2 * MIN)
        arrive("VM-IRCTCI-S", "booking", NOW - 2 * DAY)
        check(upcoming().single())
    }

    @Test fun aNewTimeWinsAndTheOldArrivalGoes() = test {
        says("booking", train("Confirmed", at(27, 7, 15), arrives = at(27, 10, 25), from = "Pune", to = "Mumbai"))
        says("late", train("Rescheduled", at(27, 11, 0)))
        arrive("VM-IRCTCI-S", "booking", NOW - DAY)
        arrive("VM-IRCTCI-S", "late", NOW)
        val trip = upcoming().single()
        assertEquals(at(27, 11) to null, trip.at to (trip.detail as Detail.Trip).arrivesAt)
    }

    @Test fun aTrainWithAnotherNumberIsNotMixed() = test {
        says("one", train("Confirmed", at(27, 7, 15), number = "12124", name = "Deccan Queen", from = "Pune", to = "Mumbai", seats = listOf("C2 41")))
        says("two", train("Confirmed", at(27, 9, 0), number = "22106", from = "Pune", to = "Dadar"))
        arrive("VM-IRCTCI-S", "one", NOW - DAY)
        arrive("VM-IRCTCI-S", "two", NOW)
        assertEquals(facts["two"]!!.second, upcoming().single().detail)
    }

    @Test fun theDeliveryCodeSurvivesALaterMessage() = test {
        says("out", parcel(Stage.OUT_FOR_DELIVERY, item = "Shoes", tracking = "A1", code = "4821", expected = at(25, 23, 59), courier = "Delhivery"))
        says("near", parcel(Stage.OUT_FOR_DELIVERY, tracking = "A1"))
        says("nameless", parcel(Stage.OUT_FOR_DELIVERY))
        arrive("VM-DLVRY-S", "out", NOW)
        arrive("VM-DLVRY-S", "near", NOW + MIN)
        arrive("VM-DLVRY-S", "nameless", NOW + 2 * MIN)
        val one = upcoming().single()
        assertEquals(parcel(Stage.OUT_FOR_DELIVERY, "Shoes", "A1", "4821", at(25, 23, 59), "Delhivery"), one.detail)
        assertEquals("Shoes", one.title)
    }

    @Test fun aDeliveredParcelIsNotOnTheWayAgain() = test {
        says("sent", parcel(Stage.SHIPPED, item = "Shoes", tracking = "A1"))
        says("here", parcel(Stage.DELIVERED, tracking = "A1"))
        says("rate", parcel(Stage.SHIPPED, tracking = "A1"))
        arrive("VM-DLVRY-S", "sent", NOW - DAY)
        arrive("VM-DLVRY-S", "here", NOW)
        arrive("VM-DLVRY-S", "rate", NOW + MIN)
        assertEquals(Stage.DELIVERED, (done().single().detail as Detail.Parcel).stage)
        // The first read begins with the newest: older words of the same parcel, without its number, make no second one.
        data.db.reminders().remove(done().single().id.value)
        says("sent", parcel(Stage.SHIPPED))
        data.rebuildIndex()
        assertEquals(0 to 1, upcoming().size to done().size)
    }

    /** Two parcels of one shop must not exchange their codes. */
    @Test fun anotherParcelKeepsItsOwnFacts() = test {
        says("a", parcel(Stage.OUT_FOR_DELIVERY, item = "Shoes", tracking = "A1", code = "1111"))
        says("b", parcel(Stage.SHIPPED, item = "Lamp", tracking = "B2"))
        says("old", parcel(Stage.OUT_FOR_DELIVERY, code = "9999"))
        arrive("VM-DLVRY-S", "a", NOW - 6 * DAY)
        arrive("VM-DLVRY-S", "b", NOW)
        assertEquals(mapOf("Shoes" to "1111", "Lamp" to null), upcoming().associate { it.title to (it.detail as Detail.Parcel).deliveryCode })
        data.db.reminders().remove(upcoming().first { it.title == "Shoes" }.id.value)
        // An older message without a number, found later.
        arrive("VM-DLVRY-S", "old", NOW - 4 * DAY)
        assertNull((upcoming().single { it.title == "Lamp" }.detail as Detail.Parcel).deliveryCode)
    }

    @Test fun onlyWhatTheUserChangedStays() = test {
        says("booking", train("Waitlist 12", at(27, 7, 15), from = "Pune", to = "Mumbai", number = "12124"))
        says("chart", train("Confirmed", at(27, 8, 0), seats = listOf("C2 41")))
        arrive("VM-IRCTCI-S", "booking", NOW - DAY)
        data.reminders.save(upcoming().single().copy(title = "Home"))
        arrive("VM-IRCTCI-S", "chart", NOW)
        val trip = upcoming().single()
        assertEquals(listOf("Home", at(27, 8, 0), "12124, C2 41"), listOf(trip.title, trip.at, trip.note))
        assertTrue(trip.edited)
        data.reminders.save(trip.copy(at = at(27, 6, 0)))
        arrive("VM-IRCTCI-S", "chart", NOW + MIN)
        assertEquals(at(27, 6, 0), upcoming().single().at)
    }

    // ---- Waiting list

    @Test fun theWaitingListKeepsItsNumbers() = test {
        val days = listOf(24, 12, 12, 3).mapIndexed { i, n -> says("wl $i", train("Waitlist $n", at(27, 7, 15), from = "Pune", to = "Mumbai")); i }
        says("chart", train("Confirmed", seats = listOf("C2 41")))
        for (i in days) arrive("VM-IRCTCI-S", "wl $i", NOW - (5 - i) * DAY)
        assertEquals(listOf(24, 12, 3), upcoming().single().waitlist)
        arrive("VM-IRCTCI-S", "chart", NOW)
        assertEquals(listOf(24, 12, 3), upcoming().single().waitlist)
        data.reminders.save(upcoming().single().copy(title = "Home"))
        assertEquals(listOf(24, 12, 3), upcoming().single().waitlist)
        data.db.reminders().remove(upcoming().single().id.value)
        data.rebuildIndex()
        assertEquals(listOf(24, 12, 3), upcoming().single().waitlist, "the first read begins with the newest")
    }

    // ---- 5.6

    @Test fun theNextRoundOfABillHasNoAmountAndTheRealBillTakesItsPlace() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW)
        data.reminders.save(upcoming().single().copy(title = "Phone", repeat = Repeat.MONTHLY, alerts = listOf(ReminderAlert(1, 600))))
        data.reminders.setDone(upcoming().single().id, true)
        val round = upcoming().single()
        assertEquals(listOf("Phone", at(28, month = 1, year = 2027), null, null), listOf(round.title, round.at, round.amount, round.sourceMessageId))
        assertNull((round.detail as Detail.Bill).amount)
        // A payment to somebody else, or the thanks for the old bill, is not for this one.
        clock.time = at(5, month = 1, year = 2027)
        arrive("VM-AIRTEL-S", "Rs.799 received for your bill", clock.time)
        assertNull(upcoming().single().maybePaidByMessageId)
        val real = arrive("VM-AIRTEL-S", "Your bill of Rs.899 is due on 2027-01-30", at(12, month = 1, year = 2027))
        val bill = upcoming().single()
        assertEquals(listOf("Phone", at(30, month = 1, year = 2027), Money(899_00), Repeat.MONTHLY, listOf(ReminderAlert(1, 600)), real.id), listOf(bill.title, bill.at, bill.amount, bill.repeat, bill.alerts, bill.sourceMessageId))
        data.reminders.setDone(bill.id, true)
        assertEquals(at(28, month = 2, year = 2027), upcoming().single().at)
    }

    /** "Correct the details" on the page of the SMS changes the facts too. The next message about the same bill or trip does not take that back. */
    @Test fun correctedDetailsStayWhenTheNextMessageComes() = test {
        val bill = Detail.Bill("Airtel", Money(799_00), null, at(28), null, "bills", dueDayOnly = true)
        says("bill", bill); says("bill again", bill.copy(amount = Money(849_00)))
        arrive("VM-AIRTEL-S", "bill", NOW)
        data.reminders.save(upcoming().single().copy(title = "Phone", amount = Money(700_00), detail = bill.copy(biller = "Phone", amount = Money(700_00))))
        repeat(2) { arrive("VM-AIRTEL-S", "bill again", NOW + (1 + it) * MIN) }
        assertEquals("Phone" to Money(700_00), upcoming().single().let { it.title to it.amount })
        data.reminders.delete(upcoming().single().id)

        val trip = Detail.Trip(Detail.Trip.Mode.TRAIN, "12124", null, "Pune", "Mumbai", at(28, 7), at(28, 11), listOf("C2 41"), "PN1234", null)
        says("ticket", trip); says("chart", trip.copy(seats = listOf("C3 12")))
        arrive("VM-IRCTCI-S", "ticket", NOW + 3 * MIN)
        val moved = trip.copy(departsAt = at(28, 8), arrivesAt = at(28, 12))
        data.reminders.save(upcoming().single().copy(at = at(28, 8), detail = moved))
        assertEquals(moved, upcoming().single().detail)
        repeat(2) { arrive("VM-IRCTCI-S", "chart", NOW + (4 + it) * MIN) }
        assertEquals(at(28, 8) to trip.copy(departsAt = at(28, 8), arrivesAt = null, seats = listOf("C3 12")), upcoming().single().let { it.at to it.detail })
    }

    @Test fun theRealBillKeepsTheSnoozeOfItsRound() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW)
        data.reminders.save(upcoming().single().copy(repeat = Repeat.MONTHLY))
        data.reminders.setDone(upcoming().single().id, true)
        data.reminders.snooze(upcoming().single().id, at(20, month = 1, year = 2027))
        arrive("VM-AIRTEL-S", "Your bill of Rs.899 is due on 2027-01-30", at(12, month = 1, year = 2027))
        assertEquals(Money(899_00) to at(20, month = 1, year = 2027), upcoming().single().let { it.amount to it.snoozedUntil })
    }

    @Test fun aBillThatIsAlreadyThereGetsNoTwin() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW)
        data.reminders.save(upcoming().single().copy(repeat = Repeat.MONTHLY))
        arrive("VM-AIRTEL-S", "Your bill of Rs.899 is due on 2027-01-27", NOW + MIN)
        val old = upcoming().first { it.amount == Money(799_00) }
        data.reminders.setDone(old.id, true)
        val next = upcoming().single()
        assertEquals(Money(899_00) to Repeat.MONTHLY, next.amount to next.repeat)
        undo()
        assertEquals(setOf(Money(799_00) to Repeat.MONTHLY, Money(899_00) to Repeat.NONE), upcoming().map { it.amount to it.repeat }.toSet())
    }

    @Test fun aBillPaidByAMessageHasItsNextRoundToo() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW)
        data.reminders.save(upcoming().single().copy(repeat = Repeat.MONTHLY))
        arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW + MIN)
        assertEquals(listOf(at(28, month = 1, year = 2027) to null), upcoming().map { it.at to it.amount })
        data.rebuildIndex()
        assertEquals(1, upcoming().size)
    }

    /** The user says that the payment was for something else: the bill is open again, and the round after it is gone. */
    @Test fun aCorrectedPaymentTakesTheNextRoundBack() = test {
        arrive("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW)
        data.reminders.save(upcoming().single().copy(repeat = Repeat.MONTHLY))
        val payment = arrive("VM-HDFCBK-S", "Rs.799 debited XX1234 to Airtel", NOW + MIN)
        assertNull(upcoming().single().amount)
        data.money.correct(payment.id, Correction(counterparty = "Ravi"), remember = false)
        assertEquals(listOf<Pair<Money?, Long?>>(Money(799_00) to at(28)), upcoming().map { it.amount to it.at })
    }

    @Test fun ownRemindersKeepTheirAmount() = test {
        val id = data.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Rent", NOW + DAY, amount = Money(15_000_00), repeat = Repeat.MONTHLY))
        data.reminders.setDone(id, true)
        assertEquals(Money(15_000_00), upcoming().single().amount)
    }

    // ---- 5.14 and the direction

    @Test fun aRememberedNameJoinsWhatWasRememberedBefore() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW)
        data.money.correct(first.id, Correction(spendCategory = "rent"), remember = true)
        data.money.correct(first.id, Correction(counterparty = "Ravi, flat"), remember = true)
        val next = data.money.entry(arrive("VM-HDFCBK-S", "Rs.300 debited XX1234 to Ravi", NOW + MIN).id).first()!!
        assertEquals("Ravi, flat" to "rent", next.counterparty to next.spendCategory)
        undo()
        val undone = data.money.entry(next.messageId).first()!!
        assertEquals("Ravi" to "rent", undone.counterparty to undone.spendCategory)
    }

    @Test fun aNameIsNotRememberedForAllPaymentsWithoutAPayee() = test {
        val first = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234", NOW)
        data.money.correct(first.id, Correction(counterparty = "Milk"), remember = true)
        assertEquals("Milk", data.money.entry(first.id).first()!!.counterparty)
        assertNull(data.money.entry(arrive("VM-HDFCBK-S", "Rs.300 debited XX1234", NOW + MIN).id).first()!!.counterparty)
        assertTrue(data.money.corrections.first().isEmpty())
    }

    @Test fun theListSaysWhenTheDirectionIsNotSure() = test {
        intel.names = { it.copy(directionSure = false, status = if (it.amount == Money(200_00)) Detail.Transaction.Status.FAILED else Detail.Transaction.Status.DONE) }
        val done = arrive("VM-HDFCBK-S", "Rs.100 debited XX1234 to Ravi", NOW)
        arrive("VM-HDFCBK-S", "Rs.200 debited XX1234 to Ravi", NOW + MIN)
        assertEquals(listOf(Detail.Transaction.Status.FAILED to false, Detail.Transaction.Status.DONE to false), data.money.recent(5).first().map { it.status to it.directionSure })
        data.money.correct(done.id, Correction(incoming = true), remember = false)
        assertEquals(true, data.money.entry(done.id).first()!!.directionSure)
    }
}
