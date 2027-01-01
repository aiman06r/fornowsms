package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Transaction.Status
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Puts the answer of the rules and the answer of the model together (`docs/build/INTEL.md`, "Rules and model").
 *
 * The same answer from both is sure. Where the rules are not sure, or found nothing, the model decides when it is good
 * enough ([ModelAnswer.alone]). Against a sure answer of the rules it needs more ([ModelAnswer.overRules]); between the
 * two limits the rules' answer stays, marked "not sure". Below the first limit the model has said nothing.
 *
 * It runs no model and keeps nothing. When nothing changes it returns [rules] itself, so a caller can compare with `===`.
 */
internal object Join {
    fun join(input: SmsInput, rules: SmsInsight, model: ModelReading?): SmsInsight {
        if (model == null || input.body.isBlank() || input.isSavedContact && rules.kind == MessageKind.PERSONAL) return rules
        return try {
            Joiner(input, rules, model).joined()
        } catch (e: RuntimeException) {
            rules
        }
    }
}

internal class Joiner(private val input: SmsInput, private val rules: SmsInsight, private val model: ModelReading) {
    /** One thing that the model read, in the form of the rules. [over]: good enough against another value of the rules. */
    private class Said<T>(val it: T, val over: Boolean)
    private class Sum(val money: Money, val at: Amount, val hasCurrency: Boolean)
    private class Moment(val at: Long, val dayOnly: Boolean, val dayGuessed: Boolean)

    private val body = input.body
    private val m by lazy(LazyThreadSafetyMode.NONE) { Message(input, Readers.data, Readers.senders.read(input.sender, input.region), Readers.money) }

    /** Only pieces that really stand in the message. Of two that share a letter the surer one counts. */
    private val values: List<ModelValue> = ArrayList<ModelValue>().also { kept ->
        for (v in model.values.filter { it.start in 0 until it.end && it.end <= body.length && isShare(it.confidence) && body.regionMatches(it.start, it.text, 0, it.end - it.start) && it.text.length == it.end - it.start }.sortedByDescending { it.confidence })
            if (v.text.isNotBlank() && kept.none { v.start < it.end && it.start < v.end }) kept += v
        kept.sortBy { it.start }
    }
    private val kindSaid = model.kind.takeIf { isShare(it.confidence) }
    /** The end of a message can turn its meaning, so one that was cut says nothing about money. */
    private val moneySaid = model.money.takeIf { !model.cut && isShare(it.confidence) && good(it) }
    private val waySaid = model.direction.takeIf { !model.cut && isShare(it.confidence) && good(it) && it.value != ModelDirection.NONE }
    /** The money moved, but the message does not say in which direction: then a direction of the rules is a guess. */
    private val noWay = moneySaid?.value == ModelMoney.DONE && isShare(model.direction.confidence) && model.direction.value == ModelDirection.NONE && good(model.direction)
    private val veto = model.veto && !model.cut && isShare(model.money.confidence) && model.money.value != ModelMoney.DONE

    /** Fraud and advertising never count as money, whoever says so. */
    private val unwanted = rules.kind in UNWANTED || kindSaid != null && good(kindSaid) && kindSaid.value in UNWANTED
    private var doubt = false
    /** The detail to fill comes from [Loose]: its values are guesses and give way to every value that the model is good at. */
    private var guess = false

    fun joined(): SmsInsight {
        val kind = kind()
        if (kind == MessageKind.SCAM) return if (rules.kind == MessageKind.SCAM) agreed() else fraud()
        val detail = detail(kind)
        val changed = kind != rules.kind
        val confidence = when {
            doubt -> minOf(rules.confidence, NOT_SURE)
            changed -> kindSaid!!.confidence.coerceIn(SURE, HIGHEST)
            kindSaid?.value == kind -> agreed().confidence
            else -> rules.confidence
        }
        if (!changed && detail == rules.detail && confidence == rules.confidence) return rules
        val chat = kind == MessageKind.PERSONAL
        return rules.copy(
            kind = kind, confidence = confidence, detail = detail,
            scamReasons = if (changed && rules.kind == MessageKind.SCAM) emptyList() else rules.scamReasons, scamSpans = if (changed && rules.kind == MessageKind.SCAM) emptyList() else rules.scamSpans,
            reminderHint = if (!chat) null else if (changed) Readers.chats.reminder(m) else rules.reminderHint,
            quickReplies = if (!chat) emptyList() else if (changed) Readers.chats.replies(m) else rules.quickReplies,
            why = (if (changed) emptyList() else rules.why) + Why(if (doubt) WhyCode.UNSURE else WhyCode.MODEL_VOTE),
        )
    }

    /** Both say the same. Who asks for a code is not telling about a payment, whatever else the message says. */
    private fun agreed(): SmsInsight =
        if (kindSaid?.value != rules.kind || rules.confidence >= SURE || rules.kind == MessageKind.TRANSACTION && ScamReader.asksForCode(m)) rules
        else rules.copy(confidence = kindSaid.confidence.coerceIn(SURE, HIGHEST), why = rules.why + Why(WhyCode.MODEL_VOTE))

    private fun kind(): MessageKind {
        val said = kindSaid ?: return rules.kind
        // A warning of fraud goes away only when the model is very sure of an honest kind, and never when the text wants a secret or an app.
        if (rules.kind == MessageKind.SCAM && said.value !in UNWANTED && said.confidence >= model.unscam && !wantsSecret && allowed(said)) return said.value
        if (said.value == rules.kind || rules.kind == MessageKind.SCAM || !good(said)) return rules.kind
        if ((said.overRules || said.confidence >= (if (rules.confidence < SURE) 0f else HOLDS[rules.kind] ?: SURE)) && allowed(said) && !losesCode(said)) return said.value
        doubt = true
        return rules.kind
    }

    /** What the message itself must show before the model may change the kind. */
    private fun allowed(said: ModelAnswer<MessageKind>): Boolean {
        val known = m.sender.brand != null
        val company = m.sender.isRegistered || known
        return when (said.value) {
            // Anybody can get a header that looks like a company, and even a real one can be misused: how much a name protects is a limit of the pack.
            MessageKind.SCAM -> !input.isSavedContact && when {
                m.sender.isRegistered && known -> said.confidence >= model.scamKnown
                signs -> true
                m.sender.info.isPhoneNumber -> said.confidence >= model.scamPhone
                else -> said.confidence >= if (known) model.scamAlone else model.scamNew
            }
            MessageKind.SPAM -> !known && !input.isSavedContact
            MessageKind.PERSONAL -> !company
            MessageKind.OTP -> code() != null || Readers.codes.read(m)?.clear == true
            else -> true
        }
    }

    /** A code that the user waits for must not disappear: the model takes the message away from the codes only when it sees no code, or when the new detail shows it. A sure word of fraud about a stranger's message counts more. */
    private fun losesCode(said: ModelAnswer<MessageKind>): Boolean {
        if (said.value == MessageKind.SCAM && m.sender.info.isPhoneNumber) return false
        val code = (rules.detail as? Detail.Otp)?.code ?: return false
        return values.any { it.role == ModelRole.CODE && sameCode(plain(it), plain(code)) } && (said.value != MessageKind.ORDER || code() == null)
    }

    private val scam by lazy(LazyThreadSafetyMode.NONE) { Readers.scams.read(m) }
    private val wantsSecret get() = rules.scamReasons.any { it == ScamReason.ASKS_FOR_SECRET || it == ScamReason.APP_INSTALL } || Readers.scams.wantsSecret(m)
    private val signs get() = scam.reasons.isNotEmpty() && scam.score >= 1f

    /** The screens show the reasons, so each one must be true. Without a sign of the rules there is only the model's own word. */
    private fun fraud() = rules.copy(
        kind = MessageKind.SCAM, confidence = kindSaid!!.confidence.coerceIn(SURE, HIGHEST), detail = null,
        scamReasons = if (signs) scam.reasons else listOf(ScamReason.LOOKS_LIKE_FRAUD), scamSpans = if (signs) scam.spans else emptyList(),
        reminderHint = null, quickReplies = emptyList(), why = if (signs) listOf(Why(WhyCode.WARNING_SIGNS, scam.evidence.values.firstOrNull()), Why(WhyCode.MODEL_VOTE)) else listOf(Why(WhyCode.SCAM_LOOKS_LIKE)),
    )

    // Details. What the rules read stays; the model fills what is missing and changes a value only when it is good enough for that.

    private fun detail(kind: MessageKind): Detail? {
        val same = kind == rules.kind
        val own = if (same) rules.detail else read(kind)?.let { Readers.asWritten(m, it) }
        // The model read the message as something else, so its pieces have another meaning. Only its word about money counts.
        // A payment and a bill name the same things.
        val fits = kindSaid?.value == kind || same && kind in PAID && kindSaid?.value in PAID
        return when (kind) {
            MessageKind.TRANSACTION -> payment(own as? Detail.Transaction, fits) ?: if (own is Detail.Balance || fits) balance(own as? Detail.Balance) else null
            MessageKind.OTP -> if (own is Detail.Otp? && fits) otp(own) else own
            MessageKind.BILL -> if (own is Detail.Bill? && fits) bill(own) else own
            // The driver at the door or the technician wants the code; without a day or a time there is nothing better to show.
            MessageKind.TRAVEL -> if (own is Detail.Trip? && fits) (if (noDay && own?.departsAt == null && (own == null || own.mode == Detail.Trip.Mode.CAB || bare(own)) && !m.sender.sectorIs("air", "rail", "bus")) spoken("cab") else null) ?: trip(own) ?: spoken("cab") else own
            MessageKind.APPOINTMENT -> if (own is Detail.Event? && fits) (if (noDay && own?.at == null && own?.type in VISITS) spoken("service") else null) ?: event(own) else own
            MessageKind.ORDER -> if (own is Detail.Parcel? && fits) parcel(own) else own
            MessageKind.OFFER -> if (own is Detail.Offer? && fits) offer(own) else own
            MessageKind.SERVICE -> if (own is Detail.Balance? && fits) balance(own) ?: spoken() else own
            else -> own
        }
    }

    /** A card with nothing but a vehicle: "Your car TN 01 AB 1234 is here". */
    private fun bare(t: Detail.Trip) = (t.status == null || t.status == "Arriving") && t.from == null && t.to == null && t.arrivesAt == null && t.reference == null && t.seats.isEmpty()

    /** No day, time or seat that the model is good at. */
    private val noDay get() = values.none { it.role in WHEN && (it.alone || it.overRules) }

    /** The rules' own reading for a kind that they did not choose. */
    private fun read(kind: MessageKind): Detail? = when (kind) {
        MessageKind.TRANSACTION -> Readers.payments.read(m)?.shown
        MessageKind.OTP -> Readers.codes.read(m)?.takeIf { it.clear }?.let { Detail.Otp(it.code, Readers.codes.purpose(m), m.amounts.firstOrNull()?.money, Readers.codes.expiry(m, it)) }
        MessageKind.BILL -> Readers.bills.read(m, m.labels)?.detail
        MessageKind.TRAVEL -> Readers.trips.read(m)?.detail
        MessageKind.APPOINTMENT -> Readers.events.read(m)?.detail
        MessageKind.ORDER -> Readers.parcels.read(m, null)?.detail
        MessageKind.OFFER -> Readers.offers.read(m)
        MessageKind.SERVICE -> Balances.read(m)
        else -> null
    }

    private fun payment(own: Detail.Transaction?, fits: Boolean): Detail.Transaction? {
        val sum = sum(ModelRole.AMOUNT)
        val state = moneySaid?.value
        if (own == null) {
            // Nothing that the rules could count. Without an amount and a state there is nothing to show; without a direction the amount has no sign.
            val next = if (state == ModelMoney.DUE) Status.UPCOMING else STATES[state]
            if (!fits || sum == null || next == null) return null
            val incoming = (waySaid ?: model.direction).value == ModelDirection.IN
            val name = otherSide()?.it
            val account = account()?.it ?: Accounts.find(m, incoming)
            val new = Detail.Transaction(sum.it.money, incoming, name, account, null, sum(ModelRole.BALANCE)?.it?.money, null, Readers.payments.category(m, incoming, null, name, null), reference(ModelRole.REF, SHORT)?.it,
                next, directionSure = waySaid != null && (next != Status.DONE || counts(sum, incoming)), teller = m.sender.teller)
            return timed(new)
        }
        val next = STATES[state]
        var d: Detail.Transaction = own
        // The rules chose another kind first. Their own reading of a payment counts now only when the model says the same.
        if (rules.kind != MessageKind.TRANSACTION && (m.sender.info.isPhoneNumber || state != ModelMoney.DONE || waySaid?.value != (if (own.incoming) ModelDirection.IN else ModelDirection.OUT))) d = d.copy(directionSure = false)
        if (state != null && next != own.status) when {
            state == ModelMoney.DONE -> if (moneySaid.overRules && waySaid != null && sum != null && counts(sum, waySaid.value == ModelDirection.IN)) d = d.copy(status = Status.DONE, directionSure = true, incoming = waySaid.value == ModelDirection.IN) else doubt = true
            // A balance, an offer or no payment at all: there is nothing to show as a payment.
            moneySaid.overRules -> d = if (next == null) return null else d.copy(status = next)
            else -> doubt = true
        }
        if (d.status == Status.DONE) {
            // The rules' own payment stays out of the sums when the model denies it, or does not say "done" surely enough.
            val unproved = own.status == Status.DONE && !model.cut && (model.money.confidence < model.payDoubt || model.payDoubt > 0f && model.money.value != ModelMoney.DONE)
            if (veto || (unproved || noWay) && d.directionSure) { d = d.copy(directionSure = false); doubt = true }
            val incoming = waySaid?.let { it.value == ModelDirection.IN }
            if (incoming != null && incoming != d.incoming && d.directionSure) {
                if (waySaid.overRules && state == ModelMoney.DONE) d = d.copy(incoming = incoming) else { d = d.copy(directionSure = false); doubt = true }
            } else if (incoming != null && !d.directionSure && !veto && !unproved && sum != null && counts(sum, incoming)) d = d.copy(incoming = incoming, directionSure = true)
            if (unwanted) d = d.copy(directionSure = false)
        }
        if (!fits) return d
        // A fee, a tax or a discount never takes the place of the total.
        if (sum != null && sum.it.money != d.amount) { if (sum.over && sum.it.hasCurrency && !(beside(sum.it.at) && m.amounts.filter { it.money == d.amount }.let { all -> all.isEmpty() || !all.all(::beside) })) d = d.copy(amount = sum.it.money) else doubt = true }
        val named = d.counterparty
        d = timed(d.copy(
            counterparty = pick(d.counterparty, otherSide(), ::sameName), accountEnding = pick(d.accountEnding, account(), ::sameEnding),
            balance = pick(d.balance, sum(ModelRole.BALANCE)?.let { Said(it.it.money, it.over) }), reference = pick(d.reference, reference(ModelRole.REF, SHORT), ::sameCode),
        ))
        return if (d.counterparty == named) d else d.copy(spendCategory = Readers.payments.category(m, d.incoming, d.instrument, d.counterparty, null))
    }

    private fun beside(a: Amount) = Readers.payments.isAside(m, a) || m.labels.items.any { it.amount === a && (it.label == Label.BALANCE || it.label == Label.LIMIT) }

    private fun timed(d: Detail.Transaction): Detail.Transaction {
        val t = moment { m.time.startOf(it.date) }?.takeIf { !it.it.dayGuessed } ?: return d
        return if (better(d.at, d.dayOnly, t)) d.copy(at = t.it.at, dayOnly = t.it.dayOnly) else d
    }

    /**
     * May a payment that only the model read stand in the sums? It must be sure enough about the money ([ModelReading.payAlone])
     * and the direction ([ModelReading.payWay]), and good at exactly one amount, which has a currency (or it is sure enough of a
     * bare number, [ModelReading.payBare]). Nothing in the sentence may say that the money did not move, unless the model is
     * surer than that ([ModelReading.payProof]). A phone number never counts: anybody can write "Rs 5,000 credited to your account". That a shop and the bank
     * tell about the same payment is the app's part ([Detail.Transaction.teller]).
     */
    private fun counts(sum: Said<Sum>, incoming: Boolean): Boolean {
        if (unwanted || veto || moneySaid?.value != ModelMoney.DONE || moneySaid.confidence < model.payAlone || waySaid == null || waySaid.confidence < model.payWay) return false
        val amount = values.singleOrNull { it.role == ModelRole.AMOUNT && (it.alone || it.overRules) } ?: return false
        if (!sum.it.hasCurrency && amount.confidence < model.payBare) return false
        if (m.sender.info.isPhoneNumber || ScamReader.asksForCode(m)) return false
        return minOf(moneySaid.confidence, waySaid.confidence) >= model.payProof || PaymentProof.read(m, sum.it.at, incoming).verdict == PaymentProof.Verdict.MOVED
    }

    /** Only what is there, never a payment. A new one needs the model's word that the message tells a balance and nothing else. */
    private fun balance(own: Detail.Balance?): Detail.Balance? {
        val sum = sum(ModelRole.BALANCE)?.takeIf { it.it.hasCurrency || m.sender.sectorIs("bank", "card", "wallet") }
        if (own == null && (sum == null || model.cut || model.money.value != ModelMoney.BALANCE || !isShare(model.money.confidence) || model.money.confidence < SURE || unwanted || m.has(Tag.BILL_DUE) || values.any { it.role == ModelRole.AMOUNT && (it.alone || it.overRules) })) return null
        val d = own ?: Detail.Balance(sum!!.it.money, null, Balances.at(m))
        return d.copy(balance = pick(d.balance, sum?.let { Said(it.it.money, it.over) })!!, accountEnding = pick(d.accountEnding, account(), ::sameEnding))
    }

    private fun otp(own: Detail.Otp?): Detail.Otp? {
        val said = code() ?: return own
        val amount = sum(ModelRole.AMOUNT)?.it?.money
        val new = Detail.Otp(said.it.code, own?.purpose ?: Readers.codes.purpose(m), own?.amount ?: amount, own?.expiresAt ?: Readers.codes.expiry(m, said.it))
        if (own == null || sameCode(own.code, said.it.code)) return if (own == null) new else new.copy(code = own.code)
        if (said.over) return new
        // Two numbers fit. A wrong code is worse than none.
        doubt = true
        return own.takeIf { rules.kind == MessageKind.OTP && rules.confidence >= SURE }
    }

    /**
     * A code to say or type at a gate, a door or a lock, in a message that has nothing else to show. Only from a company with a registered or known name, never in advertising or beside a sign of fraud.
     * A company of the [trade] says "Share the start OTP with the driver" or "Give the happy code to the technician" at every visit; anybody else who asks for a code shows none.
     */
    private fun spoken(trade: String? = null): Detail.Otp? {
        val from = m.sender.info
        if (from.isPhoneNumber || from.suffix == SenderSuffix.PROMOTIONAL || !m.sender.isRegistered && from.brand == null || unwanted) return null
        val visit = trade != null && m.sender.isRegistered && m.sender.sectorIs(trade) && !m.has(Tag.SCAM_APP, Tag.SCAM_KYC, Tag.SCAM_THREAT)
        if (if (visit) scam.reasons.any { it != ScamReason.ASKS_FOR_SECRET } else scam.reasons.isNotEmpty() || wantsSecret || m.has(Tag.SCAM_SECRET, Tag.SECRET_WORD)) return null
        val said = code() ?: return null
        // One doubtful place of this number ("Customer ID 330-918", a link) is enough to show nothing.
        val spots = values.filter { it.role == ModelRole.CODE && plain(it).let { t -> sameCode(t, said.it.code) || sameCode(t.substringAfter('-'), said.it.code) } }
        if (spots.none { it.overRules }) return null
        val places = (spots.map(::placed) + placesOf(said.it.code.lowercase())).map { it ?: return null }
        if (places.any { Readers.codes.isTaken(m, it.first, it.last + 1) || CodePlace.isOther(m, it.first, it.last + 1) }) return null
        // Letters in front belong to it here ("check-in key LT-88204"); a sign-in code is typed without them. Two keys that differ in them are no answer.
        val heads = places.map(::headOf).distinct()
        if (heads.size != 1) return null
        // A keypad wants its signs too: "door code 3917#".
        val end = if (places.any { m.text.getOrNull(it.last + 1) == '#' }) "#" else ""
        val start = if (end != "" && places.any { m.text.getOrNull(it.first - 1) == '*' }) "*" else ""
        return Detail.Otp(start + whole(said.it.code, heads[0]) + end, party()?.it, null, Readers.codes.expiry(m, said.it))
    }

    private fun whole(code: String, head: String) = if (code.startsWith(head)) code else head + code

    /** The number from [at] on is the postal code of an address: "PIN code is 797001". Not when somebody is to be told it: "share PIN code 482913". */
    private fun postal(at: Int): Boolean {
        val front = m.low.substring(maxOf(0, at - 40), at).trimEnd(' ', ':', '-', '(').removeSuffix(" is").removeSuffix(".").removeSuffix(" no")
        return POSTAL.any(front::endsWith) && SAY_IT.none(front::contains)
    }

    /** The capitals and the hyphen in front of the digits of a key: "LT-" of "LT-88204". Empty without them. [tight]: "IS - 4821" is a sentence, no key. */
    private fun headOf(place: IntRange, tight: Boolean = false): String {
        val digit = (place.first..place.last).firstOrNull { m.text[it].isDigit() } ?: return ""
        val front = m.text.substring(0, digit).removeSuffix(" ")
        if (!front.endsWith('-')) return ""
        val word = front.dropLast(1).removeSuffix(" ")
        if (tight && word.length != digit - 1) return ""
        val head = word.takeLastWhile { it in 'A'..'Z' }
        val before = word.getOrNull(word.length - head.length - 1)
        return if (head.length in 1..3 && head !in NO_HEAD && before?.isLetterOrDigit() != true) "$head-" else ""
    }

    /** Every place of [code] in the text, also with up to three spaces or hyphens between its characters. */
    private fun placesOf(code: String): List<IntRange> = m.low.indices.mapNotNull { from ->
        var at = from
        for ((i, c) in code.filter { it !in " -" }.withIndex()) {
            if (i > 0) { val gap = at; while (at < m.low.length && at < gap + 3 && m.low[at] in " -") at++ }
            if (m.low.getOrNull(at++) != c) return@mapNotNull null
        }
        from until at
    }

    private fun bill(own: Detail.Bill?): Detail.Bill? {
        val sum = sum(ModelRole.AMOUNT)
        val least = sum(ModelRole.MIN_DUE)
        val due = moment { m.time.dayOf(it.date) }?.takeIf { !it.it.dayGuessed }
        if (own == null && sum == null && least == null && due == null) return null
        val d = own ?: Readers.bills.loose(m, m.labels).also { guess = true }
        val paid = if (moneySaid?.overRules == true) moneySaid.value == ModelMoney.DONE || d.paid && moneySaid.value !in OWED else d.paid
        val new = d.copy(
            biller = pick(d.biller, party(), ::sameName), amount = pick(d.amount, sum?.let { Said(it.it.money, it.over) }),
            minimumDue = pick(d.minimumDue, least?.let { Said(it.it.money, it.over) }), accountEnding = pick(d.accountEnding, account(), ::sameEnding), paid = paid,
        )
        return if (due != null && better(d.dueAt, d.dueDayOnly, due)) new.copy(dueAt = due.it.at, dueDayOnly = due.it.dayOnly) else new
    }

    private fun trip(own: Detail.Trip?): Detail.Trip? {
        val number = one(ModelRole.NUMBER) { v -> plain(v).uppercase().takeIf { TRIP_NUMBER.matches(it) } }
        val from = place(ModelRole.FROM)
        val to = place(ModelRole.TO)
        val pnr = reference(ModelRole.PNR) ?: reference(ModelRole.REF)
        val time = moment { m.time.startOf(it.date) }
        if (own == null && number == null && to == null && pnr == null && time == null) return null
        val d = own ?: Loose.trip(m)?.also { guess = true } ?: Detail.Trip(mode(number?.it) ?: return null, null, null, null, null, null, null, emptyList(), null, null)
        val seats = seats()
        val newNumber = pick(d.number, number?.let { Said(if (d.mode == Detail.Trip.Mode.FLIGHT) spaced(it.it) else it.it, it.over) }, ::sameCode)
        val new = d.copy(
            number = newNumber, name = if (d.mode == Detail.Trip.Mode.TRAIN && newNumber != d.number) m.data.trains[newNumber] else d.name, from = pick(d.from, from, ::sameName), to = pick(d.to, to, ::sameName),
            seats = d.seats.ifEmpty { seats }, reference = pick(d.reference, pnr?.let { Said(it.it.uppercase(), it.over) }, ::sameCode),
        )
        return if (time != null && better(d.departsAt, d.dayOnly, time)) new.copy(departsAt = time.it.at, dayOnly = time.it.dayOnly) else new
    }

    /** "6E2134" is "6E 2134", as the rules write it. */
    private fun spaced(number: String) = FLIGHT.matchAt(number, 0)?.takeIf { it.value == number }?.let { it.groupValues[1] + " " + it.groupValues[2] } ?: number

    private fun mode(number: String?): Detail.Trip.Mode? = when {
        m.sender.sectorIs("rail") -> Detail.Trip.Mode.TRAIN
        m.sender.sectorIs("air") -> Detail.Trip.Mode.FLIGHT
        m.sender.sectorIs("bus") -> Detail.Trip.Mode.BUS
        m.sender.sectorIs("cab") -> Detail.Trip.Mode.CAB
        m.sender.sectorIs("metro") -> Detail.Trip.Mode.METRO
        number == null -> null
        number.length == 5 && number.all { it in '0'..'9' } -> Detail.Trip.Mode.TRAIN
        PLATE.matches(number) -> Detail.Trip.Mode.CAB
        FLIGHT.matches(number) -> Detail.Trip.Mode.FLIGHT
        else -> null
    }

    private fun event(own: Detail.Event?): Detail.Event? {
        val title = party()
        val place = place(ModelRole.PLACE)
        val seats = seats()
        val ref = reference(ModelRole.REF, TOKEN)
        val time = moment { m.time.dayOf(it.date) }
        if (own == null && title == null && place == null && seats.isEmpty() && time == null) return null
        val d = own ?: Loose.visit(m).also { guess = true }
        val new = d.copy(title = pick(d.title, title, ::sameName), place = pick(d.place, place, ::sameName), seats = d.seats.ifEmpty { seats }, reference = pick(d.reference, ref, ::sameCode))
        val named = time != null && !time.it.dayGuessed && d.dayGuessed
        return if (time != null && (named || better(d.at, d.dayOnly, time))) new.copy(at = time.it.at, dayOnly = time.it.dayOnly, dayGuessed = time.it.dayGuessed) else new
    }

    private fun parcel(own: Detail.Parcel?): Detail.Parcel? {
        val tracking = reference(ModelRole.TRACKING)
        val order = reference(ModelRole.REF, TOKEN)
        // Money that comes back, or a voucher, is not what the order costs.
        val cost = sum(ModelRole.AMOUNT)?.takeIf { model.direction.value != ModelDirection.IN && model.money.value != ModelMoney.OFFER && model.money.value != ModelMoney.PENDING }
        val courier = party()
        // Who hands over a parcel wants the whole key: "F-3462". The PIN code of an address is none.
        val code = code()?.takeUnless { it.it.code.length == 6 && postal(it.it.start) }
        val whole = code?.let { Said(whole(it.it.code, headOf(it.it.start until it.it.end, tight = true)), it.over) }
        val by = moment { m.time.endOf(it.date) }
        if (own == null && tracking == null && order == null && courier == null && code == null && by == null) return null
        var d = own ?: Loose.parcel(m).also { guess = true }
        // The number that the rules took for the courier's is the shop's, or the other way round.
        val wasOrder = order != null && (order.over || guess) && d.trackingId?.let { sameCode(it, order.it) } == true
        val wasTracking = tracking != null && (tracking.over || guess) && d.orderId?.let { sameCode(it, tracking.it) } == true
        if (wasOrder || wasTracking) d = d.copy(trackingId = if (wasTracking) d.orderId else null, orderId = if (wasOrder) d.trackingId else null)
        val here = d.stage == Detail.Parcel.Stage.DELIVERED || d.stage == Detail.Parcel.Stage.RETURNED
        val number = pick(d.trackingId, tracking, ::sameCode)
        val new = d.copy(
            trackingId = number, courier = pick(d.courier, courier, ::sameName), deliveryCode = pick(d.deliveryCode?.let { if (code != null && sameCode(it, code.it.code)) whole!!.it else it }, whole, ::sameCode),
            orderId = pick(d.orderId, order, ::sameCode)?.takeUnless { number != null && sameCode(it, number) }, amount = pick(d.amount, cost?.let { Said(it.it.money, it.over) }),
        )
        return if (by != null && !here && !by.it.dayGuessed && better(d.expectedAt, d.dayOnly, by)) new.copy(expectedAt = by.it.at, dayOnly = by.it.dayOnly) else new
    }

    private fun offer(own: Detail.Offer?): Detail.Offer {
        val d = own ?: Readers.offers.read(m)
        val coupon = one(ModelRole.COUPON) { v -> v.text.takeIf { COUPON.matches(it) } }
        val until = moment { m.time.endOf(it.date) }?.takeIf { !it.it.dayGuessed }
        val new = d.copy(coupon = pick(d.coupon, coupon, ::sameCode))
        return if (until != null && better(d.expiresAt, d.dayOnly, until)) new.copy(expiresAt = until.it.at, dayOnly = until.it.dayOnly) else new
    }

    // From a piece of the message to a value. Null when the piece does not look like what the model says it is.

    /** The value of [role], when all pieces with this role that the model is good at say the same. */
    private fun <T> one(role: ModelRole, turn: (ModelValue) -> T?): Said<T>? {
        var found: Said<T>? = null
        for (v in values) {
            if (v.role != role || !(v.alone || v.overRules)) continue
            val it = turn(v) ?: continue
            if (found != null && found.it != it) return null
            found = Said(it, v.overRules && v.confidence >= (CLASH[role] ?: 0f) || found?.over == true)
        }
        return found
    }

    private fun sum(role: ModelRole): Said<Sum>? {
        var first: Sum? = null
        val same = one(role) { v -> amount(v)?.also { if (first == null) first = it }?.money }
        return if (same == null) null else Said(first!!, same.over)
    }

    /** An amount has a currency beside it, or it is a number that the model is sure of, or the message has a word about money: "debited by 500.0". */
    private fun amount(v: ModelValue): Sum? {
        val at = placed(v) ?: return null
        val text = m.low.substring(at.first, at.last + 1)
        val read = m.amounts.firstOrNull { it.start < at.last + 1 && at.first < it.end }
        if (read != null) return Sum(read.money, read, true)
        if (!PLAIN_AMOUNT.matches(text) || !(v.confidence >= PLAIN || m.has(*MONEY_WORDS)) || touchesNumber(v)) return null
        val money = Readers.money.plain(text, input.region) ?: return null
        return Sum(money, Amount(at.first, at.last + 1, money), false)
    }

    /** A code stands alone, has the form of one, and is no amount, date, link or phone number. */
    private fun code(): Said<OtpFound>? {
        var place: IntRange? = null
        val code = one(ModelRole.CODE) { v ->
            val at = placed(v)
            val text = plain(v)
            val digits = CODE_DIGITS.matchAt(text, 0)?.groupValues?.get(1)?.filter { it in '0'..'9' }?.takeIf { it.length in 3..8 }
            val word = digits ?: v.text.map { it.digitToIntOrNull()?.digitToChar() ?: it }.joinToString("").takeIf { CODE_LETTERS.matches(it) && it.any(Char::isDigit) }
            if (at == null || word == null || touchesNumber(v) || Readers.codes.isTaken(m, at.first, at.last + 1) || !v.overRules && CodePlace.isOther(m, at.first, at.last + 1)) null else word.also { if (place == null) place = at }
        } ?: return null
        return Said(OtpFound(code.it, place!!.first, place.last + 1, 0, OtpFound.Use.SIGN_IN), code.over)
    }

    private fun account() = one(ModelRole.ACCOUNT) { v -> plain(v).filter { it in '0'..'9' }.takeIf { it.length >= 3 }?.takeLast(4)?.takeUnless { Accounts.onlyForeign(m, it) } }

    /** [short]: a form of fewer letters that is good here too. */
    private fun reference(role: ModelRole, short: Rx? = null) = one(role) { v -> plain(v).let { v.text.takeIf { _ -> it.any(Char::isDigit) && (REFERENCE.matches(it) || short?.matches(it) == true) } } }

    /** A person, a shop or a company. */
    private fun party() = one(ModelRole.PARTY) { v -> Names.clean(v.text.substringBefore('@')) }
    /** Who paid or was paid. A bank's own name is no news; a shop that writes about its own payment is the other side. */
    private fun otherSide() = party()?.takeIf { m.sender.teller == Detail.Transaction.Teller.OTHER || !it.it.equals(m.sender.brand?.name, true) }

    private fun place(role: ModelRole) = one(role) { v -> v.text.takeIf { it.length in 2..48 && it.any(Char::isLetter) && '\n' !in it }?.let(Names::title) }

    private fun seats(): List<String> = values.filter { it.role == ModelRole.SEAT && (it.alone || it.overRules) }.map { it.text }.filter { it.length <= 12 && it.any(Char::isDigit) }.distinct().take(12)

    /** Day and time of the main event. [day] turns a day without a time into a moment, as each kind of detail does it. */
    private fun moment(day: (DateToken) -> Long): Said<Moment>? {
        val date = one(ModelRole.DATE) { v -> token(v, m.time.dates, { it.start }, { it.end }) ?: again(v, "on ").time.dates.singleOrNull()?.let { d -> placed(v)?.let { DateToken(it.first, it.last + 1, d.date, d.relative) } } }
        val time = one(ModelRole.TIME) { v -> token(v, m.time.times, { it.start }, { it.end }) ?: again(v, "at ").time.times.singleOrNull() }
        if (date == null && time == null) return null
        val clock = time?.it ?: m.time.timeFor(date!!.it)?.takeIf { it.exact }
        val at = if (clock == null) day(date!!.it) else m.time.moment(date?.it, clock) ?: return null
        return Said(Moment(at, clock == null, date == null), date?.over != false && time?.over != false)
    }

    private fun <T> token(v: ModelValue, all: List<T>, start: (T) -> Int, end: (T) -> Int): T? {
        val at = placed(v) ?: return null
        return all.firstOrNull { start(it) <= at.last && at.first < end(it) }
    }

    /** "28/12" alone is no date for the rules. The model knows that it is one. */
    private fun again(v: ModelValue, lead: String) = Message(input.copy(body = lead + v.text), Readers.data, m.sender, Readers.money)

    /** The model's moment is news: the rules have none, or only the day of it, or the model is good enough against them. */
    private fun better(own: Long?, ownDayOnly: Boolean, said: Said<Moment>): Boolean = when {
        own == null -> true
        own == said.it.at -> false
        said.it.dayGuessed -> false
        ownDayOnly && !said.it.dayOnly && sameDay(own, said.it.at) -> true
        else -> (said.over || guess) && !(said.it.dayOnly && sameDay(own, said.it.at))
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val zone = runCatching { ZoneId.of(input.zone) }.getOrDefault(ZoneOffset.UTC)
        fun day(at: Long) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
        return day(a) == day(b)
    }

    private fun <T> pick(own: T?, said: Said<T>?, same: (T, T) -> Boolean = { a, b -> a == b }): T? = if (said == null || own != null && (same(own, said.it) || !said.over && !guess)) own else said.it

    /** The place of a piece in the folded text of the rules. */
    private fun placed(v: ModelValue): IntRange? {
        val f = m.f
        var a = 0
        while (a < f.length && f.original(a, a + 1).last < v.start) a++
        var b = a
        while (b < f.length && f.original(b, b + 1).first < v.end) b++
        return if (b > a) a until b else null
    }

    /** The piece is only a part of a longer number. */
    private fun touchesNumber(v: ModelValue): Boolean {
        fun digit(i: Int) = body.getOrNull(i)?.isDigit() == true
        fun joint(i: Int) = body.getOrNull(i).let { it == '.' || it == ',' }
        return digit(v.start) && (digit(v.start - 1) || joint(v.start - 1) && digit(v.start - 2)) || digit(v.end - 1) && (digit(v.end) || joint(v.end) && digit(v.end + 1))
    }

    /** Lower case and one kind of digit. */
    private fun plain(v: ModelValue) = plain(v.text)
    private fun plain(s: String) = Folded.plain(s)

    private fun sameName(a: String, b: String) = a.equals(b, true) || a.contains(b, true) || b.contains(a, true)
    private fun sameEnding(a: String, b: String) = a.endsWith(b) || b.endsWith(a)
    private fun sameCode(a: String, b: String) = letters(a) == letters(b)
    private fun letters(s: String) = s.filter(Char::isLetterOrDigit).uppercase()

    private companion object {
        const val SURE = 0.6f
        const val NOT_SURE = 0.55f
        const val HIGHEST = 0.97f
        /**
         * How sure the model must be against a sure answer of the rules. Where both differ, the model is right more often at
         * every confidence, except against these two (measured on the calibration messages of model 10). Others: [SURE].
         */
        val HOLDS = mapOf(MessageKind.TRAVEL to 0.85f, MessageKind.APPOINTMENT to 0.7f)
        /** Where both read another value, these need more than the limit of the pack: below it the rules are right as often. */
        val CLASH = mapOf(ModelRole.AMOUNT to 0.8f, ModelRole.CODE to 0.9f)
        val PAID = setOf(MessageKind.TRANSACTION, MessageKind.BILL)
        val UNWANTED = setOf(MessageKind.SCAM, MessageKind.SPAM)
        val VISITS = setOf(null, Detail.Event.Type.SERVICE, Detail.Event.Type.OTHER)
        val WHEN = setOf(ModelRole.DATE, ModelRole.TIME, ModelRole.SEAT)
        val STATES = mapOf(ModelMoney.DONE to Status.DONE, ModelMoney.FAILED to Status.FAILED, ModelMoney.PENDING to Status.PENDING, ModelMoney.REQUEST to Status.PENDING, ModelMoney.UPCOMING to Status.UPCOMING)
        val OWED = setOf(ModelMoney.DUE, ModelMoney.UPCOMING, ModelMoney.REQUEST, ModelMoney.FAILED)
        val MONEY_WORDS = arrayOf(Tag.TXN_DEBIT, Tag.TXN_CREDIT, Tag.TXN_REFUND, Tag.TXN_REQUEST, Tag.TXN_ACCOUNT, Tag.MEAN_MONEY, Tag.MEAN_IN, Tag.MEAN_OUT, Tag.MEAN_BACK, Tag.MEAN_BILL, Tag.MEAN_PAYBY, Tag.BILL_WORD, Tag.BILL_DUE)
        val NO_HEAD = setOf("OTP", "PIN", "PWD", "NO", "ID", "KEY", "BOX", "BAY", "LOT", "IS", "FOR", "TO", "USE", "PM")
        val POSTAL = listOf("pin code", "pincode", "postal code")
        val SAY_IT = listOf("share ", "tell ", "give ", "show ", "enter ")
        /** From here on a bare number is an amount because the model says so. */
        const val PLAIN = 0.8f
        val PLAIN_AMOUNT = Rx("""\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d{1,9}(?:\.\d{1,2})?""")
        val CODE_DIGITS = Rx("""(?:[a-z]{1,3}-)?(\d{3,8}|\d{2,4}(?:[ -]\d{2,4}){1,3}|\d(?: \d){3,7})$""")
        val CODE_LETTERS = Rx("""[A-Za-z0-9]{4,10}|[A-Z0-9]{2,5}-[A-Z0-9]{2,6}""")
        val REFERENCE = Rx("""(?:[a-z]{1,6} )?[a-z0-9][a-z0-9/_#.@-]{3,39}""")
        /** "Token 12" or "A17" at a doctor or an office. */
        val SHORT = Rx("""[a-z]{1,2}-?\d{2}""")
        val TOKEN = Rx("""\d{1,3}|[a-z]{1,2}-?\d{2}""")
        val PLATE = Rx("""[A-Z]{2}[ -]?\d{1,2}[ -]?[A-Z]{1,3}[ -]?\d{4}""")
        val COUPON = Rx("""(?=.*[A-Za-z])[A-Za-z0-9]{3,16}""")
        val TRIP_NUMBER = Rx("""[A-Z0-9][A-Z0-9 -]{1,13}""")
        val FLIGHT = Rx("""([A-Z][A-Z0-9]|[0-9][A-Z])[ -]?(\d{2,4})""")

        fun isShare(p: Float) = p in 0f..1f
        fun good(a: ModelAnswer<*>) = a.alone || a.overRules
    }
}
