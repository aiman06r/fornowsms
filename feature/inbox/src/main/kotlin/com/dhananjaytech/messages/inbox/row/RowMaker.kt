package com.dhananjaytech.messages.inbox.row

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.dhananjaytech.messages.design.R as DesignR
import com.dhananjaytech.messages.design.component.Money
import com.dhananjaytech.messages.design.component.SimStyle
import com.dhananjaytech.messages.design.component.TileTint
import com.dhananjaytech.messages.design.component.marked
import com.dhananjaytech.messages.design.text.withPay
import com.dhananjaytech.messages.inbox.R
import com.dhananjaytech.messages.inbox.text.HIDDEN_AMOUNT
import com.dhananjaytech.messages.inbox.text.Words
import com.dhananjaytech.messages.inbox.text.dots
import com.dhananjaytech.messages.inbox.text.signed
import com.dhananjaytech.messages.inbox.text.spaced
import com.dhananjaytech.messages.inbox.text.text
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.Conversation
import com.dhananjaytech.messages.model.ConversationKind
import com.dhananjaytech.messages.model.DeliveryState
import com.dhananjaytech.messages.model.Message
import com.dhananjaytech.messages.model.Sim
import com.dhananjaytech.messages.model.settings.CodeGrouping
import com.dhananjaytech.messages.model.hasCode
import com.dhananjaytech.messages.model.mayHoldCode
import com.dhananjaytech.messages.model.payee
import com.dhananjaytech.messages.model.placeOf
import com.dhananjaytech.messages.model.withCovered
import com.dhananjaytech.messages.model.withCoveredCode
import com.dhananjaytech.messages.model.withoutAmounts
import java.time.LocalDate

/** Below this the engine only guesses. */
private const val SURE = 0.6f

/** The settings that change what a row says. */
internal data class RowPrefs(
    val oneLine: Boolean = false,
    val facts: Boolean = true,
    val headings: Boolean = true,
    val time: Boolean = true,
    val senderId: Boolean = false,
    val hideCodes: Boolean = false,
    val hideAmounts: Boolean = false,
    val scamWarnings: Boolean = true,
    /** Empty when the mark is not shown: one SIM, one SIM chosen, or switched off. */
    val simMarks: List<Sim> = emptyList(),
    /** The whole name of the SIM, not only its letter. */
    val simNames: Boolean = false,
    val keepDays: Int = 30,
    val grouping: CodeGrouping = CodeGrouping.AUTO,
    /** "5 min" instead of the clock for the messages of today. */
    val ago: Boolean = false,
    val ticketMinutes: Int? = null,
    /** The user locks Money, open or not: rows then also know what they say without amounts. */
    val moneyLock: Boolean = false,
    /** The user locks chosen chats, open or not: cards then know which chat they came from. */
    val chatLock: Boolean = false,
)

/** The mark of a SIM. Its name, colour and letters come from [Sim] on every page of the app. */
private val Sim.style: SimStyle get() = SimStyle(label ?: carrier, Color(colour), shortName)
internal fun List<Sim>.styles(): List<SimStyle> = map { it.style }.marked()

/** Turns a conversation into the words of its row. Pure and thread-safe; it runs in the background. */
internal class RowMaker(val words: Words, val today: LocalDate, val prefs: RowPrefs, val categories: List<Category>, private val now: Long = 0) {
    /** The same words for a tab whose rows have another size. */
    fun lines(one: Boolean): RowMaker = if (one == prefs.oneLine) this else RowMaker(words, today, prefs.copy(oneLine = one), categories, now)

    /** The same words without amounts. Null when the user does not lock Money. */
    val quiet: RowMaker? = if (prefs.moneyLock) RowMaker(words, today, prefs.copy(hideAmounts = true, moneyLock = false), categories, now) else null

    private val tabs = categories.associateBy { it.id }
    private val sims = prefs.simMarks.styles().let { styles -> prefs.simMarks.indices.associate { prefs.simMarks[it].id to styles[it] } }

    fun colour(id: CategoryId): Color = tabs[id]?.let { Color(it.colour) } ?: TileTint.Grey

    /** Rows that were written last. A list is read again after each message, but most of its chats are the same as before. */
    private val written = object : LinkedHashMap<Any, Pair<Conversation, RowUi>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<Any, Pair<Conversation, RowUi>>) = size > WRITTEN
    }

    /** The same object again for an equal chat, so the screen has nothing to compare and nothing to draw. */
    fun row(c: Conversation): RowUi {
        val key: Any = c.last?.id ?: c.id
        synchronized(written) { written[key] }?.let { (chat, row) -> if (chat == c) return row }
        return write(c).also { synchronized(written) { written[key] = c to it } }
    }

    private fun write(c: Conversation): RowUi {
        val whole = write(c, brief = false)
        return if ((whole.fact == null && !prefs.oneLine) || c.last?.insight?.detail.let { it !is Detail.Bill && it !is Detail.Trip && it !is Detail.Parcel }) whole else whole.copy(brief = write(c, brief = true))
    }

    private fun write(c: Conversation, brief: Boolean): RowUi {
        val last = c.last
        val said = say(c, brief)
        val sim = last?.simId?.let { sims[it] }
        val pinned = c.pinned && c.binnedAt == null
        fun spoken(said: String) = buildList {
            add(c.title)
            if (prefs.scamWarnings && last?.insight?.kind == MessageKind.SCAM) add(words.get(R.string.inbox_possible_scam))
            add(said)
            if (sim != null) add(sim.name)
            if (last != null) add(words.spokenTime(last.at, today))
            if (c.unreadCount > 0) add(words.count(DesignR.plurals.common_unread_count, c.unreadCount))
            if (pinned) add(words.get(DesignR.string.common_pinned))
            if (last?.starred == true) add(words.get(DesignR.string.common_starred_list))
            if (c.muted) add(words.get(R.string.inbox_muted))
        }.joinToString(", ")
        return RowUi(
            id = c.id, messageId = last?.id, title = c.title, picture = pictureOf(c, tabs[c.category]), snippet = said.text,
            time = if (last == null || !prefs.time) "" else words.rowTime(last.at, today, prefs.headings, now.takeIf { prefs.ago }), spoken = spoken(said.spoken), spokenOld = said.old?.let(::spoken), group = group(last?.at),
            fact = said.fact, sim = sim, simName = prefs.simNames, unread = c.unreadCount, pinned = pinned, muted = c.muted, starred = last?.starred == true, category = c.category,
            phone = c.participants.singleOrNull()?.address?.takeIf { c.kind == ConversationKind.PERSON && it.count(Char::isDigit) >= 3 },
            company = c.kind == ConversationKind.COMPANY, split = c.kind == ConversationKind.COMPANY && !c.canReply,
            daysLeft = c.binnedAt?.let { (prefs.keepDays - (now - it) / DAY).toInt().coerceAtLeast(0) },
            money = last != null && last.isMoney && !(prefs.facts && last.insight?.detail is Detail.Bill && last.insight?.kind == MessageKind.BILL),
            // The amount leaves the row, so a tap cannot bring it back.
            quiet = quiet?.write(c, brief)?.let { r -> r.copy(fact = r.fact.takeIf { it !is Fact.Amount }) },
            secret = c.draft?.takeIf { it.isNotBlank() }?.mayHoldCode() ?: (last?.hasCode == true),
            at = last?.at ?: 0, loud = last != null && last.isLoud,
        )
    }

    fun group(at: Long?): DayGroup {
        val date = at?.let { words.date(it) } ?: today
        val key = groupKey(date)
        return DayGroup(
            key,
            when (key) {
                "today" -> words.get(DesignR.string.common_today)
                "yesterday" -> words.get(DesignR.string.common_yesterday)
                "week" -> words.get(R.string.inbox_this_week)
                "month" -> words.get(R.string.inbox_this_month)
                else -> words.month(date, today)
            },
        )
    }

    /** The key of [group] without its words. */
    fun groupKey(at: Long?): String = groupKey(at?.let { words.date(it) } ?: today)

    private fun groupKey(date: LocalDate): String {
        val ago = today.toEpochDay() - date.toEpochDay()
        return when {
            ago <= 0 -> "today"
            ago == 1L -> "yesterday"
            ago < 7 -> "week"
            date.year == today.year && date.month == today.month -> "month"
            else -> "${date.year}-${date.monthValue}"
        }
    }

    /** What a row says, and what TalkBack reads for it. */
    private class Said(val text: AnnotatedString, val fact: Fact? = null, val spoken: String = text.text, /** [spoken] once the code is old. */ val old: String? = null)

    private fun say(c: Conversation, brief: Boolean): Said {
        c.draft?.takeIf { it.isNotBlank() }?.let { return Said(lead(words.get(R.string.inbox_draft), plain(own(it)))) }
        val m = c.last ?: return Said(AnnotatedString(""))
        if (m.state == DeliveryState.FAILED) return Said(lead(words.get(R.string.inbox_not_sent), plain(own(m.body))))
        val insight = m.insight
        val unsure = insight != null && insight.confidence < SURE && c.kind == ConversationKind.COMPANY
        val scam = insight?.kind == MessageKind.SCAM
        if (scam && prefs.scamWarnings && prefs.oneLine) return Said(bold(words.get(R.string.inbox_possible_scam)))
        val facts = if (prefs.facts && insight != null && !unsure && !scam && !m.outgoing) insight.detail?.let { if (brief) brief(it, c.category) else summary(it, c.category, m.at) } else null
        val body = body(m, c)
        val otp = (insight?.detail as? Detail.Otp)?.takeIf { !unsure && !scam && !prefs.hideAmounts }
        val said = facts ?: Said(body.withPay(otp?.amount?.let(body::placeOf), otp?.payee), Fact.NotSure.takeIf { unsure }, body + if (unsure) ", " + words.get(DesignR.string.common_not_sure) else "")
        val id = m.address.takeIf { prefs.senderId && c.kind == ConversationKind.COMPANY } ?: return said
        return Said(buildAnnotatedString { append(id); append(" · "); append(said.text) }, said.fact, said.spoken, said.old)
    }

    /** What the user writes or passes on has no detail that says where a code is. */
    private fun own(text: String) = if (prefs.hideCodes) text.withCoveredCode() else text

    /** The engine found the code, and [plain] covers it. Not in a message of a friend, or in a subject. */
    private val Message.namesCode get() = subject.isNullOrBlank() && insight?.detail.let { it is Detail.Otp || it is Detail.Parcel && it.deliveryCode != null }

    /** "Your OTP" can be the subject and the number the body, so both are read together. */
    fun covered(m: Message): Message {
        val head = m.subject.orEmpty()
        val all = (head + "\n" + m.body).withCoveredCode()
        return m.copy(subject = m.subject?.let { all.take(head.length) }, body = all.drop(head.length + 1))
    }

    private fun lead(first: String, rest: String) = buildAnnotatedString {
        withStyle(strong) { append(first) }
        if (rest.isNotEmpty()) { append(" "); append(rest) }
    }

    private fun bold(text: String, rest: String? = null) = lead(text, rest.orEmpty())

    private fun body(m: Message, c: Conversation): String {
        val safe = if (prefs.hideCodes && !m.namesCode && m.hasCode) covered(m) else m
        val text = plain(safe.body, m.insight?.detail)
        val said = text.ifEmpty { safe.subject?.let { plain(it) } ?: attachment(m) }
        val who = when {
            m.outgoing -> words.get(R.string.inbox_you)
            c.kind == ConversationKind.GROUP -> m.senderName?.substringBefore(' ')
            else -> null
        } ?: return said
        return words.get(R.string.inbox_who_says, who, said)
    }

    private fun attachment(m: Message): String {
        val mime = m.parts.firstOrNull { it.mime != "application/smil" && it.mime != "text/plain" }?.mime ?: return ""
        return words.get(
            when {
                mime.startsWith("image/") -> DesignR.string.common_photo
                mime.startsWith("video/") -> DesignR.string.common_video
                mime.startsWith("audio/") -> DesignR.string.common_audio
                mime.contains("vcard") -> DesignR.string.common_contact_card
                else -> DesignR.string.common_file
            },
        )
    }

    /** One line of plain text, short enough to measure quickly, without what the user wants hidden. */
    fun plain(body: String, detail: Detail? = null, hideAmounts: Boolean = prefs.hideAmounts): String {
        // A little more than is shown: a number at the end must be whole to be known.
        var text = body.take(MAX_TEXT + MAX_NUMBER).replace(space, " ").trim()
        if (prefs.hideCodes) {
            val code = (detail as? Detail.Otp)?.code ?: (detail as? Detail.Parcel)?.deliveryCode
            if (!code.isNullOrEmpty()) text = text.withCovered(code, dots(spaced(code, prefs.grouping)))
        }
        if (hideAmounts) text = text.withoutAmounts(HIDDEN_AMOUNT, detail)
        return text.take(MAX_TEXT)
    }

    fun code(code: String, category: CategoryId, label: Int = DesignR.string.common_code, from: Long = 0, until: Long? = null) =
        Fact.Code(code, spaced(code, prefs.grouping), colour(category), prefs.hideCodes, words.get(label), from, until)

    /** The card above the list says the rest. */
    private fun brief(d: Detail, category: CategoryId): Said? = when (d) {
        is Detail.Bill -> d.dueAt?.takeIf { !d.paid }?.let { Said(AnnotatedString(words.get(DesignR.string.common_due_on, words.day(words.date(it), today)))) } ?: bill(d)?.let { Said(it.text) }
        is Detail.Trip -> trip(d.copy(seats = emptyList(), dayOnly = d.dayOnly || prefs.oneLine))
        is Detail.Parcel -> parcel(d.copy(deliveryCode = null), category, 0)
        else -> null
    }

    private fun summary(d: Detail, category: CategoryId, at: Long): Said? = when (d) {
        is Detail.Otp -> {
            val amount = d.amount?.takeIf { !prefs.hideAmounts }?.text()
            val purpose = d.purpose
            val text = when {
                amount != null && purpose != null -> words.get(DesignR.string.common_amount_at, amount, purpose)
                amount != null -> words.get(R.string.inbox_code_for, amount)
                purpose != null -> words.get(R.string.inbox_code_for, purpose)
                else -> words.get(R.string.inbox_one_time_code)
            }
            // A bank that names no end means minutes. After a day nobody can use the code.
            val fact = code(d.code, category, from = at, until = d.expiresAt ?: (at + DAY))
            val old = text + ", " + words.get(R.string.inbox_old_code_spoken, letters(d.code))
            val shown = text.withPay(amount, d.payee)
            when {
                fact.hidden -> Said(shown, fact, text + ", " + words.get(R.string.inbox_code_hidden))
                now >= (fact.until ?: Long.MAX_VALUE) -> Said(shown, fact, old)
                else -> Said(shown, fact, text + ", " + words.get(R.string.inbox_code_spoken, letters(d.code)), old)
            }
        }
        is Detail.Transaction -> transaction(d)
        is Detail.Bill -> bill(d)
        is Detail.Parcel -> parcel(d, category, at)
        is Detail.Trip -> trip(d)
        is Detail.Event -> d.title?.let { title ->
            val at = d.at
            Said(if (at == null) AnnotatedString(title) else named(words.dayFirst(at, today, d.dayOnly, title), title))
        }
        is Detail.Balance -> balance(d)
        is Detail.Offer -> d.title?.let { title ->
            val coupon = d.coupon?.let { Fact.Code(it, it, colour(category), hidden = false, label = words.get(R.string.inbox_coupon), from = at, until = d.expiresAt) }
            Said(AnnotatedString(title), coupon, listOfNotNull(title, coupon?.let { words.get(R.string.inbox_coupon_spoken, it.code) }).joinToString(", "))
        }
    }

    /** TalkBack reads "4 8 2 9", not one large number. */
    private fun letters(code: String) = code.toList().joinToString(" ")

    /** In a one-line list the day stands out, not the [name]. */
    private fun named(sentence: String, name: String): AnnotatedString {
        val at = sentence.lastIndexOf(name)
        if (!prefs.oneLine || at < 0) return AnnotatedString(sentence)
        return buildAnnotatedString {
            append(sentence)
            addStyle(strong, 0, at)
            addStyle(strong, at + name.length, sentence.length)
        }
    }

    private fun near(at: Long) = words.near(words.date(at), today)

    private fun transaction(d: Detail.Transaction): Said {
        val who = d.counterparty
        // The words of the bank do not say if the money came or went: no sign, no colour, and no "paid".
        if (!d.directionSure && d.status == Detail.Transaction.Status.DONE) (who ?: words.get(DesignR.string.common_payment)).let { return amount(it, it, d.amount.text(), Money.Plain) }
        val text = when (d.status) {
            Detail.Transaction.Status.FAILED -> if (who == null) words.get(R.string.inbox_payment_failed) else words.get(R.string.inbox_payment_to_failed, who)
            Detail.Transaction.Status.PENDING -> if (who == null) words.get(R.string.inbox_payment_pending) else words.get(R.string.inbox_payment_to_pending, who)
            Detail.Transaction.Status.UPCOMING -> if (who == null) words.get(R.string.inbox_payment_upcoming) else words.get(R.string.inbox_payment_to_upcoming, who)
            Detail.Transaction.Status.DONE -> when {
                d.incoming && d.spendCategory == "salary" -> words.get(R.string.inbox_salary_received)
                d.incoming && who != null -> words.get(R.string.inbox_received_from, who)
                d.incoming -> words.get(DesignR.string.common_received)
                who != null -> words.get(R.string.inbox_paid_to, who)
                else -> words.get(R.string.inbox_paid)
            }
        }
        val moved = d.status == Detail.Transaction.Status.DONE
        val shown = if (moved) d.amount.signed(d.incoming) else d.amount.text()
        val kind = if (!moved) Money.Plain else if (d.incoming) Money.In else Money.Out
        return amount(text, who ?: text, shown, kind)
    }

    /** Two lines: words, then the amount at the end. One line: the amount first, coloured by the row itself. */
    private fun amount(text: String, short: String, shown: String, kind: Money): Said {
        val spoken = text + ", " + if (prefs.hideAmounts) words.get(DesignR.string.common_amount_hidden) else shown
        return Said(AnnotatedString(if (prefs.oneLine) short else text), Fact.Amount(shown, kind, prefs.hideAmounts), spoken)
    }

    /** What is in the account. Nothing came or went, so it has no sign and no colour. */
    private fun balance(d: Detail.Balance): Said {
        val name = words.get(DesignR.string.common_balance)
        val said = amount(name, name, d.balance.text(), Money.Plain)
        val account = d.accountEnding ?: return said
        return Said(said.text, said.fact, said.spoken + ", " + words.get(DesignR.string.common_account) + " " + letters(account))
    }

    private fun bill(d: Detail.Bill): Said? {
        val due = d.dueAt?.let { words.date(it) }
        val text = when {
            d.paid && due != null -> words.get(R.string.inbox_paid_on, words.day(due, today))
            d.paid -> words.get(DesignR.string.common_paid)
            due != null -> words.get(R.string.inbox_due, words.day(due, today), words.left(due, today))
            d.amount != null -> words.get(DesignR.string.common_bill)
            else -> return null
        }
        val short = if (due != null && !d.paid) words.get(DesignR.string.common_by_time, words.day(due, today)) else text
        val sum = d.amount ?: return Said(AnnotatedString(text))
        return amount(text, short, sum.text(), Money.Plain)
    }

    private fun parcel(d: Detail.Parcel, category: CategoryId, came: Long): Said {
        val item = d.item
        val at = d.expectedAt
        val sentence = when {
            d.stage == Detail.Parcel.Stage.DELIVERED -> state(item, R.string.inbox_delivered_what, R.string.inbox_parcel_delivered)
            d.stage == Detail.Parcel.Stage.RETURNED -> state(item, R.string.inbox_returned_what, R.string.inbox_parcel_returned)
            at != null -> words.arrives(at, today, d.dayOnly, item)
            d.stage == Detail.Parcel.Stage.DELAYED -> state(item, R.string.inbox_delayed_what, R.string.inbox_parcel_delayed)
            d.stage == Detail.Parcel.Stage.OUT_FOR_DELIVERY -> state(item, R.string.inbox_out_for_delivery_what, R.string.inbox_parcel_out_for_delivery)
            d.stage == Detail.Parcel.Stage.SHIPPED -> state(item, R.string.inbox_shipped_what, R.string.inbox_parcel_shipped)
            else -> state(item, R.string.inbox_ordered_what, R.string.inbox_parcel_ordered)
        }
        // A delivery code has no clock; it is used up when the parcel is there.
        val fact = d.deliveryCode?.let { code(it, category, from = came, until = came.takeIf { d.stage == Detail.Parcel.Stage.DELIVERED }) }
        val spoken = sentence + if (fact == null) "" else ", " + if (fact.hidden) words.get(R.string.inbox_code_hidden) else words.get(DesignR.string.common_delivery_code_number, letters(fact.code))
        return Said(if (item == null) AnnotatedString(sentence) else named(sentence, item), fact, spoken)
    }

    private fun state(item: String?, named: Int, unnamed: Int) = if (item == null) words.get(unnamed) else words.get(named, item)

    /** "Train 67324": a number alone does not say what it is. A flight number does. */
    fun number(number: String, d: Detail.Trip): String = if (d.mode == Detail.Trip.Mode.TRAIN && number.all(Char::isDigit)) words.get(R.string.inbox_train_number, number) else number

    private fun trip(d: Detail.Trip): Said? {
        val from = d.from
        val to = d.to
        val way = if (from != null && to != null) words.get(DesignR.string.common_route, from, to) else d.name ?: d.number?.let { number(it, d) } ?: return null
        val at = d.departsAt
        val seats = d.seats.joinToString(" ").ifEmpty { null }
        val sentence = when {
            at == null -> way
            from != null && to != null -> words.dayOfTrip(at, today, from, to)
            else -> words.dayFirst(at, today, true, way)
        }
        val time = if (at == null || d.dayOnly) null else words.shortTime(at)
        val spoken = listOfNotNull(sentence, time, seats).joinToString(", ")
        return if (prefs.oneLine && at != null) Said(bold(if (time == null) near(at) else words.get(DesignR.string.common_pair, near(at), time), listOfNotNull(seats, way).joinToString(" ")), null, spoken)
        else Said(AnnotatedString(sentence), seats?.let { Fact.Plain(it) }, spoken)
    }

    private companion object {
        const val DAY = 86_400_000L
        const val MAX_TEXT = 320
        const val MAX_NUMBER = 40
        const val WRITTEN = 400
        val space = Regex("\\s+")
        val strong = SpanStyle(fontWeight = FontWeight(650))
    }
}

/** These three stay bold until the user opens the chat. */
private val Message.isLoud: Boolean
    get() {
        if (outgoing) return false
        val insight = insight ?: return false
        return insight.kind == MessageKind.SCAM || when (val d = insight.detail) {
            is Detail.Transaction -> !d.incoming && d.directionSure && d.status == Detail.Transaction.Status.DONE
            is Detail.Bill -> !d.paid && d.dueAt != null
            else -> false
        }
    }
