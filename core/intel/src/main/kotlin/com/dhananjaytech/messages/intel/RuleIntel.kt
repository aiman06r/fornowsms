package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Transaction.Status

/**
 * Reads one message with rules. Safe to call from several threads: it keeps no state between messages. [join] adds what
 * the small model read.
 */
class RuleIntel : SmsIntel {
    private val begun = System.nanoTime()
    private val data = Readers.data
    private val senders = Readers.senders
    private val money = Readers.money
    private val otpReader = Readers.codes
    private val transactions = Readers.payments
    private val bills = Readers.bills
    private val trips = Readers.trips
    private val events = Readers.events
    private val parcels = Readers.parcels
    private val offers = Readers.offers
    private val scams = Readers.scams
    private val chats = Readers.chats
    private val clues = ClueReader(otpReader)
    private val judge = data.judge
    private val ready = System.nanoTime()

    /** For the log of the app after a cold start: "word lists 60 ms, first message 12 ms". Null before the first message. */
    @Volatile var timing: String? = null
        private set

    override fun analyze(input: SmsInput): SmsInsight = try {
        val start = if (timing == null) System.nanoTime() else 0L
        read(input).also { if (timing == null) timing = "word lists ${(ready - begun) / 1_000_000} ms, first message ${(System.nanoTime() - start) / 1_000_000} ms" }
    } catch (e: RuntimeException) {
        // A message must always reach the inbox, even if a rule has a fault.
        val sender = senders.read(input.sender, input.region)
        SmsInsight(if (sender.info.isPhoneNumber) MessageKind.PERSONAL else MessageKind.SERVICE, 0f, sender.info, null, emptyList(), emptyList(), emptyList(), null, emptyList(), listOf(Why(WhyCode.ENGINE_ERROR)), VERSION)
    }

    private class Choice(val kind: MessageKind, val confidence: Float, val detail: Detail?, val why: List<Why>) {
        fun unsure() = Choice(kind, minOf(confidence, 0.55f), detail, why)
    }

    internal fun read(input: SmsInput): SmsInsight {
        val sender = senders.read(input.sender, input.region)
        val m = Message(input, data, sender, money)
        val scam = scams.read(m)
        var choice = choose(m, scam)
        // Who wants a code from the user is not telling them about a payment, whatever else the message says.
        if (choice.kind == MessageKind.TRANSACTION && ScamReader.asksForCode(m)) choice = choice.unsure()
        // A bank message without a payment can still tell what is in the account.
        val detail = choice.detail ?: if (choice.kind == MessageKind.SERVICE || choice.kind == MessageKind.TRANSACTION) Balances.read(m) else null
        val personal = choice.kind == MessageKind.PERSONAL
        val flagged = choice.kind == MessageKind.SCAM
        return SmsInsight(
            kind = choice.kind, confidence = choice.confidence.coerceIn(0f, 1f), sender = sender.info, detail = detail?.let { Readers.asWritten(m, it) },
            scamReasons = if (flagged) scam.reasons else emptyList(), scamSpans = if (flagged) scam.spans else emptyList(),
            links = m.links.map { it.url }, reminderHint = if (personal) chats.reminder(m) else null,
            quickReplies = if (personal) chats.replies(m) else emptyList(), why = choice.why, engineVersion = VERSION,
            account = AccountHints.read(m, detail), topic = SpendRules.topic(m, choice.kind, detail),
        )
    }

    override fun join(input: SmsInput, rules: SmsInsight, model: ModelReading?): SmsInsight =
        Join.join(input, rules, model).let { if (it.kind == rules.kind && it.detail == rules.detail) it else if (it.kind == MessageKind.BILL && rules.kind != MessageKind.BILL && isNoBill(input)) rules else SpendRules.again(input, it) }

    /** The model knows a bill by its look. The words of an offer say that nobody asks for money. */
    private fun isNoBill(input: SmsInput) = Message(input, data, senders.read(input.sender, input.region), money).let { m -> BillProof.read(m).let { it == BillProof.Verdict.OFFER || it == BillProof.Verdict.NOTICE } && !BillProof.isPaid(m) }

    /**
     * "Rs 4,300 credited to A/c XX4821. Your loan EMI is due on 5 January": the bank tells about a payment first. The
     * second part must not hide it.
     */
    private fun choose(m: Message, scam: ScamView): Choice {
        val first = chooseKind(m, scam)
        if (first.kind !in HIDES_PAYMENT || m.amounts.isEmpty() && first.confidence >= SURE || m.sender.info.isPhoneNumber || m.sender.info.suffix == SenderSuffix.PROMOTIONAL || !m.sender.isRegistered && m.sender.brand == null) return first
        if (first.kind == MessageKind.OTP && m.has(Tag.OTP_WORD, Tag.OTP_CODE) || (first.detail as? Detail.Bill)?.paid == true) return first
        val bank = m.sender.sectorIs("bank", "card", "wallet")
        val found = transactions.read(m, sure = m.amounts.isNotEmpty() && (bank || toll.containsMatchIn(m.f) || first.kind == MessageKind.ORDER && m.has(Tag.MEAN_BACK)))?.takeIf { it.shown?.status == Status.DONE && it.done } ?: return first
        val refund = found.detail.incoming && m.has(Tag.TXN_REFUND, Tag.MEAN_BACK) && moneyPlace.containsMatchIn(m.f, m.after(found.amount.start, 110))
        val wins = when (first.kind) {
            MessageKind.ORDER, MessageKind.TRAVEL -> refund && !m.has(Tag.TXN_LATER) || first.confidence < SURE && (bank || toll.containsMatchIn(m.f))
            else -> bank && found.clear || first.confidence < SURE && !m.has(Tag.BILL_DUE, Tag.MEAN_PAYBY)
        }
        if (!wins) return first
        return Choice(MessageKind.TRANSACTION, if (found.clear) 0.9f else 0.65f, found.shown, listOf(Why(WhyCode.MONEY_DONE, m.text.substring(found.amount.start, found.amount.end))))
    }

    private fun chooseKind(m: Message, scam: ScamView): Choice {
        val sender = m.sender
        val phone = sender.info.isPhoneNumber
        val promo = sender.info.suffix == SenderSuffix.PROMOTIONAL
        if (m.text.isBlank()) return Choice(if (phone || m.input.isSavedContact) MessageKind.PERSONAL else MessageKind.SERVICE, 0.5f, null, listOf(Why(WhyCode.EMPTY)))
        if (scam.score >= SCAM_LEVEL) return Choice(MessageKind.SCAM, minOf(0.99f, 0.7f + (scam.score - SCAM_LEVEL) * 0.08f), null, scam.reasons.map { Why(SCAM_CODES.getValue(it), scam.evidence[it]) })

        if (m.input.isSavedContact && !sender.isRegistered && sender.brand == null) {
            return Choice(MessageKind.PERSONAL, 0.98f, null, listOf(Why(WhyCode.SAVED_CONTACT)))
        }
        val otp = otpReader.read(m)
        val chat = phone && isChat(m)
        val pitch = phone && !m.input.isSavedContact && isPitch(m)
        // People also talk about weddings, visas and loans. From a person, a topic is spam only with a number, a link or "contact us".
        val pushes by lazy(LazyThreadSafetyMode.NONE) { m.links.isNotEmpty() || m.has(Tag.SCAM_CONTACT) || m.hasPhone || m.low.contains("reply yes") || m.hasOwnNumber }
        val anyTopic = spamTopic(m)
        val topic = (anyTopic ?: Tag.SPAM_TRADE.takeIf { !chat && m.has(it) }).takeIf { pushes || !(phone && chat) && it != Tag.SPAM_TRADE }
        // Indian operators check these senders and allow them only service messages.
        val verified = sender.info.suffix == SenderSuffix.SERVICE || sender.info.suffix == SenderSuffix.TRANSACTIONAL || sender.info.suffix == SenderSuffix.GOVERNMENT
        // A company abroad often writes from a plain number: "73310 is what you need to get into your account".
        if (phone && otp == null && !m.input.isSavedContact && m.has(Tag.CLUE_SIGNIN)) clues.read(m)?.takeIf { it.kind == MessageKind.OTP }?.let { return Choice(it.kind, maxOf(0.62f, it.confidence), it.detail, listOf(Why(it.code, it.evidence))) }
        if (phone && chat && !pitch && topic == null && (otp == null || otp.score < 10 || otp.sure && !m.has(Tag.CLUE_SIGNIN))) return Choice(MessageKind.PERSONAL, if (scam.score >= 1.5f || anyTopic != null && !m.has(Tag.CHAT_QUESTION)) 0.55f else 0.85f, null, listOf(Why(WhyCode.PHONE_NUMBER, m.input.sender)))

        // "Enter 4417 at the gate" from a mobile number in India is a friend. A code from there needs a word such as "code".
        val friend = phone && isIndianMobile(m) && !m.has(Tag.OTP_WORD, Tag.OTP_CODE, Tag.OTP_RIDE)
        if (otp != null && !promo && !friend && (phone || otp.score >= CLEAR_CODE || otp.sure || otp.score >= PLAIN_CODE && !m.has(Tag.MEAN_GOODS, Tag.MEAN_VEHICLE))) otpChoice(m, otp)?.let { return it }

        val labels = m.labels
        val offerScore = offerScore(m)
        val clue = if (promo) null else if (phone) clues.read(m) else (if (otp == null) clues.handover(m) else null) ?: clues.read(m)
        // An advertisement needs none of these three, and a message from a person seldom the last one.
        val proof by lazy(LazyThreadSafetyMode.NONE) { PlanProof(m, readings(m, labels, otp, clue, offerScore)) }
        val read by lazy(LazyThreadSafetyMode.NONE) { structured(m, proof.left) }
        val view by lazy(LazyThreadSafetyMode.NONE) { view(m, proof) }
        if (!promo) {
            if (phone) {
                val read = read
                // Companies in India may not write from a mobile number: who asks for money in the name of one gets no reminder.
                if (read != null && read.confidence >= 0.8f && !(read.kind == MessageKind.BILL && scam.score > 0f && isIndianMobile(m))) return read
                // A bank abroad may write from a plain number. People do not name an amount and an account ending.
                if (!chat && !pitch && topic == null && scam.score < 1f && m.amounts.isNotEmpty() && Accounts.find(m, false) != null && view.share >= PHONE_SURE && view.kind != MessageKind.SERVICE && view.kind != MessageKind.OFFER) return judged(m, labels, proof, read, view)
            } else if (view.share < CHAT_BEATS && !sender.isRegistered && sender.brand == null && m.amounts.isEmpty() && isChat(m) && m.has(Tag.CHAT_FIRST) && !m.has(Tag.SERVICE_DATA, Tag.SERVICE_SCHOOL)) {
                // A header that no list knows, but the text talks like a person.
                return Choice(MessageKind.PERSONAL, 0.55f, null, listOf(Why(WhyCode.UNSURE)))
            } else if (view.kind != MessageKind.SERVICE && view.kind != MessageKind.OFFER && !(topic != null && view.share < 0.8f)) return judged(m, labels, proof, read, view)
        }
        if (topic != null && (topic == Tag.SPAM_BET || sender.brand == null && !(verified && offerScore < 2 && !(m.has(Tag.SCAM_CONTACT) && (m.links.isNotEmpty() || m.hasPhone))))) {
            // One topic word alone is a weak sign: a real shop or a school uses it too.
            val signs = m.count(topic) + (if (offerScore >= 2) 1 else 0) + (if (pushes) 1 else 0) + (if (promo || phone) 1 else 0)
            return Choice(MessageKind.SPAM, if (signs >= 3) 0.88f else 0.55f, null, listOf(Why(WhyCode.SPAM_TOPIC, evidence(m, topic))))
        }
        if (scam.score >= 2f && !sender.isRegistered && sender.brand == null && (m.links.isNotEmpty() || m.has(Tag.SCAM_MONEY, Tag.SCAM_SECRET, Tag.SCAM_CONTACT, Tag.SCAM_BAIT) || m.hasPhone)) return Choice(MessageKind.SPAM, 0.55f, null, listOf(Why(WhyCode.WARNING_SIGNS, scam.evidence.values.firstOrNull())))
        if (pitch) return Choice(MessageKind.SPAM, 0.7f, null, listOf(Why(WhyCode.SALES_MESSAGE, evidence(m, Tag.OFFER_STRONG) ?: evidence(m, Tag.OFFER_WEAK) ?: evidence(m, Tag.SCAM_CONTACT))))
        if (promo && sender.brand == null && offerScore < 2 && m.hasPhone) return Choice(MessageKind.SPAM, 0.62f, null, listOf(Why(WhyCode.SALES_MESSAGE, evidence(m, Tag.OFFER_STRONG) ?: evidence(m, Tag.OFFER_WEAK) ?: evidence(m, Tag.SCAM_CONTACT))))
        if (promo) return offer(m, if (offerScore >= 2) 0.95f else if (sender.brand != null) 0.75f else 0.55f, WhyCode.PROMOTIONAL_SENDER)
        if (phone) {
            if (offerScore >= 3) return Choice(MessageKind.SPAM, 0.72f, null, listOf(Why(WhyCode.OFFER_FROM_NUMBER, evidence(m, Tag.OFFER_STRONG))))
            if (clue != null && !chat && !(friend && clue.kind == MessageKind.OTP) && (clue.kind == MessageKind.OTP || !isIndianMobile(m) && '?' !in m.low && !Regexes.myself.containsMatchIn(m.f))) return Choice(clue.kind, minOf(clue.confidence, 0.57f), clue.detail, listOf(Why(clue.code, clue.evidence)))
            return Choice(MessageKind.PERSONAL, if (chat) 0.75f else 0.58f, null, listOf(Why(WhyCode.PHONE_NUMBER, m.input.sender)))
        }
        if (view.kind == MessageKind.OFFER) return offer(m, sureness(view), WhyCode.OFFER_WORDS)
        return service(m, view)
    }

    private fun readings(m: Message, labels: LabelledAmounts, otp: OtpFound?, clue: ClueReader.Found?, offerScore: Int): Readings {
        val payment = transactions.read(m)
        // Some languages use one word for "balance" and "due": a payment with a balance and no bill word is not a bill.
        val bill = if (payment?.detail?.balance != null && !m.has(Tag.BILL_WORD, Tag.BILL_CARD)) null else bills.read(m, labels)
        return Readings(otp, payment, bill, trips.read(m), events.read(m), parcels.read(m, null), clue, offerScore)
    }

    /** What the judge sees in one message. FitWeights learns from the same signs. */
    internal fun signs(input: SmsInput): BooleanArray {
        val m = Message(input, data, senders.read(input.sender, input.region), money)
        val otp = otpReader.read(m)
        val clue = (if (otp == null) clues.handover(m) else null) ?: clues.read(m)
        return KindJudge.signs(m, readings(m, m.labels, otp, clue, offerScore(m)))
    }

    /**
     * Many notes of a bank name an amount and an account but move no money. A payment that no reader found needs a word
     * for money that moves, and no word that speaks for another kind. Else it is never sure, and without a clear lead
     * the second best kind wins.
     */
    private fun view(m: Message, proof: PlanProof): KindJudge.View {
        val first = weighed(m, proof.read)
        return proof.instead(first.kind)?.let(first::to) ?: first
    }

    private fun weighed(m: Message, r: Readings): KindJudge.View {
        val first = judge.judge(m, r)
        val moved = r.payment != null || (m.has(*MOVED) || m.side != null) && !m.has(*OTHER_KINDS)
        // A message about a code has a number that can be the code.
        fun noCode() = r.otp == null && !otpReader.hasFreeNumber(m)
        return when {
            first.kind == MessageKind.TRANSACTION && !moved -> if (first.share >= CLEAR_LEAD) first.unsure() else first.next(if (noCode()) MessageKind.OTP else first.kind)
            first.kind == MessageKind.OTP && noCode() -> first.next(if (moved) first.kind else MessageKind.TRANSACTION)
            else -> first
        }
    }

    /** The share of the judge as a confidence. Only a clear lead counts as sure, and it must not hang on one word. */
    private fun sureness(view: KindJudge.View): Float {
        val share = view.share
        return if (share >= CLEAR_LEAD && view.firm >= FIRM) 0.6f + (share - CLEAR_LEAD) / (1f - CLEAR_LEAD) * 0.38f else 0.3f + 0.29f * minOf(1f, share / CLEAR_LEAD)
    }

    /** The kind from the judge with the details of the reader for that kind. */
    private fun judged(m: Message, labels: LabelledAmounts, plan: PlanProof, read: Choice?, view: KindJudge.View): Choice {
        val r = plan.left
        val sure = sureness(view)
        if (read != null && read.kind == view.kind && r.otp == null) return Choice(read.kind, sure, read.detail, read.why)
        val proof = judge.evidence(m, view.kind)
        return when (view.kind) {
            MessageKind.OTP -> r.otp?.let { otpChoice(m, it) }?.let { Choice(it.kind, minOf(it.confidence, maxOf(sure, 0.5f)), it.detail, it.why) } ?: fromClue(r, view.kind, sure) ?: Choice(view.kind, minOf(sure, 0.55f), null, listOf(Why(WhyCode.OTP_CODE, proof)))
            MessageKind.TRANSACTION -> (r.payment ?: transactions.read(m, sure = true))?.shown.let { Choice(view.kind, sure, it, listOf(Why(MONEY_CODES.getValue(it?.status ?: Status.DONE), proof))) }
            MessageKind.BILL -> Choice(view.kind, sure, r.bill?.detail ?: plan.bill(bills.loose(m, labels)), listOf(Why(WhyCode.BILL_DUE, proof)))
            MessageKind.TRAVEL -> if (r.otp?.use == OtpFound.Use.RIDE) otpChoice(m, r.otp)!!.let { Choice(it.kind, sure, it.detail, it.why) } else Choice(view.kind, sure, r.trip?.detail ?: Loose.trip(m)?.let(plan::trip), listOf(Why(WhyCode.TICKET, proof)))
            MessageKind.APPOINTMENT -> Choice(view.kind, sure, r.event?.detail ?: plan.visit(Loose.visit(m)), listOf(Why(WhyCode.APPOINTMENT, proof)))
            MessageKind.ORDER -> r.otp?.takeIf { it.use == OtpFound.Use.DELIVERY }?.let { otpChoice(m, it) }?.let { Choice(it.kind, sure, it.detail, it.why) }
                ?: (if (r.otp != null) Choice(view.kind, sure, (r.parcel?.detail ?: Loose.parcel(m)).copy(deliveryCode = r.otp.code), listOf(Why(WhyCode.DELIVERY_CODE, r.otp.code))) else null)
                ?: fromClue(r, view.kind, sure)?.takeIf { (it.detail as? Detail.Parcel)?.deliveryCode != null }
                ?: Choice(view.kind, sure, r.parcel?.detail ?: plan.loose(Loose.parcel(m)), listOf(Why(WhyCode.PARCEL, proof)))
            else -> Choice(MessageKind.SERVICE, sure, null, listOf(Why(WhyCode.SERVICE_WORDS, proof)))
        }
    }

    private fun fromClue(r: Readings, kind: MessageKind, sure: Float): Choice? = r.clue?.takeIf { it.kind == kind }?.let { Choice(kind, sure, it.detail, listOf(Why(it.code, it.evidence))) }

    /** The piece of the message as it is written there, or null when the reader changed its form. */
    private fun inBody(m: Message, value: String?): String? =
        value?.takeIf { it.length > 1 }?.let { v -> m.text.indexOf(v, ignoreCase = true).takeIf { it >= 0 }?.let { m.text.substring(it, it + v.length) } }

    private fun evidence(m: Message, tag: Tag) = m.hits.first(tag)?.let { m.text.substring(it.start, it.end) }

    private fun otpChoice(m: Message, otp: OtpFound): Choice? {
        when (otp.use) {
            OtpFound.Use.DELIVERY -> {
                val found = parcels.read(m, otp)
                val detail = found?.detail ?: if (m.has(Tag.CLUE_HANDOVER)) Detail.Parcel(null, null, null, Detail.Parcel.Stage.OUT_FOR_DELIVERY, null, otp.code) else null
                if (detail != null) return Choice(MessageKind.ORDER, if (found == null) 0.85f else maxOf(0.9f, found.confidence), detail, listOf(Why(WhyCode.DELIVERY_CODE, otp.code)))
            }
            OtpFound.Use.RIDE -> trips.read(m)?.let { return Choice(MessageKind.TRAVEL, it.confidence, it.detail, listOf(Why(WhyCode.RIDE_CODE, otp.code))) }
            OtpFound.Use.VISIT -> events.read(m)?.let { return Choice(MessageKind.APPOINTMENT, it.confidence, it.detail, listOf(Why(WhyCode.VISIT_CODE, otp.code))) }
            OtpFound.Use.SIGN_IN -> Unit
        }
        val detail = Detail.Otp(otp.code, otpReader.purpose(m), otpReader.amount(m)?.money, otpReader.expiry(m, otp))
        return Choice(MessageKind.OTP, if (otp.score >= 12) 0.99f else if (otp.score >= 9) 0.95f else if (otp.score >= 7) 0.8f else 0.65f, detail.takeIf { otp.clear }, listOf(Why(WhyCode.OTP_CODE, m.text.substring(otp.start, otp.end))))
    }

    /** Money, bills, trips, parcels and appointments: the reading with the best evidence wins. */
    private fun structured(m: Message, r: Readings): Choice? {
        val sender = m.sender
        val options = ArrayList<Choice>(5)
        val (txn, bill) = r.payment to r.bill
        val (trip, event, parcel) = Triple(r.trip, r.event, r.parcel)
        val offerScore = r.offerScore
        if (txn != null) {
            var score = txn.confidence
            val account = txn.detail.accountEnding != null || txn.detail.balance != null
            if (sender.sectorIs("bank", "card", "wallet")) score += 0.1f
            if (account) score += 0.08f
            if (parcel != null && !account && !m.has(Tag.TXN_REFUND) && !sender.sectorIs("bank", "card", "wallet")) score -= 0.4f
            if (offerScore >= 3 && !account) score -= 0.4f
            if (m.has(Tag.TXN_REFUND) && sender.sectorIs("shop", "food", "grocery")) score += 0.1f
            options += Choice(MessageKind.TRANSACTION, score, txn.shown, listOf(Why(MONEY_CODES.getValue((txn.shown ?: txn.detail).status), m.text.substring(txn.amount.start, txn.amount.end))))
        }
        if (bill != null) {
            var score = bill.confidence
            if (bill.detail.paid) score += if (sender.sectorIs(*BillReader.BILLERS) && !sender.sectorIs("bank")) 0.2f else -0.1f
            if (bill.detail.minimumDue != null) score += 0.2f
            if (txn?.detail?.status == Status.UPCOMING && !m.has(Tag.TXN_DEBIT)) score += 0.25f
            if (bill.detail.dueAt != null && txn != null && txn.detail.status != Status.UPCOMING) score += 0.25f
            if (offerScore >= 4 && bill.detail.dueAt == null) score -= 0.4f
            options += Choice(MessageKind.BILL, score, bill.detail, listOf(if (bill.detail.paid) Why(WhyCode.BILL_PAID, evidence(m, Tag.BILL_PAID)) else Why(WhyCode.BILL_DUE, evidence(m, Tag.BILL_DUE) ?: evidence(m, Tag.BILL_WORD))))
        }
        if (trip != null) options += Choice(MessageKind.TRAVEL, trip.confidence + (if (sender.sectorIs("rail", "air", "bus", "cab", "travel")) 0.1f else 0f) - (if (offerScore >= 3 && trip.detail.reference == null) 0.35f else 0f), trip.detail, listOf(Why(WhyCode.TICKET, inBody(m, trip.detail.reference) ?: inBody(m, trip.detail.number))))
        if (event != null) options += Choice(MessageKind.APPOINTMENT, event.confidence + (if (sender.sectorIs("film", "health")) 0.12f else 0f) - (if (offerScore >= 3 && event.detail.reference == null) 0.35f else 0f), event.detail, listOf(Why(WhyCode.APPOINTMENT, inBody(m, event.detail.reference) ?: inBody(m, event.detail.title))))
        if (parcel != null) options += Choice(MessageKind.ORDER, parcel.confidence + (if (sender.sectorIs("courier", "shop", "food", "grocery")) 0.1f else 0f) - (if (offerScore >= 4 && parcel.number == null) 0.35f else 0f) - (if (sender.sectorIs("bank", "card", "gov") && parcel.number == null) 0.4f else 0f), parcel.detail, listOf(Why(WhyCode.PARCEL, inBody(m, parcel.number) ?: evidence(m, Tag.ORDER_WORD))))
        val best = options.maxByOrNull { it.confidence } ?: return null
        if (best.confidence < 0.55f) return null
        return Choice(best.kind, minOf(0.98f, best.confidence), best.detail, best.why)
    }

    private fun offer(m: Message, confidence: Float, why: WhyCode) =
        Choice(MessageKind.OFFER, confidence, offers.read(m), listOf(Why(why, if (why == WhyCode.PROMOTIONAL_SENDER) m.sender.header else evidence(m, Tag.OFFER_STRONG))))

    private fun service(m: Message, view: KindJudge.View): Choice {
        val plain = plainService(m)
        return Choice(plain.kind, sureness(view), null, plain.why)
    }

    private fun plainService(m: Message): Choice {
        val sender = m.sender
        return when {
            sender.info.suffix == SenderSuffix.GOVERNMENT || sender.sectorIs("gov") -> Choice(MessageKind.SERVICE, 0.92f, null, listOf(Why(WhyCode.GOVERNMENT_SENDER, sender.header)))
            m.has(Tag.SERVICE_SCHOOL) && m.count(Tag.SERVICE_SCHOOL) >= 1 -> Choice(MessageKind.SERVICE, if (m.has(Tag.BILL_DUE, Tag.CLUE_CARE)) 0.55f else 0.8f, null, listOf(Why(WhyCode.SCHOOL, evidence(m, Tag.SERVICE_SCHOOL))))
            sender.info.suffix == SenderSuffix.SERVICE || sender.info.suffix == SenderSuffix.TRANSACTIONAL -> Choice(MessageKind.SERVICE, if (m.has(Tag.SERVICE_DATA)) 0.8f else if (sender.brand != null && m.amounts.isEmpty()) 0.65f else 0.5f, null, listOf(Why(WhyCode.SERVICE_SENDER, sender.header)))
            sender.brand != null -> Choice(MessageKind.SERVICE, if (m.has(Tag.SERVICE_DATA)) 0.75f else 0.55f, null, listOf(Why(WhyCode.COMPANY_SENDER, sender.header)))
            m.has(Tag.SERVICE_DATA) -> Choice(MessageKind.SERVICE, 0.62f, null, listOf(Why(WhyCode.SERVICE_WORDS, evidence(m, Tag.SERVICE_DATA))))
            else -> Choice(MessageKind.SERVICE, 0.5f, null, listOf(Why(WhyCode.UNSURE)))
        }
    }

    private fun offerScore(m: Message): Int {
        val strong = m.count(Tag.OFFER_STRONG)
        return strong * 2 + (if (Regexes.moneyOff.containsMatchIn(m.f)) 2 else 0) + minOf(2, m.count(Tag.OFFER_WEAK)) + (if (m.has(Tag.SPAM_OPTOUT)) 1 else 0) + (if (strong > 0 && m.links.isNotEmpty()) 1 else 0)
    }

    private fun spamTopic(m: Message): Tag? = TOPICS.firstOrNull { tag ->
        when (tag) {
            // The word "loan" alone also appears in real bank messages.
            Tag.SPAM_LOAN -> m.has(tag) && (m.has(Tag.OFFER_STRONG, Tag.OFFER_WEAK) || m.count(tag) > 1 || m.has(Tag.SCAM_CONTACT) || Regexes.loanPush.containsMatchIn(m.f))
            Tag.SPAM_STOCK -> m.has(tag) && (m.count(tag) > 1 || m.has(Tag.OFFER_STRONG, Tag.OFFER_WEAK, Tag.SCAM_CONTACT) || m.links.isNotEmpty())
            // "Members earn ₹80 cashback" is a shop offer.
            Tag.SPAM_JOB -> m.has(tag) && !m.low.contains("cashback")
            else -> m.has(tag)
        }
    }

    private object Regexes {
        val moneyOff = Rx("""(?:rs\.?|₹|inr|[$£€]|\b(?:flat|extra|get|save|upto|up to)) ?[\d,]+(?:/-)? ?off\b""")
        val numbers = Rx("""\d ?%|(?:₹|\brs\.?|\binr) ?\d|\d ?(?:lakh|lac\b|crore|लाख|લાખ|லட்ச|లక్ష|লাখ|লক্ষ|ಲಕ್ಷ|ലക്ഷ|ਲੱਖ)""")
        val indianMobile = Rx("""(?:\+?91|0)?[6-9]\d{9}""")
        val myself = Rx("""\b(?:i|i'm|i'll|my|me|mine)\b""")
        val separators = Rx("""[ -]""")
        val loanPush = Rx("""pre-?\s?approved|reply yes|apply|instant|approved|call (?:now|\+?\d)|turant|no document|without (?:cibil|document|proof|guarantor)|low cibil|bad credit|money today""")
        val act = Rx("""reply (?:yes|y|stop|1|interested)|whatsapp|call (?:now|today|us)|click|visit|register|apply""")
        val replyWord = Rx("""\b(?:Reply|REPLY|Text|TEXT|Msg|SMS) (?:with )?"?[A-Z][A-Z0-9]{2,}\b""")
        val freeTime = Rx("""\b(?:are|r|be|am|is|get|when|you|u|im|i'm|he|she|if) (?:you |u )?free\b|\bfree (?:at|on|today|tomorrow|now|after|this|tonight|from|kal|aaj|hai|ho)\b""")
        val sales = Rx("""\bfree\b|\bguarantee|\beligible\b|lowest|best (?:price|rate|deal)|limited|dear (?:sir|madam|parent|customer)|admission|enrol|book (?:now|your)|interested\?|consultation|claim|quote|services? (?:at|from)|muft|मुफ्त|मोफत|મફત|இலவச|ఉచిత|বিনামূল্যে|ফ্রি|ಉಚಿತ|സൗജന്യ|ਮੁਫ਼ਤ|ਮੁਫਤ""")
        val company = Rx("""dear (?:customer|user|sir|parent|patient|consumer|member|guest|candidate|student)|t&c|customer care|\bpnr\b|\bawb\b|\ba/c\b|toll free|www\.""")
        val lowerI = Rx("""(?:^|\s)(?:i|u|r|ur|pls|plz|lol|haha|hehe|bro|dude|yaar|bhai|aai|baba|mummy|papa|di|dada)(?:\s|$|[.,!?])""")
    }

    /** A stranger who sells: an offer or free service together with a number, link or "reply yes". */
    private fun isPitch(m: Message): Boolean {
        if (!m.has(Tag.OFFER_STRONG) && yourThingIsReady(m)) return false
        if (isLeaflet(m)) return true
        val act = m.hasPhone || m.has(Tag.SCAM_CONTACT) || Regexes.act.containsMatchIn(m.f) || Regexes.replyWord.isInText(m.f) || m.links.isNotEmpty()
        if (Regexes.freeTime.containsMatchIn(m.f) && !m.has(Tag.OFFER_STRONG)) return false
        if (m.count(Tag.CHAT_FIRST) > 1 && !m.has(Tag.OFFER_STRONG)) return false
        return act && m.length > 50 && (m.has(Tag.OFFER_STRONG) || m.has(Tag.OFFER_WEAK) || Regexes.sales.containsMatchIn(m.f)) && !Regexes.lowerI.containsMatchIn(m.f)
    }

    /** Companies in India may not write from a mobile number, so such a sender is a person. */
    private fun isIndianMobile(m: Message): Boolean = Regexes.indianMobile.matches(Regexes.separators.replace(m.input.sender, ""))

    /** An advertisement in any language, seen from its form: a number to call, an amount and a loud tone, and nobody who says "I". */
    private fun isLeaflet(m: Message): Boolean {
        // A rider or a neighbour also gives a number: "I am speaking from the courier, come to the gate".
        if (m.length < 50 || m.has(Tag.CHAT_FIRST) || ScamReader.speaksFrom.containsMatchIn(m.f) || Regexes.lowerI.containsMatchIn(m.f)) return false
        var score = 0
        if (m.hasOwnNumber) score += 2 else if (m.hasPhone) score += 1
        if (score == 0) return false
        if (Regexes.numbers.containsMatchIn(m.f)) score += 1
        if ('!' in m.low) score += 1
        if (m.has(Tag.SCAM_CONTACT)) score += 1
        return score >= if (m.hasOwnNumber) 2 else 4
    }

    /** "Your cooker is repaired, come to the shop": a small shop writes to one customer. */
    private fun yourThingIsReady(m: Message) = AccountSide.ownWord.containsMatchIn(m.f) && READY.containsMatchIn(m.f)

    /** Written by a person: first person, a question, slang or a very short note, and no company wording. */
    private fun isChat(m: Message): Boolean {
        var score = 0
        if (m.has(Tag.CHAT_FIRST)) score += 1 + minOf(2, m.count(Tag.CHAT_FIRST) / 2)
        if (Regexes.lowerI.containsMatchIn(m.f)) score += 2
        if (m.has(Tag.CHAT_QUESTION) || m.low.trimEnd().endsWith('?')) score += 1
        if (m.has(Tag.CHAT_HOWAREYOU, Tag.CHAT_WHERE, Tag.CHAT_CALL, Tag.CHAT_LOVE, Tag.CHAT_WISH, Tag.CHAT_MORNING, Tag.CHAT_NIGHT, Tag.CHAT_BRING)) score += 2
        if (m.count(Tag.CHAT_HINGLISH) + m.count(Tag.CHAT_MARATHILATIN) >= 2) score += 2
        if (m.has(Tag.CHAT_GREET, Tag.CHAT_OK, Tag.CHAT_THANKS) && m.length < 40) score += 1
        if (m.length < 60 && m.links.isEmpty()) score += 1
        if (Regexes.company.containsMatchIn(m.f)) score -= 4
        if (m.links.isNotEmpty()) score -= 1
        if (Regexes.replyWord.isInText(m.f) || m.hasOwnNumber && !m.has(Tag.CHAT_FIRST)) score -= 3
        if (m.has(Tag.SCAM_THREAT) && m.has(Tag.SCAM_ORG)) score -= 2
        return score >= 2
    }

    companion object {
        const val VERSION = 27
        private const val SURE = 0.6f
        /** Where a refund arrives. "Order returned" alone brings no money. */
        private val moneyPlace = Rx("""\b(?:to|in|into|on|aapke|apke|your)\b[^.!?\n]{0,40}\b(?:card|khat[ae]|account|a/c|wallet|balance|bank|source)\b""")
        private val toll = Rx("""\b(?:fastag|toll)\b""")
        private val HIDES_PAYMENT = setOf(MessageKind.BILL, MessageKind.OTP, MessageKind.SERVICE, MessageKind.ORDER, MessageKind.TRAVEL)
        private const val SCAM_LEVEL = 3f
        /** A code with this score has a code word, a purpose or a time limit next to it. */
        private const val CLEAR_CODE = 12
        private const val PLAIN_CODE = 7
        /** The share from which the judge was right 97 times in 100 on wording that it had not seen. */
        private const val CLEAR_LEAD = 0.88f
        private const val FIRM = 0.4f
        private val MOVED = arrayOf(Tag.MEAN_IN, Tag.MEAN_OUT, Tag.MEAN_BACK, Tag.MEAN_FAIL, Tag.TXN_DEBIT, Tag.TXN_CREDIT, Tag.TXN_REQUEST)
        private val READY = Rx("""\b(?:ready|repaired|theek ho|thik ho|taiyar|tayyar|tayar|ban gay[ai])\b|तैयार|ठीक हो|तयार|दुरुस्त|તૈયાર|રિપેર|তৈরি|রেডি|ਤਿਆਰ|தயார்|సిద్ధ|రెడీ|ಸಿದ್ಧ|ರೆಡಿ|തയ്യാ|റെഡി""", fold = true)
        private val OTHER_KINDS = arrayOf(Tag.MEAN_POLICY, Tag.MEAN_NOTICE, Tag.MEAN_BILL, Tag.MEAN_PAYBY, Tag.MEAN_GOODS, Tag.MEAN_COD, Tag.MEAN_VEHICLE, Tag.MEAN_STATION, Tag.MEAN_CARE)
        /** Below this share, a text that sounds like a person from an unknown header is a chat. */
        private const val CHAT_BEATS = 0.7f
        private const val PHONE_SURE = 0.95f
        private val MONEY_CODES = mapOf(Status.DONE to WhyCode.MONEY_DONE, Status.FAILED to WhyCode.MONEY_FAILED, Status.PENDING to WhyCode.MONEY_PENDING, Status.UPCOMING to WhyCode.MONEY_UPCOMING)
        private val SCAM_CODES = mapOf(
            ScamReason.PERSONAL_NUMBER_AS_COMPANY to WhyCode.SCAM_PERSONAL_NUMBER, ScamReason.LINK_NOT_FROM_SENDER to WhyCode.SCAM_LINK, ScamReason.SHORTENED_LINK to WhyCode.SCAM_SHORT_LINK,
            ScamReason.URGENT_THREAT to WhyCode.SCAM_THREAT, ScamReason.ASKS_FOR_SECRET to WhyCode.SCAM_ASKS_SECRET, ScamReason.PRIZE_OR_REFUND_BAIT to WhyCode.SCAM_BAIT,
            ScamReason.APP_INSTALL to WhyCode.SCAM_APP, ScamReason.LOOKALIKE_SENDER to WhyCode.SCAM_LOOKALIKE, ScamReason.HIDDEN_CHARACTERS to WhyCode.SCAM_HIDDEN_LETTERS,
            ScamReason.LOOKS_LIKE_FRAUD to WhyCode.SCAM_LOOKS_LIKE,
        )
        private val TOPICS = listOf(Tag.SPAM_BET, Tag.SPAM_JOB, Tag.SPAM_STOCK, Tag.SPAM_LOAN, Tag.SPAM_MISC)
    }
}
