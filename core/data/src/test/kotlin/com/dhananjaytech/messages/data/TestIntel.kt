package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInput
import com.dhananjaytech.messages.intel.SmsInsight
import com.dhananjaytech.messages.intel.SmsIntel
import com.dhananjaytech.messages.intel.Why
import com.dhananjaytech.messages.intel.WhyCode
import java.time.LocalDate
import java.time.ZoneId

/** A tiny engine with fixed sentences, so that these tests check storage and not reading. */
class TestIntel(var version: Int = 1) : SmsIntel {
    private val called = java.util.concurrent.atomic.AtomicInteger()
    var calls: Int get() = called.get(); set(value) = called.set(value)
    /** Changes a payment before it is given out: the real engine writes other names. */
    var names: (Detail.Transaction) -> Detail.Transaction = { it }
    /** Any facts for a message, by its text; null = as below. */
    var facts: (String) -> Pair<MessageKind, Detail?>? = { null }
    /** What a message without a payment is about. The real engine writes "Health". */
    var topics: (String) -> String? = { null }
    private val brands = mapOf("HDFCBK" to "HDFC Bank", "AIRTEL" to "Airtel", "IRCTCI" to "IRCTC", "DLVRY" to "Delivery", "MYNTRA" to "Myntra", "PAYTMB" to "Paytm")
    private val sectors = mapOf("HDFCBK" to "bank", "AIRTEL" to "telecom", "IRCTCI" to "rail", "DLVRY" to "courier", "MYNTRA" to "shop", "PAYTMB" to "wallet")
    private val amount = Regex("""Rs\.?\s?([\d,]+)(?:\.(\d\d))?""")

    private fun sender(raw: String): SenderInfo {
        val digits = raw.filter { it.isDigit() || it == '+' }
        if (raw.isNotEmpty() && raw.all { it.isDigit() || it in "+ -()" }) {
            val d = digits.trimStart('+').trimStart('0')
            if (!raw.startsWith("+") && digits.length < 9) return SenderInfo(raw, "num:$digits", null, SenderSuffix.NONE, false)
            return SenderInfo(raw, "tel:+" + if (!raw.startsWith("+") && d.length == 10) "91$d" else d, null, SenderSuffix.NONE, true)
        }
        val header = raw.uppercase().split('-').let { if (it.size > 1) it[1] else it[0] }
        val suffix = when (raw.takeLast(2)) { "-P" -> SenderSuffix.PROMOTIONAL; "-T" -> SenderSuffix.TRANSACTIONAL; "-S" -> SenderSuffix.SERVICE; else -> SenderSuffix.NONE }
        return SenderInfo(raw, "hdr:$header", brands[header], suffix, false, sectors[header], brands[header] ?: header.lowercase().replaceFirstChar { it.uppercase() })
    }

    /** What the model says counts: its kind, and "no money moved" takes the payment away. */
    override fun join(input: SmsInput, rules: SmsInsight, model: ModelReading?): SmsInsight {
        if (model == null) return rules
        joins.incrementAndGet()
        if (model.kind.value == rules.kind) return rules
        return rules.copy(kind = model.kind.value, detail = facts("model: " + input.body)?.second, why = listOf(Why(WhyCode.MODEL_VOTE)))
    }
    val joins = java.util.concurrent.atomic.AtomicInteger()

    private fun day(text: String) = Regex("""on (\d{4}-\d\d-\d\d)""").find(text)?.let { LocalDate.parse(it.groupValues[1]).atStartOfDay(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli() }

    override fun analyze(input: SmsInput): SmsInsight {
        called.incrementAndGet()
        val b = input.body
        val money = amount.findAll(b).map { Money(it.groupValues[1].replace(",", "").toLong() * 100 + (it.groupValues[2].toIntOrNull() ?: 0)) }.toList()
        val ending = Regex("""XX(\d{4})""").find(b)?.groupValues?.get(1)
        val to = Regex("""to ([A-Z][A-Za-z]+)""").find(b)?.groupValues?.get(1)
        val (kind, detail) = facts(b) ?: when {
            "lottery" in b -> MessageKind.SPAM to null
            "OTP" in b -> MessageKind.OTP to Regex("""\d{4,6}""").find(b)?.let { Detail.Otp(it.value, null, null, null) }
            "bill" in b -> MessageKind.BILL to Detail.Bill(sender(input.sender).brand, money.firstOrNull(), money.getOrNull(1).takeIf { "minimum" in b }, day(b), ending, "Bills", paid = "received" in b)
            "debited" in b || "credited" in b -> MessageKind.TRANSACTION to money.firstOrNull()?.let {
                Detail.Transaction(it, "credited" in b, to, ending, "UPI", money.getOrNull(1), null, if (to == "Zomato") "food" else "other", null).let(names)
            }
            "PNR" in b -> MessageKind.TRAVEL to Detail.Trip(Detail.Trip.Mode.TRAIN, "12124", null, "Pune", "Mumbai", day(b), null, listOf("C2 41"), Regex("""PNR (\d+)""").find(b)?.groupValues?.get(1), null, dayOnly = "at midnight" !in b)
            "parcel" in b -> MessageKind.ORDER to Detail.Parcel(null, null, Regex("""parcel (\w\d+)""").find(b)?.groupValues?.get(1), if ("delivered" in b) Detail.Parcel.Stage.DELIVERED else Detail.Parcel.Stage.SHIPPED, day(b), null, dayOnly = true)
            "service notice" in b -> MessageKind.SERVICE to null
            "sale" in b -> MessageKind.OFFER to null
            else -> MessageKind.PERSONAL to null
        }
        return SmsInsight(kind, if ("maybe" in b) 0.5f else 0.95f, sender(input.sender), detail, emptyList(), emptyList(), if ("http" in b) listOf("x.example") else emptyList(), null, emptyList(), listOf(Why(WhyCode.UNSURE, kind.name)), version, topic = topics(b))
    }
}
