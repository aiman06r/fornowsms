package com.dhananjaytech.messages.data.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

/*
 * Two groups of tables.
 *  - Index: message, conversation, message_fts, thread, contact, money_entry. Android's store can always rebuild them.
 *  - The user's own data: the starred, bin, kept and moved columns of message, plus chat_state, sort_rule, block_rule,
 *    correction, saved_correction, reminder, draft, account. A rebuild never clears these. `OwnCopy` keeps a copy of
 *    them outside this database: a new table of this group must be added there too.
 */

object Source { const val SMS = 0; const val MMS = 1; const val OUTBOX = 2 }

/** SIM values that are not a subscription id. */
object SimKey { const val ANY = -2; const val UNKNOWN = -1 }

@Entity(
    tableName = "message",
    indices = [
        Index("source", "providerId", unique = true),
        // The page of a chat, and with the last three columns also the numbers of its inbox rows, without reading a message.
        Index("conversation", "binned", "at", "row", "sim", "read", "outgoing"),
        Index("chat", "at"),
        Index("at"),
        Index("fingerprint"),
        Index("starred", "at"),
        Index("category", "at"),
        Index("detail", "at"),
        Index("hasCode", "at"),
        Index("engine"),
        Index("read", "source", "providerId"),
        Index("purgeAt"),
        Index("outbox", unique = true),
    ],
)
data class MessageRow(
    /** Also the rowid of message_fts. Never leaves this module. */
    @PrimaryKey(autoGenerate = true) val row: Long = 0,
    val source: Int,
    val providerId: Long,
    /** Set for messages written in this app. It stays after sending, so the message keeps one id from HELD to DELIVERED. */
    val outbox: Long? = null,
    val threadId: Long,
    /** The other side, exactly as Android stored it. */
    val address: String,
    val body: String,
    val subject: String? = null,
    val at: Long,
    /** Android's date_sent. Together with [at] it shows that an id was used again for another message. */
    val sentAt: Long = 0,
    val outgoing: Boolean = false,
    val state: String = "NONE",
    val error: String? = null,
    val sendAt: Long? = null,
    val sim: Int = SimKey.UNKNOWN,
    val read: Boolean = true,
    val parts: String? = null,
    /** Hash of direction, sender, time and text. Finds the same message again under a new provider id. */
    val fingerprint: Long,

    val chat: String,
    /** Name from the engine's directory, only when the sender ID is known. */
    val brandName: String? = null,
    val conversation: String,
    val category: String,
    val kind: String? = null,
    /** The engine's own category when Spam is not allowed: after "Not spam", or when it is not sure enough. */
    val fallback: String = "personal",
    val confidence: Float = 0f,
    val insight: String? = null,
    /** Version of the engine that wrote it. A newer one that reads the same leaves the row alone; see `Syncer.readStale`. -1 = must be read again. */
    val engine: Int = -1,
    /** Why the user's rule or block list won over the engine. Null = the engine decided. */
    val ruleWhy: String? = null,
    val spend: String? = null,
    val amount: Long? = null,
    val currency: String? = null,
    val hasCode: Boolean = false,
    val codeExpiresAt: Long? = null,
    val hasLink: Boolean = false,
    /** Class name of the insight's detail, for example "Transaction". */
    val detail: String? = null,
    val offerExpiresAt: Long? = null,

    val moved: String? = null,
    val starred: Boolean = false,
    val binned: Boolean = false,
    val binnedAt: Long? = null,
    /** When the message leaves Android's store for good. */
    val purgeAt: Long? = null,
    /** The files of a picture message when it went into the bin, byte for byte (`TelephonyStore.seal`). Only the same may be erased. */
    val seal: String? = null,
    /** A person took it out of the bin: automatic deleting never touches it again. */
    @androidx.room.ColumnInfo(defaultValue = "0") val kept: Boolean = false,

    /** A picture message that is only announced: size and end. Null = everything is here. */
    val waiting: String? = null,
    /** The user asked for the picture, and telephony could not start. */
    @androidx.room.ColumnInfo(defaultValue = "0") val refused: Boolean = false,

    /** The number of the AI model that read these words, 0 = none yet; see docs/build/AI_IN_APP.md. */
    @androidx.room.ColumnInfo(defaultValue = "0") val model: Int = 0,
    /** The model's own answer, so that a new version of the rules can join it again without the model. */
    @androidx.room.ColumnInfo(name = "model_reading") val modelReading: String? = null,
)

/** One inbox row for one SIM view (all SIMs, one SIM, unknown SIM), kept up to date so that the list needs no GROUP BY. */
@Entity(
    tableName = "conversation",
    primaryKeys = ["id", "sim", "binned"],
    indices = [
        Index("sim", "binned", "archived", "lastAt"),
        Index("sim", "binned", "archived", "category", "lastAt"),
        Index("sim", "binned", "pinned", "lastAt"),
        Index("sim", "binned", "lastAt"),
        Index("chat"),
    ],
)
data class ConversationRow(
    val id: String,
    val sim: Int,
    val binned: Boolean,
    val chat: String,
    val kind: String,
    val category: String,
    val lastRow: Long?,
    val lastAt: Long,
    val lastBinnedAt: Long?,
    val unread: Int,
    val total: Int,
    val brand: String?,
    val senderIds: String,
    val participants: String,
    val archived: Boolean,
    val pinned: Boolean,
    val muted: Boolean,
    val hasDraft: Boolean,
    // Three facts about all messages of the chat, also those in the bin. They tell `ChatRows` what a new message changes.
    /** Time of the newest incoming message. */
    val heardAt: Long? = null,
    /** The user wrote in this chat. */
    val wrote: Boolean = false,
    /** Time of the oldest message. */
    val firstAt: Long = 0,
)

/** These two change some columns only, so the indexes for the others stay as they are. */
data class UnreadOf(val id: String, val sim: Int, val binned: Boolean, val unread: Int)
data class ChoicesOf(val id: String, val sim: Int, val binned: Boolean, val archived: Boolean, val pinned: Boolean, val muted: Boolean, val hasDraft: Boolean)

data class ConversationWithLast(
    @Embedded val row: ConversationRow,
    @Relation(parentColumn = "lastRow", entityColumn = "row") val last: MessageRow?,
)

/** Normalised words of a message; see SearchText. Its rowid is [MessageRow.row]. */
@Fts4(tokenizer = "simple")
@Entity(tableName = "message_fts")
data class MessageText(@PrimaryKey @androidx.room.ColumnInfo(name = "rowid") val row: Long, val body: String, val sender: String)

/** Android's conversation threads. More than one recipient = a group chat. */
@Entity(tableName = "thread")
data class ThreadRow(@PrimaryKey val threadId: Long, val recipients: String, val chat: String?)

@Entity(tableName = "contact", indices = [Index("name")])
data class ContactRow(@PrimaryKey val key: String, val number: String, val name: String, val photoUri: String?, val searchName: String)

/** What the user chose for one conversation. */
@Entity(tableName = "chat_state")
data class ChatState(
    @PrimaryKey val conversation: String,
    val chat: String,
    val pinned: Boolean = false,
    val muted: Boolean = false,
    /** A newer incoming message brings the chat back to the inbox. */
    val archivedAt: Long? = null,
    /** A person or group chat the user moved without "always". */
    val movedTo: String? = null,
    /** Recipients of a chat that has no message yet. */
    val recipients: String? = null,
)

@Entity(tableName = "draft")
data class DraftRow(@PrimaryKey val conversation: String, val body: String, val attachments: String?, val sim: Int?, val at: Long)

@Entity(tableName = "category")
data class CategoryRow(@PrimaryKey val id: String, val position: Int, val json: String)

@Entity(tableName = "sort_rule")
data class RuleRow(@PrimaryKey val id: String, val position: Long, val json: String)

@Entity(tableName = "block_rule")
data class BlockRow(@PrimaryKey val id: String, val kind: String, val value: String, val allow: Boolean, val at: Long)

/** When a chat went to Spam or was blocked, for "what was blocked today". */
@Entity(tableName = "spam_log", indices = [Index("at")])
data class SpamLogRow(@PrimaryKey val conversation: String, val at: Long)

@Entity(
    tableName = "money_entry",
    indices = [Index("at"), Index("account", "at"), Index("amount"), Index("same")],
    foreignKeys = [ForeignKey(MessageRow::class, ["row"], ["row"], onDelete = ForeignKey.CASCADE)],
)
data class MoneyRow(
    @PrimaryKey val row: Long,
    val account: String?,
    val amount: Long,
    val currency: String,
    val incoming: Boolean,
    val counterparty: String?,
    val at: Long,
    val spend: String,
    val status: String,
    val corrected: Boolean,
    /** The last digits of the account and the number of the payment, as the message says them. */
    val ending: String? = null,
    val reference: String? = null,
    /** False = a shop, a biller or an unknown sender tells it, see `Detail.Transaction.Teller`. */
    val byBank: Boolean = true,
    /** The user corrected the payment itself, not only its name or spending category: it always counts. */
    val byHand: Boolean = false,
    /** Another message told the same payment, and that one is in the sums; see `onePayment`. */
    val same: Long? = null,
)

/** The last three: the message that counts for this one. */
data class MoneyWithMessage(@Embedded val money: MoneyRow, val source: Int, val providerId: Long, val outbox: Long?, val conversation: String, val sameSource: Int?, val sameProviderId: Long?, val sameOutbox: Long?)

/** Facts come from messages; name and hidden come from the user. */
@Entity(tableName = "account")
data class AccountRow(
    @PrimaryKey val id: String,
    val brand: String,
    val kind: String,
    val ending: String?,
    val balance: Long? = null,
    val balanceCurrency: String? = null,
    val balanceAt: Long? = null,
    val due: Long? = null,
    val dueCurrency: String? = null,
    val dueAt: Long? = null,
    val sim: Int = SimKey.UNKNOWN,
    val userName: String? = null,
    val hidden: Boolean = false,
    /** The kind the user chose. [kind] is what the messages say. */
    val userKind: String? = null,
    /** The message that said that the account is closed. */
    val closedAt: Long? = null,
    /** The newest message about this account. */
    val lastAt: Long? = null,
    /** Some message told that money left it. */
    @androidx.room.ColumnInfo(defaultValue = "0") val paidOut: Boolean = false,
    /** The newest payment of a card's or a loan's bill. */
    val paidAt: Long? = null,
    /** What a credit card may still spend. */
    val available: Long? = null,
    val availableCurrency: String? = null,
    val availableAt: Long? = null,
)

/** The user's fix of one message. The key is the fingerprint, so it is found again after a new import. */
@Entity(tableName = "correction")
data class CorrectionRow(@PrimaryKey val fingerprint: Long, val json: String, val at: Long)

/** The marks of a message that Android does not show now. They go back onto it when it returns, under any id. */
@Entity(tableName = "mark", primaryKeys = ["fingerprint", "source", "sim"])
data class MarkRow(
    val fingerprint: Long,
    @androidx.room.ColumnInfo(defaultValue = "0") val source: Int, @androidx.room.ColumnInfo(defaultValue = "${SimKey.UNKNOWN}") val sim: Int,
    val seal: String? = null,
    val starred: Boolean, val binned: Boolean, val binnedAt: Long?, val purgeAt: Long?, val kept: Boolean, val moved: String?,
)

/** A message of Android's store that could not be read. The next comparison leaves it alone, so that it stops nothing. */
@Entity(tableName = "unreadable", primaryKeys = ["source", "providerId"])
data class UnreadableRow(val source: Int, val providerId: Long, val at: Long, val sender: String?)

@Entity(tableName = "saved_correction", indices = [Index("senderKey")])
data class SavedCorrectionRow(@PrimaryKey val id: String, val senderKey: String, val counterparty: String?, val json: String, val at: Long)

@Entity(tableName = "reminder", indices = [Index("at"), Index("sourceFingerprint"), Index("senderKey")])
data class ReminderRow(
    /** Made from facts (biller and due day, PNR, tracking number), so three messages about one bill give one reminder. */
    @PrimaryKey val id: String,
    val kind: String,
    val title: String,
    val at: Long?,
    val allDay: Boolean = true,
    val amount: Long? = null,
    val currency: String? = null,
    val minimumDue: Long? = null,
    val note: String? = null,
    val repeat: String = "NONE",
    val alerts: String = "[]",
    val snoozedUntil: Long? = null,
    val done: Boolean = false,
    val doneAt: Long? = null,
    val sourceFingerprint: Long? = null,
    val paidByFingerprint: Long? = null,
    val detail: String? = null,
    val edited: Boolean = false,
    /** The user set "done" by hand: automatic "paid" leaves it alone. */
    val doneByUser: Boolean = false,
    /** The user removed it. The row stays, so the next message about it does not bring it back. */
    val deleted: Boolean = false,
    val senderKey: String? = null,
    val ending: String? = null,
    /** Time of the message the facts come from. The import runs newest first, so an older message must not win. */
    val sourceAt: Long = 0,
    val createdAt: Long,
    /** A payment that fits the amount but not the name. Only a question for the user, never "paid". */
    val maybePaidBy: Long? = null,
    /** Time zone of [at]. A day stays the same day when the user travels. */
    val zone: String? = null,
    /** What each message said about it: `Part`. Everything the user did not change is worked out from these. */
    val parts: String? = null,
)

@Entity(tableName = "recent_search")
data class RecentSearchRow(@PrimaryKey val text: String, val at: Long)

/** Small values: "importDone", "engine", and so on. */
@Entity(tableName = "meta")
data class MetaRow(@PrimaryKey val key: String, val value: String)
