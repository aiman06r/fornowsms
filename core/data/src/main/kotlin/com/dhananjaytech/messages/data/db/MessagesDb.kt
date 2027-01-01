package com.dhananjaytech.messages.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import java.util.concurrent.Executor

@Database(
    entities = [
        MessageRow::class, ConversationRow::class, MessageText::class, ThreadRow::class, ContactRow::class, ChatState::class,
        DraftRow::class, CategoryRow::class, RuleRow::class, BlockRow::class, SpamLogRow::class, MoneyRow::class, AccountRow::class,
        CorrectionRow::class, SavedCorrectionRow::class, ReminderRow::class, RecentSearchRow::class, MetaRow::class, MarkRow::class, UnreadableRow::class,
    ],
    // After the first release: raise it for every change of a table, and add the way from the version before (`autoMigrations`).
    version = MessagesDb.VERSION,
    // 2: what an account is, and what the user made of it.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class MessagesDb : RoomDatabase() {
    abstract fun messages(): MessageDao
    abstract fun conversations(): ConversationDao
    abstract fun user(): UserDao
    abstract fun money(): MoneyDao
    abstract fun reminders(): ReminderDao

    companion object {
        const val FILE = "messages.db"
        const val VERSION = 2

        fun open(context: Context): MessagesDb = builder(context, FILE).build()

        /**
         * No destructive migration upwards: the file also holds pins, rules and reminders. A higher number can only come from
         * a test build before the first release; such a file is made again, the messages and the daily copy (`OwnCopy`) fill it.
         */
        internal fun builder(context: Context, file: String): RoomDatabase.Builder<MessagesDb> =
            Room.databaseBuilder(context, MessagesDb::class.java, file).setJournalMode(JournalMode.WRITE_AHEAD_LOGGING).fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)

        fun inMemory(context: Context, executor: Executor? = null): MessagesDb =
            Room.inMemoryDatabaseBuilder(context, MessagesDb::class.java)
                .apply { if (executor != null) { setQueryExecutor(executor); setTransactionExecutor(executor) } }
                .build()
    }
}
