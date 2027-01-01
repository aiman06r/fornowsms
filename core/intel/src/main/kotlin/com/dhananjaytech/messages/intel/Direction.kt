package com.dhananjaytech.messages.intel

import com.dhananjaytech.messages.intel.Detail.Transaction.Status

/**
 * Money in or out. Signs for "in" add points and signs for "out" take points away. Only the sentence with the amount
 * counts: "खाता x5520 में ₹9,300 शेष" in the next sentence is a balance. With few points the answer is "not sure",
 * because a wrong direction is worse than none.
 */
internal class DirectionReader {
    class Found(val incoming: Boolean, val sure: Boolean)

    fun read(m: Message, event: Amount, debits: List<Hit>, credits: List<Hit>, status: Status): Found {
        if (m.has(Tag.TXN_REQUEST)) return Found(incoming = false, sure = true)
        val range = AccountSide.sentence(m, event.start, event.end)
        val from = range.first
        val to = range.last + 1
        val part = m.low.substring(from, to)
        fun near(tag: Tag) = m.hits.all(tag).any { it.start >= from && it.end <= to }

        // "Rs.3500 Dr. from A/C XX5510 and Cr. to example2@ybl": the first account is the user's.
        if (drThenCr.containsMatchIn(m.f, part)) return Found(incoming = false, sure = true)
        if (crThenDr.containsMatchIn(m.f, part)) return Found(incoming = true, sure = true)
        // "Withdrawn from your Zerodha account and credited to your bank account": the bank account is the one that counts.
        if (part.contains("withdraw") && homeToBank.containsMatchIn(m.f, part)) return Found(incoming = true, sure = true)
        if (debitedTo.containsMatchIn(m.f, part) && credits.none { it.start >= from && it.end <= to }) return Found(incoming = false, sure = true)
        if (PaymentProof.CARD_USED.containsMatchIn(m.f, m.low.substring(from, event.start)) || fundBought.containsMatchIn(m.f, part) && credits.isEmpty()) return Found(incoming = false, sure = true)
        if (givenBack.containsMatchIn(m.f, m.before(event.start, 40)) && status != Status.FAILED) return Found(incoming = true, sure = true)

        val debit = debits.firstOrNull { d -> d.start >= from && d.end <= to && (isIndic(m.low[d.start]) || STRONG.any { m.low.startsWith(it, d.start) }) }
        val credit = credits.firstOrNull { it.start >= from && it.end <= to }
        val anyDebit = debits.any { d -> isIndic(m.low[d.start]) || STRONG.any { m.low.startsWith(it, d.start) } }
        if (m.has(Tag.TXN_REFUND) && (status != Status.FAILED || !anyDebit)) return Found(incoming = true, sure = true)
        if (m.has(Tag.TXN_CASHBACK) && !anyDebit) return Found(incoming = true, sure = true)
        // A shop or a power company says "we received your payment": for the user that is money out.
        if (paymentTaken.containsMatchIn(m.f) && !anyDebit && !m.low.contains("from ")) {
            return Found(incoming = m.sender.sectorIs("wallet") && !m.low.contains("your payment"), sure = true)
        }

        // "Marta te ha mandado 220 €. Ya está en tu cuenta": the account can stand in the next sentence.
        val side = m.sideOf(part).let { if (it.any || it.intoOther || m.amounts.size > 1) it else m.side ?: it }
        val byYou = byYou.containsMatchIn(m.f, part) || near(Tag.TXN_BYYOU)
        val returns = near(Tag.MEAN_BACK) || near(Tag.TXN_REFUND) || near(Tag.TXN_CASHBACK)
        if (!returns && !(toYou.containsMatchIn(m.f, part) || near(Tag.TXN_TOYOU))) {
            // "Your ₹500 reached Farhan's bank account": the user's money goes to somebody else.
            val goal = m.sideOf(m.low.substring(event.end, maxOf(to, event.end)))
            if (ownMoney.containsMatchIn(m.f, m.before(event.start, 16)) && !goal.intoOwn && (goal.intoOther || otherBank.find(m.f, m.after(event.end, 60))?.let { !AccountSide.isBank(it.groupValues[1]) } == true)) return Found(incoming = false, sure = true)
            if (otherThenMine.containsMatchIn(m.f, m.before(event.start, 40)) && !goal.into) return Found(incoming = false, sure = true)
            // "Khate X21 mein Prakash ne Rs 5,200 dale": somebody else puts it into the account that gets this message.
            if (side.into && !side.outOf && !side.intoOther && someoneSent.containsMatchIn(m.f, part) && !byYou) return Found(incoming = true, sure = true)
            if (otherGot.containsMatchIn(m.f, part) && !side.into) return Found(incoming = false, sure = true)
            // "Electricity bill of Rs 1420 received": a bill is paid, not earned.
            if (m.tagBefore(Tag.BILL_WORD, event.start, 14) != null && !side.into && (credit != null || near(Tag.MEAN_IN)) && !byYou && !income.containsMatchIn(m.f, part)) return Found(incoming = false, sure = true)
            if (railDone.containsMatchIn(m.f, part) && !side.into) return Found(incoming = false, sure = true)
            if (fromYourBank.containsMatchIn(m.f, part) && !m.sender.sectorIs("wallet")) return Found(incoming = false, sure = true)
        }
        fun hard(vararg tags: Tag) = tags.any { t -> m.hits.all(t).any { it.start >= from && it.end <= to && !AccountSide.neutral.containsMatchIn(m.f, m.low.substring(it.start, it.end)) } }
        bySide(side, byYou, hard(Tag.TXN_DEBIT, Tag.MEAN_OUT) || cutOff.containsMatchIn(m.f, part), hard(Tag.TXN_CREDIT, Tag.MEAN_IN))?.let { return it }
        val toYou = toYou.containsMatchIn(m.f, part) || near(Tag.TXN_TOYOU)
        val youGot = youGot.containsMatchIn(m.f, part)
        val income = income.containsMatchIn(m.f, part) || m.hits.all(Tag.SHOP).any { it.start >= from && it.end <= to && m.data.shops[it.value].category == "Salary" }
        val back = near(Tag.MEAN_BACK)
        // "Joshi paid Rs 900 into your account" and "your salary is paid": here "paid" is money for the user.
        val payer = !byYou && payer.find(m.f, m.text.substring(from, to))?.let { it.groupValues[1].lowercase() !in NOT_NAMES } == true
        val softVerb = debit != null && SOFT.any { m.low.startsWith(it, debit.start) } || debit != null && isIndic(m.low[debit.start])
        val sentBySomeone = !byYou && someoneSent.containsMatchIn(m.f, part)
        val giver = (payer || income || toYou || sentBySomeone) && !byYou && (debit == null || softVerb)

        var score = 0f
        if (credit != null && debit != null && !giver) score += if (credit.start < debit.start) 2f else -2f
        else if (credit != null) score += if (m.low.contains("beneficiary")) -3f else 3f
        else if (debit != null && !giver) score -= 3f
        if (byYou && !youGot) score -= if (near(Tag.MEAN_IN) && debit == null) 0f else 3.5f
        if (youGot) score += 3.5f
        if (toYou && !byYou) score += 3.5f
        if (payer) score += 1f
        if (sentBySomeone) score += 2f
        if (income) score += 2f
        if (back) score += 2.5f
        val store = saving.containsMatchIn(m.f, part)
        if (near(Tag.MEAN_IN) && !store) score += 2f
        if (near(Tag.MEAN_OUT) && !giver) score -= 2f
        if (store && !income) score -= 1.5f
        if (side.outOf) score -= 3.5f else if (side.into && !side.resting) score += if (side.cash) 7f else 2.5f
        if (side.intoOther) score -= 2f
        val outOf = outOf.containsMatchIn(m.f, part)
        if (outOf) score -= 3.5f else if (!back && credit == null && (withCard.containsMatchIn(m.f, part) || spender.containsMatchIn(m.f, part))) score -= 2f
        into.find(m.f, part)?.let { score += if ("your" in it.value || !it.value.startsWith("to ")) 2.5f else 1f }
        if (creditMark.containsMatchIn(m.f, part)) score += 2f
        if (debitMark.containsMatchIn(m.f, part)) score -= 2f
        if (fromName.containsMatchIn(m.f, m.text.substring(from, to))) score += 1.5f
        if (toName.containsMatchIn(m.f, m.text.substring(from, to))) score -= if (giver) 0f else 1.5f
        if (status == Status.FAILED || status == Status.UPCOMING) score -= if (credit == null && !back && !income) 2f else 0f

        // The verb can stand in another sentence: "Rs 500. Credited to your account."
        if (score > -SURE && score < SURE && debit == null && credit == null) {
            val (c, d) = credits.isNotEmpty() to anyDebit
            if (c != d) score += if (c) 2f else -2f
        }
        // "Sent" next to "your account" with an unknown ending: the verb alone must not decide.
        val guess = side.unclear && debit != null && AccountSide.neutral.containsMatchIn(m.f, m.low.substring(debit.start, debit.end)) && !byYou
        return Found(score > 0f, !guess && (score >= SURE || score <= -SURE))
    }

    /**
     * The account decides, not the verb: "sent to your account" is in, "went from your account" is out. When the verb says
     * the opposite of the account ("₹20 charge cut in your account"), the points decide. Null: the account says nothing clear.
     */
    private fun bySide(side: AccountSide, byYou: Boolean, takes: Boolean, gives: Boolean): Found? = when {
        side.outOf && side.into -> if (side.outOfOwn && !side.intoOwn) Found(incoming = false, sure = true) else if (side.intoOwn && !side.outOfOwn && !byYou) Found(incoming = true, sure = !takes) else null
        side.outOf -> if (gives && !takes) null else Found(incoming = false, sure = true)
        side.into && side.cash -> Found(incoming = true, sure = true)
        !side.into || side.resting || byYou || takes -> null
        side.intoOwn || gives -> Found(incoming = true, sure = true)
        // "₹500 sent to account 9921": the account can belong to the user or to somebody else.
        else -> Found(incoming = true, sure = false)
    }

    private companion object {
        const val SURE = 2f
        val STRONG = listOf("debit", "spent", "withdrawn", "withdrawal", "deducted", "sent", "transferred", "purchase", "paid", "used", "charged", "wdl", "kat", "nikal", "bhej", "dr", "cash")
        val SOFT = listOf("sent", "transferred", "paid", "bhej", "cash", "payment")
        val NOT_NAMES = setOf("rs", "inr", "you", "your", "we", "upi", "emi", "payment", "money", "amount", "rupees", "bill", "a", "the", "it", "this", "cash", "sip", "imps", "neft", "rtgs", "card", "aapne", "aapka", "successfully", "done", "alert", "update", "txn")
        val byYou = Rx("""\b(?:you|u)(?:'ve| have| just| had)? (?:paid|spent|sent|gave|bought|withdrew|withdrawn|took|taken|collected|transferred|used|swiped|tapped|donated|invested|moved|made a)\b|\baapne\b|\btumhi\b""")
        val youGot = Rx("""\b(?:you|u)(?:'ve| have| just)? (?:got|received|recd|earned|loaded|added|deposited|been paid)\b|\b(?:account|a/c|x\d{3,})(?: [x*\d]+)? (?:has |have |just )?(?:got|received)\b""")
        val toYou = Rx("""\b(?:sent|paid|gave|given|transferred|refunded|returned) (?:back )?(?:to )?(?:you|u)\b|\baapko\b|\btumhala\b|\baaplyala\b""")
        val income = Rx("""\b(?:salary|wages|pension|interest (?:of|paid|for|credit)|dividend|stipend|matured|maturity|subsidy|payout|pagar|vetan)\b""")
        val payer = Rx("""^\W*(?:[A-Za-z ]{0,12}[:,!] )?([A-Z][A-Za-z.]+)(?: (?:&|and|[A-Z][A-Za-z.]*)){0,4} (?:has |have |just )?(?:sent|paid|transferred|deposited|gave)\b""")
        val saving = Rx("""\b(?:recurring|fixed|term) deposit|\b(?:to|for|in) (?:your |an? )?(?:fd|rd|sip|ppf|nps|deposit)\b|\bsip\b""")
        val into = Rx("""\b(?:into|to|in|onto|reached|hit) (?:your |ur )?(?:own )?(?:savings |salary |current |bank |[a-z]+ (?=wallet))?(?:bank\b|a/?c\b|acc?t\b|account\b|savings\b|wallet\b|[x*]+\d{3,})|\badded to your\b""")
        val outOf = Rx("""\b(?:from|frm|out of|left) (?:your |ur |the )?(?:own )?(?:savings |salary |current |bank |[a-z]+ (?:bank )?)?(?:a/?c\b|acc?t\b|account\b|savings\b|card\b|wallet\b|[x*]+\d{3,})""")
        val drThenCr = Rx("""\bdr\.? (?:from|frm)\b.{3,60}\bcr\.? to\b""")
        private val homeToBank = Rx("""\bwithdraw(?:n|al)\b[^!?\n]{0,80}\b(?:credited|sent|transferred|paid) (?:in)?to your (?:[a-z]+ )?bank\b""")
        val crThenDr = Rx("""\bcr\.? (?:to|in)\b.{3,60}\bdr\.? (?:from|frm)\b""")
        val fundBought = Rx("""\bsip\b.{0,70}\b(?:processed|successful|completed|invested|allotted)\b|\bprocessed your sip\b""")
        val otherThenMine = folded("""(?:\b(?!aap|khat|account|wallet|tum)[a-z]{3,} ko (?:aapke|apke)|(?:^| )(?!आप|खात|वॉलेट|तुम)[^ ]{2,} को आपके) ?$""")
        val debitedTo = Rx("""\bdebited (?:to|in|from) (?:your )?(?:[a-z]+ ){0,2}(?:a/?c|acc?t|account)\b""")
        /** "Cashback of Rs.25": the word stands right before the amount. */
        val givenBack = Rx("""\b(?:cashback|refund|reversal|reimbursement)(?: (?:of|for|amount|worth|amt))*[ :-]*$""")
        val ownMoney = folded("""(?:^|[ ,:])(?:आपके|आपका|तुमचे|तुमच्या|आपले|તમારા|તમારાં|આપના|ਤੁਹਾਡੇ|உங்கள்|మీ|আপনার|আপোনাৰ|ನಿಮ್ಮ|നിങ്ങളുടെ|ଆପଣଙ୍କ|آپ کے|aapke|apke|tumche|your) ?$""")
        val otherBank = folded("""^ ?([^ ₹\d]{3,}) (?:బ్యాంక్ |బ్యాంకు )?(?:ఖాతా|అకౌంట్)""")
        val otherGot = folded("""\b(?!aap|khat|account|wallet|tum)[a-z]{3,} (?:ji )?ko (?:mil|pahunch|de diy|bhej)|(?:^| )(?!आप|खात|वॉलेट|तुम)[^ ]{2,} (?:जी )?को (?:मिल|पहुं|पहुँ|भेज दि|भेजे ग)""")
        val railDone = Rx("""\b(?:neft|imps|rtgs|upi|fund transfer|payment|transfer)\b.{0,40}\bto (?!your\b|ur\b|you\b).{2,40}\b(?:successful|completed|processed|done|settled)\b""")
        val fromYourBank = Rx("""\bfrom your (?:[a-z]+ ){0,2}bank\b""")
        val cutOff = folded("""कापण्यात|काढण्यात|वजा करण्यात""")
        val withCard = Rx("""\b(?:on|with|using|via|by) (?:your |ur )?(?:[a-z]+ ){0,3}card\b""")
        val creditMark = Rx("""\bcr\b""")
        val debitMark = Rx("""\bdr\b(?!\. ?[a-z])|/dr/""")
        val fromName = Rx("""\bfrom (?!your|ur\b|the\b|A/?[Cc]|AC\b|[Xx*]+\d|\d)[A-Z]""")
        val toName = Rx("""\b(?:to|at|At|towards|TO|AT) (?!your|ur\b|the\b|A/?[Cc]|AC\b|[Xx*]+\d|\d)[A-Z]""")
        /** Cards, cash machines, road tolls and the word "purchase" stand for money out, in any language. */
        val spender = folded("""कार्ड|કાર્ડ|ਕਾਰਡ|கார்டு|కార్డు|ಕಾರ್ಡ್|കാർഡ|কার্ড|କାର୍ଡ|کارڈ|بطاقة|एटीएम|એટીએમ|ਏਟੀਐਮ|ஏடிஎம்|ఏటీఎం|ಎಟಿಎಂ|എടിഎം|এটিএম|ଏଟିଏମ|फास्टैग|फास्टॅग|टोल |ફાસ્ટેગ|ਫਾਸਟੈਗ|பாஸ்டேக்|ఫాస్టాగ్|ಫಾಸ್ಟ್‌ಟ್ಯಾಗ್|ফাসট্যাগ|شراء|خصم|\b(?:card|atm|fastag|toll|tarjeta|carte|karte|kart|kartu|cartão|compra|achat|paiement|zahlung|einkauf|pembelian|pembayaran|aankoop|zakup|acquisto|pagamento)\b""")
        /** "Ramesh ne bheje": somebody else sent it. "Aapne" is asked before this. */
        val someoneSent = folded("""ने (?:[^ ]+ ){0,3}(?:भेज|पाठव|दिए|दिये|डाल|दिले)|ਨੇ (?:[^ ]+ ){0,3}(?:ਭੇਜ|ਦਿੱਤੇ|ਪਾਏ)|એ (?:[^ ]+ ){0,3}(?:મોકલ|આપ્યા)|\b[a-z]{3,} (?:ne|ke) (?:[^ ]+ ){0,3}(?:bhej|diye|dale|daale)""")
        private fun folded(pattern: String) = Rx(pattern, fold = true)
    }
}

/** A shop or a company says that it has your payment. */
internal val paymentTaken = Rx("""(?:received (?:your |a )?payment|payment (?:of .{2,24} )?(?:is |was |has been |have been )?(?:received|successful|credited)|received .{0,24}towards|payment of .{2,24} (?:for|towards) your)""")
