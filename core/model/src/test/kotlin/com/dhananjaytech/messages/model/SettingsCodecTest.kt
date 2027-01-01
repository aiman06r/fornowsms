package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.model.settings.AppSettings
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.ChatLook
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.HomeLayoutSettings
import com.dhananjaytech.messages.model.settings.HomeSection
import com.dhananjaytech.messages.model.settings.HomeSectionKind
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.dhananjaytech.messages.model.settings.LookSettings
import com.dhananjaytech.messages.model.settings.NotifyMode
import com.dhananjaytech.messages.model.settings.SettingsCodec
import com.dhananjaytech.messages.model.settings.ThemeMode
import com.dhananjaytech.messages.model.settings.with
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsCodecTest {

    @Test
    fun defaultsAreAlmostEmptyOnDisk() {
        assertEquals("""{"version":1}""", SettingsCodec.encode(AppSettings()))
        assertEquals(AppSettings(), SettingsCodec.decode("""{"version":1}"""))
    }

    @Test
    fun everyKindOfValueSurvivesSaveAndLoad() {
        val chat = ConversationId("p:+910000000001")
        val settings = AppSettings(
            look = LookSettings(accent = argb(0xFFD64545), mode = ThemeMode.BLACK, chatWallpaper = ChatWallpaper.Photo("content://x/1", 0.2f)),
            sims = SimSettings(filter = SimFilter.One(SimId(2)), looks = mapOf(1 to SimLook("Personal", argb(0xFF2F6BDE)))),
            chats = mapOf(chat to ChatOverrides(look = ChatLook(bubble = BubbleShape.TAIL), notify = NotifyMode.SILENT)),
            startDone = true,
        )
        assertEquals(settings, SettingsCodec.decode(SettingsCodec.encode(settings)))
    }

    @Test
    fun oldFileWithMissingAndUnknownKeysStillLoads() {
        val loaded = SettingsCodec.decode("""{"version":1,"settings":{"look":{"mode":"DARK","gone":7,"font":"NOT_A_FONT"},"removedGroup":{}}}""")!!
        assertEquals(ThemeMode.DARK, loaded.look.mode)
        assertEquals(LookSettings().font, loaded.look.font)
        assertEquals(AppSettings().sending, loaded.sending)
    }

    @Test
    fun brokenOrNewerFileGivesNull() {
        assertNull(SettingsCodec.decode("not json"))
        assertNull(SettingsCodec.decode("""{"version":99,"settings":{}}"""))
    }

    @Test
    fun homeSectionAddedInLaterVersionIsAppendedSwitchedOff() {
        val old = HomeLayoutSettings(sections = listOf(HomeSection(HomeSectionKind.BILLS)))
        val loaded = SettingsCodec.decode(SettingsCodec.encode(AppSettings(home = old)))!!
        assertEquals(HomeSectionKind.entries.toSet(), loaded.home.sections.map { it.kind }.toSet())
        assertEquals(HomeSectionKind.BILLS, loaded.home.sections.first().kind)
        assertTrue(loaded.home.sections.drop(1).none { it.on })
    }

    @Test
    fun chatLookNullMeansSameAsApp() {
        val app = LookSettings(bubble = BubbleShape.SOFT, textScale = 1.2f)
        assertEquals(app, app.with(ChatLook()))
        assertEquals(BubbleShape.TAIL, app.with(ChatLook(bubble = BubbleShape.TAIL)).bubble)
        assertEquals(1.2f, app.with(ChatLook(bubble = BubbleShape.TAIL)).textScale)
    }

    @Test
    fun themeFileHoldsOnlyTheLook() {
        val look = LookSettings(glass = 0.3f)
        assertEquals(look, SettingsCodec.decodeLook(SettingsCodec.encodeLook(look)))
    }

    @Test
    fun deepLinksSurviveTheTripThroughAnIntent() {
        val links = listOf(
            DeepLink.Chat(ConversationId("c:HDFCBK|otp"), MessageId("s12")), DeepLink.Chat(ConversationId("p:+91 90000 00001")),
            DeepLink.MessageDetail(MessageId("m7")), DeepLink.ReminderEdit(), DeepLink.ReminderEdit(ReminderId("r1")),
            DeepLink.Compose(listOf("+919000000001", "+919000000002"), "Reach by 1 & bring cake?"), DeepLink.Compose(),
            DeepLink.Search, DeepLink.Tab(com.dhananjaytech.messages.model.settings.BottomTab.MONEY),
        )
        links.forEach { assertEquals(it, DeepLink.parse(it.toUri())) }
        assertNull(DeepLink.parse("sms:+919000000001"))
        assertNull(DeepLink.parse("dtmessages://open/chat"))
        assertNull(DeepLink.parse(null))
    }

    @Test
    fun severalLocksKeepTheStrongestInScope() {
        val money = LockSettings().with(LockScope.MONEY, true)
        assertEquals(LockScope.MONEY, money.scope)
        val both = money.with(LockScope.WHOLE_APP, true)
        assertEquals(LockScope.WHOLE_APP, both.scope)
        assertEquals(listOf(LockScope.WHOLE_APP, LockScope.MONEY), both.parts)
        assertTrue(both.locks(LockScope.MONEY) && !both.locks(LockScope.CHOSEN_CHATS) && !both.locks(LockScope.OFF))
        assertEquals(money, both.with(LockScope.WHOLE_APP, false))
        assertEquals(LockSettings(), money.with(LockScope.MONEY, false))
        // A settings file from before several locks has no "also".
        assertEquals(LockScope.MONEY, SettingsCodec.decode("""{"version":1,"settings":{"lock":{"scope":"MONEY"}}}""")!!.lock.parts.single())
    }
}
