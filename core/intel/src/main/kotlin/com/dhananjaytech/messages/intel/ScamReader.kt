package com.dhananjaytech.messages.intel

/** [evidence] holds the words of the message behind each reason. */
internal class ScamView(val score: Float, val reasons: List<ScamReason>, val spans: List<IntRange>, val evidence: Map<ScamReason, String>)

/** Adds up warning signs. One sign alone is never enough. */
internal class ScamReader {
    private val phoneInText = Rx("""(?<!\d)(?:\+?91[ -]?)?[6-9]\d{4}[ -]?\d{5}(?!\d)""")
    private val anyPhone = Rx("""\+\d{1,3}[ -]?\(?\d{2,4}\)?[ -]?\d{3}[ -]?\d{3,4}(?!\d)""")
    private val textTo = Rx("""\b(?:sms|send|text|type|block)\b[^.]{0,24}$""")
    private val fakeCredit = Rx("""(?:rs\.?|₹|inr) ?[\d,.]+ (?:has been |is |was )?credited|credited (?:to|in) your""")

    /** A private number to call. "SMS BLOCK 2211 to 90000 00001" is how small banks take a stolen card back. */
    private fun helpNumber(m: Message, phone: Boolean): IntRange? =
        (phoneInText.find(m.f) ?: if (phone) anyPhone.find(m.f) else null)?.range?.takeUnless { textTo.containsMatchIn(m.f, m.low.substring(0, it.first)) }

    fun read(m: Message): ScamView {
        val phone = m.sender.info.isPhoneNumber
        val registered = m.sender.isRegistered
        val known = m.sender.brand != null
        val saved = m.input.isSavedContact
        if (harmless(m, phone, known, saved)) return ScamView(trust(m, if (m.has(Tag.OTP_WARN)) -1.5f else 0f), emptyList(), emptyList(), emptyMap())
        val spans = ArrayList<IntRange>()
        val reasons = LinkedHashSet<ScamReason>()
        var score = 0f
        fun mark(start: Int, end: Int) { spans += m.f.original(start, end) }
        val evidence = LinkedHashMap<ScamReason, String>()
        fun prove(reason: ScamReason, start: Int, end: Int) { evidence.getOrPut(reason) { m.text.substring(start, end) } }
        fun prove(reason: ScamReason, h: Hit) = prove(reason, h.start, h.end)
        fun mark(hits: List<Hit>) = hits.take(4).forEach { mark(it.start, it.end) }

        // "Tell your PIN to get the prize", in the order that each language uses.
        val asked = if ((m.has(Tag.SCAM_BAIT) || phone && !saved && m.has(Tag.SCAM_ORG, Tag.SCAM_THREAT)) && m.has(Tag.CLUE_TELL)) m.hits.all(Tag.SECRET_WORD).filter { w -> m.tagNear(Tag.CLUE_TELL, w.start, w.end, 24) != null } else emptyList()
        // A stranger who speaks for a bank and wants the code. A rider who asks for the delivery code speaks about goods or a ride.
        val stranger = phone && !saved && !known && !(if (yourChild.containsMatchIn(m.f)) family.containsMatchIn(yourChild.replace(m.low, " ")) else family.containsMatchIn(m.f))
        val claimed = stranger && (m.has(Tag.SCAM_CLAIM) || speaksFrom.containsMatchIn(m.f)) && (m.has(Tag.SCAM_ORG, Tag.BRAND_NAME) || AccountSide.ownWord.containsMatchIn(m.f))
        val wantsCode = if (stranger && (claimed || m.has(Tag.SCAM_ORG) && m.has(Tag.SCAM_THREAT)) && !m.has(Tag.ORDER_WORD, Tag.CLUE_GOODS, Tag.CLUE_HANDOVER, Tag.CLUE_VEHICLE)) {
            (m.hits.all(Tag.SCAM_CODEWORD) + sixDigits.findAll(m.f).map { Hit(Tag.SCAM_CODEWORD, it.range.first, it.range.last + 1, 0) })
                .filter { w -> m.tagNear(Tag.CLUE_TELL, w.start, w.end, 24) != null || readOut.containsMatchIn(m.f) }
        } else emptyList()
        val secret = if (asked.isEmpty() && wantsCode.isEmpty() && !m.has(Tag.SCAM_SECRET)) emptyList() else (m.hits.all(Tag.SCAM_SECRET) + asked + wantsCode).distinctBy { it.start }.filterNot { negated(m, it) }
        val kyc = m.hits.all(Tag.SCAM_KYC)
        // "Your son won the drawing prize, send ₹200 for the dress" and "your court case is on 5 January" are normal life.
        val plainChat = phone && m.links.isEmpty() && secret.isEmpty() && kyc.isEmpty()
        val jackpot = jackpotWord.containsMatchIn(m.f)
        val bait = if (plainChat && !jackpot && childWord.containsMatchIn(m.f)) emptyList() else m.hits.all(Tag.SCAM_BAIT)
        val app = m.hits.all(Tag.SCAM_APP)
        val org = m.hits.all(Tag.SCAM_ORG)
        val brands = m.hits.all(Tag.BRAND_NAME)
        val moneyAsk = m.hits.all(Tag.SCAM_MONEY)
        val contact = m.hits.all(Tag.SCAM_CONTACT)
        // "Urgent" and "tonight" are normal words. They count only beside a real sign.
        val hard = m.hits.all(Tag.SCAM_THREAT).let { all -> if (plainChat && all.all { courtWord.matches(m.low.substring(it.start, it.end).trim()) }) emptyList() else all }
        val threat = if (hard.isEmpty() && kyc.isEmpty() && bait.isEmpty() && secret.isEmpty() && moneyAsk.isEmpty()) hard else (hard + m.hits.all(Tag.SCAM_HURRY)).sortedBy { it.start }
        val callNumber = phoneInText.find(m.f)
        val brand = m.sender.brand

        val badLinks = m.links.filter { !trusted(m, it.host) }
        val short = badLinks.filter { l -> m.data.shorteners.any { Links.isUnder(l.host, it) } || l.host.substringBefore('.') in SHORT_NAMES }
        val risky = badLinks.filter { it.host.substringAfterLast('.') in m.data.riskyEndings }
        val chatLink = badLinks.filter { l -> CHAT_LINKS.any { Links.isUnder(l.host, it) } }
        val claims = brands.isNotEmpty() || org.isNotEmpty() || kyc.isNotEmpty()
        val official = badLinks.filter { l -> claimed(m).none { b -> b.domains.any { d -> Links.isUnder(l.host, d) } } && (brand == null || brand.domains.none { Links.isUnder(l.host, it) }) }
        val pitch = m.has(Tag.SPAM_LOAN) && m.links.isEmpty() && secret.isEmpty() && app.isEmpty() && kyc.isEmpty() && bait.isEmpty()
        val pressure = threat.isNotEmpty() && !pitch || kyc.isNotEmpty() || bait.isNotEmpty() || secret.isNotEmpty() || moneyAsk.isNotEmpty()

        if (phone && !saved && claims && (pressure || official.isNotEmpty() || fakeCredit.containsMatchIn(m.f))) {
            reasons += ScamReason.PERSONAL_NUMBER_AS_COMPANY
            evidence[ScamReason.PERSONAL_NUMBER_AS_COMPANY] = m.input.sender
            score += 1.5f
            if (fakeCredit.containsMatchIn(m.f) && m.has(Tag.SCAM_BAIT, Tag.SCAM_MONEY, Tag.SCAM_THREAT)) score += 1f
        }
        if (official.isNotEmpty() && !known) {
            val imitation = official.filter { l -> IMITATED.any { l.host.contains(it) } || brands.any { b -> l.host.contains(m.low.substring(b.start, b.end).replace(" ", "")) } }
            if (claims && (pressure || imitation.isNotEmpty() || risky.isNotEmpty() || short.isNotEmpty()) && !(registered && risky.isEmpty() && imitation.isEmpty() && short.isEmpty())) {
                reasons += ScamReason.LINK_NOT_FROM_SENDER
                evidence[ScamReason.LINK_NOT_FROM_SENDER] = official.first().url
                score += if (imitation.isNotEmpty()) 2.5f else 1.5f
            }
            if (reasons.isNotEmpty() || pressure || risky.isNotEmpty()) official.forEach { mark(it.start, it.end) }
            if (risky.isNotEmpty()) score += 0.5f
        }
        if (short.isNotEmpty() && !known) {
            reasons += ScamReason.SHORTENED_LINK
            evidence[ScamReason.SHORTENED_LINK] = short.first().url
            score += 1f
        }
        if (threat.isNotEmpty() && !pitch && (claims || moneyAsk.isNotEmpty() || m.links.isNotEmpty())) {
            reasons += ScamReason.URGENT_THREAT
            score += if (threat.size > 1) 1.5f else 1f
            mark(threat)
            prove(ScamReason.URGENT_THREAT, threat.first())
        }
        if (kyc.isNotEmpty() && (m.links.isNotEmpty() || callNumber != null || threat.isNotEmpty())) { score += 1f; mark(kyc) }
        val word = if (secret.isEmpty() && claims && (official.isNotEmpty() || phone)) m.hits.all(Tag.SECRET_WORD).filterNot { negated(m, it) } else emptyList()
        if (word.isNotEmpty()) {
            reasons += ScamReason.ASKS_FOR_SECRET
            score += if (known) 0.5f else 1.5f
            mark(word)
            prove(ScamReason.ASKS_FOR_SECRET, word.first())
        }
        if (secret.isNotEmpty()) {
            reasons += ScamReason.ASKS_FOR_SECRET
            score += if (phone || !registered) 2.5f else 1.5f
            mark(secret)
            prove(ScamReason.ASKS_FOR_SECRET, secret.first())
        }
        if (bait.isNotEmpty() && (secret.isNotEmpty() || m.links.isNotEmpty() || contact.isNotEmpty() || moneyAsk.isNotEmpty() || callNumber != null || org.isNotEmpty() || m.amounts.isNotEmpty())) {
            reasons += ScamReason.PRIZE_OR_REFUND_BAIT
            score += if (bait.size > 1) 2f else 1.5f
            mark(bait)
            prove(ScamReason.PRIZE_OR_REFUND_BAIT, bait.first())
        }
        if (app.isNotEmpty() && !known) {
            val remote = app.any { h -> REMOTE.any { m.low.substring(h.start, h.end).contains(it) } } || m.links.any { it.url.lowercase().endsWith(".apk") }
            if (remote || (phone && claims)) {
                reasons += ScamReason.APP_INSTALL
                score += if (remote && phone && APK in m.low) 3f else if (remote) 2.5f else 1f
                mark(app)
                prove(ScamReason.APP_INSTALL, app.first())
            }
        }
        if (!phone && !known && m.sender.header != null) m.data.lookalikeOf(m.sender.header)?.let {
            if (pressure || badLinks.isNotEmpty() || brands.isNotEmpty()) { reasons += ScamReason.LOOKALIKE_SENDER; evidence[ScamReason.LOOKALIKE_SENDER] = m.input.sender; score += 2f }
        }
        if (!phone && !known && ScamReason.LOOKALIKE_SENDER !in reasons && (pressure || official.isNotEmpty())) {
            // "CH4SE" writes about Chase; "RT0IND" hides a zero between letters.
            val header = m.sender.header ?: ""
            val plain = m.data.unmask(header)
            val claimedInText = plain != header && header.count { it.isLetter() } >= 3 && plain.length >= 4 && m.low.contains(plain.lowercase())
            val zero = m.sender.info.raw.uppercase().let { raw -> raw.indices.any { raw[it] == '0' && raw.getOrNull(it - 1)?.isLetter() == true } }
            if (claimedInText || zero && score >= 1.5f) { reasons += ScamReason.LOOKALIKE_SENDER; evidence[ScamReason.LOOKALIKE_SENDER] = m.input.sender; score += 1f }
        }
        if (m.f.hiddenAt >= 0) {
            reasons += ScamReason.HIDDEN_CHARACTERS
            score += 1.5f
            val word = m.f.hiddenAt
            var a = word
            var b = word
            while (a > 0 && m.text[a - 1].isLetterOrDigit()) a--
            while (b < m.text.length && m.text[b].isLetterOrDigit()) b++
            mark(a, maxOf(b, a + 1))
            prove(ScamReason.HIDDEN_CHARACTERS, a, minOf(m.text.length, maxOf(b, a + 1)))
        }
        if (phone && m.has(Tag.SCAM_FAMILY) && moneyAsk.isNotEmpty()) { score += if (m.count(Tag.SCAM_FAMILY) > 1) 3.2f else 2.5f; if (ScamReason.URGENT_THREAT !in reasons) reasons += ScamReason.URGENT_THREAT; mark(m.hits.all(Tag.SCAM_FAMILY)); prove(ScamReason.URGENT_THREAT, m.hits.all(Tag.SCAM_FAMILY).first()); mark(moneyAsk) }
        if (moneyAsk.isNotEmpty() && (bait.isNotEmpty() || threat.isNotEmpty()) && claims) { score += 1f; mark(moneyAsk) }
        if (callNumber != null && !known && (threat.isNotEmpty() && !pitch || kyc.isNotEmpty() || bait.isNotEmpty())) { score += 1f; mark(callNumber.range.first, callNumber.range.last + 1) }
        // "Rs 24,999 debited. Not you? Call 90000 00001": a bank names its own line, never a private mobile number.
        if (!known && !saved && m.amounts.isNotEmpty() && m.has(Tag.SCAM_NOTYOU) && (claims || m.has(Tag.TXN_ACCOUNT) || "debited" in m.low)) helpNumber(m, phone)?.let { n ->
            reasons += ScamReason.PERSONAL_NUMBER_AS_COMPANY
            evidence[ScamReason.PERSONAL_NUMBER_AS_COMPANY] = m.text.substring(n.first, n.last + 1)
            score += if (registered) 2f else 3.2f
            mark(n.first, n.last + 1)
        }
        // Fraud in the form of a chat has three parts: an official or "your card", a threat or a prize, and a wish for money, a code or a call.
        val acts = claimed || stranger && (arrestWord.containsMatchIn(m.f) || bait.isNotEmpty() && jackpot && payNow.containsMatchIn(m.f) || AccountSide.ownWord.containsMatchIn(m.f) && (org.isNotEmpty() || brands.isNotEmpty() || bait.isNotEmpty() && jackpot))
        // "Police caught a parcel in your name, send 40,000 to avoid arrest": no office collects money this way.
        val arrest = stranger && arrestWord.containsMatchIn(m.f)
        val push = hard.isNotEmpty() || kyc.isNotEmpty() || arrest || bait.isNotEmpty() && jackpot
        val wantsMoney = moneyAsk.isNotEmpty() || m.amounts.any { m.tagNear(Tag.CLUE_TELL, it.start, it.end, 16) != null } || (arrest || jackpot) && payNow.containsMatchIn(m.f)
        val goods = m.has(Tag.CLUE_GOODS, Tag.CLUE_HANDOVER) && !wantsMoney
        if (acts && push && !goods && !pitch && (wantsMoney || wantsCode.isNotEmpty() || callNumber != null || official.isNotEmpty())) {
            reasons += ScamReason.PERSONAL_NUMBER_AS_COMPANY
            evidence[ScamReason.PERSONAL_NUMBER_AS_COMPANY] = m.input.sender
            if (hard.isNotEmpty()) { reasons += ScamReason.URGENT_THREAT; prove(ScamReason.URGENT_THREAT, hard.first()); mark(hard) }
            if (bait.isNotEmpty()) { reasons += ScamReason.PRIZE_OR_REFUND_BAIT; prove(ScamReason.PRIZE_OR_REFUND_BAIT, bait.first()); mark(bait) }
            score = maxOf(score, 3.4f)
        }
        if (chatLink.isNotEmpty() && !known && (bait.isNotEmpty() || m.has(Tag.SPAM_JOB, Tag.SPAM_STOCK))) score += 1f
        if (reasons.isNotEmpty() && contact.isNotEmpty() && !known && m.links.isNotEmpty()) score += 0.5f

        score = trust(m, score)
        // Advice such as "never share your OTP or PIN" uses the same words as fraud.
        if (m.has(Tag.OTP_WARN) && secret.isEmpty() && m.links.isEmpty() && kyc.isEmpty()) score -= 1.5f
        return ScamView(score, reasons.toList(), merge(spans), evidence)
    }

    /**
     * True when none of the signs in [read] can stand: no link, no word of fraud, and nobody who could be a stranger with
     * a story. Most messages of companies end here. A new sign in [read] needs its condition here too.
     */
    private fun harmless(m: Message, phone: Boolean, known: Boolean, saved: Boolean): Boolean =
        m.links.isEmpty() && m.f.hiddenAt < 0 && !m.has(Tag.SCAM_SECRET, Tag.SCAM_KYC, Tag.SCAM_BAIT, Tag.SCAM_THREAT) &&
            (!phone || saved && !m.has(Tag.SCAM_ORG)) && (known || !m.has(Tag.BRAND_NAME, Tag.SCAM_APP, Tag.SCAM_MONEY, Tag.SCAM_NOTYOU))

    /** What the sender alone takes from the score. */
    private fun trust(m: Message, score: Float): Float {
        var left = score
        if (m.sender.brand != null) left -= 3f else if (m.sender.isRegistered) left -= 0.5f
        if (m.sender.info.suffix == SenderSuffix.GOVERNMENT) left -= 2f
        if (m.input.isSavedContact) left -= 2f
        return left
    }

    /** The text asks for a code, a PIN, a CVV, a card number or an app. "Never share your PIN" does not. */
    fun wantsSecret(m: Message): Boolean = asksForCode(m) || m.links.any { it.url.endsWith(APK, true) } || (m.hits.all(Tag.SCAM_SECRET) + m.hits.all(Tag.SCAM_APP)).any { !negated(m, it) } ||
        m.hits.all(Tag.SECRET_WORD).any { m.tagNear(Tag.CLUE_TELL, it.start, it.end, 24) != null && !negated(m, it) }

    private fun claimed(m: Message) = m.hits.all(Tag.BRAND_NAME).map { m.data.brands[it.value] }

    fun trusted(m: Message, host: String): Boolean =
        m.data.trustedSuffixes.any { Links.isUnder(host, it) } || m.sender.brand?.domains?.any { Links.isUnder(host, it) } == true

    /** "Do not share", also in languages that put the "not" after the verb. */
    private fun negated(m: Message, h: Hit): Boolean {
        val lead = maxOf(m.low.lastIndexOf('.', h.start - 1), m.low.lastIndexOf('\n', h.start - 1), h.start - 70)
        val tail = h.end + 26
        return (m.hits.all(Tag.NEG) + m.hits.all(Tag.OTP_WARN)).any { (it.start in lead until h.start && it.end <= h.start + 1) || (isIndic(m.low[it.start]) && it.start in h.start until tail) || (it.start <= h.start && h.end <= it.end) }
    }

    private fun merge(ranges: List<IntRange>): List<IntRange> {
        val out = ArrayList<IntRange>()
        for (r in ranges.filter { !it.isEmpty() }.sortedBy { it.first }) {
            val last = out.lastOrNull()
            if (last != null && r.first <= last.last + 2) out[out.size - 1] = last.first..maxOf(last.last, r.last) else out += r
        }
        return out
    }

    internal companion object {
        /** Family and friends also write about banks and codes: "Papa, my bank OTP came to you, send it". */
        val family = Rx("""\b(?:bro|dude|yaar|yar|bhai|bhaiya|bhabhi|didi|aai|baba|mummy|mumma|mom|mum|maa|amma|appa|anna|akka|papa|dad|beta|dada|tai|kaka|kaki|mama|mami|chacha|uncle|aunty|bua|jaan|darling|love|babe|tera|teri|tere|tujhe|tujhko|tujhya|tuza|tuzya|tula|my|mine|mera|meri|mere|maza|majha|majhya|mazya|hamara|hamare|hamari|lol|haha|hehe)\b|(?:^|[ ,.!])(?:तेरे|तेरा|तेरी|तुझे|तू|तुझ्या|तुझा|तुझे|तुला|તારા|તારું|તારી|તું|તને|তোর|তোমার|তুই|ਤੇਰੇ|ਤੇਰਾ|ਤੇਰੀ|ਤੂੰ|உன்|உனக்கு|நீ|నీ|నువ్వు|నీకు|ನಿನ್ನ|ನೀನು|ನಿನಗೆ|നിന്റെ|നീ|നിനക്ക്|تیرا|تیرے|تم|भाई|भैया|यार|मम्मी|पापा|मां|बेटा|दीदी|चाचा|मेरे|मेरा|मेरी|हमारे|हमारा|आई|बाबा|दादा|ताई|काका|माझ्या|माझा|माझे|आमच्या|ભાઈ|યાર|મમ્મી|પપ્પા|બેન|દીદી|મારા|મારું|મારી|અમારા|মা|বাবা|দাদা|দিদি|ভাই|আমার|আমাদের|ਯਾਰ|ਵੀਰੇ|ਮੰਮੀ|ਪਾਪਾ|ਭੈਣ|ਮੇਰੇ|ਮੇਰਾ|ਮੇਰੀ|ਸਾਡੇ|அம்மா|அப்பா|அண்ணா|அக்கா|டேய்|என்|என்னுடைய|எங்கள்|అమ్మ|నాన్న|అన్నా|అక్కా|నా|మా|ಅಮ್ಮ|ಅಪ್ಪ|ಅಣ್ಣ|ಅಕ್ಕ|ನನ್ನ|ನಮ್ಮ|അമ്മ|അമ്മേ|അച്ഛാ|അച്ഛൻ|ചേട്ടാ|ചേച്ചി|എന്റെ|ഞങ്ങളുടെ|امی|ابو|بھائی|یار|میرا|میرے|میری)(?=[ ,.!?]|$)""", fold = true)
        /** "Your son is at the police station": the reader's child, not a word for the reader. */
        val yourChild = Rx("""\b(?:aapk[aei]|aap ke|tumhar[aei]) (?:beta|bete|beti|bhai)\b""")
        val sixDigits = Rx("""(?:\b(?:6|six|4|four|chhah?|chhe|che)|छह|छः|सहा|છ|ছয়|ਛੇ|ஆறு|ఆరు|ಆರು|ആറ്)[ -]?(?:digits?|ank|अंक|आकड|આંકડ|અંક|সংখ্যা|ডিজিট|অঙ্ক|ਅੰਕ|இலக்க|అంకె|ಅಂಕ|അക്ക)""", fold = true)
        val readOut = Rx("""\b(?:read|tell|give|say) (?:it |them )?(?:out |to )?(?:me|us)\b""")
        val arrestWord = Rx("""\barrest|\bgiraftar|\bthane mein\b|narcotic|गिरफ्तार|अटक टाळ|अटक हो|अटक वॉरंट|ધરપકડ|গ্রেফতার|গ্রেপ্তার|ਗ੍ਰਿਫ਼ਤਾਰ|ਗ੍ਰਿਫਤਾਰ|கைது|అరెస్ట|ಬಂಧನ|ಅರೆಸ್ಟ|അറസ്റ്റ|گرفتار""", fold = true)
        private const val PAY = """(?:\b(?:pay(?! me)|send|transfer|deposit|bhej|jama|bhar)|भेज|जमा|पाठव|भरा|મોકલ|ભરો|જમા|পাঠা|জমা|ਭੇਜ|ਭਰੋ|ਜਮ੍ਹਾ|அனுப்ப|கட்ட|செலுத்த|పంప|కట్ట|చెల్లి|ಕಳುಹಿಸ|ಕಟ್ಟಿ|ಪಾವತಿ|അയയ്ക്ക|അയക്ക|അടയ്ക്ക|بھیج|جمع)"""
        private const val SUM = """\d{1,3}(?:,\d{2,3})+"""
        /** A round sum beside "send" or "pay", with or without the sign of the currency. */
        val payNow = Rx("""$PAY.{0,24}$SUM|$SUM.{0,24}$PAY""", fold = true)
        val jackpotWord = Rx("""lottery|lotto|\bkbc\b|lucky draw|jackpot|lakh|lac\b|crore|लॉटरी|लाख|करोड़|लकी ड्रॉ|કરોડ|લાખ|લોટરી|লটারি|লাখ|লক্ষ|কোটি|ਲਾਟਰੀ|ਲੱਖ|ਕਰੋੜ|லாட்டரி|லட்ச|கோடி|లాటరీ|లక్ష|కోట్|ಲಾಟರಿ|ಲಕ್ಷ|ಕೋಟಿ|ലോട്ടറി|ലക്ഷ|കോടി|لاٹری|لاکھ|refund|rebate|subsidy|रिफंड|सब्सिडी""", fold = true)
        val childWord = Rx("""\b(?:son|daughter|child|kid|beta|beti|bete)\b|बेटा|बेटी|बेटे|बच्च|मुला|मुली|मुलग|દીકર|બાળક|ছেলে|মেয়ে|সন্তান|ਬੇਟ|ਬੱਚ|ਧੀ |மகன|மகள|குழந்தை|అబ్బాయి|అమ్మాయి|పిల్ల|ಮಗ|ಮಕ್ಕಳ|മകൻ|മകന|മകൾ|കുട്ടി|بیٹ""", fold = true)
        val courtWord = Rx("""court|court case|court notice|case|कोर्ट|કોર્ટ|কোর্ট|আদালত|ਕੋਰਟ|நீதிமன்ற|కోర్టు|ಕೋರ್ಟ್|കോടതി""", fold = true)
        /** "I am speaking from the card department", with a name between the parts in the order of each language. */
        val speaksFrom = Rx("""से (?:[^ ]+ ){0,3}(?:बोल|बात कर|फोन कर|कॉल कर)|(?:तून|मधून|कडून|हून) (?:[^ ]+ ){0,3}(?:बोलत|फोन कर)|(?:માંથી|તરફથી) (?:[^ ]+ ){0,3}(?:બોલ|વાત કર|ફોન કર)|থেকে (?:[^ ]+ ){0,3}(?:বলছি|ফোন করছি)|(?:ਤੋਂ|ਵੱਲੋਂ) (?:[^ ]+ ){0,3}(?:ਬੋਲ|ਗੱਲ ਕਰ|ਫੋਨ ਕਰ)|இருந்து (?:[^ ]+ ){0,3}(?:பேசுகி|அழைக்கி)|ிருந்து (?:[^ ]+ ){0,3}(?:பேசுகி|அழைக்கி)|(?:నుండి|నుంచి) (?:[^ ]+ ){0,3}(?:మాట్లాడ|ఫోన్ చేస్తు|కాల్ చేస్తు)|(?:ಿಂದ|ಇಂದ) (?:[^ ]+ ){0,3}(?:ಮಾತನಾಡ|ಕರೆ ಮಾಡ)|നിന്ന[^ ]* (?:[^ ]+ ){0,3}(?:സംസാരിക്ക|വിളിക്കു)|سے (?:[^ ]+ ){0,3}(?:بول رہ|بات کر)|\bse (?:[a-z]+ ){0,3}(?:bol|baat kar|phone kar|call kar)[a-z]* rah|\b(?:speaking|calling|writing|messaging) (?:to you )?from|\bi am (?:an? |the )?(?:police|bank|customs|income tax|cyber|cbi|rbi|trai|electricity|power)(?: [a-z]+){0,2} (?:officer|inspector|manager)|\bi am (?:an? |the )?(?:police|customs|cbi) (?:officer|inspector)""", fold = true)
        private const val CODE = """(?:\b(?:otp|o\.t\.p|codes?|pin|cvv|password|digits|ank)\b|ओटीपी|कोड|पिन(?= |$)|अंक|आकड|ઓટીપી|કોડ|પિન(?= |$)|આંકડ|અંક|ওটিপি|কোড|পিন(?= |$)|সংখ্যা|ডিজিট|ਓਟੀਪੀ|ਕੋਡ|ਪਿੰਨ|ਅੰਕ|ஓடிபி|குறியீ|பின்(?= |$)|இலக்க|ఓటీపీ|ఓటిపి|కోడ్|పిన్|అంకె|ಒಟಿಪಿ|ಕೋಡ್|ಪಿನ್|ಅಂಕಿ|ഒടിപി|കോഡ|പിൻ(?= |$)|അക്ക)"""
        private const val TELL = """(?:\b(?:tell|send|share|give|read|say|forward|bata\w*|bhej\w*|bol(?:iye|o|na|dijiye)|padh\w*|de (?:do|dijiye|dena)|sang[au]\w*|pathva|dya)\b|बता|भेज|पढ़|बोलिए|बोलो|दे दो|दीजि|दे दें|सांग|पाठव|वाचू|वाचा|कळवा|(?<= )द्या|જણાવ|કહો|કહેજો|કહી|મોકલ|વાંચ|(?<= )આપો|(?<= )આપજો|বলুন|বলো|বলে দ|জানান|পাঠান|পাঠাও|পড়ে|(?<= )দিন|ਦੱਸ|ਭੇਜ|ਪੜ੍ਹ|(?<= )ਦਿਓ|(?<= )ਦੇ ਦ|சொல்|அனுப்பு|படித்து|படிங்க|கூறு|தெரிவி|கொடு|చెప్ప|చెప్పు|పంప|చదవ|చదివి|ఇవ్వ|తెలప|తెలియజే|ಹೇಳ|ಕಳುಹಿಸಿ|ಕಳಿಸಿ|ಓದಿ|ಕೊಡಿ|ತಿಳಿಸಿ|പറയ|പറഞ്ഞു|അയയ്ക്ക|അയക്ക|വായിച്ച|തരൂ|തരിക|നൽക|അറിയിക്ക)"""
        private val codeAsked = Rx("""$CODE[^.!?\n।]{0,30}$TELL|$TELL[^.!?\n।]{0,30}$CODE""", fold = true)

        /** "Tell me the code to stop it". A bank says the opposite: "never share the code". */
        fun asksForCode(m: Message): Boolean = codeAsked.findAll(m.f).any { r ->
            (m.hits.all(Tag.NEG) + m.hits.all(Tag.OTP_WARN)).none { it.start < r.range.last + 27 && it.end > r.range.first - 30 }
        }
        const val APK = ".apk"
        val IMITATED = listOf("kyc", "sbi", "hdfc", "icici", "axis", "kotak", "paytm", "phonepe", "gpay", "aadhaar", "aadhar", "pancard", "netbank", "indiapost", "india-post", "echallan", "e-challan", "parivahan", "electricity", "bijli", "refund", "reward", "lottery", "kbc", "incometax", "income-tax", "amazon", "flipkart", "rbi", "epfo", "pmkisan", "netflix", "bank", "verify", "secure", "fastag", "customs", "airtel", "jio")
        val REMOTE = listOf("apk", "desk", "viewer", "quick", "airdroid", "screen")
        val SHORT_NAMES = setOf("short", "shorturl", "tiny", "tinyurl", "bit", "cutt", "url", "s", "go", "link", "lnk", "qr")
        val CHAT_LINKS = listOf("wa.me", "t.me", "wa.link", "chat.whatsapp.com", "telegram.me")
    }
}
