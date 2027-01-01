package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.intel.AccountHint
import com.dhananjaytech.messages.intel.AccountType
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
import com.dhananjaytech.messages.model.Attachment
import com.dhananjaytech.messages.model.Correction
import com.dhananjaytech.messages.model.MessagePart
import com.dhananjaytech.messages.model.ReminderAlert
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/*
 * JSON shapes for the columns that hold objects. The engine's classes carry no serialization, so each has a small twin
 * here with short keys. A value that cannot be read gives null and the message is read again; it never crashes a list.
 */
internal val dataJson = Json { ignoreUnknownKeys = true; encodeDefaults = false; coerceInputValues = true }

internal fun <T> decodeOrNull(serializer: KSerializer<T>, text: String?): T? =
    text?.let { runCatching { dataJson.decodeFromString(serializer, it) }.getOrNull() }

@Serializable internal data class MoneyJson(val m: Long, val c: String = "INR")
internal fun Money.json() = MoneyJson(minor, currency)
internal fun MoneyJson.model() = Money(m, c)

@Serializable
internal sealed interface DetailJson {
    @Serializable @SerialName("otp") data class Otp(val code: String, val purpose: String? = null, val amount: MoneyJson? = null, val expires: Long? = null) : DetailJson
    @Serializable @SerialName("txn") data class Txn(
        val amount: MoneyJson, val incoming: Boolean = false, val with: String? = null, val ending: String? = null, val by: String? = null,
        val balance: MoneyJson? = null, val at: Long? = null, val spend: String = "other", val ref: String? = null,
        val status: Detail.Transaction.Status = Detail.Transaction.Status.DONE, val day: Boolean = false, val sure: Boolean = true,
        val teller: Detail.Transaction.Teller = Detail.Transaction.Teller.BANK,
    ) : DetailJson
    @Serializable @SerialName("bill") data class Bill(
        val biller: String? = null, val amount: MoneyJson? = null, val minimum: MoneyJson? = null, val due: Long? = null,
        val ending: String? = null, val spend: String = "bills", val paid: Boolean = false, val day: Boolean = true,
    ) : DetailJson
    @Serializable @SerialName("trip") data class Trip(
        val mode: Detail.Trip.Mode, val number: String? = null, val name: String? = null, val from: String? = null, val to: String? = null,
        val departs: Long? = null, val arrives: Long? = null, val seats: List<String> = emptyList(), val ref: String? = null, val status: String? = null, val day: Boolean = false,
    ) : DetailJson
    @Serializable @SerialName("event") data class Event(val title: String? = null, val place: String? = null, val at: Long? = null, val seats: List<String> = emptyList(), val ref: String? = null, val day: Boolean = false, val guess: Boolean = false, val what: Detail.Event.Type? = null, val off: Boolean = false, val was: Long? = null, val wasDay: Boolean = true) : DetailJson
    @Serializable @SerialName("parcel") data class Parcel(
        val item: String? = null, val courier: String? = null, val tracking: String? = null, val stage: Detail.Parcel.Stage,
        val expected: Long? = null, val code: String? = null, val day: Boolean = false, val order: String? = null, val amount: MoneyJson? = null,
    ) : DetailJson
    @Serializable @SerialName("offer") data class Offer(val title: String? = null, val coupon: String? = null, val expires: Long? = null, val day: Boolean = false) : DetailJson
    @Serializable @SerialName("balance") data class Balance(val balance: MoneyJson, val ending: String? = null, val at: Long? = null) : DetailJson
}

internal fun Detail.json(): DetailJson = when (this) {
    is Detail.Otp -> DetailJson.Otp(code, purpose, amount?.json(), expiresAt)
    is Detail.Transaction -> DetailJson.Txn(amount.json(), incoming, counterparty, accountEnding, instrument, balance?.json(), at, spendCategory, reference, status, dayOnly, directionSure, teller)
    is Detail.Bill -> DetailJson.Bill(biller, amount?.json(), minimumDue?.json(), dueAt, accountEnding, spendCategory, paid, dueDayOnly)
    is Detail.Trip -> DetailJson.Trip(mode, number, name, from, to, departsAt, arrivesAt, seats, reference, status, dayOnly)
    is Detail.Event -> DetailJson.Event(title, place, at, seats, reference, dayOnly, dayGuessed, type, cancelled, movedFrom, movedFromDayOnly)
    is Detail.Parcel -> DetailJson.Parcel(item, courier, trackingId, stage, expectedAt, deliveryCode, dayOnly, orderId, amount?.json())
    is Detail.Offer -> DetailJson.Offer(title, coupon, expiresAt, dayOnly)
    is Detail.Balance -> DetailJson.Balance(balance.json(), accountEnding, at)
}

internal fun DetailJson.model(): Detail = when (this) {
    is DetailJson.Otp -> Detail.Otp(code, purpose, amount?.model(), expires)
    is DetailJson.Txn -> Detail.Transaction(amount.model(), incoming, with, ending, by, balance?.model(), at, spend, ref, status, day, sure, teller)
    is DetailJson.Bill -> Detail.Bill(biller, amount?.model(), minimum?.model(), due, ending, spend, paid, day)
    is DetailJson.Trip -> Detail.Trip(mode, number, name, from, to, departs, arrives, seats, ref, status, day)
    is DetailJson.Event -> Detail.Event(title, place, at, seats, ref, day, guess, what, off, was, wasDay)
    is DetailJson.Parcel -> Detail.Parcel(item, courier, tracking, stage, expected, code, day, order, amount?.model())
    is DetailJson.Offer -> Detail.Offer(title, coupon, expires, day)
    is DetailJson.Balance -> Detail.Balance(balance.model(), ending, at)
}

internal fun detailText(detail: Detail?): String? = detail?.let { dataJson.encodeToString(DetailJson.serializer(), it.json()) }
internal fun detailOf(text: String?): Detail? = decodeOrNull(DetailJson.serializer(), text)?.model()

@Serializable internal data class WhyJson(val c: String, val e: String? = null)
internal fun WhyJson.model(): Why? = WhyCode.entries.firstOrNull { it.name == c }?.let { Why(it, e) }
internal fun whyText(why: List<Why>): String = dataJson.encodeToString(ListSerializer(WhyJson.serializer()), why.map { WhyJson(it.code.name, it.evidence) })
internal fun whyOf(text: String?): List<Why> = decodeOrNull(ListSerializer(WhyJson.serializer()), text).orEmpty().mapNotNull(WhyJson::model)

@Serializable
internal data class InsightJson(
    val kind: MessageKind, val sure: Float, val raw: String, val key: String, val brand: String? = null,
    val suffix: SenderSuffix = SenderSuffix.NONE, val phone: Boolean = false, val detail: DetailJson? = null,
    val scam: List<ScamReason> = emptyList(), val spans: List<Int> = emptyList(), val links: List<String> = emptyList(),
    val hint: List<Long> = emptyList(), val replies: List<String> = emptyList(), val why: List<WhyJson> = emptyList(), val sector: String? = null,
    /** Only when it is not the brand. */ val name: String? = null, val account: AccountJson? = null, val topic: String? = null,
)

@Serializable internal data class AccountJson(val e: String, val t: AccountType? = null, val closed: Boolean = false, val left: MoneyJson? = null)

/** Without the version of the engine: a new one that says the same must give the same text. */
internal fun insightText(i: SmsInsight): String = dataJson.encodeToString(
    InsightJson.serializer(),
    InsightJson(
        i.kind, i.confidence, i.sender.raw, i.sender.groupKey, i.sender.brand, i.sender.suffix, i.sender.isPhoneNumber, i.detail?.json(),
        i.scamReasons, i.scamSpans.flatMap { listOf(it.first, it.last) }, i.links,
        i.reminderHint?.let { listOf(it.at, it.spanStart.toLong(), it.spanEnd.toLong()) }.orEmpty(), i.quickReplies,
        i.why.map { WhyJson(it.code.name, it.evidence) }, i.sender.sector, i.sender.name.takeIf { it != i.sender.brand },
        i.account?.let { AccountJson(it.ending, it.type, it.closed, it.available?.json()) }, i.topic,
    ),
)

internal fun insightOf(text: String?): SmsInsight? = decodeOrNull(InsightJson.serializer(), text)?.let { j ->
    SmsInsight(
        j.kind, j.sure, SenderInfo(j.raw, j.key, j.brand, j.suffix, j.phone, j.sector, j.name ?: j.brand), j.detail?.model(), j.scam,
        j.spans.chunked(2).filter { it.size == 2 }.map { it[0]..it[1] }, j.links,
        j.hint.takeIf { it.size == 3 }?.let { ReminderHint(it[0], it[1].toInt(), it[2].toInt()) }, j.replies,
        j.why.mapNotNull(WhyJson::model), engineVersion = 0, // The mapper says which one, see `Mapper`.
        account = j.account?.let { AccountHint(it.e, it.t, it.closed, it.left?.model()) }, topic = j.topic,
    )
}

@Serializable internal data class PartJson(val id: String, val mime: String, val uri: String, val name: String? = null, val size: Long? = null, val w: Int? = null, val h: Int? = null)
internal fun partsText(parts: List<MessagePart>): String? = parts.takeIf { it.isNotEmpty() }
    ?.let { list -> dataJson.encodeToString(ListSerializer(PartJson.serializer()), list.map { PartJson(it.id, it.mime, it.uri, it.name, it.sizeBytes, it.width, it.height) }) }
internal fun partsOf(text: String?): List<MessagePart> =
    decodeOrNull(ListSerializer(PartJson.serializer()), text).orEmpty().map { MessagePart(it.id, it.mime, it.uri, it.name, it.size, it.w, it.h) }

@Serializable internal data class WaitingJson(val size: Long? = null, val expires: Long? = null)
internal fun waitingText(waiting: WaitingJson): String = dataJson.encodeToString(WaitingJson.serializer(), waiting)
internal fun waitingOf(text: String?): WaitingJson? = text?.let { decodeOrNull(WaitingJson.serializer(), it) ?: WaitingJson() }

@Serializable internal data class FileJson(val uri: String, val mime: String, val name: String? = null, val size: Long? = null)
internal fun filesText(files: List<Attachment>): String? = files.takeIf { it.isNotEmpty() }
    ?.let { list -> dataJson.encodeToString(ListSerializer(FileJson.serializer()), list.map { FileJson(it.uri, it.mime, it.name, it.sizeBytes) }) }
internal fun filesOf(text: String?): List<Attachment> =
    decodeOrNull(ListSerializer(FileJson.serializer()), text).orEmpty().map { Attachment(it.uri, it.mime, it.name, it.size) }

@Serializable
internal data class CorrectionJson(
    val amount: MoneyJson? = null, val incoming: Boolean? = null, val at: Long? = null, val account: String? = null,
    val with: String? = null, val spend: String? = null, val notMoney: Boolean = false, val ignored: Boolean = false,
    val inheritedDuringRestore: Boolean = false,
)
internal fun correctionText(c: Correction, inheritedDuringRestore: Boolean = false): String = dataJson.encodeToString(
    CorrectionJson.serializer(), CorrectionJson(c.amount?.json(), c.incoming, c.at, c.accountId?.value, c.counterparty, c.spendCategory, c.notMoney, c.ignored, inheritedDuringRestore),
)
internal fun correctionOf(text: String?): Correction? = decodeOrNull(CorrectionJson.serializer(), text)
    ?.let { Correction(it.amount?.model(), it.incoming, it.at, it.account?.let(::AccountId), it.with, it.spend, it.notMoney, it.ignored) }

@Serializable internal data class AlertJson(val d: Int, val m: Int, val before: Int? = null, val auto: Boolean = false)
internal fun alertsText(alerts: List<ReminderAlert>): String = dataJson.encodeToString(ListSerializer(AlertJson.serializer()), alerts.map { AlertJson(it.daysBefore, it.minuteOfDay, it.minutesBefore, it.automatic) })
internal fun alertsOf(text: String?): List<ReminderAlert> = decodeOrNull(ListSerializer(AlertJson.serializer()), text).orEmpty().map { ReminderAlert(it.d, it.m, it.before, it.auto) }

internal fun stringsText(list: List<String>): String = dataJson.encodeToString(ListSerializer(String.serializer()), list)
internal fun stringsOf(text: String?): List<String> = decodeOrNull(ListSerializer(String.serializer()), text).orEmpty()
