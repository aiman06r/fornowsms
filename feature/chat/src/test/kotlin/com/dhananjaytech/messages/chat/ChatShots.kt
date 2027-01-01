package com.dhananjaytech.messages.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.fake.FakeData
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.MmsWaiting
import com.dhananjaytech.messages.model.SendError
import com.dhananjaytech.messages.model.SendRequest
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SimLook
import com.dhananjaytech.messages.model.SystemState
import com.dhananjaytech.messages.model.settings.BubbleFill
import com.dhananjaytech.messages.model.settings.BubbleShape
import com.dhananjaytech.messages.model.settings.ChatLook
import com.dhananjaytech.messages.model.settings.ChatOverrides
import com.dhananjaytech.messages.model.settings.ChatWallpaper
import com.dhananjaytech.messages.model.settings.FontChoice
import com.dhananjaytech.messages.model.settings.ThemeMode
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.robolectric.annotation.Config

/** Pictures of the conversation and of the new message, to compare with the prototype. */
class ChatShots : Stage() {
    private fun aai(name: String, spec: DesignSpec) {
        chat("t2", spec = spec)
        await("Reach by 1")
        shoot(name)
    }

    @Test fun light() = aai("chat", Light)
    @Test fun dark() = aai("chat_dark", Dark)
    @Test fun black() = aai("chat_black", Black)
    @Test fun big() = aai("chat_big", Big)
    @Test fun larger() = aai("chat_130", Larger)

    @Test fun holdMenu() {
        chat("t2")
        await("Best news")
        rule.onAllNodes(named("Best news", true) and tappable).onFirst().performTouchInput { longClick() }
        await("Copy a part")
        shoot("hold")
    }

    @Test fun holdMenuBig() {
        chat("t2", spec = Big)
        await("Reach by 1")
        rule.onAllNodes(named("Reach by 1", true) and tappable).onFirst().performTouchInput { longClick() }
        await("Copy a part")
        shoot("hold_big")
    }

    private fun prepare(name: String, spec: DesignSpec) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val one = WithSims(graph(Proto.copy(sims = simLooks(SimLook("Personal", FakeData.sims.first().colour)))), 1)
        chat("t2", one, spec)
        await("Reach by 1")
        tap(context.getString(R.string.chat_attach))
        val schedule = context.getString(R.string.chat_attach_schedule)
        await(schedule)
        shoot("attach$name")
        tap(schedule)
        await(context.getString(R.string.chat_use_time))
        await("Personal")
        shoot("schedule_picker$name")
        tap(context.getString(R.string.chat_use_time))
        await(context.getString(R.string.chat_send_now_instead))
        await("Personal")
        shoot("prepared$name")
    }

    @Test fun attach() = prepare("", Light)
    @Test fun attachDark() = prepare("_dark", Dark)
    @Test fun attachBig() = prepare("_big", Big)
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun attachHindi() = prepare("_hindi", Light)

    @Test fun schedule() {
        chat("t2")
        await("Reach by 1")
        type("Happy birthday!")
        tap("Attach")
        await("Schedule send")
        tap("Schedule send")
        await("Previous month")
        shoot("later")
    }

    @Test fun typed() {
        chat("t2")
        await("Reach by 1")
        type("Leaving now. " + "I will bring the cake, the candles and the paper plates that you asked for yesterday. ".repeat(2))
        shoot("chat_typed")
    }

    @Test fun waiting() {
        val graph = graph()
        runBlocking { graph.composer.send(SendRequest(ConversationId("t2"), "Happy birthday! See you at eight.", SimId(1), sendAt = at(26, 9, 0))) }
        chat("t2", graph)
        await("Happy birthday")
        shoot("chat_scheduled")
    }

    @Test fun find() {
        chat("t2")
        await("Reach by 1")
        tap("More")
        tap("Search in this chat")
        type("cake")
        await("1 of 1")
        shoot("chat_find")
    }

    @Test fun code() = company("t1", "482 916", "chat_otp")
    @Test fun code130() = company("t1", "482 916", "chat_otp_130", Larger)
    @Test fun bill130() = company("t4", "Tata Power", "chat_bill_130", Larger)
    @Test fun billDark() = company("t4", "Tata Power", "chat_bill_dark", Dark)
    @Test fun paymentDark() = company("t3", "DMart", "chat_payment_dark", Dark)
    @Test fun codeDark() = company("t1", "482 916", "chat_otp_dark", Dark)
    @Test fun payment() = company("t3", "DMart", "chat_payment")
    @Test fun bill() = company("t4", "Tata Power", "chat_bill")
    @Test fun parcel() = company("t6", "Desk lamp", "chat_parcel")
    @Test fun train() = company("t7", "12124", "chat_train")
    @Test fun offer() = company("t12", "FEAST60", "chat_offer")
    @Test fun scam() = company("t10", "Likely a scam", "chat_scam")
    @Test fun scamDark() = company("t10", "Likely a scam", "chat_scam_dark", Dark)
    @Test fun billBig() = company("t4", "Tata Power", "chat_bill_big", Big)

    private fun company(id: String, wait: String, name: String, spec: DesignSpec = Light) {
        chat(id, spec = spec)
        await(wait)
        shoot(name)
    }

    @Test fun group() {
        chat("t11")
        await("Let's start")
        shoot("chat_group")
    }

    @Test fun ownLook() {
        val look = ChatLook(accent = 0xFF0E8F8E.toInt(), bubble = BubbleShape.TAIL, wallpaper = ChatWallpaper.Pattern("kolam", 0.3f), font = FontChoice.ROUNDED, bubbleFill = BubbleFill.TINT)
        chat("t2", graph(Proto.copy(chats = mapOf(ConversationId("t2") to ChatOverrides(look)))))
        await("Reach by 1")
        shoot("chat_look")
    }

    @Test fun ownDarkLook() {
        val look = ChatLook(mode = ThemeMode.DARK, wallpaper = ChatWallpaper.Colour(0xFF20304A.toInt()), bubble = BubbleShape.SQUARE)
        chat("t2", graph(Proto.copy(chats = mapOf(ConversationId("t2") to ChatOverrides(look)))))
        await("Reach by 1")
        shoot("chat_look_dark")
    }

    /** Every state of a message, picture messages, Hindi, Tamil and one very long word. */
    @Test fun states() = invented("chat_states", Light)
    @Test fun statesDark() = invented("chat_states_dark", Dark)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun small() = invented("chat_320", Light)
    @Test @Config(qualifiers = "en-rIN-w844dp-h390dp-land-xhdpi") fun wide() = invented("chat_landscape", Light)
    @Test @Config(qualifiers = "hi-rIN-w390dp-h844dp-xhdpi") fun hindi() = invented("chat_hindi", Light)

    private fun invented(name: String, spec: DesignSpec) {
        val chat = person("s1", "மீனா ராமச்சந்திரன் (Office, 2nd floor)")
        val number = "+91 90000 00042"
        fun one(n: Int, body: String, mine: Boolean = false, state: DeliveryState = DeliveryState.NONE, sim: Int = 1, error: SendError? = null, parts: List<MessagePart> = emptyList(), sendAt: Long? = null) =
            Message(MessageId("s-$n"), chat.id, number, body, at(24, 18, 0) + n * 60_000L, mine, state = state, error = error, simId = SimId(sim), parts = parts, sendAt = sendAt)
        val list = listOf(
            one(1, "कल सुबह 9 बजे मिलते हैं। कृपया दुकान का बिल और पुराने कागज़ साथ लाना।"),
            one(2, "நாளை காலை ஒன்பது மணிக்கு வருகிறேன். கோயிலுக்குப் பிறகு சாப்பிடலாம்.", true, DeliveryState.DELIVERED),
            one(3, "https://example.org/a/very/long/address/without/any/space/that/has/to/break/somewhere?id=0000000000000000000", sim = 2),
            one(4, "", parts = listOf(MessagePart("p1", "image/jpeg", "content://nothing/1", width = 1200, height = 800))),
            one(5, ""),
            one(6, "Call me on 90000 00055 or write to meena@example.org", true, DeliveryState.SENT),
            one(7, "Are you there?", true, DeliveryState.FAILED, error = SendError.NO_SERVICE),
            one(8, "See you at eight", true, DeliveryState.HELD, sendAt = at(25, 9, 41) + 4_000),
        )
        chat("s1", OneChat(graph(), chat, list), spec)
        await("See you at eight")
        // The loader reads in the background. In landscape the picture is above the page.
        if (name != "chat_landscape") await(ApplicationProvider.getApplicationContext<Context>().getString(R.string.chat_picture_broken))
        shoot(name)
    }

    /** Real files, so the loader, the grid and the viewer are used as on a phone. */
    @Test fun photos() {
        val folder = ApplicationProvider.getApplicationContext<Context>().cacheDir
        fun photo(n: Int, width: Int, height: Int, top: Int, bottom: Int): MessagePart {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            Canvas(bitmap).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, height.toFloat(), top, bottom, Shader.TileMode.CLAMP) })
            val file = File(folder, "photo-$n.jpg").apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
            return MessagePart("p$n", "image/jpeg", Uri.fromFile(file).toString(), "photo-$n.jpg", file.length(), width, height)
        }
        val chat = person("s2", "Isha Rao")
        fun one(n: Int, body: String, mine: Boolean, parts: List<MessagePart>) =
            Message(MessageId("s-$n"), chat.id, "+91 90000 00042", body, at(25, 9, n), mine, state = if (mine) DeliveryState.SENT else DeliveryState.NONE, simId = SimId(1), parts = parts)
        val list = listOf(
            one(1, "From the hill this morning", false, listOf(photo(1, 1600, 1000, 0xFF7AB8F5.toInt(), 0xFFF7D9A8.toInt()))),
            one(2, "", true, listOf(photo(2, 900, 1200, 0xFF2C7A39.toInt(), 0xFFB9E2A4.toInt()), photo(3, 1200, 900, 0xFFB0467F.toInt(), 0xFFFFD9E6.toInt()), photo(4, 1000, 1000, 0xFF0E8F8E.toInt(), 0xFFD7F3EF.toInt()))),
            one(4, "", false, listOf(MessagePart("p9", "image/jpeg", Uri.fromFile(File(folder, "empty.jpg").apply { writeBytes(ByteArray(0)) }).toString(), width = 1600, height = 900))),
            one(3, "", false, listOf(MessagePart("c1", "text/x-vcard", "content://nothing/2", "Dev Patil.vcf", 300), MessagePart("f1", "application/pdf", "content://nothing/3", "Tickets.pdf", 182_000))),
        )
        chat("s2", OneChat(graph(), chat, list))
        await("From the hill")
        repeat(30) { Thread.sleep(40); rule.waitForIdle() }
        await("Picture not in the backup")
        shoot("chat_photos")
        rule.onAllNodes(named("Photo") and tappable).onFirst().performClick()
        repeat(20) { Thread.sleep(40); rule.waitForIdle() }
        shoot("photo_viewer")
    }

    @Test fun oneSim() {
        chat("t2", WithSims(graph(), 1))
        await("Reach by 1")
        shoot("chat_one_sim")
    }

    @Test fun noSim() {
        chat("t2", WithSims(graph(), 0))
        await("Reach by 1")
        shoot("chat_no_sim")
    }

    @Test fun notTheSmsApp() {
        val graph = graph()
        graph.system.current.value = SystemState(isDefaultSmsApp = false, granted = emptySet(), batteryUnrestricted = true)
        chat("t2", graph)
        await("not your SMS app")
        shoot("chat_not_default")
    }

    @Test fun nothingHere() {
        chat("s2", OneChat(graph(), person("s2", "Isha Rao"), emptyList()))
        await("No messages yet")
        shoot("chat_empty")
    }

    @Test fun gone() {
        chat("no-such-chat")
        await("no longer here")
        shoot("chat_gone")
    }

    @Test fun newMessage() = fresh("new", Light)
    @Test fun newMessageDark() = fresh("new_dark", Dark)
    @Test fun newMessageBig() = fresh("new_big", Big)
    @Test fun newMessage130() = fresh("new_130", Larger)

    private fun fresh(name: String, spec: DesignSpec) {
        val graph = graph()
        show(spec) { NewMessageScreen(graph, freshNav) }
        await("Rohan Kulkarni")
        shoot(name)
    }

    @Test fun newMessageForTwo() {
        val graph = graph()
        show { NewMessageScreen(graph, freshNav, to = listOf("+91 90000 00002", "+91 90000 00003"), body = "Dinner on Sunday?") }
        await("Dinner on Sunday?")
        shoot("new_two")
    }

    @Test fun waitingPictures() = waitingPictures("chat_mms", Light)
    @Test fun waitingPicturesDark() = waitingPictures("chat_mms_dark", Dark)
    @Test fun waitingPicturesBig() = waitingPictures("chat_mms_big", Big)

    private fun waitingPictures(name: String, spec: DesignSpec) {
        val chat = person("s2", "Isha Rao")
        fun one(n: Int, waiting: MmsWaiting) = Message(MessageId("s-$n"), chat.id, "+91 90000 00042", "", at(25, 9, n), simId = SimId(1), waiting = waiting)
        val list = listOf(
            one(1, MmsWaiting(240_000, at(24, 9, 0))), one(2, MmsWaiting(240_000, at(28, 9, 0), failed = true)),
            one(3, MmsWaiting(240_000, at(28, 9, 0), downloading = true)), one(4, MmsWaiting(240_000, at(28, 9, 0))),
        )
        chat("s2", OneChat(graph(), chat, list), spec)
        await("Download")
        shoot(name)
    }

    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun simLetters() {
        chat("t2", graph(Proto.copy(sims = simLooks(SimLook("Office", FakeData.sims[0].colour, "WK")))))
        await("Reach by 1")
        shoot("chat_sim_letters")
    }
}
