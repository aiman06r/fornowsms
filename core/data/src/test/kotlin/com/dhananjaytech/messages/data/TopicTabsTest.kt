package com.dhananjaytech.messages.data

import com.dhananjaytech.messages.data.repo.CategoryStore
import com.dhananjaytech.messages.intel.Detail
import com.dhananjaytech.messages.intel.MessageKind
import com.dhananjaytech.messages.model.Category
import com.dhananjaytech.messages.model.CategoryId
import com.dhananjaytech.messages.model.CategoryOrigin
import com.dhananjaytech.messages.model.settings.SpamStrictness
import kotlinx.coroutines.flow.first
import org.junit.Test
import kotlin.test.assertEquals

/** Health and Food are tabs from the start: what goes there, and what an update does to the tabs of the user. */
class TopicTabsTest : DataTest() {
    private val food = CategoryId("spend-food")
    private val health = CategoryId("spend-health")
    private suspend fun tabs() = data.categories.categories.first()
    private suspend fun places() = inbox().associate { c -> texts(c).joinToString { it.body } to c.category }

    /** What an app before this one had stored. */
    private suspend fun stored(list: List<Category>) { CategoryStore(data.db.user()).store(list); restart() }
    private val old = CategoryStore.BUILT_IN.filter { it.spendCategory == null }

    private fun clinic() {
        intel.facts = { b ->
            when {
                "visit" in b -> MessageKind.APPOINTMENT to Detail.Event("Visit", null, null, emptyList(), null)
                "report" in b -> MessageKind.SERVICE to null
                else -> null
            }
        }
        intel.topics = { b -> if ("clinic" in b) "Health" else if ("meal" in b) "Food" else null }
    }

    @Test fun aNewUserHasBothTabsAndCannotDeleteThem() = test {
        assertEquals(listOf("all", "personal", "money", "otp", "bills", "travel", "orders", "spend-health", "spend-food", "services", "offers", "spam"), tabs().map { it.id.value })
        data.categories.delete(food)
        assertEquals(1, tabs().count { it.id == food })
    }

    @Test fun aPaymentGoesToItsTabAndStaysInMoney() = test {
        phone.sms("VM-HDFCBK-S", "Rs.250 debited XX1234 to Zomato", NOW - MIN)
        phone.sms("VM-HDFCBK-S", "Rs.900 debited XX1234 to Ravi", NOW - 2 * MIN)
        data.syncer.sync()
        assertEquals(mapOf("Rs.250 debited XX1234 to Zomato" to food, "Rs.900 debited XX1234 to Ravi" to CategoryId.MONEY), places())
        assertEquals(listOf(25_000L, 90_000L), data.money.recent(10).first().map { it.amount.minor })
    }

    @Test fun otherMessagesOfACompanyGoByTheirTopic() = test {
        clinic()
        phone.sms("VM-CLINIC-S", "visit at the clinic", NOW - MIN)
        phone.sms("VM-CLINIC-S", "report of the clinic", NOW - 2 * MIN)
        phone.sms("VM-DLVRY-S", "parcel A1 with your meal", NOW - 3 * MIN)
        phone.sms("VM-DLVRY-S", "parcel B2 is packed", NOW - 4 * MIN)
        phone.sms("VM-CLINIC-P", "clinic sale", NOW - 5 * MIN)
        phone.sms("VM-CLINIC-S", "OTP 482916 for the clinic", NOW - 6 * MIN)
        data.syncer.sync()
        assertEquals(
            mapOf(
                "visit at the clinic, report of the clinic" to health, "parcel A1 with your meal" to food, "parcel B2 is packed" to CategoryId.ORDERS,
                "clinic sale" to CategoryId.OFFERS, "OTP 482916 for the clinic" to CategoryId.OTP,
            ),
            places(),
        )
    }

    @Test fun peopleAndShortNumbersKeepTheirOneChat() = test {
        clinic()
        phone.sms("+919000000001", "visit me after the clinic", NOW - MIN)
        phone.sms("56161", "Rs.250 debited XX1234 to Zomato", NOW - 2 * MIN)
        data.syncer.sync()
        assertEquals(mapOf("visit me after the clinic" to CategoryId.PERSONAL, "Rs.250 debited XX1234 to Zomato" to CategoryId.MONEY), places())
    }

    @Test fun anAppointmentOfACompanyIsNoPersonalChat() = test {
        clinic()
        phone.sms("VM-REPAIR-S", "visit of the technician at 5", NOW - MIN)
        phone.sms("+919000000001", "visit me at 6", NOW - 2 * MIN)
        data.syncer.sync()
        assertEquals(mapOf("visit of the technician at 5" to CategoryId.SERVICES, "visit me at 6" to CategoryId.PERSONAL), places())
    }

    @Test fun theUserDecidesFirst() = test {
        clinic()
        val parcel = Ref(com.dhananjaytech.messages.data.db.Source.SMS, phone.sms("VM-DLVRY-S", "parcel B2 is packed", NOW - MIN))
        phone.sms("VM-CLINIC-S", "report of the clinic", NOW - 2 * MIN)
        data.syncer.sync()
        data.money.setSpendCategory(data.messageId(parcel), "food")
        assertEquals(food, places()["parcel B2 is packed"])
        data.money.setSpendCategory(data.messageId(parcel), null)
        assertEquals(CategoryId.ORDERS, places()["parcel B2 is packed"])
        data.conversations.move(setOf(inbox(health).single().id), CategoryId.SERVICES, always = true)
        phone.sms("VM-CLINIC-S", "report 2 of the clinic", NOW)
        data.syncer.sync()
        assertEquals(emptyList(), inbox(health))
    }

    @Test fun aHiddenTabCollectsNothing() = test {
        clinic()
        phone.sms("VM-HDFCBK-S", "Rs.250 debited XX1234 to Zomato", NOW - MIN)
        phone.sms("VM-DLVRY-S", "parcel A1 with your meal", NOW - 3 * MIN)
        data.syncer.sync()
        val tab = tabs().first { it.id == food }
        data.categories.save(tab.copy(hidden = true))
        assertEquals(setOf(CategoryId.MONEY, CategoryId.ORDERS), places().values.toSet())
        data.categories.save(tab)
        assertEquals(setOf(food), places().values.toSet())
    }

    @Test fun anUpdateKeepsTheOrderAndTheHiddenTabs() = test {
        val own = Category(CategoryId("school"), "School", CategoryOrigin.OWN, 0, "education")
        val mine = listOf(old[0], old[2], own) + (old - old[0] - old[2]).map { if (it.id == CategoryId.TRAVEL) it.copy(hidden = true) else it }
        stored(mine)
        assertEquals(mine, tabs().filter { it.id != food && it.id != health })
        assertEquals(listOf("orders", "spend-health", "spend-food", "services"), tabs().map { it.id.value }.let { ids -> ids.subList(ids.indexOf("orders"), ids.indexOf("services") + 1) })
    }

    @Test fun aFoodTabOfTheUserStaysAsItIs() = test {
        val mine = Category(food, "Eating", CategoryOrigin.SPENDING, 7, "coffee", hidden = true, spendCategory = "food")
        stored(old.take(1) + mine + old.drop(1))
        assertEquals(old.take(1) + mine.copy(origin = CategoryOrigin.BUILT_IN) + old.drop(1), tabs().filter { it.id != health })
        assertEquals(1, tabs().count { it.spendCategory == "food" })
        val other = mine.copy(id = CategoryId("my-food"), hidden = false)
        stored(old + other)
        assertEquals(listOf(other), tabs().filter { it.spendCategory == "food" })
    }

    @Test fun oldMessagesFindTheirTabAfterTheUpdate() = test {
        phone.sms("VM-CLINIC-S", "service notice of the clinic", NOW - MIN)
        data.syncer.sync()
        assertEquals(CategoryId.SERVICES, inbox().single().category)
        clinic()
        close(); intel.version = 2; start()
        data.syncer.sync()
        assertEquals(health, inbox().single().category)
        assertEquals("health", texts(inbox().single()).single().insight?.topic)
    }

    @Test fun aSuspiciousMessageStaysInSpam() = test {
        clinic()
        data.settings.update { it.copy(spam = it.spam.copy(strictness = SpamStrictness.STRICT)) }
        phone.sms("VM-CLINIC-S", "lottery of the clinic", NOW)
        data.syncer.sync()
        assertEquals(emptyList(), inbox())
        assertEquals(1, inbox(CategoryId.SPAM).size)
    }
}
