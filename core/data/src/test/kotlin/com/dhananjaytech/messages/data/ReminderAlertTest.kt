package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderFilter
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import kotlinx.coroutines.flow.first
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals

/** When a reminder rings: review 3, 5.4. */
class ReminderAlertTest : DataTest() {
    /** 26 December is tomorrow. */
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDate.of(2026, 12, day).atTime(hour, minute).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
    private suspend fun rings() = data.reminders.alertsBetween(NOW, NOW + 30 * DAY).map { it.at }
    private suspend fun trip(departs: Long): Reminder {
        intel.facts = { MessageKind.TRAVEL to Detail.Trip(Detail.Trip.Mode.TRAIN, "12124", null, "Pune", "Mumbai", departs, null, emptyList(), "4512345678", null) }
        data.arrival(Ref(0, phone.sms("VM-IRCTCI-S", "PNR 4512345678", NOW)))
        return data.reminders.reminders(ReminderFilter.UPCOMING).first().single()
    }

    @Test fun aTrainRingsTwoHoursBeforeWhenTheUsualAlertIsTooLate() = test {
        trip(at(27, 8, 30))
        assertEquals(listOf(at(26, 18), at(27, 6, 30)), rings())
        trip(at(27, 5, 30))
        assertEquals(listOf(at(26, 18), at(27, 3, 30)), rings())
        trip(at(27, 16, 0))
        assertEquals(listOf(at(26, 18), at(27, 7)), rings())
    }

    @Test fun anAlertOfTheUserIsNeverMoved() = test {
        val trip = trip(at(27, 8, 30))
        // The form gives alerts without telling who chose them.
        val form = trip.alerts.map { ReminderAlert(it.daysBefore, it.minuteOfDay) }
        data.reminders.save(trip.copy(title = "Home", alerts = form))
        assertEquals(listOf(at(26, 18), at(27, 6, 30)), rings(), "only the title was changed")
        data.reminders.save(trip.copy(title = "Home", alerts = listOf(ReminderAlert(0, 8 * 60), ReminderAlert(0, 9 * 60))))
        assertEquals(listOf(at(27, 8), at(27, 9)), rings())
    }

    @Test fun minutesBeforeAreKeptAndCountFromTheStart() = test {
        data.reminders.save(Reminder(ReminderId(""), ReminderKind.OWN, "Call", at(27, 9, 30), allDay = false, alerts = listOf(ReminderAlert(0, 540, minutesBefore = 180), ReminderAlert(1, 540))))
        assertEquals(listOf(at(26, 9), at(27, 6, 30)), rings())
        restart()
        assertEquals(listOf(180, null), data.reminders.reminders().first().single().alerts.map { it.minutesBefore })
        val id = data.reminders.reminders().first().single().id
        data.reminders.snooze(id, at(26, 20))
        assertEquals(listOf(at(26, 20), at(27, 6, 30)), rings())
    }

    /** "Tomorrow morning" for a visit of today: it rings once, also when the phone starts a little later. */
    @Test fun aVisitRingsAfterItsDayWhenTheUserSnoozedIt() = test {
        intel.facts = { MessageKind.APPOINTMENT to Detail.Event("Dr Rao", "Clinic", NOW + 60 * MIN, emptyList(), null, type = Detail.Event.Type.DOCTOR) }
        data.arrival(Ref(0, phone.sms("VM-CLINIC-S", "visit", NOW)))
        val visit = data.reminders.reminders(ReminderFilter.UPCOMING).first().single()
        val morning = at(26, 9)
        data.reminders.snooze(visit.id, morning)
        clock.time = morning + 5 * MIN
        restart()
        assertEquals(listOf(morning), data.reminders.alertsBetween(NOW, clock.time).map { it.at })
        assertEquals(listOf(visit.id), data.reminders.reminders(ReminderFilter.UPCOMING).first().map { it.id })
        clock.time = at(27, 0, 1)
        assertEquals(emptyList(), data.reminders.reminders(ReminderFilter.UPCOMING).first())
    }

    /** A bill has a day and no time, and nine o'clock is nine o'clock where the user is. */
    @Test fun aDayRingsAtTheUsualTimeInEveryZone() = test {
        data.arrival(Ref(0, phone.sms("VM-AIRTEL-S", "Your bill of Rs.799 is due on 2026-12-28", NOW)))
        assertEquals(listOf(at(26, 9), at(28, 9)), rings())
        clock.zone = "Europe/Berlin"
        assertEquals(listOf(at(26, 9), at(28, 9)).map { it + 270 * MIN }, rings())
    }
}
