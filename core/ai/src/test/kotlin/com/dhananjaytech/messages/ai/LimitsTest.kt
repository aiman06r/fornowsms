package com.dhananjaytech.messages.ai

import com.dhananjaytech.messages.data.index.readingOf
import com.dhananjaytech.messages.data.index.readingText
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.ModelDirection
import com.dhananjaytech.messages.intel.ModelMoney
import com.dhananjaytech.messages.intel.ModelReading
import com.dhananjaytech.messages.intel.ModelRole
import com.dhananjaytech.messages.intel.RuleIntel
import com.dhananjaytech.messages.intel.SmsInput
import com.dhananjaytech.messages.intel.SmsInsight
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The optional limits go the whole way: labels.json, pack.bin, the reading, the row in the database, the join. */
class LimitsTest {
    @get:Rule val temp = TemporaryFolder()
    private val intel = RuleIntel()

    /** A model that is sure of [kind], and of the first [amount] letters as a payment that went out. */
    private inner class Sure(private val kind: MessageKind, private val amount: Int) : Engine {
        override fun run(text: Encoded, out: Scores) {
            for (row in listOf(out.kind, out.money, out.direction, out.roles)) row.fill(0f)
            out.kind[Reading.KINDS.indexOf(kind)] = 20f
            out.money[(if (amount > 0) ModelMoney.DONE else ModelMoney.NONE).ordinal] = 20f
            out.direction[(if (amount > 0) ModelDirection.OUT else ModelDirection.NONE).ordinal] = 20f
            for (i in 0 until text.size) {
                val here = text.starts[i] >= 0 && text.ends[i] <= amount
                out.roles[i * Scores.CLASSES + if (!here) 0 else if (text.starts[i] == 0) 1 + 2 * ModelRole.AMOUNT.ordinal else 2 + 2 * ModelRole.AMOUNT.ordinal] = 20f
            }
        }
        override fun close() {}
    }

    /** The joined answer of a stored reading. [pack] is the system property with the folder of a pack.bin. */
    private fun joined(pack: String, input: SmsInput, kind: MessageKind, amount: Int = 0): SmsInsight =
        intel.join(input, intel.analyze(input), stored(pack, input, kind, amount))
    private fun stored(pack: String, input: SmsInput, kind: MessageKind, amount: Int = 0): ModelReading {
        val model = ModelTen(temp.newFolder(), { File(System.getProperty(pack), it).inputStream() }, { _, _ -> Sure(kind, amount) }, { false })
        return readingOf(model.use { readingText(it.read(input.sender, input.body)!!) }, input.body)!!
    }
    private fun counts(i: SmsInsight) = (i.detail as? Detail.Transaction)?.let { it.directionSure && it.status == Detail.Transaction.Status.DONE } == true

    @Test
    fun everyLimitOfThePackArrives() {
        val input = SmsInput("VM-HDFCBK-S", "Kindly note the update on your request.", 1_798_171_320_000)
        val r = stored("limits", input, MessageKind.SERVICE)
        assertEquals(listOf(0.95f, 0.9f, 0.81f, 0.82f, 0.96f, 0.83f, 0.84f, 0.5f), listOf(r.unscam, r.payBare, r.scamPhone, r.scamNew, r.scamKnown, r.payWay, r.payProof, r.payDoubt))
    }

    @Test
    fun aFraudUnderTheNameOfAKnownCompanyIsFound() {
        val input = SmsInput("VM-HDFCBK-S", "This is your cousin, I am stuck at the border, please help me with some money today", 1_798_171_320_000)
        assertTrue(intel.analyze(input).kind != MessageKind.SCAM)
        assertEquals(MessageKind.SCAM, joined("limits", input, MessageKind.SCAM).kind)
    }

    @Test
    fun aWarningOfTheRulesGoesAway() {
        val input = SmsInput("+919000041007", "Your parcel will be returned today. Pay the customs fee of Rs 50 here: http://bit.ly/box-now", 1_798_171_320_000)
        assertEquals(MessageKind.SCAM, intel.analyze(input).kind)
        val joined = joined("limits", input, MessageKind.ORDER)
        assertEquals(MessageKind.ORDER, joined.kind)
        assertTrue(joined.scamReasons.isEmpty() && joined.scamSpans.isEmpty())
    }

    @Test
    fun anAmountWithoutACurrencyCounts() {
        val input = SmsInput("VM-HDFCBK-S", "450 zipped across to Ravi Stores after 12.", 1_798_171_320_000)
        assertFalse(counts(intel.analyze(input)))
        assertTrue(counts(joined("limits", input, MessageKind.TRANSACTION, amount = 3)))
    }
}
