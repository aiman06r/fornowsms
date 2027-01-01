package com.dhananjaytech.messages.chat

import com.dhananjaytech.messages.design.theme.DesignSpec
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.CategoryId
import org.junit.Test

/** Pictures of the page of a message that the app read wrongly. */
class SourceFirstShots : Stage() {
    private fun page(name: String, spec: DesignSpec) {
        val chat = company("i1", "Sample Mart", "VM-SMPLMT-S", CategoryId.MONEY)
        val body = "Dear Customer, your Sample Mart voucher worth Rs 1000 expires on 28-12-2026. Shop for Rs 4999 or more and pay less. T&C apply."
        detail("i-1", OneChat(graph(), chat, listOf(companyMessage("i-1", chat, body, Detail.Bill("Sample Mart", rupees(1000), null, at(28, 0, 0), null, "bills"), MessageKind.BILL))), spec)
        await("Mark as paid")
        shoot(name)
    }

    @Test fun light() = page("source_message_light", Light)
    @Test fun dark() = page("source_message_dark", Dark)
}
