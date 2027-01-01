package com.dhananjaytech.messages.intel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** Senders that lost their dashes on the way to a new phone: "JXCIBILPS" for "JX-CIBILP-S". */
class NoDashesTest {
    private val intel = RuleIntel()
    private fun read(sender: String, body: String = "Hello", region: String = "IN") = intel.analyze(SmsInput(sender, body, 1_780_000_000_000, false, region))
    private fun key(sender: String, region: String = "IN") = read(sender, region = region).sender.groupKey

    @Test fun oneCompanyIsOneChat() {
        assertEquals(1, listOf("VM-HDFCBK-S", "HDFCBK", "VMHDFCBK", "JXHDFCBKS", "AXHDFCBKT").map(::key).toSet().size)
        assertEquals(1, listOf("VM-SMPLCO-S", "SMPLCO", "JKSMPLCO", "JKSMPLCOS", "AD-SMPLCO-G").map(::key).toSet().size)
    }

    @Test fun theEndingIsRead() {
        val ends = listOf("JXSMPLCOS", "JXSMPLCOP", "JXSMPLCOG", "JXSMPLCOT", "JXSMPLCO").map { read(it).sender.suffix }
        assertEquals(listOf(SenderSuffix.SERVICE, SenderSuffix.PROMOTIONAL, SenderSuffix.GOVERNMENT, SenderSuffix.TRANSACTIONAL, SenderSuffix.NONE), ends)
        assertEquals("JXSMPLCOS", read("JXSMPLCOS").sender.raw)
    }

    @Test fun aNameOfItsOwnStays() {
        for (name in listOf("AXISBANK", "BIGBASKET", "WhatsApp", "VMwareInc", "TRANSPORT", "DISCOUNTS", "IDFCFIRS")) {
            assertNotEquals(key(name.drop(2)), key(name), name); assertNotEquals(key(name.drop(2).dropLast(1)), key(name), name)
        }
        // Another country writes a name, not letters of an operator.
        assertEquals("hdr:VMSMPLCO", key("VMSMPLCO", region = "GB"))
    }

    @Test fun aServiceMessageWithALinkIsNotSpam() {
        for (sender in listOf("JX-SMPLCO-S", "JXSMPLCOS")) {
            val read = read(sender, "Hi, we have received your pickup request. To view details click here: https://smplco.example/a1 SmplCo")
            assertNotEquals(MessageKind.SPAM, read.kind, sender); assertNotEquals(MessageKind.SCAM, read.kind, sender)
        }
        val body = "A change in your credit card account has been observed in your CIBIL Report. To know more about this change: https://cibil.example/x -CIBIL"
        assertEquals(read("JX-CIBILP-S", body).kind, read("JXCIBILPS", body).kind)
    }
}
