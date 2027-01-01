package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Transaction.Status
import com.dhananjaytech.messages.intel.Detail.Transaction.Teller
import com.dhananjaytech.messages.intel.MessageKind.*
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Rules and model together. All messages and all readings are invented; no model runs here. */
class JoinTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = at(25, 9, 32)
    private val intel = RuleIntel()

    private fun at(day: Int, hour: Int = 0, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()
    private fun input(body: String, sender: String = "VM-HDFCBK-S") = SmsInput(sender, body, now)

    /** How good the model is at one answer: [LOW] says nothing, [ALONE] decides where the rules are not sure, [OVER] also against them. */
    private enum class P(val p: Float) { LOW(0.4f), ALONE(0.8f), OVER(0.97f) }
    private fun <T> answer(v: T, p: P) = ModelAnswer(v, p.p, p != P.LOW, p == P.OVER)
    private fun value(body: String, role: ModelRole, text: String, p: P) = body.indexOf(text).let { check(it >= 0) { text }; ModelValue(role, it, it + text.length, text, p.p, p != P.LOW, p == P.OVER) }

    private fun reading(body: String, kind: MessageKind, p: P, money: ModelMoney = ModelMoney.NONE, way: ModelDirection = ModelDirection.NONE, vararg values: Pair<ModelRole, String>, m: P = p, w: P = m, v: P = p, veto: Boolean = false, cut: Boolean = false) =
        ModelReading(answer(kind, p), answer(money, m), answer(way, w), values.map { value(body, it.first, it.second, v) }, veto, cut)

    private fun rules(kind: MessageKind, confidence: Float, detail: Detail? = null, i: SmsInput) = intel.analyze(i).copy(kind = kind, confidence = confidence, detail = detail, reminderHint = null, quickReplies = emptyList())
    private fun payment(i: SmsInsight) = i.detail as? Detail.Transaction
    private fun counts(i: SmsInsight) = JoinRun.counts(i)

    private val paid = "Rs 450.00 debited from A/c XX4821 to Ravi Stores on 25-12-26. UPI Ref 635912345678."
    private val paidValues = arrayOf(ModelRole.AMOUNT to "450.00", ModelRole.ACCOUNT to "4821", ModelRole.PARTY to "Ravi Stores", ModelRole.REF to "635912345678")
    /** New wording that the rules must not know: the tests give the rules' answer themselves. */
    private val odd = "Rs 450 zipped across to Ravi Stores out of XX4821, ref 635912345678."

    // Agreement

    @Test fun without_a_reading_the_rules_stand() {
        val i = input(paid)
        val r = intel.analyze(i)
        assertSame(r, Join.join(i, r, null))
        assertSame(r, Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, *paidValues)))
        val friend = SmsInput("+919000041007", "Dinner at 8?", now, isSavedContact = true)
        val chat = intel.analyze(friend)
        assertSame(chat, Join.join(friend, chat, reading(friend.body, SPAM, P.OVER)))
    }

    @Test fun the_same_answer_is_sure() {
        val i = input("Kindly note the update on your request.")
        val r = Join.join(i, rules(SERVICE, 0.4f, i = i), reading(i.body, SERVICE, P.ALONE))
        assertEquals(SERVICE, r.kind)
        assertTrue(r.confidence >= 0.6f)
    }

    // The model alone

    @Test fun the_model_names_the_kind_when_the_rules_are_not_sure() {
        val i = input("Kindly note the update on your request.")
        val r = rules(PERSONAL, 0.4f, i = i)
        assertEquals(SERVICE, Join.join(i, r, reading(i.body, SERVICE, P.ALONE)).kind)
        assertSame(r, Join.join(i, r, reading(i.body, SERVICE, P.LOW)))
    }

    @Test fun a_payment_of_the_model_counts_only_when_it_is_very_sure() {
        val i = input(odd)
        val r = rules(SERVICE, 0.4f, i = i)
        fun join(p: P, m: P) = Join.join(i, r, reading(odd, TRANSACTION, p, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450", *paidValues.drop(1).toTypedArray(), m = m))
        val review = join(P.ALONE, P.ALONE)
        assertEquals(Status.DONE, payment(review)?.status)
        assertFalse(counts(review))
        val sure = join(P.OVER, P.OVER)
        assertTrue(counts(sure))
        payment(sure)!!.let {
            assertEquals(Money(45000), it.amount); assertFalse(it.incoming)
            assertEquals("Ravi Stores", it.counterparty); assertEquals("4821", it.accountEnding); assertEquals("635912345678", it.reference)
        }
    }

    @Test fun a_payment_that_is_not_done_never_counts() {
        val i = input(odd)
        val r = rules(TRANSACTION, 0.4f, i = i)
        for (money in ModelMoney.entries - ModelMoney.DONE) {
            val joined = Join.join(i, r, reading(odd, TRANSACTION, P.OVER, money, ModelDirection.OUT, ModelRole.AMOUNT to "450"))
            assertFalse(counts(joined), "$money")
            assertEquals(money in setOf(ModelMoney.FAILED, ModelMoney.PENDING, ModelMoney.REQUEST, ModelMoney.UPCOMING, ModelMoney.DUE), joined.detail != null, "$money")
        }
    }

    @Test fun a_bare_number_never_counts() {
        val bare = "Token 450 zipped across to Ravi Stores."
        val i = input(bare)
        fun join(p: Float) = Join.join(i, rules(TRANSACTION, 0.4f, i = i), reading(bare, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT).copy(values = listOf(value(bare, ModelRole.AMOUNT, "450", P.OVER).copy(confidence = p))))
        assertNull(join(0.7f).detail)
        assertEquals(Money(45000), payment(join(0.97f))?.amount)
        assertFalse(counts(join(0.97f)))
        val word = "A/c XX4821 debited by 450.0 zipped across to Ravi Stores."
        val k = input(word)
        val joined = Join.join(k, rules(TRANSACTION, 0.4f, i = k), reading(word, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450.0"))
        assertEquals(Money(45000), payment(joined)?.amount)
    }

    @Test fun two_amounts_are_only_a_suggestion() {
        val two = "Rs 450 and Rs 300 zipped across to Ravi Stores."
        val i = input(two)
        assertFalse(counts(Join.join(i, rules(SERVICE, 0.4f, i = i), reading(two, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450", ModelRole.AMOUNT to "300"))))
    }

    @Test fun a_payment_says_who_tells_it() {
        val bank = listOf("VM-HDFCBK-S", "VM-PAYTMB-S", "VM-PHONPE-S")
        // A shop, a lender, a broker, and a sender that nobody knows.
        val other = listOf("VM-AMAZON-S", "VM-BAJAJF-S", "VM-ZERODH-S", "VM-NVLABS-S")
        for (sender in bank + other) {
            val teller = if (sender in bank) Teller.BANK else Teller.OTHER
            val i = input(odd, sender)
            val joined = Join.join(i, rules(SERVICE, 0.4f, i = i), reading(odd, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450"))
            assertTrue(counts(joined), sender)
            assertEquals(teller, payment(joined)?.teller, sender)
            // The rules alone say the same.
            assertEquals(teller, payment(intel.analyze(input(paid, sender)))?.teller, sender)
        }
    }

    @Test fun a_payment_from_a_phone_number_is_only_a_suggestion() {
        val i = input(odd, "+919000041007")
        val joined = Join.join(i, rules(SERVICE, 0.4f, i = i), reading(odd, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450"))
        assertEquals(Money(45000), payment(joined)?.amount)
        assertEquals(Teller.OTHER, payment(joined)?.teller)
        assertFalse(counts(joined))
    }

    @Test fun the_pack_says_how_sure_a_payment_of_the_model_must_be() {
        fun joined(body: String, sender: String, limit: Float, p: P = P.ALONE, w: P = p): SmsInsight {
            val i = input(body, sender)
            return Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, TRANSACTION, p, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450", w = w).copy(payAlone = limit, payWay = limit))
        }
        assertTrue(counts(joined(odd, "VM-HDFCBK-S", 0.75f)))
        assertFalse(counts(joined(odd, "VM-HDFCBK-S", 0.85f)))
        // Both must be sure: that the money moved, and where to.
        assertFalse(counts(joined(odd, "VM-HDFCBK-S", 0.95f, P.OVER, w = P.ALONE)))
        // The same limits for a shop.
        assertTrue(counts(joined(odd, "VM-AMAZON-S", 0.75f)))
        assertFalse(counts(joined(odd, "VM-AMAZON-S", 0.85f)))
    }

    @Test fun a_bare_amount_counts_only_from_the_limit_of_the_pack() {
        fun joined(limit: Float?, vararg more: Pair<ModelRole, String>): Boolean {
            val body = "450 zipped across to Ravi Stores after 12."
            val i = input(body)
            val r = reading(body, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450", *more)
            return counts(Join.join(i, rules(SERVICE, 0.4f, i = i), if (limit == null) r else r.copy(payBare = limit)))
        }
        assertFalse(joined(null), "an old pack")
        assertTrue(joined(0.9f))
        assertFalse(joined(0.98f))
        assertFalse(joined(0.9f, ModelRole.AMOUNT to "12"), "two amounts")
        // The other checks stay: a phone number, and words that say that nothing moved.
        for ((body, sender) in listOf("450 zipped across to Ravi Stores." to "+919000041007", "450 was not debited, the payment failed." to "VM-HDFCBK-S")) {
            val i = input(body, sender)
            assertFalse(counts(Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450").copy(payBare = 0.9f))), body)
        }
    }

    @Test fun money_and_direction_have_their_own_limits() {
        fun joined(money: P, way: P, alone: Float, payWay: Float): Boolean {
            val i = input(odd)
            return counts(Join.join(i, rules(SERVICE, 0.4f, i = i), reading(odd, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450", m = money, w = way).copy(payAlone = alone, payWay = payWay)))
        }
        assertTrue(joined(P.ALONE, P.OVER, 0.75f, 0.95f))
        assertFalse(joined(P.ALONE, P.OVER, 0.95f, 0.75f))
        assertTrue(joined(P.OVER, P.ALONE, 0.95f, 0.75f))
        assertFalse(joined(P.OVER, P.ALONE, 0.75f, 0.95f))
        // A pack with one limit means both.
        val one = ModelReading(answer(SERVICE, P.LOW), answer(ModelMoney.NONE, P.LOW), answer(ModelDirection.NONE, P.LOW), emptyList(), veto = false, cut = false, scamAlone = 0.91f, payAlone = 0.92f)
        assertEquals(listOf(0.91f, 0.91f, 0.92f), listOf(one.scamPhone, one.scamNew, one.payWay))
    }

    @Test fun an_amount_that_the_model_is_not_good_at_says_nothing() {
        val body = "Rs 450 zipped across to Ravi Stores, Rs 12 more than last week."
        val i = input(body)
        fun joined(second: P) = counts(Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT).copy(values = listOf(value(body, ModelRole.AMOUNT, "450", P.OVER), value(body, ModelRole.AMOUNT, "12", second)))))
        assertTrue(joined(P.LOW))
        assertFalse(joined(P.ALONE), "two amounts")
    }

    @Test fun a_very_sure_model_outvotes_the_check_of_the_sentence_when_the_pack_allows_it() {
        val body = "Rs 450 is available in your purse now, moved out of XX4821."
        val i = input(body)
        val said = reading(body, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.IN, ModelRole.AMOUNT to "450")
        fun joined(r: ModelReading, i: SmsInput = input(body)) = counts(Join.join(i, rules(SERVICE, 0.4f, i = i), r))
        assertFalse(joined(said), "an old pack")
        assertTrue(joined(said.copy(payProof = 0.95f)))
        assertFalse(joined(said.copy(payProof = 0.98f)))
        assertFalse(joined(said.copy(payProof = 0.75f, payAlone = 0.75f, payWay = 0.75f), i.copy(sender = "+919000041007")), "a phone number")
        assertFalse(joined(said.copy(payProof = 0.75f, money = answer(ModelMoney.PENDING, P.OVER))))
    }

    @Test fun a_payment_of_the_rules_can_need_the_word_of_the_model() {
        val i = input(paid)
        val r = intel.analyze(i)
        assertTrue(counts(r))
        fun joined(money: ModelMoney, m: P, limit: Float, cut: Boolean = false) = counts(Join.join(i, r, reading(paid, TRANSACTION, P.OVER, money, ModelDirection.OUT, *paidValues, m = m, cut = cut).copy(payDoubt = limit)))
        assertTrue(joined(ModelMoney.DONE, P.LOW, 0f), "an old pack")
        assertTrue(joined(ModelMoney.PENDING, P.LOW, 0f), "an old pack")
        assertTrue(joined(ModelMoney.DONE, P.ALONE, 0.7f))
        assertFalse(joined(ModelMoney.DONE, P.LOW, 0.7f))
        assertFalse(joined(ModelMoney.PENDING, P.LOW, 0.3f))
        assertTrue(joined(ModelMoney.PENDING, P.LOW, 0.7f, cut = true), "the model did not read the end")
        // It stays visible, marked as not sure.
        assertNotNull(payment(Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, *paidValues, m = P.LOW).copy(payDoubt = 0.7f))))
    }

    // Both, and they differ

    private fun kindOnly(kind: MessageKind, p: Float) = ModelReading(ModelAnswer(kind, p, alone = true, overRules = false), answer(ModelMoney.NONE, P.LOW), answer(ModelDirection.NONE, P.LOW), emptyList(), veto = false, cut = false)

    @Test fun against_sure_rules_the_model_must_be_sure_too() {
        val i = input("Kindly note the update on your request.")
        fun join(own: MessageKind, p: Float) = Join.join(i, rules(own, 0.9f, i = i), kindOnly(ORDER, p))
        for ((own, limit) in listOf(SERVICE to 0.6f, TRAVEL to 0.85f, APPOINTMENT to 0.7f)) {
            join(own, limit - 0.02f).let { assertEquals(own, it.kind); assertTrue(it.confidence < 0.6f) }
            assertEquals(ORDER, join(own, limit + 0.02f).kind, "$own")
        }
        val r = rules(SERVICE, 0.9f, i = i)
        assertSame(r, Join.join(i, r, reading(i.body, ORDER, P.LOW)))
    }

    @Test fun a_code_is_never_lost() {
        val body = "Say 482913 to the rider of Nova Foods at the door."
        val i = input(body, "VM-NVFOOD-S")
        val r = rules(OTP, 0.7f, Detail.Otp("482913", null, null, null), i)
        fun join(kind: MessageKind, vararg values: Pair<ModelRole, String>) = Join.join(i, r, reading(body, kind, P.OVER, values = values))
        join(SERVICE, ModelRole.CODE to "482913").let { assertEquals(OTP, it.kind); assertEquals("482913", (it.detail as Detail.Otp).code) }
        // An order shows the code as well.
        join(ORDER, ModelRole.CODE to "482913").let { assertEquals(ORDER, it.kind); assertEquals("482913", (it.detail as Detail.Parcel).deliveryCode) }
        // The model sees no code there.
        assertEquals(SERVICE, join(SERVICE).kind)
    }

    @Test fun a_veto_takes_a_payment_out_of_the_sums() {
        val i = input(paid)
        val r = intel.analyze(i)
        assertTrue(counts(r))
        val veto = Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.PENDING, ModelDirection.OUT, *paidValues, m = P.ALONE, veto = true))
        assertFalse(counts(veto))
        assertNotNull(veto.detail)
        assertNull(Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.BALANCE, veto = true)).detail)
        assertEquals(Status.FAILED, payment(Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.FAILED, ModelDirection.OUT, veto = true)))?.status)
    }

    @Test fun another_direction_is_not_counted_blindly() {
        val i = input(paid)
        val r = intel.analyze(i)
        assertFalse(counts(Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.IN, *paidValues, m = P.ALONE))))
        assertTrue(payment(Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.IN, *paidValues)))!!.incoming)
    }

    @Test fun a_direction_that_the_message_does_not_state_is_not_counted() {
        val i = input(paid)
        val r = intel.analyze(i)
        fun none(w: P, cut: Boolean = false) = Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.NONE, *paidValues, w = w, cut = cut))
        assertFalse(counts(none(P.ALONE)))
        assertEquals(Status.DONE, payment(none(P.ALONE))?.status)
        assertTrue(counts(none(P.LOW)))
        assertTrue(counts(none(P.OVER, cut = true)))
    }

    @Test fun a_value_of_the_rules_changes_only_for_a_very_sure_model() {
        val i = input(paid)
        val r = intel.analyze(i).let { it.copy(detail = payment(it)!!.copy(counterparty = "Someone", reference = null)) }
        fun join(v: P) = payment(Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, *paidValues, v = v)))!!
        join(P.LOW).let { assertEquals("Someone", it.counterparty); assertNull(it.reference) }
        join(P.ALONE).let { assertEquals("Someone", it.counterparty); assertEquals("635912345678", it.reference) }
        assertEquals("Ravi Stores", join(P.OVER).counterparty)
    }

    // Fraud

    @Test fun nobody_takes_a_warning_away() {
        val i = input(paid)
        val r = rules(SCAM, 0.7f, i = i)
        assertSame(r, Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, *paidValues)))
    }

    @Test fun fraud_and_advertising_never_count() {
        val i = input(paid)
        val r = intel.analyze(i)
        for (kind in listOf(SCAM, SPAM)) for (p in listOf(P.ALONE, P.OVER))
            assertFalse(counts(Join.join(i, r, reading(paid, kind, p, ModelMoney.DONE, ModelDirection.OUT, *paidValues))), "$kind $p")
        assertFalse(counts(Join.join(i, rules(SPAM, 0.4f, i = i), reading(paid, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, *paidValues))))
    }

    @Test fun fraud_without_a_sign_needs_a_very_sure_model_and_a_true_reason() {
        val body = "This is your cousin, I am stuck at the border, please help me with some money today"
        val i = input(body, "+919000041007")
        val r = rules(PERSONAL, 0.5f, i = i)
        Join.join(i, r, reading(body, SCAM, P.ALONE)).let { assertEquals(PERSONAL, it.kind); assertTrue(it.confidence < 0.6f) }
        Join.join(i, r, reading(body, SCAM, P.OVER)).let {
            assertEquals(SCAM, it.kind)
            assertEquals(listOf(ScamReason.LOOKS_LIKE_FRAUD), it.scamReasons)
            assertEquals(listOf(Why(WhyCode.SCAM_LOOKS_LIKE)), it.why)
            assertTrue(it.scamSpans.isEmpty() && it.detail == null && it.quickReplies.isEmpty())
        }
        // The limit comes from the pack.
        assertEquals(SCAM, Join.join(i, r, reading(body, SCAM, P.ALONE).copy(scamPhone = 0.75f)).kind)
        assertEquals(PERSONAL, Join.join(i, r, reading(body, SCAM, P.OVER).copy(scamPhone = 2f)).kind)
        // Never for a known company with a registered name, and never for a saved contact.
        val bank = input("Kindly note the update on your request.")
        assertEquals(SERVICE, Join.join(bank, rules(SERVICE, 0.5f, i = bank), reading(bank.body, SCAM, P.OVER)).kind)
        val friend = i.copy(isSavedContact = true)
        assertEquals(PERSONAL, Join.join(friend, rules(PERSONAL, 0.5f, i = friend), reading(body, SCAM, P.OVER)).kind)
    }

    @Test fun each_kind_of_sender_has_its_own_limit_for_fraud() {
        val body = "This is your cousin, I am stuck at the border, please help me with some money today"
        fun joined(sender: String, change: (ModelReading) -> ModelReading, p: P = P.ALONE): SmsInsight {
            val i = input(body, sender)
            return Join.join(i, rules(SERVICE, 0.5f, i = i), change(reading(body, SCAM, p)))
        }
        val phone = "+919000041007"
        val unknown = "VM-QZXWVU-S"
        val known = "VM-HDFCBK-S"
        assertEquals(SCAM, joined(phone, { it.copy(scamPhone = 0.75f) }).kind)
        assertEquals(SERVICE, joined(unknown, { it.copy(scamPhone = 0.75f, scamKnown = 0.75f) }).kind)
        assertEquals(SCAM, joined(unknown, { it.copy(scamNew = 0.75f) }).kind)
        assertEquals(SERVICE, joined(phone, { it.copy(scamNew = 0.75f, scamKnown = 0.75f) }).kind)
        // The name of a known company protects, unless the pack gives a limit for it.
        assertEquals(SERVICE, joined(known, { it.copy(scamPhone = 0.5f, scamNew = 0.5f, scamAlone = 0.5f) }, P.OVER).kind)
        joined(known, { it.copy(scamKnown = 0.95f) }, P.OVER).let { assertEquals(SCAM, it.kind); assertTrue(it.scamReasons.isNotEmpty() && it.detail == null) }
        assertEquals(SERVICE, joined(known, { it.copy(scamKnown = 0.98f) }, P.OVER).kind)
        // Never for a saved contact.
        val friend = SmsInput(phone, body, now, isSavedContact = true)
        assertEquals(PERSONAL, Join.join(friend, rules(PERSONAL, 0.5f, i = friend), reading(body, SCAM, P.OVER).copy(scamPhone = 0.5f)).kind)
    }

    @Test fun a_very_sure_model_takes_a_warning_away_when_the_pack_allows_it() {
        val body = "Your parcel will be returned today. Pay the customs fee of Rs 50 here: http://bit.ly/box-now"
        val i = input(body, "+919000041007")
        val r = intel.analyze(i)
        assertEquals(SCAM, r.kind); assertTrue(r.scamReasons.isNotEmpty() && r.scamSpans.isNotEmpty())
        val said = reading(body, ORDER, P.OVER)
        assertSame(r, Join.join(i, r, said), "an old pack")
        assertSame(r, Join.join(i, r, said.copy(unscam = 0.98f)))
        assertEquals(SCAM, Join.join(i, r, reading(body, SPAM, P.OVER).copy(unscam = 0.9f)).kind)
        Join.join(i, r, said.copy(unscam = 0.95f)).let { assertEquals(ORDER, it.kind); assertTrue(it.scamReasons.isEmpty() && it.scamSpans.isEmpty()) }
        // It never counts as a payment.
        assertFalse(counts(Join.join(i, r, reading(body, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "50").copy(unscam = 0.9f, payAlone = 0.5f, payWay = 0.5f))))
    }

    @Test fun who_asks_for_a_secret_or_an_app_keeps_the_warning() {
        for (ask in listOf("Tell me the OTP", "Share your card number and CVV", "Enter your UPI PIN to receive it", "Install AnyDesk", "Install the app http://box.example/pay.apk", "ओटीपी बताएं", "अपना पिन बताएं")) {
            val body = "Your bank account will be blocked today. Update KYC now: http://bit.ly/kyc-now or call 9000041007. $ask."
            val i = input(body, "+919000041007")
            val r = intel.analyze(i)
            assertEquals(SCAM, r.kind, ask)
            assertSame(r, Join.join(i, r, reading(body, SERVICE, P.OVER).copy(unscam = 0.5f)), ask)
        }
        fun wants(body: String) = Readers.scams.wantsSecret(Message(input(body), Readers.data, Readers.senders.read("VM-HDFCBK-S", "IN"), Readers.money))
        assertFalse(wants("Never share your OTP, PIN or CVV with anyone."))
        assertFalse(wants("Your parcel is at the gate."))
    }

    @Test fun a_sign_in_the_message_is_shown_as_the_reason() {
        val bad = input("Your bank account will be blocked today. Update KYC now: http://bit.ly/kyc-now or call 9000041007", "+919000041007")
        val fraud = Join.join(bad, rules(PERSONAL, 0.5f, i = bad), reading(bad.body, SCAM, P.ALONE))
        assertEquals(SCAM, fraud.kind)
        assertTrue(fraud.scamReasons.isNotEmpty() && ScamReason.LOOKS_LIKE_FRAUD !in fraud.scamReasons)
        assertNull(fraud.detail)
    }

    // The other kinds

    @Test fun a_code_to_say_at_the_gate_is_shown_when_there_is_nothing_else() {
        val body = "Saira at the gate. Tell the guard 330918, Sunday only."
        fun joined(kind: MessageKind, sender: String = "AX-GATEKP-S", vararg more: Pair<ModelRole, String>): Detail? {
            val i = input(body, sender)
            return Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, kind, P.OVER, values = arrayOf(ModelRole.CODE to "330918", *more))).detail
        }
        assertEquals("330918", (joined(SERVICE) as? Detail.Otp)?.code)
        assertEquals("330918", (joined(APPOINTMENT) as? Detail.Otp)?.code)
        assertEquals("330918", (joined(APPOINTMENT, more = arrayOf(ModelRole.PLACE to "the gate")) as? Detail.Otp)?.code)
        assertEquals(true, (joined(APPOINTMENT, more = arrayOf(ModelRole.DATE to "Sunday")) as Detail.Event).dayOnly)
        for (stranger in listOf("+919000041007", "GATEKP")) assertNull(joined(SERVICE, stranger), stranger)
        val key = "Your room at Lotus Inn is ready. Check-in key LT-88204"
        val i = input(key, "AX-LOTUSN-S")
        val shown = Join.join(i, rules(TRAVEL, 0.4f, i = i), reading(key, SERVICE, P.OVER, values = arrayOf(ModelRole.CODE to "LT-88204", ModelRole.PARTY to "Lotus Inn"))).detail as Detail.Otp
        assertEquals("LT-88204" to "Lotus Inn", shown.code to shown.purpose)
    }

    @Test fun a_number_with_another_job_or_beside_a_sign_of_fraud_is_no_code_to_say() {
        fun joined(body: String, code: String, kind: MessageKind = SERVICE, own: Detail? = null): SmsInsight {
            val i = input(body, "AX-GATEKP-S")
            return Join.join(i, rules(kind, 0.4f, own, i = i), reading(body, kind, P.OVER, values = arrayOf(ModelRole.CODE to code)))
        }
        assertNull(joined("Your customer ID 90412287 is ready at the gate.", "90412287").detail)
        assertNull(joined("Your KYC has expired and the account will be blocked today. Share the OTP 330918 with our officer on 9000041007.", "330918").detail)
        assertNull(joined("Your account will be blocked. Tell the officer 330918.", "330918").detail)
        assertNull(joined("Your room key is 330918. Do not delay, share your PIN with our officer.", "330918").detail)
        val twice = "Your room key is 330918. Customer ID LT-330918."
        val i = input(twice, "AX-GATEKP-S")
        val both = Join.join(i, rules(SERVICE, 0.4f, i = i), reading(twice, SERVICE, P.OVER, values = arrayOf(ModelRole.CODE to "330918", ModelRole.CODE to "LT-330918"))).detail as? Detail.Otp
        assertNull(both)
        assertNull(joined("Your room key is 330918. Give our customer service representative your bank PIN.", "330918").detail)
        for (end in listOf("Customer ID 330918.", "Customer ID 330-918.", "Customer ID 330 - 918.", "Details https://example.org/LT-330918.")) assertNull(joined("Say 330918 at the gate. $end", "330918").detail, end)
        val travel = joined("Your cab waits at the gate. Tell the guard 330918.", "330918", TRAVEL)
        assertEquals("330918", (travel.detail as? Detail.Otp)?.code)
        assertEquals(TRAVEL, travel.kind)
        val trip = Detail.Trip(Detail.Trip.Mode.CAB, null, null, null, null, null, null, emptyList(), null, null)
        // A trip without a day has nothing better to show than the code; with a day it stays.
        assertEquals("330918", (joined("Your cab waits at the gate. Tell the guard 330918.", "330918", TRAVEL, trip).detail as? Detail.Otp)?.code)
        assertTrue(joined("Your cab waits at the gate. Tell the guard 330918.", "330918", TRAVEL, trip.copy(departsAt = 1_767_000_000_000)).detail is Detail.Trip)
    }

    @Test fun a_key_is_shown_whole_and_only_from_a_company() {
        fun shown(body: String, vararg codes: String, sender: String = "AX-LOTUSN-S"): String? {
            val i = input(body, sender)
            return (Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, SERVICE, P.OVER, values = codes.map { ModelRole.CODE to it }.toTypedArray())).detail as? Detail.Otp)?.code
        }
        assertEquals("LT-88204", shown("Your room key is LT-88204.", "88204"))
        assertEquals("3917#", shown("Clubhouse booked for 1 Jan. Door keypad code 3917#.", "3917"))
        assertEquals("*3917#", shown("Clubhouse booked for 1 Jan. Door keypad code *3917#.", "3917"))
        assertEquals("AB-9K41", shown("Room key is AB-9K41.", "AB-9K41"))
        assertNull(shown("Your room key is AB-88204. The spa key is LT-88204.", "AB-88204", "LT-88204"))
        assertEquals("330918", shown("Your room key is ३३०९१८.", "३३०९१८"))
        assertEquals("330918", shown("Your room key is 330918.", "330918"))
        assertNull(shown("Your room key is 330918.", "330918", sender = "AX-LOTUSN-P"))
        assertNull(shown("Room key is AB-9K41. Customer ID AB-9K41.", "AB-9K41"))
        assertNull(shown("Room key AB - 88204. Spa key LT - 88204.", "88204"))
        assertEquals("AB-88204", shown("Room key AB - 88204.", "88204"))
        assertEquals("AB-9K41", shown("Room key is AB-९K४१.", "AB-९K४१"))
        assertEquals("88204", shown("Room key - 88204.", "88204"))
        // A person who names the PIN of a parcel keeps the card, whatever kind the model sees.
        val body = "Parcel guy is downstairs with my shoes. The pin is 330918, tell him only after you have the box."
        val i = input(body, "+919000041007")
        assertEquals("330918", (Join.join(i, intel.analyze(i), reading(body, PERSONAL, P.OVER, values = arrayOf(ModelRole.CODE to "330918"))).detail as? Detail.Otp)?.code)
        // A sure word of fraud takes the card of a stranger away.
        val demand = "Say 330918 at the gate. Give our customer service representative your bank PIN."
        val from = input(demand, "+919000001234")
        val warned = Join.join(from, rules(OTP, 0.7f, Detail.Otp("330918", null, null, null), i = from), reading(demand, SCAM, P.OVER, values = arrayOf(ModelRole.CODE to "330918")))
        assertEquals(SCAM, warned.kind)
        assertNull(warned.detail)
    }

    @Test fun the_start_code_of_a_ride_or_a_visit_is_shown_when_no_day_is_given() {
        fun of(sender: String, body: String, kind: MessageKind, vararg values: Pair<ModelRole, String>, own: Detail? = null): Detail? {
            val i = input(body, sender)
            return Join.join(i, rules(kind, 0.7f, own, i = i), reading(body, kind, P.OVER, values = arrayOf(*values))).detail
        }
        fun code(sender: String, body: String, kind: MessageKind, vararg values: Pair<ModelRole, String>, own: Detail? = null) = (of(sender, body, kind, *values, own = own) as? Detail.Otp)?.code
        val cab = "VK-OLACAB-S"
        val ride = "Share start OTP 8820 with driver Mahesh, white WagonR MH14GH2207. Ola CRN 4418820771"
        assertEquals("8820", code(cab, ride, TRAVEL, ModelRole.CODE to "8820", ModelRole.NUMBER to "MH14GH2207", ModelRole.PNR to "4418820771"))
        assertEquals("8820", code(cab, "$ride. Track: https://ola.in/ride", TRAVEL, ModelRole.CODE to "8820"))
        assertEquals("MH14GH2207", (of(cab, ride, TRAVEL, ModelRole.NUMBER to "MH14GH2207") as? Detail.Trip)?.number)
        val visit = "Your technician from Nova Care has arrived. Give start code 2048 after the ID check."
        assertEquals("2048", code("VK-URBNCL-S", visit, APPOINTMENT, ModelRole.CODE to "2048", ModelRole.PLACE to "Nova Care"))
        // Only such a company with a registered sender may ask for it, and nothing else beside it.
        for (other in listOf("AX-GATEKP-S", "OLACAB", "XXOLACAB", "BLUSMA", "VK-CIBILT-S")) assertNull(code(other, ride, TRAVEL, ModelRole.CODE to "8820"), other)
        assertNull(code("VK-CIBILT-S", "Your verification code is 8820. Share your OTP with our officer. Install AnyDesk.", SERVICE, ModelRole.CODE to "8820"))
        assertNull(code(cab, "Start OTP 8820. Share your OTP with our officer. Install AnyDesk.", TRAVEL, ModelRole.CODE to "8820"))
        // With a day the visit itself is what the owner looks for; so is a flight or a film without one.
        val later = "Nova Care technician comes on 4 Jan at 10 AM. Start code 2048."
        assertIs<Detail.Event>(of("VK-URBNCL-S", later, APPOINTMENT, ModelRole.CODE to "2048", ModelRole.DATE to "4 Jan", ModelRole.TIME to "10 AM"))
        val flight = Detail.Trip(Detail.Trip.Mode.FLIGHT, "6E 2134", null, "Pune", "Delhi", null, null, emptyList(), "AB1234", "Cancelled")
        assertIs<Detail.Trip>(of("VK-INDIGO-S", "Flight 6E 2134 Pune to Delhi cancelled. PNR AB1234. Lounge code 8820.", TRAVEL, ModelRole.CODE to "8820", own = flight))
        // The rules may take the car for a bus; with nothing but its number the code is still the better card, but not when the trip is off.
        val here = "Red Taxi: vehicle TN37 DQ 2207 is here. Trip code 4471"
        val car = Detail.Trip(Detail.Trip.Mode.BUS, "TN37DQ2207", null, null, null, null, null, emptyList(), null, "Arriving")
        assertEquals("4471", code("VK-REDTXI-S", here, TRAVEL, ModelRole.CODE to "4471", own = car))
        assertNull(code("VK-REDTXI-S", here, TRAVEL, ModelRole.CODE to "4471", own = car.copy(status = "Cancelled")))
        assertNull(code("VK-REDTXI-S", here, TRAVEL, ModelRole.CODE to "4471", own = car.copy(to = "Erode")))
        // A day that the model is not good at changes nothing.
        val i = input(visit, "VK-URBNCL-S")
        val doubtful = value(visit, ModelRole.DATE, "Care", P.OVER).copy(alone = false, overRules = false, confidence = 0.4f)
        val said = reading(visit, APPOINTMENT, P.OVER, values = arrayOf(ModelRole.CODE to "2048")).let { it.copy(values = it.values + doubtful) }
        assertEquals("2048", (Join.join(i, rules(APPOINTMENT, 0.7f, i = i), said).detail as? Detail.Otp)?.code)
    }

    @Test fun a_delivery_code_is_shown_whole_and_a_pin_code_of_an_address_is_none() {
        fun code(body: String, said: String, own: String? = null): String? {
            val i = input(body, "JD-DTDCEX-S")
            val d = own?.let { Detail.Parcel(null, null, null, Detail.Parcel.Stage.OUT_FOR_DELIVERY, null, it) }
            return (Join.join(i, rules(ORDER, 0.7f, d, i = i), reading(body, ORDER, P.OVER, values = arrayOf(ModelRole.CODE to said))).detail as? Detail.Parcel)?.deliveryCode
        }
        assertEquals("F-3462", code("Your parcel is out for delivery. Tell the rider the OTP F-3462.", "F-3462"))
        assertEquals("F-3462", code("Your parcel is out for delivery. Tell the rider the OTP F-3462.", "3462", "3462"))
        assertEquals("3462", code("Your parcel is out for delivery. Tell the rider the OTP 3462.", "3462", "3462"))
        assertNull(code("Your order is on hold: PIN code 797001 needs 5 more days.", "797001"))
        assertNull(code("Your order cannot reach you yet, the PIN code is 797001.", "797001"))
        assertNull(code("Your order cannot reach your area (pincode no. 797001).", "797001"))
        assertEquals("482913", code("Your order is on hold. Tell the rider the PIN 482913.", "482913"))
        assertEquals("482913", code("Your order is near. Share PIN code 482913 with the rider.", "482913"))
        // A word in capitals before a hyphen is no part of the code.
        assertEquals("4821", code("YOUR PARCEL IS OUT FOR DELIVERY. YOUR OTP IS - 4821. SHARE IT WITH THE AGENT.", "4821", "4821"))
        assertEquals("482913", code("OUT FOR DELIVERY. DELIVERY OTP IS-482913", "482913", "482913"))
        assertEquals("4821", code("Your parcel will reach you by 7 PM - 4821 is the OTP for the rider.", "4821", "4821"))
        assertEquals("4821", code("Out for delivery today. DELIVERY PWD - 4821. Tell it to the rider.", "4821"))
        assertEquals("AM-4407", code("Out for delivery today. Tell the rider the code AM-4407.", "4407", "4407"))
    }

    @Test fun a_code_must_look_like_one() {
        val body = "Punch in 482913 to go on. Rs 5000 is the limit, see http://a.in/771234 before 28-12-2026."
        val i = input(body, "VM-NOVAPP-S")
        val r = rules(OTP, 0.4f, i = i)
        fun code(text: String) = (Join.join(i, r, reading(body, OTP, P.OVER, values = arrayOf(ModelRole.CODE to text))).detail as? Detail.Otp)?.code
        assertEquals("482913", code("482913"))
        for (no in listOf("5000", "771234", "28-12-2026", "limit", "4829", "2913")) assertNull(code(no), no)
    }

    @Test fun a_code_can_have_letters_and_a_dash() {
        val body = "Hey, XJ9-PL2 opens the page, WELCOME opens nothing."
        val i = input(body, "VM-NOVAPP-S")
        fun code(text: String) = (Join.join(i, rules(OTP, 0.4f, i = i), reading(body, OTP, P.OVER, values = arrayOf(ModelRole.CODE to text))).detail as? Detail.Otp)?.code
        assertEquals("XJ9-PL2", code("XJ9-PL2"))
        assertNull(code("WELCOME"))
    }

    @Test fun two_codes_are_worse_than_none() {
        val body = "Use 482913 or 771234 for the app."
        val i = input(body, "VM-NOVAPP-S")
        val own = Detail.Otp("771234", null, null, null)
        fun join(confidence: Float, v: P) = (Join.join(i, rules(OTP, confidence, own, i), reading(body, OTP, P.OVER, values = arrayOf(ModelRole.CODE to "482913"), v = v)).detail as? Detail.Otp)?.code
        assertNull(join(0.4f, P.ALONE))
        assertEquals("771234", join(0.9f, P.ALONE))
        assertEquals("482913", join(0.9f, P.OVER))
    }

    @Test fun fills_a_bill() {
        val body = "Rs 1,240 to go to Nova Power before 28 Dec, least 300, customer 90417755."
        val i = input(body, "VM-NVPOWR-S")
        val d = Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, BILL, P.ALONE, ModelMoney.DUE, ModelDirection.OUT, ModelRole.AMOUNT to "1,240", ModelRole.PARTY to "Nova Power", ModelRole.DATE to "28 Dec", ModelRole.ACCOUNT to "90417755")).detail as Detail.Bill
        assertEquals(Money(124000), d.amount); assertEquals("Nova Power", d.biller); assertEquals("7755", d.accountEnding)
        assertEquals(at(28, 9), d.dueAt); assertTrue(d.dueDayOnly); assertFalse(d.paid)
    }

    @Test fun fills_a_trip() {
        val body = "Aboard 12951 from Pune to Surat, 28 Dec 17:40, S4 21, slip 9000041008."
        val i = input(body, "VM-NVTRIP-S")
        val d = Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, TRAVEL, P.ALONE, values = arrayOf(ModelRole.NUMBER to "12951", ModelRole.FROM to "Pune", ModelRole.TO to "Surat", ModelRole.DATE to "28 Dec", ModelRole.TIME to "17:40", ModelRole.SEAT to "S4 21", ModelRole.PNR to "9000041008"))).detail as Detail.Trip
        assertEquals("12951", d.number); assertEquals("Pune", d.from); assertEquals("Surat", d.to)
        assertEquals(at(28, 17, 40), d.departsAt); assertFalse(d.dayOnly); assertEquals(listOf("S4 21"), d.seats); assertEquals("9000041008", d.reference)
    }

    @Test fun fills_a_visit() {
        val body = "Dr Asha Mehta expects you 28/12 at 5:30 PM, Lotus Clinic, slip LC-2291."
        val i = input(body, "VM-LOTUSC-S")
        val d = Join.join(i, rules(PERSONAL, 0.4f, i = i), reading(body, APPOINTMENT, P.ALONE, values = arrayOf(ModelRole.PARTY to "Dr Asha Mehta", ModelRole.PLACE to "Lotus Clinic", ModelRole.DATE to "28/12", ModelRole.TIME to "5:30 PM", ModelRole.REF to "LC-2291"))).detail as Detail.Event
        assertEquals("Dr Asha Mehta", d.title); assertEquals("Lotus Clinic", d.place); assertEquals("LC-2291", d.reference)
        assertEquals(at(28, 17, 30), d.at); assertFalse(d.dayOnly); assertFalse(d.dayGuessed)
    }

    @Test fun fills_a_delivery() {
        val body = "The box NVX88213377 with Falcon Express lands 28 Dec. Say 4417 at the door."
        val i = input(body, "VM-NVSHOP-S")
        val d = Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, ORDER, P.ALONE, values = arrayOf(ModelRole.TRACKING to "NVX88213377", ModelRole.PARTY to "Falcon Express", ModelRole.DATE to "28 Dec", ModelRole.CODE to "4417"))).detail as Detail.Parcel
        assertEquals("NVX88213377", d.trackingId); assertEquals("Falcon Express", d.courier); assertEquals("4417", d.deliveryCode)
        assertEquals(at(28, 23, 59), d.expectedAt); assertTrue(d.dayOnly)
    }

    private fun order(body: String, money: ModelMoney, way: ModelDirection, vararg values: Pair<ModelRole, String>) =
        input(body, "VM-NVSHOP-S").let { Join.join(it, rules(SERVICE, 0.4f, i = it), reading(body, ORDER, P.ALONE, money, way, *values)).detail as Detail.Parcel }

    @Test fun an_order_has_its_number_and_its_price() {
        val d = order("Nova box QX-77812 lands 28 Dec, hand Rs 450 to the rider. Slip NVX88213377.", ModelMoney.DUE, ModelDirection.OUT, ModelRole.REF to "QX-77812", ModelRole.TRACKING to "NVX88213377", ModelRole.AMOUNT to "450")
        assertEquals(listOf("QX-77812", "NVX88213377", 45000L), listOf(d.orderId, d.trackingId, d.amount?.minor))
        // Money that comes back is not what the order costs.
        assertNull(order("Nova box QX-77812 went back, Rs 450 reaches you soon.", ModelMoney.PENDING, ModelDirection.IN, ModelRole.REF to "QX-77812", ModelRole.AMOUNT to "450").amount)
    }

    @Test fun the_model_tells_whose_number_it_is() {
        val body = "Your parcel tracking no 9000041009 is out for delivery."
        val i = input(body, "VM-NVSHOP-S")
        fun numbers(role: ModelRole, p: P) = (Join.join(i, intel.analyze(i), reading(body, ORDER, p, values = arrayOf(role to "9000041009"))).detail as Detail.Parcel).let { it.orderId to it.trackingId }
        assertEquals(null to "9000041009", numbers(ModelRole.TRACKING, P.OVER))
        assertEquals(null to "9000041009", numbers(ModelRole.REF, P.ALONE))
        assertEquals("9000041009" to null, numbers(ModelRole.REF, P.OVER))
    }

    @Test fun a_balance_alone_is_a_notice() {
        fun notice(body: String, money: ModelMoney, vararg values: Pair<ModelRole, String>) = input(body).let { Join.join(it, rules(SERVICE, 0.4f, i = it), reading(body, SERVICE, P.ALONE, money, values = values)).detail }
        val body = "XX4821 holds Rs 12,400 today."
        assertEquals(Money(1240000) to "4821", (notice(body, ModelMoney.BALANCE, ModelRole.BALANCE to "12,400", ModelRole.ACCOUNT to "4821") as Detail.Balance).let { it.balance to it.accountEnding })
        assertNull(notice(body, ModelMoney.NONE, ModelRole.BALANCE to "12,400"))
        assertNull(notice("XX4821 holds Rs 12,400 after Rs 450.", ModelMoney.BALANCE, ModelRole.BALANCE to "12,400", ModelRole.AMOUNT to "450"))
    }

    @Test fun fills_an_offer() {
        val body = "Winter calls: take NOVA20 to the till until 28 Dec."
        val i = input(body, "VM-NVSHOP-P")
        val d = Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, OFFER, P.ALONE, ModelMoney.OFFER, values = arrayOf(ModelRole.COUPON to "NOVA20", ModelRole.DATE to "28 Dec"))).detail as Detail.Offer
        assertEquals("NOVA20", d.coupon); assertEquals(at(28, 23, 59), d.expiresAt)
    }

    @Test fun names_keep_the_spelling_of_the_message() {
        val body = "₹450 रवि स्टोर्स को चला गया, XX4821 से।"
        val i = input(body)
        val d = payment(Join.join(i, rules(SERVICE, 0.4f, i = i), reading(body, TRANSACTION, P.ALONE, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450", ModelRole.PARTY to "रवि स्टोर्स")))
        assertEquals("रवि स्टोर्स", d?.counterparty)
    }

    // A message that was cut, and nonsense

    @Test fun a_cut_message_says_nothing_about_money() {
        val i = input(paid)
        val r = intel.analyze(i)
        assertTrue(counts(Join.join(i, r, reading(paid, TRANSACTION, P.OVER, ModelMoney.FAILED, ModelDirection.IN, *paidValues, veto = true, cut = true))))
        val k = input(odd)
        assertNull(Join.join(k, rules(TRANSACTION, 0.4f, i = k), reading(odd, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450", cut = true)).detail)
    }

    // Values that only the model read

    private fun alone(body: String, sender: String, money: ModelMoney, way: ModelDirection, vararg values: Pair<ModelRole, String>, w: P = P.OVER, v: P = P.OVER): Detail.Transaction? =
        input(body, sender).let { payment(Join.join(it, rules(TRANSACTION, 0.4f, i = it), reading(body, TRANSACTION, P.OVER, money, way, *values, w = w, v = v))) }

    @Test fun a_payment_without_a_direction_has_no_sign_and_does_not_count() {
        val body = "Rs 450 zipped with Ravi Stores, ref 635912345678."
        val d = alone(body, "VM-HDFCBK-S", ModelMoney.DONE, ModelDirection.IN, ModelRole.AMOUNT to "450", ModelRole.REF to "635912345678", w = P.LOW)!!
        assertEquals(45000L to "635912345678", d.amount.minor to d.reference)
        assertFalse(d.directionSure)
        assertFalse(alone(body, "VM-HDFCBK-S", ModelMoney.PENDING, ModelDirection.NONE, ModelRole.AMOUNT to "450")!!.directionSure)
    }

    @Test fun money_that_is_due_did_not_move() {
        val d = alone("Scan fee Rs 4,745 is still open at the desk.", "VM-APOLOT-S", ModelMoney.DUE, ModelDirection.OUT, ModelRole.AMOUNT to "4,745")!!
        assertEquals(Status.UPCOMING to 474500L, d.status to d.amount.minor)
    }

    @Test fun a_bare_number_is_an_amount_when_the_model_is_sure() {
        val body = "Topup of 68 did not reach."
        assertEquals(6800L, alone(body, "JD-JIOPAY-S", ModelMoney.FAILED, ModelDirection.OUT, ModelRole.AMOUNT to "68")?.amount?.minor)
        // It must stand there as a whole number.
        assertNull(alone("Topup of 1,680 did not reach.", "JD-JIOPAY-S", ModelMoney.FAILED, ModelDirection.OUT, ModelRole.AMOUNT to "680"))
        assertNull(alone(body, "JD-JIOPAY-S", ModelMoney.FAILED, ModelDirection.OUT, ModelRole.AMOUNT to "did"))
    }

    @Test fun a_credit_is_no_crore() {
        val body = "Rs.1276 credited to A/c XX4079 by UPI. Total Bal:Rs.5110.50CR"
        val i = input(body)
        assertEquals(511050L, payment(Join.join(i, intel.analyze(i), reading(body, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.IN, ModelRole.AMOUNT to "1276", ModelRole.BALANCE to "5110.50")))?.balance?.minor)
    }

    @Test fun references_of_other_forms() {
        for ((ref, text) in listOf("ab12cd34ef@vcq" to "Mandate UMN ab12cd34ef@vcq", "TXW৩০২৪৪৩" to "Receipt TXW৩০২৪৪৩", "A17" to "Token A17"))
            assertEquals(ref, alone("Rs 450 zipped across. $text.", "VM-HDFCBK-S", ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "450", ModelRole.REF to ref)?.reference)
    }

    @Test fun a_shop_names_itself_but_a_bank_does_not() {
        assertEquals("Flipkart", alone("Rs 450 zipped back to you. Flipkart", "VM-FLPKRT-S", ModelMoney.DONE, ModelDirection.IN, ModelRole.AMOUNT to "450", ModelRole.PARTY to "Flipkart")?.counterparty)
        assertNull(alone("Rs 450 zipped back to you. HDFC Bank", "VM-HDFCBK-S", ModelMoney.DONE, ModelDirection.IN, ModelRole.AMOUNT to "450", ModelRole.PARTY to "HDFC Bank")?.counterparty)
    }

    /** Two amounts or two codes: a wrong one is worse than the rules' own, marked as not sure. */
    @Test fun against_an_amount_or_a_code_of_the_rules_the_model_must_be_surer() {
        fun amount(p: Float, last: String): Long? {
            val body = "Rs 450.00 debited from A/c XX4821 to Ravi Stores. $last"
            val i = input(body)
            return payment(Join.join(i, intel.analyze(i), reading(body, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT).copy(values = listOf(value(body, ModelRole.AMOUNT, "12.00", P.OVER).copy(confidence = p)))))?.amount?.minor
        }
        assertEquals(45000L to 1200L, amount(0.7f, "Moved Rs 12.00.") to amount(0.9f, "Moved Rs 12.00."))
        // A fee, a tax or a discount never takes the place of the total, however sure the model is.
        for (side in listOf("Fee Rs 12.00.", "GST Rs 12.00.", "CGST Rs 12.00.", "Includes Rs 12.00 tax.", "Convenience charges: Rs 12.00.", "Rs 12.00 discount applied.", "Avl bal Rs 12.00.", "Order value Rs 450.00. Fee Rs 12.00.")) assertEquals(45000L, amount(0.99f, side), side)
        // When the rules' own amount is such a sum too, the model decides.
        val adv = "Fee Rs 4,000.00, GST Rs 8,950.00 for A/c XX4821."
        val advance = Detail.Transaction(Money(400000), false, null, null, null, null, null, "other", null)
        val k0 = input(adv)
        assertEquals(895000L, payment(Join.join(k0, rules(TRANSACTION, 0.9f, advance, i = k0), reading(adv, TRANSACTION, P.OVER, ModelMoney.DONE, ModelDirection.OUT, ModelRole.AMOUNT to "8,950.00")))?.amount?.minor)
        val login = "482913 is your OTP for login. Desk 7714."
        val k = input(login)
        fun code(p: Float) = (Join.join(k, intel.analyze(k), reading(login, OTP, P.OVER).copy(values = listOf(value(login, ModelRole.CODE, "7714", P.OVER).copy(confidence = p)))).detail as? Detail.Otp)?.code
        assertEquals("482913", code(0.85f))
    }

    @Test fun wrong_places_say_nothing() {
        val i = input(paid)
        val r = intel.analyze(i).let { it.copy(detail = payment(it)!!.copy(reference = null)) }
        fun v(role: ModelRole, start: Int, end: Int, text: String, p: Float = 0.97f) = ModelValue(role, start, end, text, p, alone = true, overRules = true)
        val good = value(paid, ModelRole.REF, "635912345678", P.ALONE)
        fun join(vararg values: ModelValue) = payment(Join.join(i, r, ModelReading(answer(TRANSACTION, P.OVER), answer(ModelMoney.DONE, P.OVER), answer(ModelDirection.OUT, P.OVER), values.toList(), veto = false, cut = false)))
        val none = join()
        for (bad in listOf(v(ModelRole.REF, -5, 3, "x"), v(ModelRole.REF, 5, 5, ""), v(ModelRole.REF, 9, 4, "x"), v(ModelRole.REF, 10, 9_999, "x"), v(ModelRole.REF, 0, 4, "ABC1"), v(ModelRole.AMOUNT, 3, 9, "450.00", Float.NaN), v(ModelRole.REF, good.start, good.end, good.text, Float.NaN)))
            assertEquals(none, join(bad), "$bad")
        // Of two pieces that share letters, the surer one counts.
        assertEquals("635912345678", join(good, v(ModelRole.PARTY, good.start - 4, good.start + 3, paid.substring(good.start - 4, good.start + 3), 0.5f))?.reference)
        val nan = ModelReading(ModelAnswer(SPAM, Float.NaN, true, true), ModelAnswer(ModelMoney.FAILED, Float.NaN, true, true), ModelAnswer(ModelDirection.IN, Float.NaN, true, true), emptyList(), veto = true, cut = false)
        assertSame(r, Join.join(i, r, nan))
    }

    @Test fun never_fails_and_never_counts_what_must_not_count() {
        val random = Random(7)
        val pieces = listOf("Rs 450", "₹", "482913", "A/c XX4821", " debited ", "credited", " on 28 Dec ", "5:30 PM", "रवि", "स्टोर्स ", "\uD83D", "\uD83D\uDE00", "\u200B", "http://a.in/x", " failed ", "OTP ", "12951 ", "\n", ".", "Dr Mehta ", " due ", "28/12")
        val senders = listOf("VM-HDFCBK-S", "+919000041007", "", "VM-AMAZON-S", "NOVA", "56161")
        repeat(4_000) { n ->
            val body = buildString { repeat(random.nextInt(0, 14)) { append(pieces.random(random)) } }
            val i = SmsInput(senders.random(random), body, now, isSavedContact = random.nextInt(8) == 0)
            fun p() = P.entries.random(random)
            val values = List(random.nextInt(0, 8)) {
                val a = random.nextInt(-2, body.length + 3)
                val b = a + random.nextInt(-1, 12)
                val text = if (a in 0..b && b <= body.length) body.substring(a, b) else "x"
                p().let { q -> ModelValue(ModelRole.entries.random(random), a, b, text, q.p, q != P.LOW, q == P.OVER) }
            }
            val model = ModelReading(answer(MessageKind.entries.random(random), p()), answer(ModelMoney.entries.random(random), p()), answer(ModelDirection.entries.random(random), p()), values, random.nextInt(4) == 0, random.nextInt(6) == 0)
            val r = intel.analyze(i)
            val joined = Joiner(i, r, model).joined()
            val about = "$n: $body $model"
            assertEquals(r.sender, joined.sender, about)
            assertTrue(joined.confidence in 0f..1f, about)
            if (r.kind == SCAM) assertEquals(SCAM, joined.kind, about)
            if (counts(joined)) {
                assertTrue(joined.kind == TRANSACTION && r.kind != SCAM, about)
                if (!i.isSavedContact) assertFalse(!model.cut && (model.veto && model.money.value != ModelMoney.DONE || model.money.overRules && model.money.value != ModelMoney.DONE), about)
            }
            (joined.detail as? Detail.Otp)?.let { d -> assertTrue(d.code.filter(Char::isLetterOrDigit) in body.filter(Char::isLetterOrDigit), about) }
        }
    }

    @Test fun the_runner_reads_labels_and_readings() {
        val limits = JoinRun.Limits(MiniJson("""{"money":{"done":{"alone":0.7,"over_rules":0.95},"failed":{"veto":0.8}},"kind":{"TRANSACTION":{"alone":0.6,"over_rules":2}},"roles":{"amount":{"alone":0.5,"over_rules":0.9}}}""").parse())
        fun of(json: String) = JoinRun.reading("Rs 450 sent", MiniJson(json).parse() as Map<*, *>, limits)
        val a = of("""{"kind":"TRANSACTION","kind_p":0.99,"money":"done","money_p":0.9,"direction":"out","direction_p":0.9,"cut":false,"values":[{"role":"amount","start":3,"end":6,"conf":0.95}]}""")
        assertTrue(a.kind.alone && !a.kind.overRules && a.money.alone && !a.money.overRules && !a.direction.alone && !a.veto)
        assertEquals("450", a.values.single().text)
        assertTrue(a.values.single().overRules)
        assertEquals(0.97f to 0.95f, a.scamAlone to a.payAlone)
        JoinRun.Limits(MiniJson("""{"scam_alone":0.94,"pay_alone":0.9}""").parse()).let { assertEquals(0.94f to 0.9f, it.scamAlone to it.payAlone); assertEquals(2f to 2f, it.unscam to it.payBare) }
        JoinRun.Limits(MiniJson("""{"unscam":0.95,"pay_bare":0.8}""").parse()).let { assertEquals(0.95f to 0.8f, it.unscam to it.payBare) }
        fun six(json: String) = JoinRun.Limits(MiniJson(json).parse()).let { listOf(it.scamPhone, it.scamNew, it.scamKnown, it.payWay, it.payProof, it.payDoubt) }
        assertEquals(listOf(0.94f, 0.94f, 2f, 0.9f, 2f, 0f), six("""{"scam_alone":0.94,"pay_alone":0.9}"""), "an old pack")
        assertEquals(listOf(0.8f, 0.7f, 0.97f, 0.96f, 0.91f, 0.6f), six("""{"scam_phone":0.8,"scam_new":0.7,"scam_known":0.97,"pay_way":0.96,"pay_proof":0.91,"pay_doubt":0.6}"""))
        assertTrue(of("""{"kind":"SERVICE","kind_p":1,"money":"failed","money_p":0.85,"direction":"-","direction_p":1,"cut":false,"values":[]}""").veto)
    }
}
