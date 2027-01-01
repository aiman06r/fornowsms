package com.dhananjaytech.messages.backup

import com.dhananjaytech.messages.backup.appdata.CorrectionData
import com.dhananjaytech.messages.backup.appdata.ReminderData
import com.dhananjaytech.messages.backup.appdata.toData
import com.dhananjaytech.messages.backup.format.backupJson
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import org.junit.Test
import kotlin.test.assertEquals

/** "Ignore" travels with its message. */
class IgnoredInBackupTest {
    @Test fun itIsReadAsItWasWritten() {
        val ignored = Correction(spendCategory = "bills", notMoney = true, ignored = true)
        val text = backupJson.encodeToString(CorrectionData.serializer(), ignored.toData())
        assertEquals(ignored, backupJson.decodeFromString(CorrectionData.serializer(), text).toModel())
    }

    @Test fun anOlderFileStillLoads() =
        assertEquals(Correction(notMoney = true), backupJson.decodeFromString(CorrectionData.serializer(), """{"notMoney":true}""").toModel())

    @Test fun anIgnoredReminderKeepsItsEditsAndOlderFilesDefaultToVisible() {
        val reminder = Reminder(ReminderId("bill:shop"), ReminderKind.BILL, "Annual plan", 12345L,
            alerts = listOf(ReminderAlert(1, 600)), repeat = Repeat.YEARLY, edited = true, ignored = true, sender = "hdr:SHOP")
        val text = backupJson.encodeToString(ReminderData.serializer(), reminder.toData(7L, null))
        assertEquals(reminder, backupJson.decodeFromString(ReminderData.serializer(), text).toModel())
        val old = """{"id":"bill:shop","kind":"BILL","title":"Annual plan"}"""
        assertEquals(false, backupJson.decodeFromString(ReminderData.serializer(), old).toModel().ignored)
        assertEquals(null, backupJson.decodeFromString(ReminderData.serializer(), old).toModel().sender)
    }
}
