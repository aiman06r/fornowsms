package com.dhananjaytech.messages.intel

import java.io.File
import java.math.BigDecimal

/**
 * Prints what rules and model say together, to tune the limits of `labels.json` ("trust") on the development sets. It
 * runs no model.
 *
 *     JoinRun messages.jsonl readings.jsonl [labels.json] [--lines] [--changed]
 *
 * - Messages, one JSON object in a line: `s` or `sender`, `t` or `body`; `at` (milliseconds) and `region` can be missing.
 * - Readings, the same number of lines in the same order: `kind`, `kind_p`, `money`, `money_p`, `direction`,
 *   `direction_p`, `cut`, `values` with `role`, `start`, `end` and `conf`. These are the names of `score.py`,
 *   `model_answers`. `null` is a message without a reading.
 * - The limits come from [labels.json]; without the file: 0.6 alone, 0.9 against the rules, 0.9 for a veto.
 * - `--lines` prints the lines of the rules alone, so `score.py` can score the joined answer like the rules.
 * - `--changed` leaves out the messages that the model did not change.
 */
object JoinRun {
    private const val NOW = 1798185600000L

    @JvmStatic fun main(args: Array<String>) {
        val files = args.filter { !it.startsWith("--") }
        require(files.size in 2..3) { "JoinRun messages.jsonl readings.jsonl [labels.json] [--lines] [--changed]" }
        val limits = Limits(files.getOrNull(2)?.let { map(json(File(it).readText()))["trust"] })
        val messages = lines(files[0])
        val readings = lines(files[1])
        require(messages.size == readings.size) { "${messages.size} messages, but ${readings.size} readings" }
        val intel = RuleIntel()
        var changed = 0
        var counted = 0 to 0
        val out = System.out.buffered().writer()
        for ((i, line) in messages.withIndex()) {
            val o = map(json(line))
            val input = SmsInput((o["s"] ?: o["sender"]) as String, (o["t"] ?: o["body"]) as String, (o["at"] as? Number)?.toLong() ?: NOW, region = o["region"] as? String ?: "IN")
            val rules = intel.analyze(input)
            val model = (json(readings[i]) as? Map<*, *>)?.let { reading(input.body, it, limits) }
            val joined = intel.join(input, rules, model)
            if (joined != rules) changed++
            counted = counted.first + (if (counts(rules)) 1 else 0) to counted.second + (if (counts(joined)) 1 else 0)
            if ("--changed" in args && joined == rules) continue
            if ("--lines" in args) { out.write(row(joined) + "\n"); continue }
            out.write("#${i + 1} ${input.sender}: ${clean(input.body)}\n  rules  ${row(rules)}\n")
            if (model != null) out.write("  model  ${show(model)}\n")
            out.write("  joined ${if (joined == rules) "=" else row(joined)}\n")
        }
        out.flush()
        System.err.println("${messages.size} messages, $changed changed by the model. Payments in the sums: rules ${counted.first}, joined ${counted.second}")
    }

    /** `trust` of `labels.json`. A label without a number is never believed, as in the app. */
    internal class Limits(private val trust: Any?) {
        val scamAlone = number("scam_alone", 0.97f)
        val payAlone = number("pay_alone", 0.95f)
        val unscam = number("unscam", 2f)
        val payBare = number("pay_bare", 2f)
        val scamPhone = number("scam_phone", scamAlone)
        val scamNew = number("scam_new", scamAlone)
        val scamKnown = number("scam_known", 2f)
        val payWay = number("pay_way", payAlone)
        val payProof = number("pay_proof", 2f)
        val payDoubt = number("pay_doubt", 0f)
        private fun number(name: String, other: Float) = ((trust as? Map<*, *>)?.get(name) as? Number)?.toFloat() ?: other

        fun of(head: String, label: String, limit: String): Double {
            if (trust == null) return if (limit == "alone") 0.6 else 0.9
            return ((map(map(trust)[head])[label] as? Map<*, *>)?.get(limit) as? Number)?.toDouble() ?: 2.0
        }
    }

    internal fun reading(body: String, o: Map<*, *>, limits: Limits): ModelReading {
        val cut = o["cut"] == true
        fun number(key: String) = (o[key] as? Number)?.toFloat() ?: 0f
        fun <T> answer(head: String, value: T, usable: Boolean): ModelAnswer<T> {
            val label = o[head] as String
            val p = number(head + "_p")
            return ModelAnswer(value, p, usable && p >= limits.of(head, label, "alone"), usable && p >= limits.of(head, label, "over_rules"))
        }
        val money = answer("money", ModelMoney.valueOf((o["money"] as String).uppercase()), !cut)
        val direction = when (o["direction"]) { "in" -> ModelDirection.IN; "out" -> ModelDirection.OUT; else -> ModelDirection.NONE }
        val all = (o["values"] as? List<*>).orEmpty().map(::map)
        val values = all.mapIndexed { i, v ->
            val role = v["role"] as String
            val start = (v["start"] as Number).toInt()
            val end = (v["end"] as Number).toInt()
            val p = (v["conf"] as? Number)?.toFloat() ?: 0f
            // The last value of a message that was cut may go on.
            val usable = !cut || i < all.lastIndex
            ModelValue(ModelRole.valueOf(role.uppercase()), start, end, body.substring(start, end), p, usable && p >= limits.of("roles", role, "alone"), usable && p >= limits.of("roles", role, "over_rules"))
        }
        return ModelReading(answer("kind", MessageKind.valueOf(o["kind"] as String), true), money, answer("direction", direction, !cut), values, !cut && money.value != ModelMoney.DONE && money.confidence >= limits.of("money", o["money"] as String, "veto"), cut, limits.scamAlone, limits.payAlone, limits.unscam, limits.payBare,
            limits.scamPhone, limits.scamNew, limits.scamKnown, limits.payWay, limits.payProof, limits.payDoubt)
    }

    fun counts(i: SmsInsight) = (i.detail as? Detail.Transaction)?.let { it.status == Detail.Transaction.Status.DONE && it.directionSure } == true

    /** Kind, confidence, state, direction, direction sure, values: the columns of `Rules10.kt`, and times as `at=`. */
    private fun row(r: SmsInsight): String {
        val v = ArrayList<String>()
        fun add(role: String, value: String?) { if (!value.isNullOrBlank()) v += role + "=" + clean(value) }
        fun time(at: Long?) = at?.let { java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.of("Asia/Kolkata")).toLocalDateTime().toString() }
        var state = "-"
        var way = "-"
        var sure = "-"
        when (val d = r.detail) {
            is Detail.Transaction -> {
                state = d.status.name; way = if (d.incoming) "in" else "out"; sure = d.directionSure.toString()
                add("amount", amount(d.amount)); add("party", d.counterparty); add("account", d.accountEnding); add("balance", amount(d.balance)); add("ref", d.reference); add("at", time(d.at))
            }
            is Detail.Bill -> {
                state = if (d.paid) "BILL_PAID" else "BILL"
                add("party", d.biller); add("amount", amount(d.amount)); add("min_due", amount(d.minimumDue)); add("account", d.accountEnding); add("at", time(d.dueAt))
            }
            is Detail.Otp -> { state = "OTP"; add("code", d.code); add("amount", amount(d.amount)) }
            is Detail.Trip -> { state = "TRIP"; add("number", d.number); add("from", d.from); add("to", d.to); add("pnr", d.reference); d.seats.forEach { add("seat", it) }; add("at", time(d.departsAt)) }
            is Detail.Event -> { state = "EVENT"; add("type", d.type?.name); add("party", d.title); add("place", d.place); add("ref", d.reference); d.seats.forEach { add("seat", it) }; add("at", time(d.at)) }
            is Detail.Parcel -> { state = "PARCEL"; add("tracking", d.trackingId); add("ref", d.orderId); add("amount", amount(d.amount)); add("party", d.courier); add("code", d.deliveryCode); add("at", time(d.expectedAt)) }
            is Detail.Offer -> { state = "OFFER"; add("coupon", d.coupon); add("at", time(d.expiresAt)) }
            is Detail.Balance -> { state = "BALANCE"; add("balance", amount(d.balance)); add("account", d.accountEnding); add("at", time(d.at)) }
            null -> {}
        }
        r.links.forEach { add("link", it) }
        return listOf(r.kind.name, r.confidence.toString(), state, way, sure, v.joinToString("\u0001")).joinToString("\t")
    }

    private fun show(m: ModelReading): String {
        fun mark(a: Boolean, o: Boolean) = if (o) "!" else if (a) "+" else "?"
        fun one(a: ModelAnswer<*>) = "${a.value}${mark(a.alone, a.overRules)}${"%.2f".format(a.confidence)}"
        return listOf(one(m.kind), one(m.money), one(m.direction), (if (m.veto) "veto " else "") + if (m.cut) "cut" else "").joinToString("\t") + "\t" +
            m.values.joinToString(" ") { "${it.role.name.lowercase()}${mark(it.alone, it.overRules)}=${clean(it.text)}" }
    }

    private fun amount(m: Money?) = m?.let { BigDecimal.valueOf(it.minor, IntelData.default.currencies[it.currency]?.digits ?: 2).toPlainString() }
    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').replace('\u0001', ' ')
    private fun lines(file: String) = File(file).readText().split('\n').filter { it.isNotBlank() }
    private fun json(s: String) = MiniJson(s).parse()
    private fun map(o: Any?): Map<*, *> = o as? Map<*, *> ?: emptyMap<Any, Any>()
}
