package com.dhananjaytech.messages.intel

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/** What really comes, and what is only an offer, a receipt or called off. All messages are invented. */
class PlanProofTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2026, 12, 25, 9, 41).atZone(zone).toInstant().toEpochMilli()
    private val intel = RuleIntel()
    private fun read(sender: String, body: String) = intel.analyze(SmsInput(sender, body, now))
    private fun Long?.day() = this?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime().toString() }

    @Test fun a_bill_that_somebody_wants_paid_stays_a_bill_beside_an_offer() = bills(
        "2027-01-05" to "Your electricity bill for Dec is Rs 1,220. Pay by 5 Jan and get Rs 20 cashback on the app.",
        "2026-12-30" to "Pay your Tata Power bill of Rs 990 by 30 Dec with code POWER50 and get Rs 50 off.",
        "2027-01-08" to "Vi postpaid bill Rs 589 dated 24-12-26 due 08-01-27. Pay via Vi app & get 10% cashback.",
        "2027-01-10" to "Fee reminder: 2nd term fee Rs 18,500 for Class 4 is payable by 10 Jan. Late fee applies.",
        "2027-01-05" to "Rent of Rs 14,000 is due on 5th Jan. Pay with credit card on our app and get Rs 300 cashback.",
        "2027-01-09" to "Your Airtel Black bill of Rs 1,884 has been generated. Due date 09 Jan. Upgrade to 200 Mbps for Rs 100 more.",
        "2026-12-30" to "Hi, your society dues of Rs 2100 are open since 01-12-2026. Kindly clear them before 30-12-2026.",
    )

    @Test fun nobody_asks_for_the_money_of_an_offer_or_a_receipt() = bills(
        null to "Get a personal loan of Rs 5,00,000 at 10.5%. EMI starting Rs 10,747. Apply by 31 Dec.",
        null to "Convert your purchase of Rs 23,400 into 6 EMIs of Rs 4,120. Offer ends 28 Dec.",
        null to "Pay your credit card bill using our app and get Rs 200 cashback. Valid till 5 Jan.",
        null to "Admissions open for 2027. Registration fee Rs 500. Last date 31 Jan.",
        null to "Year end deal on fridges. EMI Rs 1,099. Last day 31 Dec.",
        null to "BESCOM: Payment of Rs.2310 for RR No E4HN2210 is accepted. It will show in the bill due on 02-02-2027.",
        null to "Thank you for paying your EMI of Rs 7,450. Next EMI is due on 05-02-2027.",
    )

    private fun bills(vararg rows: Pair<String?, String>) = assertEquals("", rows.mapNotNull { (want, body) ->
        val bill = read("VM-NVPAYS-S", body).detail as? Detail.Bill
        val got = if (bill == null || bill.paid) null else bill.dueAt.day()?.take(10) ?: "no day"
        if (got == want) null else "$got, not $want | $body"
    }.joinToString("\n"))

    @Test fun a_visit_is_off_only_when_the_message_says_so() = visits(
        "off" to "Your appointment on 28-12-2026 with Dr Kavera is cancelled at your request. Book again on the app.",
        "off" to "Your appointment with Dr Kavera on 28 Dec at 5 PM has been cancelled.",
        "2026-12-28T17:00" to "Your appointment with Dr Kavera is confirmed for 28 Dec at 5 PM. Come 10 min early or your slot will be cancelled.",
        "2026-12-28T17:00" to "Your appointment with Dr Kavera is confirmed for 28 Dec at 5 PM. If it is cancelled by you, the fee is lost.",
        "2026-12-28T17:00" to "Your appointment with Dr Kavera is confirmed for 28 Dec at 5 PM. This booking cannot be cancelled.",
        "2026-12-28T17:00" to "Your appointment with Dr Kavera is confirmed for 28 Dec at 5 PM. It can only be cancelled by phone.",
        "2026-12-28T17:00" to "Your appointment with Dr Kavera is confirmed for 28 Dec at 5 PM. Visits must be cancelled at least 4 hours before.",
        "2026-12-28T17:00" to "Your appointment with Dr Kavera is confirmed for 28 Dec at 5 PM. Appointments cancelled on the same day are charged.",
        "2026-12-28T17:00" to "You have not confirmed your appointment with Dr Kavera on 28 Dec at 5 PM yet. Reply Y to confirm.",
        "off" to "We are sorry, your appointment with Dr Kavera on 28 Dec at 5 PM had to be cancelled.",
    )

    @Test fun a_moved_visit_is_on_the_new_day() = visits(
        "2026-12-29T17:00" to "Your appointment with Dr Kavera on 27 Dec has been moved to 29 Dec at 5 PM.",
        "2026-12-29T16:30" to "Your appointment with Dr Kavera is rescheduled from 27 Dec to 29 Dec, 4:30 PM.",
        "2026-12-28T08:00" to "Your appointment with Dr Kavera on 27 Dec stands cancelled. New slot: 28 Dec 8 AM.",
        "2026-12-27T18:00" to "Your appointment with Dr Kavera on 27 Dec at 4 PM is shifted to 6 PM.",
    )

    @Test fun a_moved_visit_names_its_old_day() {
        val visit = read("VM-NVCLIN-S", "Your appointment with Dr Kavera is rescheduled from 27 Dec to 29 Dec, 4:30 PM.").detail as Detail.Event
        assertEquals("2026-12-27T09:00", visit.movedFrom.day())
    }

    private data class Visit(
        val at: String? = "2026-12-28T17:00", val cancelled: Boolean = false,
        val from: String? = null, val reference: String? = null, val fromDayOnly: Boolean = from == null,
    )

    private fun changes(vararg rows: Pair<Visit, String>) = assertEquals("", rows.mapNotNull { (want, body) ->
        val event = read("VM-NVCLIN-S", body).detail as? Detail.Event
        val got = event?.let { Visit(it.at.day(), it.cancelled, it.movedFrom.day(), it.reference, it.movedFromDayOnly) }
        if (got == want) null else "$got, not $want | $body"
    }.joinToString("\n"))

    private val confirmed = "Your appointment with Dr Kavera is confirmed for 28 Dec at 5 PM"
    private val visit = "Your appointment with Dr Kavera on 28 Dec at 5 PM"

    @Test fun a_policy_or_another_cancellation_leaves_the_visit_alone() = changes(*listOf(
        "Your booking has to be cancelled at least 24 hours in advance.",
        "Any appointment cancelled on the same day is chargeable.",
        "Your appointment will be automatically cancelled on late arrival.",
        "Your waitlist request has been cancelled.",
        "Your order has been cancelled.",
        "Your payment for the appointment was cancelled.",
        "Your appointment reminder is cancelled.",
        "Your SMS service has been cancelled.",
        "Your earlier bill was cancelled.",
        "Your appointment request has been cancelled.",
        "Your request to cancel the appointment has been cancelled.",
        "Your appointment is not cancelled.",
        "Your appointment hasn't been cancelled.",
        "Your appointment is not confirmed yet.",
        "Your appointment could not be confirmed.",
        "No appointment has been cancelled.",
        "Want to get it cancelled?",
        "Has your appointment been cancelled?",
        "Your appointment is cancelled?",
        "Get your appointment cancelled by calling us.",
        "Call to have your appointment cancelled.",
        "For late arrivals your appointment is cancelled.",
        "Your slot is cancelled on late arrival.",
        "We cancelled your appointment notification.",
        "Your earlier appointment has been cancelled.",
        "Your booking will be called off unless you reply.",
        "If your appointment with Dr. Kavera is cancelled, call us.",
        "Aapki appointment cancel kar di jayegi.",
        "Your appointment is cancelled if payment fails.",
        "Unless you arrive on time, your appointment is cancelled.",
        "In case your booking is cancelled, call us.",
        "A slot cancelled by the patient is non-refundable.",
        "Your slot may get cancelled due to a delay.",
        "Your appointment must be cancelled by phone.",
        "Agar aapki appointment cancel ho gayi hai to phone karein.",
        "Aapki appointment cancel nahi hui hai.",
        "Aapki appointment cancel ho jayegi.",
        "देर से आने पर अपॉइंटमेंट रद्द हो जाएगी।",
        "आपकी अपॉइंटमेंट रद्द नहीं हुई है।",
        "अगर अपॉइंटमेंट रद्द हो गई है तो कॉल करें।",
        "आपका ऑर्डर रद्द हो गया है।",
        "उशीर झाल्यास अपॉइंटमेंट रद्द होईल.",
        "अपॉइंटमेंट रद्द केली नाही.",
        "अपॉइंटमेंट रद्द करण्यासाठी फोन करा.",
        "રદ કરવા માટે ફોન કરો.",
        "તમારી એપોઇન્ટમેન્ટ રદ થઈ નથી.",
        "તમારી એપોઇન્ટમેન્ટ રદ થશે.",
        "உங்கள் சந்திப்பு ரத்து செய்யப்படவில்லை.",
        "మీ అపాయింట్‌మెంట్ రద్దు కాలేదు.",
        "আপনার অ্যাপয়েন্টমেন্ট বাতিল হয়নি।",
        "ನಿಮ್ಮ ಅಪಾಯಿಂಟ್ಮೆಂಟ್ ರದ್ದಾಗಿಲ್ಲ.",
        "നിങ്ങളുടെ അപ്പോയിന്റ്മെന്റ് റദ്ദാക്കിയിട്ടില്ല.",
        "ਤੁਹਾਡੀ ਮੁਲਾਕਾਤ ਰੱਦ ਨਹੀਂ ਹੋਈ।",
    ).flatMap { listOf(Visit() to "$confirmed. $it", Visit() to "$visit. $it") }.toTypedArray())

    @Test fun an_offer_or_a_question_does_not_move_a_visit() = changes(
        Visit() to "$confirmed, your earlier booking is cancelled.",
        Visit() to "$visit is booked for you, the old slot is cancelled.",
        Visit() to "$visit cannot be rescheduled to 29 Dec at 6 PM.",
        Visit() to "$confirmed. It can be rescheduled to 29 Dec at 6 PM if needed.",
        Visit() to "$visit has not been moved to 29 Dec at 6 PM.",
        Visit() to "$visit won't be shifted to 29 Dec at 6 PM.",
        Visit() to "$visit may be changed to 29 Dec at 6 PM.",
        Visit() to "$visit is moved to 29 Dec at 6 PM only if you agree.",
        Visit() to "$visit can be postponed till 29 Dec at 6 PM.",
        Visit() to "$confirmed. Would you like a new slot on 29 Dec at 6 PM?",
        Visit() to "$confirmed. Choose a new time: 6 PM.",
        Visit() to "$confirmed. Book a new slot on 29 Dec at 6 PM.",
        Visit() to "$confirmed. It may also be shifted to 29 Dec at 6 PM.",
        Visit() to "$visit is eligible to be moved to 29 Dec at 6 PM.",
        Visit() to "$confirmed. Is it rescheduled for 29 Dec at 6 PM?",
        Visit() to "$confirmed. Your payment date is moved to 29 Dec at 6 PM.",
    )

    private val off = Visit(cancelled = true)

    @Test fun completed_cancellations_name_the_visit() = changes(
        off to "$visit cancelled.",
        off to "$visit canceled.",
        off to "$visit stands cancelled.",
        off to "$visit has been called off.",
        off to "$visit was cancelled by the clinic.",
        off to "$visit is cancelled due to an emergency.",
        off to "Your confirmed appointment on 28 Dec at 5 PM has been cancelled.",
        off to "Your appointment with Dr. Kavera on 28 Dec at 5 PM has been cancelled.",
        off to "We have cancelled your appointment with Dr Kavera on 28 Dec at 5 PM.",
        off to "Aapki Dr Kavera ke saath 28 Dec 5 PM ki appointment cancel ho gayi hai.",
        off to "Aapka 28 Dec 5 PM ka appointment cancel kar diya gaya hai.",
        off to "Dr Kavera के साथ 28 Dec 5 PM की अपॉइंटमेंट रद्द हो गई है।",
        off to "Dr Kavera के साथ 28 Dec 5 PM की अपॉइंटमेंट रद्द कर दी गई है।",
        off to "Dr Kavera यांची 28 Dec रोजी 5 PM ची अपॉइंटमेंट रद्द करण्यात आली आहे.",
        off to "Dr Kavera यांची 28 Dec 5 PM ची अपॉइंटमेंट रद्द झाली आहे.",
        off to "Dr Kavera સાથે 28 Dec 5 PM ની એપોઇન્ટમેન્ટ રદ કરવામાં આવી છે.",
        off to "Dr Kavera સાથે 28 Dec 5 PM ની એપોઇન્ટમેન્ટ રદ થઈ ગઈ છે.",
        off to "Dr Kavera এর সাথে 28 Dec 5 PM এর অ্যাপয়েন্টমেন্ট বাতিল হয়েছে।",
        off to "Dr Kavera ਨਾਲ 28 Dec 5 PM ਦੀ ਮੁਲਾਕਾਤ ਰੱਦ ਹੋ ਗਈ ਹੈ।",
        off to "Dr Kavera உடன் 28 Dec 5 PM சந்திப்பு ரத்து செய்யப்பட்டது.",
        off to "Dr Kavera తో 28 Dec 5 PM అపాయింట్మెంట్ రద్దు చేయబడింది.",
        off to "Dr Kavera ಅವರ 28 Dec 5 PM ಅಪಾಯಿಂಟ್ಮೆಂಟ್ ರದ್ದಾಗಿದೆ.",
        off to "Dr Kavera യുടെ 28 Dec 5 PM അപ്പോയിന്റ്മെന്റ് റദ്ദാക്കി.",
        off to "Your appointment at Nova Clinic on 28 Dec at 5 PM is cancelled.",
        off to "Your booking for Copper Bowl on 28 Dec at 5 PM has been cancelled by the restaurant.",
        off to "Your table at Copper Bowl for 28 Dec 5 PM is cancelled.",
        off.copy(at = null, reference = "NV1111") to "Your appointment ID NV1111 has been cancelled.",
        off.copy(reference = "NV1111") to "Your appointment ID NV1111 on 28 Dec at 5 PM has been cancelled.",
    )

    @Test fun a_cancellation_is_understood_in_the_words_of_a_clinic() = assertEquals("", listOf(
        "Dear Ravi, appointment with Dr Dev Rao on 28 Dec at 5 PM has been cancelled.",
        "Dear Patient, appointment with Dr Dev Rao on 28 Dec at 5 PM is cancelled.",
        "Dear Ravi, we regret to inform you that your appointment with Dr Dev Rao on 28 Dec at 5 PM has been cancelled.",
        "Your upcoming appointment with Dr Dev Rao on 28 Dec at 5 PM has been cancelled.",
        "Your dental appointment on 28 Dec at 5 PM has been cancelled.",
        "Your video consultation with Dr Dev Rao on 28 Dec at 5 PM has been cancelled.",
        "Your online consultation with Dr Dev Rao on 28 Dec at 5 PM has been cancelled.",
        "Your health check-up on 28 Dec at 5 PM has been cancelled.",
        "Your doctor appointment booked for 28 Dec at 5 PM has been cancelled.",
        "$visit is cancelled as the doctor is not available.",
        "$visit is cancelled since the doctor is on leave.",
        "As the doctor is not available, your appointment on 28 Dec at 5 PM is cancelled.",
        "$visit has been cancelled successfully.",
        "$visit has been cancelled as requested by you.",
        "$visit has been cancelled, refund in 3 days.",
        "$visit has been cancelled and refund of Rs 500 will be credited.",
        "Your appointment (ID AP12345) on 28 Dec at 5 PM has been cancelled.",
        "Your appointment (Ref. AP12345) with Dr Dev Rao on 28 Dec at 5 PM is cancelled.",
        "Your appointment has been cancelled for 28 Dec at 5 PM.",
        "You have cancelled your appointment with Dr Dev Rao on 28 Dec at 5 PM.",
        "Dr Dev Rao has cancelled your appointment on 28 Dec at 5 PM.",
        "Your reservation at Olive Bar for 4 people on 28 Dec at 5 PM has been cancelled.",
        "Your table reservation for 4 at Olive Bar on 28 Dec at 5 PM is cancelled.",
        "Your show Kaveri Nights on 28 Dec at 5 PM has been cancelled.",
        "At your request, your appointment with Dr Kavera on 28 Dec at 5 PM has been cancelled.",
        "As per your request your appointment with Dr Kavera on 28 Dec at 5 PM has been cancelled.",
    ).filter { (read("VM-NVCLIN-S", it).detail as? Detail.Event)?.cancelled != true }.joinToString("\n"))

    @Test fun another_thing_that_is_cancelled_leaves_the_visit_alone() = changes(
        Visit() to "$confirmed, but your cab booking has been cancelled.",
        Visit() to "$confirmed, but your booking for the parking has been cancelled.",
        Visit() to "$confirmed but your cab booking has been cancelled.",
        Visit() to "$visit. Your cab booking has been cancelled.",
        Visit() to "$confirmed and the cab to the clinic is cancelled.",
        Visit() to "$confirmed. For your appointment the cab has been cancelled.",
        Visit() to "$confirmed. We have cancelled your order and the refund is on its way.",
        Visit() to "$confirmed. You have cancelled your earlier appointment.",
        Visit() to "$confirmed. If you have cancelled your appointment, call us.",
        Visit() to "$confirmed. Appointment cancelled within 4 hours will be charged.",
        Visit() to "$confirmed. Your booking is cancelled only when you call us.",
    )

    @Test fun a_refused_request_is_no_visit() = assertEquals("", listOf(
        "Your table request at Copper Bowl for 28 Dec could not be confirmed. Please try another restaurant.",
        "Your appointment request for 28 Dec at 5 PM was not accepted.",
    ).filter { (read("VM-NVCLIN-S", it).detail as? Detail.Event)?.let { e -> e.at != null && !e.cancelled } == true }.joinToString("\n"))

    @Test fun a_move_names_the_old_time_only_when_clear() = changes(
        Visit("2026-12-29T18:00", from = "2026-12-28T16:00") to "Your appointment on 28 Dec at 4 PM is moved to 29 Dec at 6 PM.",
        Visit("2026-12-29T18:00", from = "2026-12-28T16:00") to "Your appointment is rescheduled from 28 Dec 4 PM to 29 Dec 6 PM.",
        Visit("2026-12-29T18:00", from = "2026-12-28T16:00") to "Your appointment is moved to 6 PM on 29 Dec from 4 PM on 28 Dec.",
        Visit("2026-12-29T18:00", from = "2026-12-28T09:00", fromDayOnly = true) to "Your appointment on 28 Dec is moved to 29 Dec at 6 PM.",
        Visit("2026-12-29T18:00", from = "2026-12-28T09:00") to "Your appointment on 28 Dec 9 AM is moved to 29 Dec at 6 PM.",
        Visit("2026-12-28T18:00", from = "2026-12-28T16:00") to "Your appointment is shifted from 4 PM to 6 PM on 28 Dec.",
        Visit("2026-12-28T18:00", from = "2026-12-28T16:00") to "Your appointment of 28 Dec 4 PM is now at 6 PM.",
        Visit("2026-12-28T18:00") to "Your appointment on 28 Dec is now at 6 PM.",
        Visit("2026-12-29T18:00") to "Your appointment at 4 PM is moved to 29 Dec at 6 PM.",
        Visit("2026-12-29T18:00") to "Call by 28 Dec. Your appointment is moved to 29 Dec at 6 PM.",
        Visit("2026-12-29T18:00", from = "2026-12-28T16:00") to "Your appointment on 28 Dec at 4 PM stands cancelled. New slot: 29 Dec at 6 PM.",
        Visit("2026-12-29T18:00", from = "2026-12-28T16:00") to "Your appointment is moved to 29 Dec at 6 PM from 28 Dec at 4 PM.",
        Visit("2026-12-29T09:00", from = "2026-12-28T16:00") to "Your appointment is moved to 29 Dec from 28 Dec at 4 PM.",
        Visit("2026-12-28T16:00") to "Your appointment has been moved to 28 Dec from 4 PM to 6 PM.",
        Visit("2026-12-29T18:00") to "Your appointment is moved to 6 PM on 29 Dec, from 4 PM to 5 PM the clinic is closed.",
        Visit("2026-12-29T18:00") to "Your appointment is moved to 29 Dec at 6 PM. Call by 4 PM.",
        Visit("2026-12-28T18:00") to "Call by 4 PM. Your appointment is moved to 6 PM on 28 Dec.",
    )

    @Test fun a_receipt_for_an_earlier_time_leaves_the_bill_open() = assertEquals("", listOf(
        "Maintenance bill of Rs 1220 is due on 5 Jan. Previous payment received.",
        "Maintenance bill of Rs 1220 is due on 5 Jan. Last month's payment received with thanks.",
        "Payment of Rs 900 received on 2 Dec. New maintenance bill of Rs 1220 is due on 5 Jan.",
        "Maintenance bill of Rs 1220 is due on 5 Jan. Your previous payment of Rs 900 was received on 2 Dec.",
    ).mapNotNull { body ->
        val bill = read("9000001234", body).detail as? Detail.Bill
        val got = bill?.let { "${it.paid} ${it.amount?.minor} ${it.dueAt.day()}" }
        if (got == "false 122000 2027-01-05T09:00") null else "$got | $body"
    }.joinToString("\n"))

    @Test fun money_that_did_not_arrive_pays_nothing() {
        for (body in listOf(
            "Payment of Rs 12,000 towards your HDFC Bank Credit Card XX4321 could not be credited. Please pay again.",
            "Your payment of Rs 12,000 towards your HDFC Bank Credit Card XX4321 has not been received.",
            "Payment of Rs 12,000 has not yet been received towards your HDFC Bank Credit Card XX4321.",
            "Payment of Rs 12,000 hasn't been received yet towards your HDFC Bank Credit Card XX4321.",
            "Payment of Rs 12,000 is yet to be received towards your HDFC Bank Credit Card XX4321.",
        )) assertEquals(null, (read("VM-HDFCBK-S", body).detail as? Detail.Bill)?.takeIf { it.paid }, body)
        val receipt = "Payment of Rs 12,000 received towards your HDFC Bank Credit Card XX4321. If it is not credited in 2 days, call us."
        assertEquals(true, read("VM-HDFCBK-S", receipt).detail.let { (it as? Detail.Bill)?.paid ?: ((it as? Detail.Transaction)?.status == Detail.Transaction.Status.DONE) }, receipt)
    }

    @Test fun a_receipt_for_this_bill_still_closes_it() = assertEquals("", listOf(
        "Maintenance bill of Rs 1220 due on 5 Jan: payment of Rs 1220 received. Thank you.",
        "Payment received for your maintenance bill of Rs 1220. Thank you.",
    ).filter { (read("9000001234", it).detail as? Detail.Bill)?.paid == false }.joinToString("\n"))

    @Test fun a_lakh_has_a_short_form() = assertEquals("", listOf(
        "INR 5L" to 50000000L, "Rs 1.25L" to 12500000L, "Rs 5 L" to 50000000L, "₹2.5 L" to 25000000L,
        "Rs 5 Lays" to 500L, "Rs 250 L&T" to 25000L, "Rs 5,000 L" to 500000L, "Rs 250 L" to 25000L,
    ).mapNotNull { (text, want) ->
        val got = (read("VM-NVBANK-S", "$text debited from A/c XX1234 on 25-12-26. Avl bal Rs 90,000.00").detail as? Detail.Transaction)?.amount?.minor
        if (got == want) null else "$got, not $want | $text"
    }.joinToString("\n"))

    @Test fun a_code_shows_only_the_sum_that_is_paid_with_it() = assertEquals("", listOf(
        "OTP 482916. Available balance INR 90,000. Authorise payment of INR 500. Valid for 5 minutes." to 50000L,
        "482916 is the OTP for payment of INR 500 at Novamart. Avl bal INR 90,000." to 50000L,
        "OTP 482916 to log in. Available balance INR 90,000." to null,
    ).mapNotNull { (body, want) ->
        val otp = read("VM-NVBANK-S", body).detail as? Detail.Otp
        if (otp?.code == "482916" && otp.amount?.minor == want) null else "${otp?.code} ${otp?.amount?.minor}, not $want | $body"
    }.joinToString("\n"))

    @Test fun a_length_of_time_is_no_code() = assertEquals("", listOf(
        "<#> Your login OTP is AB12CD. Valid for 1800 seconds." to "AB12CD",
        "Your login OTP is AB12CD. Valid for 1800 seconds." to "AB12CD",
        "<#> Your login OTP is 482916. Valid for 1800 seconds." to "482916",
    ).mapNotNull { (body, want) ->
        val got = (read("VM-NVBANK-S", body).detail as? Detail.Otp)?.code
        if (got == want) null else "$got | $body"
    }.joinToString("\n"))

    private fun visits(vararg rows: Pair<String, String>) = assertEquals("", rows.mapNotNull { (want, body) ->
        val visit = read("VM-NVCLIN-S", body).detail as? Detail.Event
        val got = if (visit?.cancelled == true) "off" else visit?.at.day().toString()
        if (got == want) null else "$got, not $want | $body"
    }.joinToString("\n"))

    /** "on 30 Dec 2026" looks like the plate of a bus. */
    @Test fun a_day_is_no_number_of_a_bus() {
        assertEquals(null, (read("AX-REDBUS-S", "Your bus from Pune to Goa leaves on 30 Dec 2026 at 9 PM. PNR TS88120.").detail as? Detail.Trip)?.number)
        assertEquals(null, read("AX-REDBUS-S", "Rs 250 redBus wallet cash expires on 30 Dec 2026. Book your bus now. Code BUS250.").detail as? Detail.Trip)
    }

    @Test fun money_that_must_still_come_is_no_receipt() = bills(
        "2027-01-05" to "Your electricity bill of Rs 1,220 is due on 5 Jan. Payment must be received by 5 Jan.",
        "2027-01-05" to "Your electricity bill of Rs 1,220 is due on 5 Jan. Payment should be completed before the due date.",
        "2027-01-05" to "Your gas bill of Rs 842 is due on 5 Jan. Payments received after 5 Jan are charged Rs 50.",
        "2027-01-05" to "EMI of Rs 5,230 is due on 5 Jan. The EMI has to be paid from your own account.",
        "2027-01-05" to "Your water bill of Rs 720 is due on 5 Jan. Service goes on once payment is received.",
        "2027-01-05" to "Premium of Rs 4,300 is due on 5 Jan. The premium is yet to be received.",
        "2027-01-05" to "School fee of Rs 15,400 is due on 5 Jan. The fee will be accepted online only, please ensure payment is done in time.",
        "2027-01-05" to "Your electricity bill of Rs 1,220 is due on 5 Jan. Please make sure the payment is received in time.",
        "2027-01-05" to "Your electricity bill of Rs 1,220 is due on 5 Jan. Payments received after the due date will attract a late fee.",
        null to "Payment of Rs 1,220 received before the due date. Thank you.",
        null to "Payment of Rs 1,220 for your electricity bill is received. The next bill will be sent on 5 Jan.",
    )

    @Test fun the_sum_and_the_last_day_of_a_bill_beat_a_cashback() = bills(
        "2027-01-05" to "Your electricity bill: Rs 1,220. Pay by 5 Jan and get Rs 20 cashback.",
        "2027-01-05" to "Electricity bill amount Rs 1,220. Pay before 5 Jan and win a voucher.",
        "2027-01-05" to "Bill for Dec 2026 - Rs. 1,220.50. Pay on or before 5 Jan to get 2% off.",
        "2027-01-05" to "Gas bill for your home Rs 842. Last date 5 Jan. Pay with the app for Rs 30 cashback.",
        "2027-01-05" to "Your rent: Rs 14,000. Pay by 5 Jan and earn reward points.",
        null to "Pay any electricity bill of Rs 500 or more by 5 Jan and get Rs 50 cashback.",
        null to "Pay your electricity bill and get Rs 100 cashback. Pay by 5 Jan.",
        null to "Minimum bill Rs 500. Pay by 5 Jan and get 10% off at Cafe Neel.",
    )

    @Test fun a_booked_journey_stays_when_an_extra_is_for_sale() {
        fun trips(vararg rows: Pair<String?, String>) = assertEquals("", rows.mapNotNull { (want, row) ->
            val (sender, body) = row.split('|')
            val got = read(sender, body).let { r -> (r.detail as? Detail.Trip)?.departsAt.day() }
            if (got == want) null else "$got, not $want | $body"
        }.joinToString("\n"))
        trips(
            "2027-01-05T08:00" to "VM-INDIGO-S|Your flight is confirmed. Departure on 05-01-2027 at 8 AM. Book your meal now.",
            "2027-01-05T08:00" to "VM-INDIGO-S|Your flight departs on 05-01-2027 at 8 AM. Extra baggage at just Rs 999, book now.",
            "2027-01-05T21:00" to "AX-REDBUS-S|Your bus is confirmed for 5 Jan 2027 at 9 PM. Book your hotel now and get 20% off.",
            "2027-01-05T08:00" to "VM-INDIGO-S|Your booking is confirmed: flight on 05-01-2027 at 8 AM. Upgrade your seat from Rs 499.",
            null to "VM-INDIGO-S|Get 20% off when your flight is booked by 5 Jan 2027. Book now.",
            null to "VM-INDIGO-S|Flights on 05-01-2027 from Rs 1,999. Book your ticket now.",
        )
    }

    @Test fun a_result_in_one_sentence_ends_no_visit_in_another() = visits(
        "2027-01-05T17:00" to "Your reports are ready. Your appointment with Dr Kavera is confirmed for 5 Jan at 5 PM. Appointment ID NV1234.",
        "2027-01-05T17:00" to "Your appointment with Dr Kavera is scheduled for 5 Jan at 5 PM. Your blood report is available in the app.",
        "2027-01-05T17:00" to "Thank you for visiting us on 24 Dec. Your next appointment with Dr Kavera is on 5 Jan at 5 PM.",
        "2027-01-05T17:00" to "Your appointment with Dr Kavera is on 5 Jan at 5 PM. Book a blood test in the app.",
        "null" to "Your reports of the visit booked on 24 Dec 2026 are ready. How was your appointment with Dr Kavera?",
    )

    @Test fun the_new_day_can_stand_behind_the_new_time() = visits(
        "2027-01-06T18:00" to "Your appointment with Dr Kavera on 05-01-2027 at 4 PM is rescheduled to 6 PM on 06-01-2027.",
        "2027-01-06T18:00" to "Your appointment with Dr Kavera is moved to 6 PM, 6 Jan from 4 PM, 5 Jan.",
        "2027-01-06T18:00" to "Your appointment with Dr Kavera on 5 Jan is rescheduled for 6 Jan at 6 PM.",
        "2027-01-06T16:00" to "Your appointment with Dr Kavera has been moved to 6 Jan from 4 PM to 6 PM.",
        "2027-01-06T16:00" to "Your appointment with Dr Kavera on 5 Jan is moved to 6 Jan, from 4 PM till 6 PM.",
        "2027-01-06T09:00" to "Your appointment with Dr Kavera has been moved to 6 Jan. From 6 PM to 8 PM the clinic is closed.",
        "2027-01-06T16:00" to "Your appointment with Dr Kavera has been moved to 4 PM on 6 Jan. From 6 PM to 8 PM the clinic is closed.",
        "2027-01-06T16:00" to "Your appointment with Dr Kavera has been moved to 4 PM on 6 Jan, from 6 PM to 8 PM the clinic is closed.",
        "2027-01-06T18:00" to "Your appointment with Dr Kavera on 5 Jan has a new time: 6 p.m. on 6 Jan.",
        "2027-01-06T18:00" to "Your appointment with Dr Kavera on 05-01-2027 at 4 PM is now at 6 PM on 06-01-2027.",
        "2027-01-05T18:00" to "Your appointment with Dr Kavera on 5 Jan at 4 PM is shifted to 6 PM. Call us before 4 Jan to change it.",
    )
}
