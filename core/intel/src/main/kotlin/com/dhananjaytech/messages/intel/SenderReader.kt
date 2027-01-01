package com.dhananjaytech.messages.intel

/** What the sender text alone says. The message body is never used here. */
internal class Sender(val info: SenderInfo, val brand: Brand?, val header: String?, val isShortCode: Boolean) {
    /** Registered company sender in India: "VM-HDFCBK-T". */
    val isRegistered: Boolean get() = info.suffix != SenderSuffix.NONE
    fun sectorIs(vararg names: String) = brand != null && brand.sector in names
    val teller get() = if (sectorIs("bank", "card", "wallet")) Detail.Transaction.Teller.BANK else Detail.Transaction.Teller.OTHER
}

internal class SenderReader(private val data: IntelData) {
    // Two operator and circle characters, the header, and since May 2025 an ending: VM-HDFCBK-T.
    private val indian = Rx("""^([A-Z][A-Z0-9])\s?-\s?([A-Z0-9 ]{3,14})(?:\s?-\s?([PSTG]))?$""")
    private val noPrefix = Rx("""^([A-Z0-9]{3,11})-([PSTG])$""")

    fun read(raw: String, region: String): Sender {
        val trimmed = raw.trim().take(200)
        phone(trimmed, region)?.let { return it }
        val upper = Folded.of(trimmed).text.uppercase()
        val match = indian.find(upper)
        val short = if (match == null) noPrefix.find(upper) else null
        val bare = if (match == null && short == null) noDashes(trimmed, upper, region) else null
        val header = (match?.groupValues?.get(2) ?: short?.groupValues?.get(1) ?: bare?.first ?: upper).replace(" ", "")
        val ending = match?.groupValues?.get(3) ?: short?.groupValues?.get(2) ?: bare?.second
        val suffix = when (ending) {
            "P" -> SenderSuffix.PROMOTIONAL
            "S" -> SenderSuffix.SERVICE
            "T" -> SenderSuffix.TRANSACTIONAL
            "G" -> SenderSuffix.GOVERNMENT
            else -> SenderSuffix.NONE
        }
        val brand = data.brandOf(header)
        val key = brand?.key ?: ("hdr:" + header.ifEmpty { "UNKNOWN" })
        return Sender(SenderInfo(raw, key, brand?.name, suffix, isPhoneNumber = false, sector = brand?.sector, name = brand?.name ?: tidy(trimmed, header)), brand, header, isShortCode = false)
    }

    /**
     * Phones and copies of messages can lose the dashes: VMHDFCBK, JXHDFCBKS. The header and the ending of such a sender, or null when it is a name of its own.
     * Without this one company is many chats, and as a stranger with a link it looks like spam.
     */
    private fun noDashes(raw: String, upper: String, region: String): Pair<String, String?>? {
        if (upper.length !in 6..14 || upper.any { it !in 'A'..'Z' && it !in '0'..'9' } || data.brandOf(upper) != null) return null
        val rest = upper.drop(2)
        val ending = rest.takeLast(1).takeIf { it in "PSTG" }
        if (data.brandOf(rest) != null) return rest to null
        val inside = ending?.let { rest.dropLast(1) }
        if (upper.take(2) !in OPERATORS || raw.any { it.isLowerCase() } || data.isName(upper)) return null
        if (inside != null && data.brandOf(inside) != null) return inside to ending
        // A header that nobody knows has six places.
        if (region != "IN") return null
        return if (inside?.length == 6) inside to ending else if (rest.length == 6) rest to null else null
    }

    /** "SCHOOL" is "School". Short names and names without a vowel are initials: "NHS", "EDF". A name in small letters ("easyJet") stays as it is. */
    private fun tidy(raw: String, header: String): String? = when {
        header.isEmpty() -> null
        '-' !in raw && raw.any { it.isLowerCase() } -> raw
        header.length <= 4 || header.none { it in "AEIOUY" } || header.any { !it.isLetter() } -> header
        else -> header.first() + header.drop(1).lowercase()
    }

    private fun phone(raw: String, region: String): Sender? {
        if (raw.isEmpty()) return null
        val digits = StringBuilder()
        for ((i, c) in raw.withIndex()) when {
            c.isDigit() -> digits.append(c.digitToIntOrNull() ?: return null)
            c == '+' && i == 0 -> Unit
            c == ' ' || c == '-' || c == '(' || c == ')' || c == '.' || c == '\u00A0' || c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069' -> Unit
            else -> return null
        }
        if (digits.isEmpty()) return null
        val plus = raw.startsWith("+")
        val plan = data.phonePlans[region]
        val written = digits.toString()
        val national = if (plan != null && written.removePrefix(plan.trunk).length in plan.digits) written.removePrefix(plan.trunk) else written
        val isNational = plan != null && national.length in plan.digits && national.length >= 8
        if (!plus && digits.length < 9 && !isNational) {
            return Sender(SenderInfo(raw, "num:$digits", null, SenderSuffix.NONE, isPhoneNumber = false), null, null, isShortCode = true)
        }
        val full = when {
            plus || written.startsWith("00") -> written.trimStart('0')
            isNational -> plan!!.code + national
            hasCountry(written) -> written
            // The country is not known, so the number stays as it is. A plus would make it a number of another country.
            else -> return Sender(SenderInfo(raw, "tel:$written", null, SenderSuffix.NONE, isPhoneNumber = true), null, null, isShortCode = false)
        }
        return Sender(SenderInfo(raw, "tel:+$full", null, SenderSuffix.NONE, isPhoneNumber = true), null, null, isShortCode = false)
    }

    /** "919876500001": some phones drop the plus. Ten digits or fewer are too short to tell a country from an area. */
    private fun hasCountry(digits: String) = digits.length > 10 && data.phonePlans.values.any { digits.startsWith(it.code) && digits.length - it.code.length in it.digits }

    companion object {
        /** The operator and circle letters that stand before a header in India. */
        val OPERATORS = "AD AG AM AT AX BG BH BP BR BT BV BW BX BZ CP DM HP ID IM IX JA JD JE JG JK JM JX JZ LM MD QP TA TD TM TX TY VA VD VE VG VK VM VN VZ".split(' ').toSet()
    }
}
