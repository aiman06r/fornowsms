package com.dhananjaytech.messages.intel

/**
 * Into the account or out of the account, for one sentence with an amount. Every language says it with a small word or
 * an ending at "account": "खाते में", "ఖాతాకు", "auf Ihrem Konto" are in, "खाते से", "ఖాతా నుండి", "von Ihrem Konto" are out.
 * The verb alone does not say it: "Neha sent ₹500 to your account" is money in, though "sent" is mostly money out.
 */
internal class AccountSide private constructor(
    val into: Boolean, val outOf: Boolean,
    /** The message calls the account "yours". */
    val intoOwn: Boolean, val outOfOwn: Boolean,
    /** "To Ravi's account". */
    val intoOther: Boolean,
    /** "Keep ₹2,000 in the account" and "₹900 is left in the account" move nothing. */
    val resting: Boolean,
    val cash: Boolean,
    /** "Your account" stands there with an ending that no rule knows. */
    val unclear: Boolean,
) {
    val any get() = into || outOf

    companion object {
        fun of(f: Folded, part: String): AccountSide {
            var into = false; var outOf = false; var intoOwn = false; var outOfOwn = false; var intoOther = false; var unclear = false
            for (word in account.findAll(f, part)) {
                val rest = part.substring(word.range.last + 1, minOf(part.length, word.range.last + 40))
                val out = outEnding.containsMatchIn(f, rest)
                val lead = part.substring(maxOf(0, word.range.first - 30), word.range.first)
                val own = ownWord.containsMatchIn(f, lead)
                if (!out && !inEnding.containsMatchIn(f, rest)) { unclear = unclear || own; continue }
                val other = !own && otherOwner.find(f, lead)?.let { !bank.containsMatchIn(f, it.value.substringBefore(' ')) } == true
                if (out) { if (!other) { outOf = true; outOfOwn = outOfOwn || own } } else if (other) intoOther = true else { into = true; intoOwn = intoOwn || own }
            }
            if (places.containsMatchIn(f, part)) {
                if (foreignOut.containsMatchIn(f, part)) { outOf = true; outOfOwn = true }
                if (foreignIn.containsMatchIn(f, part)) { into = true; intoOwn = true }
            }
            val resting = into && (keep.containsMatchIn(f, part) || left.find(f, part)?.let { l -> moved.find(f, part)?.let { it.range.first > l.range.first } ?: true } == true)
            return AccountSide(into, outOf, intoOwn, outOfOwn, intoOther, resting, CASH.containsMatchIn(f, part), unclear)
        }

        /** Sent, paid, gave, went: these verbs do not say the direction, the account does. */
        val neutral = folded("""भेज|पाठव|दिए|दिये|दिले|दिय|भुगतान|अदा|ट्रांसफर|वळते|तिर्नु|चुका|મોકલ|આપ્યા|ચૂકવ|ચુકવ|ટ્રાન્સફર|পাঠা|পাঠি|পঠো|পঠি|দেওয়া|দিয়ে|দিলে|প্রদান|পরিশোধ|পৰিশোধ|গেছে|ট্রান্সফার|ਭੇਜ|ਦਿੱਤ|ਅਦਾ|ਭੁਗਤਾਨ|ਚਲੇ|ਟ੍ਰਾਂਸਫਰ|அனுப்ப|செலுத்த|கொடுத்த|மாற்ற|పంప|చెల్లి|ఇచ్చ|పోయ|బదిలీ|ಕಳುಹ|ಕಳಿಸ|ಪಾವತಿ|ಕೊಟ್ಟ|ನೀಡ|ವರ್ಗಾ|അയച്ച|അടച്ച|നൽകി|കൊടുത്ത|പോയി|കൈമാറ|ପଠା|ଦିଆ|ପେମେଣ୍ଟ|بھیج|ادا|دیے|دفع|تحويل|حوالة|\b(?:sent|paid|pay|payment|transfer|transferred|remit|remitted|gave|given|put|moved|went|bhej|diy|chuka|pathav|pathv|dil|envi|transfer|pag|überw|vers[eé]|virement|betaal|betaling|overgemaakt|kirim|terkirim|transaksi|gönder|przel|wysł|umetuma|towards|made at|was made|used for)""")

        private val filler = """[്்್్्]?[ .:]?(?:(?:no|number|num|नंबर|क्रमांक|क्र|नं|નંબર|નં|எண்|நம்பர்|నంబర్|నంబరు|నెం|নং|নম্বর|নম্বৰ|ಸಂಖ್ಯೆ|ನಂಬರ್|ನಂ|നമ്പർ|നമ്പറി|ਨੰਬਰ|ନମ୍ବର|نمبر)[ .:]*)?(?:nn(?=\d))?[ x*().\d-]{0,16}"""
        private val account = folded("""खाते|खाता|खात्या|खातं|अकाउंट|अकाऊंट|एकाउंट|वॉलेट|ખાતા|ખાતે|વૉલેટ|વોલેટ|એકાઉન્ટ|અકાઉન્ટ|கணக்கி|கணக்கு|அக்கவுண்ட்|வாலட்டி|வாலட்|ఖాతా|అకౌంట్|వాలెట్|অ্যাকাউন্ট|একাউন্ট|একাউণ্ট|হিসাব|জমাখাতা|ওয়ালেট|ಖಾತೆ|ಅಕೌಂಟ್|ವಾಲೆಟ್|അക്കൗണ്ട|വാലറ്റ|ਖਾਤੇ|ਖਾਤਾ|ਅਕਾਊਂਟ|ਵਾਲਿਟ|ଖାତା|ଆକାଉଣ୍ଟ|اکاؤنٹ|کھاتے|\b(?:(?:khate|khaate|khata|account|acct?|a/c|ac|wallet)\b|khatya|khata(?=ma\b|bata\b))|\bx{1,8}\d{3,}|\*{1,4}\d{3,}""")
        private val outEnding = folded("""^$filler(?:में से|से(?!र)(?= |,|$)|तून|मधून|मधुन|वरून|बाट|માંથી|પરથી|થી(?= |,|$)|(?:இ|ி)?ல் ?இருந்து|இ?லிருந்து|ிலிருந்து|(?:లో ?)?(?:నుండి|నుంచి)|లోంచి|থেকে|র থেকে|হতে|(?:ৰ )?পৰা|ಯಿಂದ|ಇಂದ|ರಿಂದ|ನಿಂದ|ದಿಂದ|ಿಂದ|(?:ി?ൽ ?)?നിന്ന|ਵਿੱਚੋਂ|ਵਿਚੋਂ|'?ਚੋਂ|ਤੋਂ|(?:ਵਿੱਚ|ਵਿਚ) ਤੋਂ|ରୁ|سے(?= |,|$)|(?:mein |me |mai )?se\b|tun\b|madhun\b|varun\b|bata\b)""")
        private val inEnding = folded("""^$filler(?:में|मे(?= )|को(?= )|पर(?= )|मध्ये|मा(?= |,|$)|त(?= |,|$)|वर(?= |,|$)|ला(?= |,|$)|માં(?= |,|$)|પર(?= )|ને(?= )|க்கு|ற்கு|(?:இ|ி)?ல்(?= |,|$)|లోకి|లో(?= |,|$)|కు(?= |,|$)|కి(?= |,|$)|এ(?= |,|$)|ে(?= |,|$)|তে(?= |,|$)|ত(?= |,|$)|লৈ|ಗೆ|ಕ್ಕೆ|ಯಲ್ಲಿ|ದಲ್ಲಿ|ಲ್ಲಿ|(?:ി)?ലേക്ക|ി?ൽ(?= |,|$)|ਵਿੱਚ(?= |,|$)|ਵਿਚ(?= |,|$)|'?ਚ(?= |,|$)|ਨੂੰ|ରେ|କୁ|میں|کو(?= )|پر(?= )|mein\b|main\b|mai\b|me\b|m\b(?= )|ko\b|madhe\b|madhye\b|var\b|ma\b|t\b)""")
        internal val ownWord = folded("""आपके|आपकी|आपका|तुमच्या|तुमचे|आपल्या|तुझ्या|तपाईंको|तपाईको|તમારા|તમારાં|તમારું|આપના|তোমার|আপনার|আপোনাৰ|ਤੁਹਾਡੇ|ਤੁਹਾਡਾ|உங்கள்|உங்களது|(?:^|[ ,:])(?:மீ|మీ|మీయొక్క) |ನಿಮ್ಮ|നിങ്ങളുടെ|താങ്കളുടെ|ଆପଣଙ୍କ|آپ کے|آپ کا|\b(?:aapke|apke|aapka|apka|tumchya|tumcha|tumhare|aaplya|your|ur)\b""")
        /** "रवि के ", "રવિના ", "রবির ", "രവിയുടെ ": the word that owns the account, just before it. */
        private val otherOwner = folded("""[^ ]+ (?:के|च्या|ਦੇ|کے|ke|chya) (?:[^ ]+ )?$|[^ ]{2,}(?:च्या|को|ના|নার|ার|ের|ির|ুর|ৰ|யின்|னின்|ின்|ಯ|ನ|ರ|യുടെ|ന്റെ|ଙ୍କ|ର|chya|'s) (?:[^ ]{2,12} )?$""")
        private val bank = folded("""बैंक|बँक|બેંક|બૅંક|வங்கி|బ్యాంక్|ব্যাংক|ব্যাঙ্ক|ಬ್ಯಾಂಕ|ബാങ്ക|ਬੈਂਕ|ବ୍ୟାଙ୍କ|بینک|बचत|चालू|બચત|சேமிப்பு|పొదుపు|সঞ্চয়|ಉಳಿತಾಯ|ಸೇವಿಂಗ್|സേവിംഗ്സ്|ਬਚਤ|bank|sbi|hdfc|icici|axis|kotak|pnb|savings|एसबीआई|₹|\d""")
        private const val EN = """(?:(?!loan|card|credit|emi)[a-z0-9]+ ){0,3}(?:account|a/c|acct?|wallet|savings)\b"""
        /** Each wording of [foreignIn] and [foreignOut] has one of these, so most sentences need no search for them. */
        private val places = folded("acc|a/c|wallet|savings|cuenta|monedero|conta|compte|livret|kont|conto|rekening|rachun|akaun|hesab|tài khoản|حساب|сч")
        private val foreignIn = folded("""\b(?:into|to|in|onto|on|reached|hit) (?:your|ur) $EN|\b(?:a|en|hacia) (?:tu|su) (?:cuenta|monedero)|\b(?:na|à|em|para a) (?:sua|tua) conta|\b(?:sur|à|vers|dans) votre (?:compte|livret)|\b(?:auf|an) (?:ihr|ihrem|ihren|dein|deinem) [a-zäöü]*konto|\b(?:sul|nel|al) (?:tuo|suo) conto|\b(?:op|naar) (?:uw|je|jouw) [a-z]*rekening|\bna (?:twoje|twój|twoim|pana|pani|państwa) (?:kont|rachun)|\b(?:ke|di) (?:rekening|akaun)|\bhesab(?:ınıza|ına|ınızda)\b|vào tài khoản|\bkwenye akaunti yako|(?:إلى|في) حساب|لحسابك|на (?:ваш |твой )?сч[её]т""")
        private val foreignOut = folded("""\b(?:from|out of|left) (?:your|ur) $EN|\b(?:de|desde) (?:tu|su) cuenta|\bda (?:sua|tua) conta|\b(?:de|depuis|quitt[a-zé]+) votre (?:compte|livret)|\b(?:von|vom|aus) (?:ihrem|deinem) [a-zäöü]*konto|\bdal (?:tuo|suo) conto|\bvan (?:uw|je|jouw) [a-z]*rekening|\bz (?:twojego |pana |pani |państwa )?(?:konta|rachunku)|\bdari (?:rekening|akaun)|\bhesab(?:ınızdan|ından)\b|từ tài khoản|\bkutoka (?:kwenye )?akaunti yako|من حساب|с (?:вашего |твоего )?сч[её]та""")
        /** A wish or a rule: keep the money there. */
        private val keep = folded("""रखें|रखे |रखिए|रखना|रखनी|ठेवा|ठेवणे|રાખો|રાખવ|வைத்திரு|வைக்கவும்|ఉంచ|রাখুন|রাখতে|ৰাখক|ಇರಿಸ|ಇಟ್ಟು|ಇಡಿ|സൂക്ഷിക്ക|ഉണ്ടായിരിക്ക|നിലനിർത്ത|ਰੱਖ|ରଖ|رکھیں|\b(?:rakhe|rakhein|rakhiye|rakho|theva|keep|maintain|make sure|ensure|mantén|mantenga|gardez|halten sie|mantenha|pastikan)\b""")
        /** What is left in the account is a balance. */
        private val left = folded("""शेष|बाकी|बकाया|बैलेंस|बॅलन्स|शिल्लक|अब |आता |બાકી|બેલેન્સ|હવે |સિલક|இருப்பு|மீதி|பேலன்ஸ்|இப்போது|మిగిలి|బ్యాలెన్స్|ఇప్పుడు|నిల్వ|ব্যালেন্স|বাকি|এখন |এতিয়া |স্থিতি|ಬ್ಯಾಲೆನ್ಸ್|ಉಳಿದ|ಈಗ |ബാലൻസ്|ബാക്കി|ഇപ്പോൾ|ਬਾਕੀ|ਬੈਲੰਸ|ਹੁਣ |ବାଲାନ୍ସ|ବାକି|بیلنس|باقی|\b(?:bal|balance|ab|shesh|baki|baaki|saldo|solde|kontostand|bakiye)\b""")
        private val moved = folded(neutral.pattern + """|जमा|आए|आये|आई |आया|मिल|आले|आली|मिळ|गए|गये|गेले|क्रेडिट|डेबिट|कट|काट|कापल|काढ|निकाल|डाल|जोड़|टाक|જમા|આવ્ય|મળ્ય|ગયા|ગઈ|કપા|ઉપાડ|வந்த|வரவு|போன|சேர்|கழிக்|எடுக்|పడ్డ|పడింది|వచ్చ|చేరా|చేరి|జమ|వెళ్ల|కట్|జমা|জমা|এসে|ঢুকে|কেটে|কাটা|গেল|গিয়ে|আহি|ಜಮೆ|ಜಮಾ|ಬಂದಿ|ಬಂತು|ಸೇರಿ|ಹೋಯಿ|ಹೋಗಿ|ಕಡಿತ|വന്നു|എത്തി|ലഭിച്ച|കുറ|പിൻവലി|ਜਮ੍ਹਾ|ਜਮਾ|ਆਏ|ਮਿਲ|ਗਏ|ਕੱਟ|ਕਢ|ଜମା|ଆସି|କଟି|ଗଲା|جمع|آئے|ملے|گئے|کٹ|\b(?:credited|received|debited|deposited|arrived|came|jama|aaye|aaya|aale|aala|gaye|kat|mile)""")
        /** "Cash" with "in the account" is a deposit, whatever the verb is. */
        private val CASH = folded("नकद|नगद|रोख|રોકડ|ரொக்க|నగదు|নগদ|ನಗದು|പണമായി|ਨਕਦ|ਨਗਦ|ନଗଦ|نقد|nakad|rokh")

        private fun folded(pattern: String) = Rx(pattern, fold = true)

        fun isBank(word: String) = bank.containsMatchIn(word) || ownWord.containsMatchIn(word)

        /** The sentence around [start] to [end]. */
        fun sentence(m: Message, start: Int, end: Int): IntRange {
            var a = start
            while (a > 0 && start - a < REACH && !isEnd(m.low, a - 1)) a--
            var b = end
            while (b < m.low.length && b - end < REACH && !isEnd(m.low, b)) b++
            return a until b
        }

        private fun isEnd(s: String, i: Int): Boolean = when (s[i]) {
            '\n', '!', '?', '\u0964', '\u06D4', ';' -> true
            '.' -> (i + 1 >= s.length || s[i + 1] == ' ' || s[i + 1] == '\n') && ABBREVIATIONS.none { a -> i >= a.length && s.startsWith(a, i - a.length) && (i == a.length || !s[i - a.length - 1].isLetter()) }
            else -> false
        }

        /** A sentence of a text message is shorter than this; a wall of text must not cost time. */
        private const val REACH = 300
        private val ABBREVIATIONS = listOf("rs", "no", "dr", "mr", "mrs", "ms", "st", "a/c", "ac", "acct", "ref", "re", "cr", "avl", "bal", "txn", "नं", "क्र", "நெ", "నెం", "নং", "ನಂ")
    }
}
