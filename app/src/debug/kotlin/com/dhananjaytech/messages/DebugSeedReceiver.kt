package com.dhananjaytech.messages

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log
import java.io.File
import kotlin.concurrent.thread

/*
 * Debug builds only, for the emulator: writes invented messages into Android's SMS store, as a phone that already has
 * years of messages. The app must be the default SMS app and open in front, because the work runs in a plain thread.
 *   adb -s emulator-5580 shell run-as com.dhananjaytech.messages cp /data/local/tmp/seed.tsv files/seed.tsv
 *   adb -s emulator-5580 shell am broadcast -n com.dhananjaytech.messages/.DebugSeedReceiver
 * One line of files/seed.tsv: address, time in ms, read 0 or 1, SIM id, body ("\n" for a new line), separated by tabs.
 * The log line "MessagesSeed: stored N" tells the end.
 */
class DebugSeedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        thread(name = "seed") {
            var stored = 0
            try {
                File(app.filesDir, "seed.tsv").useLines { lines ->
                    lines.chunked(250).forEach { chunk ->
                        val rows = chunk.mapNotNull { line ->
                            val part = line.split('\t', limit = 5).takeIf { it.size == 5 } ?: return@mapNotNull null
                            ContentValues().apply {
                                put(Telephony.Sms.ADDRESS, part[0])
                                put(Telephony.Sms.DATE, part[1].toLong())
                                put(Telephony.Sms.DATE_SENT, part[1].toLong())
                                put(Telephony.Sms.READ, part[2].toInt())
                                put(Telephony.Sms.SEEN, 1)
                                put(Telephony.Sms.SUBSCRIPTION_ID, part[3].toInt())
                                put(Telephony.Sms.BODY, part[4].replace("\\n", "\n").replace("\\\\", "\\"))
                                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                            }
                        }
                        stored += app.contentResolver.bulkInsert(Telephony.Sms.Inbox.CONTENT_URI, rows.toTypedArray())
                    }
                }
                Log.i("MessagesSeed", "stored $stored")
            } catch (e: Exception) {
                Log.e("MessagesSeed", "stopped after $stored: ${e.javaClass.name}")
            }
        }
    }
}
