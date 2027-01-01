package com.dhananjaytech.messages.ai

import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelAnswer
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.ModelRole
import com.dhananjaytech.messages.intel.ModelValue
import kotlin.math.exp

/** The model's numbers for one message, as they come: not yet probabilities. Used again for every message. */
internal class Scores {
    val kind = FloatArray(Reading.KINDS.size)
    val money = FloatArray(ModelMoney.entries.size)
    val direction = FloatArray(ModelDirection.entries.size)
    /** One row of [CLASSES] for each piece: 0 = no role, 1 + 2r = first piece of role r, 2 + 2r = a further one. */
    val roles = FloatArray(Encoded.LONGEST * CLASSES)

    companion object { val CLASSES = 1 + 2 * ModelRole.entries.size }
}

/** From the model's numbers to answers and pieces of the message. */
internal object Reading {
    /** The order of the model's numbers. [MessageKind] may get more names or another order; the model does not. */
    val KINDS = listOf(
        MessageKind.PERSONAL, MessageKind.TRANSACTION, MessageKind.OTP, MessageKind.BILL, MessageKind.TRAVEL, MessageKind.ORDER,
        MessageKind.APPOINTMENT, MessageKind.OFFER, MessageKind.SERVICE, MessageKind.SPAM, MessageKind.SCAM,
    )
    private val ROLES = ModelRole.entries

    /** The end of a message can turn its meaning (a failure, a refund): when it was not read, the money stays as the rules say. */
    fun of(body: String, text: Encoded, scores: Scores, limits: PackFile.Limits): ModelReading {
        val money = answer(scores.money, ModelMoney.entries, limits.moneyTemperature, limits.money, !text.cut)
        return ModelReading(
            kind = answer(scores.kind, KINDS, limits.kindTemperature, limits.kind, true),
            money = money,
            direction = answer(scores.direction, ModelDirection.entries, limits.directionTemperature, limits.direction, !text.cut),
            values = values(body, text, scores.roles, limits),
            veto = !text.cut && money.value != ModelMoney.DONE && money.confidence >= limits.veto[money.value.ordinal],
            cut = text.cut,
            scamAlone = limits.scamAlone,
            payAlone = limits.payAlone,
            unscam = limits.unscam,
            payBare = limits.payBare,
            scamPhone = limits.scamPhone,
            scamNew = limits.scamNew,
            scamKnown = limits.scamKnown,
            payWay = limits.payWay,
            payProof = limits.payProof,
            payDoubt = limits.payDoubt,
        )
    }

    private fun <T> answer(row: FloatArray, labels: List<T>, temperature: Float, limits: FloatArray, usable: Boolean): ModelAnswer<T> {
        val best = highest(row, 0, row.size)
        val p = probability(row, 0, row.size, best, temperature)
        return ModelAnswer(labels[best], p, alone = usable && p >= limits[2 * best], overRules = usable && p >= limits[2 * best + 1])
    }

    /**
     * A value starts at a "first" piece of a role, or at a "further" one when the piece before is not of the same role,
     * and goes on over the "further" pieces. Its confidence is the lowest one of its pieces. Of the byte pieces of one
     * character only the first counts. A value at the place where a long message was cut may go on: it is never believed.
     */
    private fun values(body: String, text: Encoded, rows: FloatArray, limits: PackFile.Limits): List<ModelValue> {
        val found = ArrayList<ModelValue>()
        var role = -1
        var start = 0
        var end = 0
        var lowest = 0f
        fun close(usable: Boolean = true) {
            if (role < 0) return
            while (start < end && blank(body[start])) start++
            while (start < end && blank(body[end - 1])) end--
            if (start < end) found += ModelValue(ROLES[role], start, end, body.substring(start, end), lowest, usable && lowest >= limits.roles[2 * role], usable && lowest >= limits.roles[2 * role + 1])
            role = -1
        }
        for (i in 0 until text.size) {
            if (i > 0 && text.starts[i] >= 0 && text.starts[i] == text.starts[i - 1] && text.ends[i] == text.ends[i - 1]) continue
            val row = i * Scores.CLASSES
            val best = if (text.starts[i] < 0) 0 else highest(rows, row, Scores.CLASSES)
            if (best == 0) { close(); continue }
            val p = probability(rows, row, Scores.CLASSES, best, limits.roleTemperature)
            val further = best % 2 == 0
            if (further && role == (best - 1) / 2) { end = text.ends[i]; lowest = minOf(lowest, p); continue }
            close()
            role = (best - 1) / 2
            start = text.starts[i]
            end = text.ends[i]
            lowest = p
        }
        close(usable = !text.cut)
        return found
    }

    private fun blank(c: Char) = c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u00A0'

    /** The first of equal values. */
    private fun highest(row: FloatArray, from: Int, count: Int): Int {
        var best = 0
        for (i in 1 until count) if (row[from + i] > row[from + best]) best = i
        return best
    }

    /** Softmax of the value at [best], which is the highest one. */
    private fun probability(row: FloatArray, from: Int, count: Int, best: Int, temperature: Float): Float {
        val top = row[from + best]
        var sum = 0.0
        for (i in 0 until count) sum += exp((row[from + i] - top).toDouble() / temperature)
        return (1 / sum).toFloat()
    }
}
