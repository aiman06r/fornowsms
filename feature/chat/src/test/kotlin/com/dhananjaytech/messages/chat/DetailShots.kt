package com.dhananjaytech.messages.chat

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import com.dhananjaytech.messages.testing.intoView
import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.settings.MoneySettings
import org.junit.Test
import org.robolectric.annotation.Config

/** Pictures of every detail page, to compare with the prototype. */
class DetailShots : Stage() {
    private fun page(id: String, wait: String, name: String, spec: DesignSpec = Light, now: Long? = null) {
        detail(id, graph(now = now), spec)
        await(wait)
        shoot(name)
    }

    @Test fun payment() = page("m3", "Balance after this", "payment")
    @Test fun paymentDark() = page("m3", "Balance after this", "payment_dark", Dark)
    @Test fun paymentBlack() = page("m3", "Balance after this", "payment_black", Black)
    @Test fun paymentBig() = page("m3", "DMart", "payment_big", Big)
    @Test @Config(qualifiers = "en-rIN-w320dp-h640dp-xhdpi") fun paymentSmall() = page("m3", "DMart", "payment_320")
    @Test @Config(qualifiers = "en-rIN-w844dp-h390dp-land-xhdpi") fun paymentWide() = page("m3", "DMart", "payment_landscape")
    @Test fun income() = page("m13", "Salary", "income")
    @Test fun bill() = page("m4", "Mark as paid", "bill")
    @Test fun billDark() = page("m4", "Mark as paid", "bill_dark", Dark)
    @Test fun billBig() = page("m4", "Tata Power", "bill_big", Big)
    @Test fun cardBill() = page("m9", "Minimum due", "bill_card")
    @Test fun paidBill() = page("m15", "Not paid yet", "bill_paid")
    @Test fun code() = page("m1", "Delete codes automatically", "otp")
    @Test fun codeDark() = page("m1", "Delete codes automatically", "otp_dark", Dark)
    @Test fun codeBig() = page("m1", "Copy", "otp_big", Big)
    @Test fun train() = page("m7", "Copy PNR", "train")
    @Test fun trainDark() = page("m7", "Copy PNR", "train_dark", Dark)
    @Test fun trainBig() = page("m7", "Deccan Queen", "train_big", Big)
    @Test fun trainOnTheDay() = page("m7", "44 min left", "train_day", now = at(26, 9, 41))
    @Test fun trainBeforeItLeaves() = page("m7", "Today", "train_morning", now = at(26, 6, 30))
    @Test fun parcel() = page("m6", "Mark as delivered", "parcel")
    @Test fun parcelDark() = page("m6", "Mark as delivered", "parcel_dark", Dark)
    @Test fun parcelBig() = page("m6", "Desk lamp", "parcel_big", Big)
    @Test fun film() = page("m16", "Seats", "film")
    @Test fun doctor() = page("m17", "Dr Mehta", "doctor")
    @Test fun offer() = page("m12", "FEAST60", "offer")
    @Test fun scam() = page("m10", "Not a scam", "scam")
    @Test fun scamDark() = page("m10", "Not a scam", "scam_dark", Dark)
    @Test fun scamBig() = page("m10", "Likely a scam", "scam_big", Big)
    @Test fun scamBigText() {
        detail("m10", spec = Big)
        await("Link blocked")
        rule.onNode(named("Not a scam")).intoView()
        shoot("scam_big_text")
    }
    @Test fun scam130() = page("m10", "Likely a scam", "scam_130", Larger)
    @Test fun payment130() = page("m3", "DMart", "payment_130", Larger)
    @Test fun bill130() = page("m4", "Tata Power", "bill_130", Larger)
    @Test fun code130() = page("m1", "Copy", "otp_130", Larger)
    @Test fun train130() = page("m7", "Deccan Queen", "train_130", Larger)
    @Test fun parcel130() = page("m6", "Desk lamp", "parcel_130", Larger)
    @Test fun offerDark() = page("m12", "FEAST60", "offer_dark", Dark)
    @Test fun filmDark() = page("m16", "Seats", "film_dark", Dark)

    @Test fun theBackOfATicketIsTheSms() {
        detail("m7")
        await("Copy PNR")
        fun turn(label: String) {
            val action = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
                .flatMap { it.config[SemanticsActions.CustomActions] }.first { it.label == label }
            rule.runOnUiThread { action.action() }
            rule.waitForIdle()
        }
        fun texts() = rule.onAllNodes(named("PNR 0000000123, Train 12124", true)).fetchSemanticsNodes().size
        val before = texts()
        turn("Show the SMS")
        rule.waitUntil(6_000) { texts() == before + 1 }
        shoot("train_back")
        turn("Show the ticket")
        rule.waitUntil(6_000) { texts() == before }
    }

    /** The red mark over two lines, before a full stop, a letter and a comma. */
    private fun scamMarks(name: String, spec: DesignSpec) {
        val chat = company("i1", "Sample sender", "VM-SAMPLE-S", CategoryId.SPAM)
        val body = "Your account is BLOCKED today and all of your money is at risk today. Reply with your PIN, now."
        val words = listOf("BLOCKED today and all of your money is at risk today", "PIN")
        val message = companyMessage("i-1", chat, body, null, MessageKind.SCAM)
        val insight = message.insight!!.copy(scamReasons = listOf(ScamReason.URGENT_THREAT), scamSpans = words.map { body.indexOf(it) until body.indexOf(it) + it.length })
        detail("i-1", OneChat(graph(), chat, listOf(message.copy(insight = insight))), spec)
        await("Likely a scam")
        shoot(name)
    }

    @Test fun scamTwoLines() = scamMarks("scam_lines", Light)
    @Test fun scamTwoLinesDark130() = scamMarks("scam_lines_dark_130", Dark.copy(textScale = 1.3f))
    @Test fun spam() = page("m18", "Not spam", "spam")
    @Test fun plain() = page("m8", "Copy text", "plain")
    @Test fun gone() = page("no-such-message", "no longer here", "detail_gone")

    @Test fun hiddenAmounts() {
        detail("m3", graph(Proto.copy(money = MoneySettings(hideAmounts = true))))
        await("DMart")
        shoot("payment_hidden")
    }

    @Test fun why() {
        detail("m3")
        await("Why is this in")
        tap("Why is this in Transactions?")
        shoot("why")
    }

    @Test fun categories() {
        detail("m3")
        await("Groceries")
        tap("Groceries", part = true)
        await("Entertainment")
        shoot("category")
    }

    @Test fun categoriesBig() {
        detail("m3", spec = Big)
        await("Groceries")
        tap("Groceries", part = true)
        await("Travel")
        shoot("category_big")
    }

    @Test fun correct() {
        detail("m3")
        await("Correct the details")
        tap("Correct the details")
        await("Save")
        shoot("fix")
    }

    @Test fun correctTrip() {
        detail("m7")
        await("Correct the details")
        tap("Correct the details")
        await("Save")
        shoot("fix_trip")
    }

    @Test fun report() {
        detail("m10")
        await("Report")
        tap("Report")
        await("Report to 1909")
        shoot("report")
    }

    @Test fun move() {
        detail("m3")
        await("DMart")
        tap("Move")
        await("Move to another tab")
        shoot("move")
    }

    private fun invented(name: String, wait: String, title: String, body: String, detail: Detail?, spec: DesignSpec = Light, category: CategoryId = CategoryId.TRAVEL, kind: MessageKind = MessageKind.TRAVEL, confidence: Float = 0.96f) {
        val chat = company("i1", title, "VM-SAMPLE-S", category)
        detail("i-1", OneChat(graph(), chat, listOf(companyMessage("i-1", chat, body, detail, kind, Why(WhyCode.TICKET, "Booking"), confidence))), spec)
        await(wait)
        shoot(name)
    }

    private val flight = Detail.Trip(Detail.Trip.Mode.FLIGHT, "6E 0000", "IndiGo", "Mumbai", "Bengaluru", at(27, 23, 10), at(28, 0, 55), listOf("14C"), "ABC123", "Delayed")

    @Test fun flight() = invented("flight", "Flight ticket", "IndiGo", "Booking ABC123: 6E 0000 BOM-BLR 27 Dec 23:10 is delayed.", flight)
    @Test fun flightDark() = invented("flight_dark", "Flight ticket", "IndiGo", "Booking ABC123: 6E 0000 BOM-BLR 27 Dec 23:10 is delayed.", flight, Dark)

    @Test fun bus() = invented(
        "bus", "Bus ticket", "Sample Travels", "Booking T000: Pune to Goa, 28 Dec 21:30, seats L4, L5.",
        Detail.Trip(Detail.Trip.Mode.BUS, "MH 00 AB 0000", "Sample Travels", "Pune", "Goa", at(28, 21, 30), null, listOf("L4", "L5"), "T000", "Confirmed"),
    )

    @Test fun waitingList() = invented(
        "train_waiting", "Waiting list 12", "IRCTC", "Booking 0000000456 WL 12.",
        Detail.Trip(Detail.Trip.Mode.TRAIN, "11007", null, "Mumbai CSMT", "Thiruvananthapuram Central", at(30, 7, 10), at(31, 14, 0), emptyList(), "0000000456", "Waitlist 12"),
    )

    @Test fun cab() = invented("cab", "Number plate", "Uber", "Your cab MH 00 CD 0000 is arriving.", Detail.Trip(Detail.Trip.Mode.CAB, "MH 00 CD 0000", null, null, null, null, null, emptyList(), null, "Arriving"))

    @Test fun lateParcel() = invented(
        "parcel_delayed", "Delayed", "Flipkart", "Booking: your headphones are delayed. New date 27 Dec.",
        Detail.Parcel("Headphones", "Flipkart", "TRK000000", Detail.Parcel.Stage.DELAYED, at(27, 9, 0), null), category = CategoryId.ORDERS, kind = MessageKind.ORDER,
    )

    @Test fun deliveredParcel() = invented(
        "parcel_delivered", "Delivered", "Flipkart", "Booking: your headphones were delivered.",
        Detail.Parcel("Headphones", "Flipkart", "TRK000000", Detail.Parcel.Stage.DELIVERED, null, null), category = CategoryId.ORDERS, kind = MessageKind.ORDER,
    )

    @Test fun failedPayment() = invented(
        "payment_failed", "Failed", "Sample Bank", "Booking payment of Rs 450 to Sample Store failed.",
        Detail.Transaction(rupees(450), false, "Sample Store and Very Long Name of a Shop Private Limited", "0000", null, null, null, "shopping", "REF000000", Detail.Transaction.Status.FAILED), category = CategoryId.MONEY, kind = MessageKind.TRANSACTION,
    )

    @Test fun hindiAndUnsure() = invented(
        "detail_hindi", "Copy text", "बिजली विभाग", "प्रिय ग्राहक, आपके क्षेत्र में कल सुबह 10 से दोपहर 2 बजे तक बिजली बंद रहेगी। असुविधा के लिए खेद है।", null, category = CategoryId.PERSONAL, kind = MessageKind.SERVICE, confidence = 0.4f,
    )
}
