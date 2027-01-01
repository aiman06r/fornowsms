package com.dhananjaytech.messages.backup.store

import com.dhananjaytech.messages.backup.BackupException
import java.io.IOException
import java.io.InputStream

data class StoredSms(val ref: MessageRef, val sms: SmsRecord)
data class StoredMms(val ref: MessageRef, val mms: MmsRecord, val partIds: List<Long>)

data class StoreCounts(val sms: Int, val mms: Int) { val total get() = sms + mms }

/** Hands over the parts of one MMS one after the other, so a large video is never in memory. */
interface PartSource {
    /** Null after the last part. The stream is null for a part without bytes. Close is not needed. */
    suspend fun next(): Pair<MmsPart, InputStream?>?
}

/**
 * Android's own SMS and MMS store. Drafts and MMS that were never downloaded are left out.
 * There is no function here that deletes a message: a restore can only add.
 */
interface MessageStore {
    fun counts(): StoreCounts
    /** Oldest first, in small groups. */
    suspend fun readSms(onGroup: suspend (List<StoredSms>) -> Unit)
    suspend fun readMms(onEach: suspend (StoredMms) -> Unit)
    fun sms(id: Long): SmsRecord?
    fun mms(id: Long): MmsRecord?
    /** How many messages before this one have the same [MessageKey]. Almost always 0. */
    fun copyNumber(ref: MessageRef): Int
    /** Null when the picture was never on the phone. An [IOException] when it was, and cannot be opened (now). */
    fun openPart(partId: Long): InputStream?
    /** Null when it cannot be opened, whatever the reason. */
    fun openPartOrNull(partId: Long): InputStream? = try { openPart(partId) } catch (e: BackupException) { throw e } catch (_: IOException) { null }

    fun canWrite(): Boolean
    /** Same order as [messages]; null = this one could not be saved. */
    suspend fun insertSms(messages: List<SmsRecord>): List<Long?>
    suspend fun insertMms(mms: MmsRecord, parts: PartSource): Long?
    /** True when a picture of this MMS is not on the phone. */
    fun lacksPictures(mmsId: Long): Boolean
    /** Adds the pictures that this MMS lacks. Never replaces one that is there. Returns true when it added one. */
    suspend fun addPictures(mmsId: Long, parts: PartSource): Boolean
    /** Removes an MMS that this app was still writing when it was stopped. Never touches a finished message. */
    fun removeHalfWrittenMms()
}
