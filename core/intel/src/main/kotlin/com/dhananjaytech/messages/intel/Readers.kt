package com.dhananjaytech.messages.intel

/** One of each reader, for the rules and for [Join]. They keep no state between messages. */
internal object Readers {
    val data = IntelData.default
    val senders = SenderReader(data)
    val money = MoneyReader(data)
    val codes = OtpReader()
    val payments = TransactionReader()
    val bills = BillReader()
    val trips = TripReader()
    val events = EventReader()
    val parcels = ParcelReader()
    val offers = OfferReader()
    val scams = ScamReader()
    val chats = ChatReader()

    /** The readers work on folded text, which spells some Indian letters differently. Names go back to the spelling in the message. */
    fun asWritten(m: Message, d: Detail): Detail {
        fun fix(value: String?): String? {
            if (value == null || value.none(::isIndic)) return value
            val at = m.text.indexOf(value)
            if (at < 0) return value
            val r = m.f.original(at, at + value.length)
            return m.input.body.substring(r.first, r.last + 1).trim()
        }
        return when (d) {
            is Detail.Otp, is Detail.Balance -> d
            is Detail.Transaction -> d.copy(counterparty = fix(d.counterparty))
            is Detail.Bill -> d.copy(biller = fix(d.biller))
            is Detail.Trip -> d.copy(name = fix(d.name), from = fix(d.from), to = fix(d.to))
            is Detail.Event -> d.copy(title = fix(d.title), place = fix(d.place))
            is Detail.Parcel -> d.copy(item = fix(d.item), courier = fix(d.courier))
            is Detail.Offer -> d.copy(title = fix(d.title))
        }
    }
}
