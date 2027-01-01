package com.dhananjaytech.messages.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.test.core.app.ApplicationProvider
import com.dhananjaytech.messages.design.theme.AppTheme
import com.dhananjaytech.messages.model.AppGraph
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.settings.LockScope
import com.dhananjaytech.messages.model.settings.LockSettings
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** No way into a locked chat or payment shows or says anything of it before the unlock, for each lock alone and for all of them together. */
class LockTest : Stage() {
    private val locks = listOf(LockScope.WHOLE_APP, LockScope.MONEY, LockScope.CHOSEN_CHATS)
    private val mixes: List<Set<LockScope>> = (1..7).map { bits -> locks.filterIndexed { i, _ -> bits shr i and 1 == 1 }.toSet() }

    /** The words of the page that stands there instead, or null. Money hides only payments. */
    private fun Set<LockScope>.page(way: Way): String? = when {
        LockScope.WHOLE_APP in this || LockScope.CHOSEN_CHATS in this -> "This chat is locked"
        way.payment && LockScope.MONEY in this -> "Money is locked"
        else -> null
    }

    /** A page with a locked chat, and [open] for what lies over it. None of [secrets] may be seen or heard. */
    private class Way(val chat: String, val secrets: List<String>, val graph: (() -> AppGraph)? = null, val page: @Composable (AppGraph) -> Unit, val open: () -> Unit = {}, val payment: Boolean = false)

    private val aai = listOf("Best news", "Aai", "90000 00001", "Reach by 1", "puran poli", "cake")
    private fun chatPage(id: String, focus: String? = null): @Composable (AppGraph) -> Unit = { ChatScreen(it, ConversationId(id), nav, focusMessage = focus?.let(::MessageId)) }
    private fun detailPage(id: String): @Composable (AppGraph) -> Unit = { MessageDetailScreen(it, MessageId(id), detailNav) }

    private class Fresh : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }

    private var shown by mutableStateOf<Pair<Int, AppGraph>?>(null)

    private fun stage(way: Way) = rule.setContent {
        val now = shown ?: return@setContent
        key(now.first) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides remember { Fresh() }) { AppTheme(Light) { Box(Modifier.fillMaxSize()) { way.page(now.second) } } }
        }
    }

    private fun lockedGraph(way: Way, mix: Set<LockScope>): AppGraph {
        val lock = mix.fold(LockSettings(chats = setOf(ConversationId(way.chat)))) { all, part -> all.with(part, true) }
        val base = graph(Proto.copy(lock = lock))
        return way.graph?.let { make -> val one = make() as OneChat; OneChat(base, one.chat, one.list) } ?: base
    }

    private fun quiet(way: Way, at: String) {
        val all = everything()
        way.secrets.forEach { secret -> assertFalse("$at: \"$secret\" is there: " + all.substringBefore(secret).takeLast(80) + ">>>" + all.substringAfter(secret).take(40), all.contains(secret)) }
    }

    private fun frame() {
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
    }

    /** The page is opened while the locks are closed. */
    private fun startsClosed(way: Way) {
        stage(way)
        mixes.forEachIndexed { i, mix ->
            val graph = lockedGraph(way, mix)
            graph.lock.lockNow()
            // The open page of the round before goes first.
            shown = null
            rule.waitForIdle()
            quiet(way, "$mix, before")
            rule.mainClock.autoAdvance = false
            shown = i to graph
            if (mix.page(way) != null) {
                repeat(30) { quiet(way, "$mix, frame $it"); frame() }
                // Each lock but the last is opened; what is left still hides everything.
                val left = mix.toMutableSet()
                (if (way.payment) locks - LockScope.MONEY + LockScope.MONEY else listOf(LockScope.MONEY) + (locks - LockScope.MONEY)).filter { it in mix }.forEach { part ->
                    if ((left - part).page(way) == null) return@forEach
                    assertTrue("$left", everything().contains(left.page(way)!!))
                    graph.lock.unlock(part)
                    left -= part
                    repeat(5) { frame(); quiet(way, "$mix, only $left is closed") }
                }
            }
            rule.mainClock.autoAdvance = true
            mix.forEach(graph.lock::unlock)
            await(way.secrets.first())
        }
    }

    /** The page, with everything over it, is open when the locks close. */
    private fun closesOverIt(way: Way) {
        stage(way)
        mixes.forEachIndexed { i, mix ->
            val graph = lockedGraph(way, mix)
            rule.mainClock.autoAdvance = true
            shown = i to graph
            await(way.secrets.first())
            way.open()
            rule.waitForIdle()
            rule.mainClock.autoAdvance = false
            graph.lock.lockNow()
            frame()
            val page = mix.page(way)
            if (page != null) {
                repeat(5) { quiet(way, "$mix, frame $it"); frame() }
                assertEquals("$mix: a window is still open", 1, rule.onAllNodes(isRoot()).fetchSemanticsNodes().size)
                assertTrue("$mix", everything().contains(page))
            } else {
                assertTrue("$mix", everything().contains(way.secrets.first()))
            }
        }
    }

    private fun hold(text: String) {
        rule.onAllNodes(named(text, true) and tappable).onFirst().performTouchInput { longClick() }
        await("Copy a part")
    }

    private fun aai(open: () -> Unit = {}) = Way("t2", aai, page = chatPage("t2"), open = open)
    private fun payment(open: () -> Unit = {}) = Way("t3", listOf("DMart", "DMART", "1,856", "HDFC", "4821"), page = detailPage("m3"), open = open, payment = true)

    // ---------- opened while locked ----------

    @Test fun theChatStartsClosed() = startsClosed(aai())
    @Test fun aChatFromSearchStartsClosed() = startsClosed(Way("t2", aai, page = chatPage("t2", focus = "m2d")))
    @Test fun aGroupStartsClosed() = startsClosed(Way("t11", listOf("Book Club", "Neha", "after New Year"), page = chatPage("t11")))
    @Test fun aCompanyStartsClosed() = startsClosed(Way("t1", listOf("HDFC", "482916", "482 916", "MYNTRA", "Myntra"), page = chatPage("t1")))
    @Test fun aPaymentStartsClosed() = startsClosed(payment())
    @Test fun aCodeStartsClosed() = startsClosed(Way("t1", listOf("HDFC", "482 916", "482916", "MYNTRA", "Myntra"), page = detailPage("m1")))
    @Test fun aBillStartsClosed() = startsClosed(Way("t4", listOf("Tata Power", "2,084", "3310"), page = detailPage("m4"), payment = true))
    @Test fun aParcelStartsClosed() = startsClosed(Way("t6", listOf("Desk lamp", "6071", "Amazon"), page = detailPage("m6")))
    @Test fun aTicketStartsClosed() = startsClosed(Way("t7", listOf("Pune", "Deccan Queen", "0000000123", "000 0000 123"), page = detailPage("m7")))
    @Test fun aScamStartsClosed() = startsClosed(Way("t10", listOf("BLOCKED today", "kyc-update", "90000 00091"), page = detailPage("m10")))
    @Test fun aPersonsMessageStartsClosed() = startsClosed(Way("t2", listOf("Best news", "Aai", "90000 00001"), page = detailPage("m2d")))

    // ---------- open, then locked ----------

    @Test fun theChatCloses() = closesOverIt(aai())
    @Test fun theCopyMenuCloses() = closesOverIt(aai { hold("Best news") })
    @Test fun copyAPartCloses() = closesOverIt(aai { hold("Best news"); tap("Copy a part"); await("Copy", part = false) })
    @Test fun forwardCloses() = closesOverIt(aai { hold("Best news"); tap("Forward"); await("Forward to") })
    @Test fun remindMeCloses() = closesOverIt(aai { tap("Remind me at", part = true); await("Previous month") })
    @Test fun attachCloses() = closesOverIt(aai { tap("Attach"); await("Schedule send") })
    @Test fun findCloses() = closesOverIt(aai { tap("More"); await("Search in this chat"); tap("Search in this chat"); type("cake") })
    @Test fun thePeopleOfAGroupClose() = closesOverIt(Way("t11", listOf("after New Year", "Book Club", "Kabir", "Neha"), page = chatPage("t11"), open = { tap("Book Club", part = true); await("Kabir Shah") }))
    @Test fun aLinkCloses() = closesOverIt(
        Way("t10", listOf("BLOCKED today", "kyc-update"), page = detailPage("m10"), open = {
            tap("Link blocked", part = true)
            await("Open link?")
        }),
    )
    @Test fun aDraftCloses() = closesOverIt(aai { type("puran poli for two") })
    @Test fun thePaymentCloses() = closesOverIt(payment())
    @Test fun correctCloses() = closesOverIt(payment { tap("Correct the details"); await("Save") })
    @Test fun spendingCloses() = closesOverIt(payment { tap("Groceries", part = true); await("Entertainment") })
    @Test fun whyCloses() = closesOverIt(payment { tap("Why is this in", part = true) })
    @Test fun theMenuOfAMessageCloses() = closesOverIt(payment { tap("More"); await("Open the chat") })
    @Test fun aReportCloses() = closesOverIt(Way("t10", listOf("BLOCKED today", "kyc-update"), page = detailPage("m10"), open = { tap("Report"); await("Report to 1909") }))

    @Test fun aPictureCloses() {
        val file = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "lock.png")
        file.outputStream().use { Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFF0000.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val chat = person("s2", "Isha Rao")
        val message = Message(MessageId("s-1"), chat.id, "+91 90000 00042", "From the hill", at(25, 9, 1), false, state = DeliveryState.NONE, simId = SimId(1), parts = listOf(MessagePart("p1", "image/png", Uri.fromFile(file).toString(), "lock.png", file.length(), 60, 60)))
        closesOverIt(
            Way("s2", listOf("From the hill", "Photo", "Isha Rao", "Share"), { OneChat(graph(), chat, listOf(message)) }, chatPage("s2"), open = {
                rule.waitUntil(6_000) { Thread.sleep(20); everything().contains("Photo") }
                rule.onAllNodes(named("Photo") and tappable).onFirst().performClick()
                await("Share")
            }),
        )
    }

    // ---------- drawing, the time away, and the unlock ----------

    private fun picture(name: String): Bitmap {
        val file = File("build/outputs/roborazzi/lock_$name.png")
        rule.onAllNodes(isRoot()).onFirst().captureRoboImage(file.path)
        return BitmapFactory.decodeFile(file.path).also { file.delete() }
    }

    @Test fun theFirstFrameAfterTheLockIsTheLockedPage() {
        val way = aai()
        stage(way)
        val graph = lockedGraph(way, setOf(LockScope.MONEY, LockScope.CHOSEN_CHATS))
        shown = 0 to graph
        await("Best news")
        val open = picture("open")
        rule.mainClock.autoAdvance = false
        graph.lock.lockNow()
        frame()
        val first = picture("first")
        repeat(20) { frame() }
        assertFalse(first.sameAs(open))
        assertTrue("the first frame shows more than the locked page", first.sameAs(picture("later")))
    }

    @Test fun aLockThatClosesWhileTheAppIsAwayIsKnownBeforeItComesBack() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val way = aai()
        val graph = lockedGraph(way, setOf(LockScope.MONEY, LockScope.CHOSEN_CHATS))
        rule.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { AppTheme(Light) { way.page(graph) } } }
        await("Best news")
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        graph.lock.lockNow()
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        repeat(5) { quiet(way, "back, frame $it"); frame() }
    }

    @Test fun eachLockIsOpenedByItself() {
        val way = aai()
        stage(way)
        val graph = lockedGraph(way, locks.toSet())
        graph.lock.lockNow()
        shown = 0 to graph
        await("This chat is locked")
        tap("Unlock")
        assertTrue(graph.lock.unlocked(LockScope.WHOLE_APP).value)
        assertFalse(graph.lock.unlocked(LockScope.CHOSEN_CHATS).value)
        quiet(way, "only the app is open")
        tap("Unlock")
        await("Best news")
        assertFalse("Money still asks", graph.lock.unlocked(LockScope.MONEY).value)
    }

    @Test fun aLockedMessageStaysUnread() {
        val way = Way("t2", aai, page = detailPage("m2e"))
        val graph = lockedGraph(way, setOf(LockScope.CHOSEN_CHATS))
        stage(way)
        assertFalse(now(graph.messages.message(MessageId("m2e")))!!.read)
        graph.lock.lockNow()
        shown = 0 to graph
        await("This chat is locked")
        assertFalse("read behind the lock", now(graph.messages.message(MessageId("m2e")))!!.read)
        tap("Unlock")
        rule.waitUntil(6_000) { now(graph.messages.message(MessageId("m2e")))!!.read }
    }

    @Test fun aLockedGroupIsNotInTheListOfPeople() {
        val way = Way("t11", listOf("Book Club"), page = { NewMessageScreen(it, freshNav) })
        stage(way)
        mixes.forEachIndexed { i, mix ->
            val graph = lockedGraph(way, mix)
            graph.lock.lockNow()
            shown = i to graph
            await("Rohan Kulkarni")
            if (mix.page(way) != null) quiet(way, "$mix")
            mix.forEach(graph.lock::unlock)
            await("Book Club")
        }
    }
}
