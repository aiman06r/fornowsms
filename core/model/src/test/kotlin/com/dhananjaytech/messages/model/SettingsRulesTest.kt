package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.ChatLook
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.NotificationSettings
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.model.settings.SettingsCodec
import com.dhananjaytech.messages.model.settings.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsRulesTest {
    /** Their payments were in Transactions before these tabs came, so whoever made that tab quiet hears nothing new. */
    @Test
    fun healthAndFoodSoundLikeTransactionsUntilTheUserChooses() {
        val quiet = NotificationSettings(categories = mapOf(CategoryId.MONEY to NotifyMode.SILENT))
        assertEquals(listOf(NotifyMode.SILENT, NotifyMode.SILENT, NotifyMode.SILENT, NotifyMode.SOUND), listOf(CategoryId.MONEY, CategoryId.HEALTH, CategoryId.FOOD, CategoryId.BILLS).map(quiet::modeOf))
        assertEquals(NotifyMode.SOUND, quiet.copy(categories = quiet.categories + (CategoryId.FOOD to NotifyMode.SOUND)).modeOf(CategoryId.FOOD))
        assertEquals(NotifyMode.SOUND, NotificationSettings().modeOf(CategoryId.HEALTH))
    }

    @Test
    fun onANewPhoneNoChoiceNamesASim() {
        val friend = ConversationId("tel:+910000000001")
        val bank = ConversationId("brand:hdfc-bank")
        val old = AppSettings(
            look = LookSettings(mode = ThemeMode.BLACK),
            sims = SimSettings(
                filter = SimFilter.One(SimId(3)),
                replyWith = SimChoice(SimRule.FIXED, SimId(3)),
                newMessagesWith = SimChoice(SimRule.ASK, SimId(4)),
                looks = mapOf(3 to SimLook("Work", number = "+910000000009")),
            ),
            chats = mapOf(friend to ChatOverrides(simId = SimId(3)), bank to ChatOverrides(notify = NotifyMode.SILENT, simId = SimId(4))),
            startDone = true,
            phoneId = "old phone",
        )
        val here = old.forNewPhone("new phone")

        assertEquals(SimSettings(), here.sims) // the filter, the fixed SIM, the names and the typed own number are gone
        assertEquals(mapOf(bank to ChatOverrides(notify = NotifyMode.SILENT)), here.chats) // a chat that only named a SIM is as new
        assertEquals("new phone", here.phoneId)
        assertEquals(old.look, here.look)
        assertTrue(here.startDone)
        assertFalse("\"simId\"" in SettingsCodec.encode(here))
        // The id travels in the file, so the next phone sees that the settings are not its own.
        assertEquals("new phone", SettingsCodec.decode(SettingsCodec.encode(here))?.phoneId)
        assertNull(AppSettings().phoneId)
    }

    @Test
    fun aRuleWithoutASimStaysOnANewPhone() {
        val old = AppSettings(sims = SimSettings(replyWith = SimChoice(SimRule.SAME_SIM), newMessagesWith = SimChoice(SimRule.ASK)), chats = mapOf(ConversationId("a") to ChatOverrides(look = ChatLook(mode = ThemeMode.DARK))))
        val here = old.forNewPhone("x")
        assertEquals(old.sims, here.sims)
        assertEquals(old.chats, here.chats)
    }

    @Test
    fun theLockOfTheWholeAppHidesTheAppInRecentApps() {
        assertFalse(LockSettings().hidesRecents)
        assertTrue(LockSettings(hideInRecents = true).hidesRecents)
        assertTrue(LockSettings().with(LockScope.WHOLE_APP, true).hidesRecents)
        assertTrue(LockSettings().with(LockScope.MONEY, true).with(LockScope.WHOLE_APP, true).hidesRecents)
        // Money or chosen chats alone lock one place, not the whole picture of the app.
        assertFalse(LockSettings().with(LockScope.MONEY, true).with(LockScope.CHOSEN_CHATS, true).hidesRecents)
    }

    @Test
    fun darkHoursDecideBeforeThePhone() {
        val phone = LookSettings()
        assertTrue(phone.isNight(phoneDark = true, minuteOfDay = 12 * 60))
        assertFalse(phone.isNight(phoneDark = false, minuteOfDay = 23 * 60))
        // Only one of the two times: the phone decides.
        assertTrue(LookSettings(nightFrom = 60).isNight(phoneDark = true, minuteOfDay = 0))

        val evening = LookSettings(nightFrom = 21 * 60, nightTo = 6 * 60) // 9 PM to 6 AM, over midnight
        assertTrue(evening.isNight(phoneDark = false, minuteOfDay = 21 * 60))
        assertTrue(evening.isNight(phoneDark = false, minuteOfDay = 2 * 60))
        assertFalse(evening.isNight(phoneDark = true, minuteOfDay = 6 * 60))
        assertFalse(evening.isNight(phoneDark = true, minuteOfDay = 12 * 60))

        val afternoon = LookSettings(nightFrom = 13 * 60, nightTo = 15 * 60)
        assertTrue(afternoon.isNight(phoneDark = false, minuteOfDay = 14 * 60))
        assertFalse(afternoon.isNight(phoneDark = true, minuteOfDay = 15 * 60))
    }
}
