package com.dhananjaytech.messages.model

import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.intel.Money
import com.dhananjaytech.messages.intel.SenderInfo
import com.dhananjaytech.messages.intel.SenderSuffix
import com.dhananjaytech.messages.intel.SmsInsight
import kotlin.test.Test
import kotlin.test.assertEquals

class MoneyRuleTest {
    private fun insight(kind: MessageKind, detail: Detail?) =
        SmsInsight(kind, 0.9f, SenderInfo("JD-SAMPLE-S", "JD-SAMPLE-S", null, SenderSuffix.SERVICE, false), detail, emptyList(), emptyList(), emptyList(), null, emptyList(), emptyList(), 1)

    @Test fun aKindOrAFactOfMoneyIsEnough() {
        val sum = Money(48_210_00)
        val facts = listOf(Detail.Transaction(sum, false, null, null, null, null, null, "other", null), Detail.Bill(null, sum, null, null, null, "bills"), Detail.Balance(sum, "2468"))
        for (kind in MessageKind.entries) {
            for (detail in facts) assertEquals(true, insight(kind, detail).isMoney, "$kind, $detail")
            // What an order costs is no payment, and a code with an amount stays a code.
            for (detail in listOf(null, Detail.Parcel(null, null, null, Detail.Parcel.Stage.SHIPPED, null, null, orderId = "OD1", amount = sum), Detail.Otp("482916", null, sum, null)))
                assertEquals(kind == MessageKind.TRANSACTION || kind == MessageKind.BILL, insight(kind, detail).isMoney, "$kind, $detail")
        }
    }
}
