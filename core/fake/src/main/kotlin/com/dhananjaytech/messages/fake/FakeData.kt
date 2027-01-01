package com.dhananjaytech.messages.fake

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.ReminderHint
import com.dhananjaytech.messages.intel.ScamReason
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import com.dhananjaytech.messages.model.AccountId
import com.dhananjaytech.messages.model.AccountKind
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationId
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.MessageId
import com.dhananjaytech.messages.model.MoneyAccount
import com.dhananjaytech.messages.model.MoneyEntry
import com.dhananjaytech.messages.model.NotRecognised
import com.dhananjaytech.messages.model.Participant
import com.dhananjaytech.messages.model.Reminder
import com.dhananjaytech.messages.model.ReminderAlert
import com.dhananjaytech.messages.model.ReminderId
import com.dhananjaytech.messages.model.ReminderKind
import com.dhananjaytech.messages.model.Repeat
import com.dhananjaytech.messages.model.RuleCondition
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.SimId
import com.dhananjaytech.messages.model.SortRule
import com.dhananjaytech.messages.model.argb
import com.dhananjaytech.messages.model.defaultSimColour
import java.time.ZoneId
import java.time.ZonedDateTime

/*
 * The dummy data. Every person, number, amount, code and link is invented.
 * "Now" is Friday 25 December 2026, 9:41 AM in India.
 */
object FakeData {
    const val ZONE = "Asia/Kolkata"

    fun time(year: Int, month: Int, day: Int, hour: Int = 0, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZoneId.of(ZONE)).toInstant().toEpochMilli()

    /** A time in December 2026. */
    fun dec(day: Int, hour: Int = 0, minute: Int = 0): Long = time(2026, 12, day, hour, minute)

    val NOW: Long = dec(25, 9, 41)

    val AIRTEL = SimId(1)
    val JIO = SimId(2)
    val SCHOOL = CategoryId("school")

    val sims = listOf(
        Sim(AIRTEL, slot = 0, carrier = "Airtel", label = "Personal", colour = defaultSimColour(0), number = "+91 90000 00010"),
        Sim(JIO, slot = 1, carrier = "Jio", label = "Work", colour = defaultSimColour(1), number = "+91 90000 00020"),
    )

    val categories = listOf(
        Category(CategoryId.ALL, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFF5A48E0), iconKey = "all"),
        Category(CategoryId.PERSONAL, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFF4F7EC4), iconKey = "personal"),
        Category(CategoryId.MONEY, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFF147538), iconKey = "money"),
        Category(CategoryId.OTP, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFFB7791F), iconKey = "otp"),
        Category(CategoryId.BILLS, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFFC2571A), iconKey = "bills"),
        Category(CategoryId.TRAVEL, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFF0E8F8E), iconKey = "travel"),
        Category(CategoryId.ORDERS, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFF8A5A2B), iconKey = "orders"),
        Category(CategoryId.HEALTH, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFFDC2626), iconKey = "health", spendCategory = "health"),
        Category(CategoryId.FOOD, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFFF43F5E), iconKey = "food", spendCategory = "food"),
        Category(CategoryId.SERVICES, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFF4F46E5), iconKey = "services"),
        Category(CategoryId.OFFERS, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFFB0467F), iconKey = "offers"),
        Category(SCHOOL, name = "School", origin = CategoryOrigin.OWN, colour = argb(0xFF6E62D9), iconKey = "education"),
        Category(CategoryId.SPAM, origin = CategoryOrigin.BUILT_IN, colour = argb(0xFF6B7080), iconKey = "spam"),
    )

    val rules = listOf(SortRule("rule-school", SCHOOL, listOf(RuleCondition.SenderContains("GVSCHL"))))

    val quickReplies = listOf("On my way", "Will call you", "Which cake?")

    private fun rupees(amount: Double) = Money(Math.round(amount * 100))

    private fun sender(raw: String, brand: String?): SenderInfo {
        val parts = raw.split("-")
        val header = parts.size == 3
        val suffix = when (parts.last().takeIf { header }) {
            "P" -> SenderSuffix.PROMOTIONAL
            "S" -> SenderSuffix.SERVICE
            "T" -> SenderSuffix.TRANSACTIONAL
            "G" -> SenderSuffix.GOVERNMENT
            else -> SenderSuffix.NONE
        }
        return SenderInfo(raw, if (header) parts[1].uppercase() else raw.filter { it.isDigit() || it == '+' }, brand, suffix, isPhoneNumber = !header)
    }

    private val conversations = mutableListOf<Conversation>()
    private val messages = mutableListOf<Message>()

    /** One row of data.js `threads`: a conversation with its newest message. */
    private fun thread(
        n: Int, title: String, address: String, category: CategoryId, sim: SimId, at: Long, unread: Boolean, text: String,
        kind: MessageKind, whyCode: WhyCode, why: String?, detail: Detail? = null, brand: String? = null,
        conversationKind: ConversationKind = ConversationKind.COMPANY, pinned: Boolean = false, starred: Boolean = false,
        scam: List<ScamReason> = emptyList(), scamWords: List<String> = emptyList(), links: List<String> = emptyList(),
        hint: ReminderHint? = null, replies: List<String> = emptyList(), people: List<Participant>? = null, writer: String? = null, topic: String? = null,
    ) {
        val id = ConversationId("t$n")
        val reason = listOf(Why(whyCode, why))
        val info = sender(address, brand)
        val person = conversationKind != ConversationKind.COMPANY
        conversations += Conversation(
            id = id, title = title, kind = conversationKind,
            participants = people ?: listOf(Participant(address, title.takeIf { person }, isSavedContact = person)),
            senderIds = listOf(address), groupKey = info.groupKey.takeIf { !person }, category = category, last = null,
            pinned = pinned, canReply = person, why = reason,
        )
        messages += Message(
            id = MessageId("m$n"), conversationId = id, address = address, body = text, at = at, senderName = writer, simId = sim,
            read = !unread, starred = starred,
            insight = SmsInsight(
                kind = kind, confidence = 0.96f, sender = info, detail = detail, scamReasons = scam,
                scamSpans = scamWords.mapNotNull { w -> text.indexOf(w).takeIf { it >= 0 }?.let { it until it + w.length } },
                links = links, reminderHint = hint, quickReplies = replies, why = reason, engineVersion = 1, topic = topic,
            ),
        )
    }

    private fun chat(n: String, at: Long, text: String, mine: Boolean, read: Boolean = true) {
        messages += Message(
            id = MessageId("m2$n"), conversationId = ConversationId("t2"), address = "+91 90000 00001", body = text, at = at,
            outgoing = mine, state = if (mine) DeliveryState.DELIVERED else DeliveryState.NONE, simId = AIRTEL, read = read,
        )
    }

    init {
        val person = ConversationKind.PERSON
        thread(1, "HDFC Bank", "VM-HDFCBK-T", CategoryId.OTP, AIRTEL, dec(25, 9, 40), true,
            "482916 is your OTP for Rs 2,499.00 at MYNTRA on card ending 4821. Valid for 5 minutes. Do not share it with anyone.",
            MessageKind.OTP, WhyCode.OTP_CODE, "482916", brand = "HDFC Bank",
            detail = Detail.Otp("482916", "Myntra", rupees(2499.0), NOW + 252_000))
        thread(2, "Aai", "+91 90000 00001", CategoryId.PERSONAL, AIRTEL, dec(25, 9, 32), true,
            "Reach by 1, everyone is coming for lunch 🎄", MessageKind.PERSONAL, WhyCode.SAVED_CONTACT, null,
            conversationKind = person, pinned = true, hint = ReminderHint(dec(25, 12, 15), 0, 10), replies = quickReplies)
        chat("a", dec(24, 20, 10), "Are you coming home tomorrow?", mine = false)
        chat("b", dec(24, 20, 14), "Yes! Taking the morning off", mine = true)
        chat("c", dec(24, 20, 15), "Good. I am making puran poli", mine = false)
        chat("d", dec(24, 20, 16), "Best news of the week ❤️", mine = true)
        chat("e", dec(25, 9, 30), "Can you bring a cake on the way?", mine = false, read = false)
        thread(3, "HDFC Bank", "VM-HDFCBK-T", CategoryId.MONEY, AIRTEL, dec(25, 9, 18), true,
            "Rs 1,856.00 debited from A/c XX4821 to DMART on 25-12-26. Avl bal Rs 1,73,144.00.",
            MessageKind.TRANSACTION, WhyCode.MONEY_DONE, "Rs 1,856.00", brand = "HDFC Bank",
            detail = Detail.Transaction(rupees(1856.0), false, "DMart", "4821", "Account", rupees(173144.0), dec(25, 9, 18), "groceries", null))
        thread(4, "Tata Power", "AD-TATAPW-S", CategoryId.BILLS, AIRTEL, dec(25, 8, 55), true,
            "Your electricity bill of Rs 2,084 for Dec is due on 28-12-2026. Consumer no. XXXX3310.",
            MessageKind.BILL, WhyCode.BILL_DUE, "due on", brand = "Tata Power",
            detail = Detail.Bill("Tata Power", rupees(2084.0), null, dec(28), "3310", "electricity"))
        thread(5, "Rohan Kulkarni", "+91 90000 00002", CategoryId.PERSONAL, JIO, dec(25, 8, 41), true,
            "Sent you the final deck. Can you check slide 7 before Monday?", MessageKind.PERSONAL, WhyCode.SAVED_CONTACT,
            null, conversationKind = person, replies = listOf("Will check today", "Send it again?", "Looks good"))
        thread(6, "Amazon", "JD-AMAZON-S", CategoryId.ORDERS, JIO, dec(25, 8, 20), true,
            "Out for delivery: your order with Desk lamp arrives today by 7 PM. Share delivery code 6071 only at the door.",
            MessageKind.ORDER, WhyCode.PARCEL, "Out for delivery", brand = "Amazon",
            detail = Detail.Parcel("Desk lamp", "Amazon", null, Detail.Parcel.Stage.OUT_FOR_DELIVERY, dec(25, 19, 0), "6071"))
        thread(7, "IRCTC", "AX-IRCTCi-S", CategoryId.TRAVEL, AIRTEL, dec(25, 8, 2), true,
            "PNR 0000000123, Train 12124, 26-12-26, PUNE to CSMT, Dep 07:15, C2 41 CNF.",
            MessageKind.TRAVEL, WhyCode.TICKET, "0000000123", brand = "IRCTC",
            detail = Detail.Trip(Detail.Trip.Mode.TRAIN, "12124", "Deccan Queen", "Pune", "Mumbai CSMT", dec(26, 7, 15), dec(26, 10, 25), listOf("C2 41"), "0000000123", "Confirmed"))
        thread(8, "Green Valley School", "CP-GVSCHL-S", SCHOOL, AIRTEL, dec(24, 16, 5), true,
            "Annual day photos are ready. School reopens on 4 January at 8:00 AM.",
            MessageKind.SERVICE, WhyCode.RULE, "GVSCHL")
        thread(9, "SBI Card", "BZ-SBICRD-S", CategoryId.BILLS, JIO, dec(24, 14, 30), true,
            "Statement for card ending 7702: total due Rs 14,320.00, minimum due Rs 716.00, pay by 02-01-2027.",
            MessageKind.BILL, WhyCode.BILL_DUE, "total due", brand = "SBI Card",
            detail = Detail.Bill("SBI Card", rupees(14320.0), rupees(716.0), time(2027, 1, 2), "7702", "credit_card_bill"))
        thread(10, "Unknown sender", "+91 90000 00091", CategoryId.SPAM, JIO, dec(24, 13, 12), true,
            "Dear customer your bank a/c will be BLOCKED today. Update KYC now: http://kyc-update.example/verify",
            MessageKind.SCAM, WhyCode.SCAM_PERSONAL_NUMBER, "+91 90000 00091",
            scam = listOf(ScamReason.PERSONAL_NUMBER_AS_COMPANY, ScamReason.LINK_NOT_FROM_SENDER, ScamReason.URGENT_THREAT),
            scamWords = listOf("BLOCKED today", "http://kyc-update.example/verify"), links = listOf("http://kyc-update.example/verify"))
        thread(11, "Book Club", "+91 90000 00003", CategoryId.PERSONAL, AIRTEL, dec(24, 12, 40), false,
            "Let's start the new one after New Year", MessageKind.PERSONAL, WhyCode.GROUP_OF_CONTACTS, null,
            conversationKind = ConversationKind.GROUP, writer = "Neha",
            people = listOf("Neha Joshi" to 3, "Rohan Kulkarni" to 2, "Isha Rao" to 4, "Kabir Shah" to 5, "Meera Nair" to 6, "Dev Patil" to 7)
                .map { (name, n) -> Participant("+91 90000 0000$n", name, isSavedContact = true) })
        thread(12, "Swiggy", "VK-SWIGGY-P", CategoryId.OFFERS, AIRTEL, dec(24, 11, 15), true,
            "Festive treat! 60% OFF up to Rs 120 with code FEAST60. Valid till 31 Dec. T&C apply.",
            MessageKind.OFFER, WhyCode.PROMOTIONAL_SENDER, "VK-SWIGGY-P", brand = "Swiggy",
            detail = Detail.Offer("60% off up to ₹120", "FEAST60", dec(31, 23, 59)))
        thread(13, "ICICI Bank", "JM-ICICIB-T", CategoryId.MONEY, JIO, dec(24, 10, 2), true,
            "Rs 92,500.00 credited to A/c XX0093 on 24-12-26. Info: SALARY DEC. Avl bal Rs 1,18,240.00.",
            MessageKind.TRANSACTION, WhyCode.MONEY_DONE, "Rs 92,500.00", brand = "ICICI Bank",
            detail = Detail.Transaction(rupees(92500.0), true, "Salary", "0093", "Account", rupees(118240.0), dec(24, 10, 2), "salary", null))
        thread(14, "Neha Joshi", "+91 90000 00003", CategoryId.PERSONAL, AIRTEL, dec(23, 18, 22), false,
            "Flat 402, Example House, Lane 5. Ring twice!", MessageKind.PERSONAL, WhyCode.SAVED_CONTACT, null,
            conversationKind = person, starred = true)
        thread(15, "Airtel", "AT-AIRTEL-S", CategoryId.BILLS, AIRTEL, dec(23, 10, 20), false,
            "Payment of Rs 799 received for your Airtel postpaid number. Thank you.",
            MessageKind.BILL, WhyCode.BILL_PAID, "Payment of Rs 799 received", brand = "Airtel",
            detail = Detail.Bill("Airtel", rupees(799.0), null, dec(23), null, "recharge", paid = true))
        thread(16, "BookMyShow", "VM-BMSHOW-S", CategoryId.TRAVEL, AIRTEL, dec(23, 9, 5), false,
            "Booking confirmed: The Last Monsoon, 27 Dec 6:30 PM, Screen 3, seats F11 F12.",
            MessageKind.TRAVEL, WhyCode.TICKET, "Booking confirmed", brand = "BookMyShow",
            detail = Detail.Event("The Last Monsoon", "City Mall, Screen 3", dec(27, 18, 30), listOf("F11", "F12"), null))
        thread(17, "Apollo Clinic", "AD-APOLLO-S", CategoryId.HEALTH, AIRTEL, dec(22, 17, 45), false,
            "Appointment confirmed with Dr Mehta on 29 Dec at 11:00 AM.",
            MessageKind.APPOINTMENT, WhyCode.APPOINTMENT, "Appointment confirmed", brand = "Apollo Clinic", topic = "health",
            detail = Detail.Event("Dr Mehta", "Apollo Clinic", dec(29, 11, 0), emptyList(), null))
        thread(18, "Loan offer", "TX-LOANQK-P", CategoryId.SPAM, JIO, dec(22, 12, 10), true,
            "Pre-approved loan of Rs 5,00,000! No documents. Reply YES now.",
            MessageKind.SPAM, WhyCode.SPAM_TOPIC, "Pre-approved loan")
        thread(20, "Swiggy", "VK-SWIGGY-S", CategoryId.FOOD, AIRTEL, dec(21, 20, 40), false,
            "Delivered: your order from Example Kitchen. Enjoy your meal!",
            MessageKind.ORDER, WhyCode.PARCEL, "Delivered", brand = "Swiggy", topic = "food",
            detail = Detail.Parcel("Example Kitchen", "Swiggy", null, Detail.Parcel.Stage.DELIVERED, null, null))
        thread(21, "City Diagnostics", "AD-CITYDG-S", CategoryId.HEALTH, AIRTEL, dec(21, 10, 15), false,
            "The report of your blood test is ready. Collect it at the lab until 6 PM.",
            MessageKind.SERVICE, WhyCode.SERVICE_SENDER, "AD-CITYDG-S", topic = "health")
    }

    private fun message(n: Int) = messages.first { it.id == MessageId("m$n") }

    private val hdfc = AccountId("hdfc-4821")
    private val icici = AccountId("icici-0093")
    private val sbiCard = AccountId("sbi-7702")

    val accounts = listOf(
        MoneyAccount(hdfc, "HDFC Bank", AccountKind.SAVINGS, "4821", balance = rupees(173144.0), asOf = dec(25, 9, 18), simId = AIRTEL),
        MoneyAccount(icici, "ICICI Bank", AccountKind.SALARY, "0093", balance = rupees(118240.0), asOf = dec(24, 10, 2), simId = JIO),
        MoneyAccount(sbiCard, "SBI Card", AccountKind.CREDIT_CARD, "7702", due = rupees(14320.0), limit = rupees(150000.0), asOf = dec(24, 14, 30), simId = JIO),
    )

    private fun entry(id: String, conversation: Int, account: AccountId, amount: Double, to: String, at: Long, category: String) =
        MoneyEntry(MessageId(id), ConversationId("t$conversation"), account, rupees(kotlin.math.abs(amount)), amount > 0, to, at, category)

    val entries = listOf(
        entry("m3", 3, hdfc, -1856.0, "DMart", dec(25, 9, 18), "groceries"),
        entry("m13", 13, icici, 92500.0, "Salary", dec(24, 10, 2), "salary"),
        entry("x1", 3, hdfc, -459.0, "Swiggy", dec(24, 13, 15), "food"),
        entry("m15", 15, hdfc, -799.0, "Airtel", dec(23, 10, 20), "recharge"),
        entry("x2", 3, hdfc, -284.0, "Uber", dec(23, 8, 50), "transport"),
    )

    val notRecognised = listOf(
        NotRecognised(
            Message(MessageId("x3"), ConversationId("t19"), "VK-COOPBK-S", "Txn alert ref 0091 amt 640 dr sb/33", dec(22, 11, 30), simId = AIRTEL),
            "Co-op Bank",
        ),
    )

    private val nine = 9 * 60
    val reminders = listOf(
        Reminder(ReminderId("r1"), ReminderKind.BILL, "Tata Power", dec(28), amount = rupees(2084.0), repeat = Repeat.MONTHLY,
            alerts = listOf(ReminderAlert(1, nine)), sourceMessageId = MessageId("m4"), detail = message(4).insight?.detail),
        Reminder(ReminderId("r2"), ReminderKind.CARD, "SBI Card 7702", time(2027, 1, 2), amount = rupees(14320.0), minimumDue = rupees(716.0),
            repeat = Repeat.MONTHLY, alerts = listOf(ReminderAlert(3, nine)), sourceMessageId = MessageId("m9"), detail = message(9).insight?.detail),
        Reminder(ReminderId("r3"), ReminderKind.TRAIN, "Pune to Mumbai CSMT", dec(26, 7, 15), allDay = false, note = "12124, C2 41",
            sourceMessageId = MessageId("m7"), detail = message(7).insight?.detail),
        Reminder(ReminderId("r4"), ReminderKind.FILM, "The Last Monsoon", dec(27, 18, 30), allDay = false, note = "Screen 3, F11 F12",
            sourceMessageId = MessageId("m16"), detail = message(16).insight?.detail),
        Reminder(ReminderId("r5"), ReminderKind.DOCTOR, "Dr Mehta, Apollo Clinic", dec(29, 11, 0), allDay = false,
            sourceMessageId = MessageId("m17"), detail = message(17).insight?.detail),
        Reminder(ReminderId("r6"), ReminderKind.PARCEL, "Desk lamp", dec(25, 19, 0), allDay = false, note = "Delivery code 6071",
            sourceMessageId = MessageId("m6"), detail = message(6).insight?.detail),
        Reminder(ReminderId("r7"), ReminderKind.OWN, "Renew bike insurance", time(2027, 1, 10), amount = rupees(1640.0),
            alerts = listOf(ReminderAlert(1, nine))),
        Reminder(ReminderId("r8"), ReminderKind.BILL, "Airtel", dec(23), amount = rupees(799.0), repeat = Repeat.MONTHLY, done = true,
            doneAt = dec(23, 10, 20), sourceMessageId = MessageId("m15"), paidByMessageId = MessageId("m15"), detail = message(15).insight?.detail),
    ).map { it.copy(byApp = it.sourceMessageId != null) }

    internal fun db() = FakeDb(conversations.toList(), messages.toList(), categories, rules, reminders, accounts, entries, notRecognised)
}
