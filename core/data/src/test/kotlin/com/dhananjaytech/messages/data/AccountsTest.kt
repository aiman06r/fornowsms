package com.dhananjaytech.messages.data

import android.database.sqlite.SQLiteDatabase
import com.dhananjaytech.messages.data.db.AccountRow
import com.dhananjaytech.messages.data.db.MessagesDb
import com.dhananjaytech.messages.data.index.AccountFacts
import com.dhananjaytech.messages.intel.AccountHint
import com.dhananjaytech.messages.intel.AccountType
import com.dhananjaytech.messages.model.AccountKind
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The accounts of the Money tab: their type, which rows are one account, and what an update of the app keeps. */
class AccountsTest : DataTest() {
    private fun row(chat: String, ending: String, kind: AccountKind = AccountKind.OTHER, balance: Long? = null, out: Boolean = false) = AccountRow("$chat:$ending", chat, kind.name, ending, balance = balance, paidOut = out)
    private fun groups(vararg rows: AccountRow) = AccountFacts.groups(rows.toList()).map { g -> g.rows.map { it.id }.toSet() }.toSet()

    @Test fun threeDigitsAndFourAreOneAccount() =
        assertEquals(setOf(setOf("a:4455", "a:455"), setOf("b:9455")), groups(row("a", "4455", balance = 1), row("a", "455", balance = 2), row("b", "9455")))

    @Test fun twoLongerOnesLeaveTheShortOneAlone() = assertEquals(3, groups(row("a", "4455"), row("a", "9455"), row("a", "455")).size)

    @Test fun anotherBankThatPaidInNamesTheSameAccount() {
        assertEquals(setOf(setOf("a:4455", "b:4455")), groups(row("a", "4455", balance = 1), row("b", "4455")))
        assertEquals(2, groups(row("a", "4455", balance = 1), row("b", "4455", out = true)).size, "money left it there, so it is an account of that bank")
    }

    @Test fun aCardAndAnAccountStayTwo() = assertEquals(2, groups(row("a", "4455", AccountKind.CREDIT_CARD), row("a", "455", AccountKind.SAVINGS)).size)

    @Test fun theSurestTypeStaysInEveryOrder() {
        val said = listOf(AccountKind.OTHER, AccountKind.CREDIT_CARD, AccountKind.SAVINGS).map { it.name }
        for (order in listOf(said, said.reversed(), listOf(said[1], said[0], said[2]))) assertEquals("CREDIT_CARD", order.reduce(AccountFacts::surer))
        assertEquals(AccountKind.CREDIT_CARD, AccountFacts.kindOf(AccountHint("4455", AccountType.CARD), null, false))
        assertEquals(null, AccountFacts.kindOf(AccountHint("4455", AccountType.ACCOUNT), null, false), "the message does not say it")
    }

    @Test fun closedUntilAPaymentShowsThatItIsOpen() {
        val closed = row("a", "4455").copy(closedAt = NOW, lastAt = NOW + DAY)
        assertTrue(AccountFacts.isClosed(listOf(closed)))
        assertFalse(AccountFacts.isClosed(listOf(closed.copy(lastAt = NOW + 30 * DAY))))
    }

    @Test fun theUsersTypeStays() = test {
        phone.sms("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi. Balance Rs.9,000", NOW - DAY)
        data.syncer.sync()
        val account = data.money.accounts.first().single()
        assertFalse(account.kindByUser)
        data.money.setKind(account.id, AccountKind.CREDIT_CARD)
        phone.sms("VM-HDFCBK-S", "Rs.600 debited XX1234 to Ravi. Balance Rs.8,400", NOW)
        data.syncer.sync()
        suspend fun now() = data.money.accounts.first().single().let { Triple(it.kind, it.kindByUser, it.foundKind) }
        val chosen = Triple(AccountKind.CREDIT_CARD, true, account.foundKind)
        assertEquals(chosen, now())
        intel.version++
        restart()
        data.syncer.sync()
        assertEquals(chosen, now(), "after an update of the engine")
        data.rebuildIndex()
        assertEquals(chosen, now(), "after a rebuild")
        val saved = data.userData.accounts()
        assertEquals("CREDIT_CARD", saved.single().kind)
        data.money.setKind(account.id, null)
        assertEquals(Triple(account.foundKind, false, account.foundKind), now())
        data.userData.keepAccounts(saved)
        assertEquals(chosen, now(), "from a backup")
    }

    /** The first version is on phones. Its file has to open, with everything the user did. */
    @Test fun theFileOfTheFirstVersionOpens() = test {
        close()
        context.deleteDatabase(dbName)
        val file = context.getDatabasePath(dbName).also { it.parentFile!!.mkdirs() }
        val schema = JSONObject(File("schemas/com.dhananjaytech.messages.data.db.MessagesDb/1.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { old ->
            val tables = schema.getJSONArray("entities")
            for (i in 0 until tables.length()) {
                val table = tables.getJSONObject(i)
                val name = table.getString("tableName")
                old.execSQL(table.getString("createSql").replace("\${TABLE_NAME}", name))
                table.optJSONArray("indices")?.let { all -> for (j in 0 until all.length()) old.execSQL(all.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", name)) }
                table.optJSONArray("contentSyncTriggers")?.let { all -> for (j in 0 until all.length()) old.execSQL(all.getString(j)) }
            }
            schema.getJSONArray("setupQueries").let { all -> for (i in 0 until all.length()) old.execSQL(all.getString(i)) }
            old.execSQL("INSERT INTO account (id, brand, kind, ending, balance, balanceCurrency, balanceAt, sim, userName, hidden) VALUES ('hdr:HDFCBK:1234', 'HDFC Bank', 'SAVINGS', '1234', 917000000000, 'INR', $NOW, -1, 'House money', 1)")
            old.version = 1
        }
        start()
        phone.sms("VM-HDFCBK-S", "Rs.500 debited XX1234 to Ravi. Balance Rs.9,000", NOW - DAY)
        data.syncer.sync()
        val account = assertNotNull(data.money.accounts.first().singleOrNull())
        assertEquals("House money" to true, account.name to account.hidden)
        assertEquals(2, MessagesDb.VERSION)
    }
}
