package com.threadmind.app.data

import android.content.ContentResolver
import android.net.Uri
import android.provider.Telephony
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class SyncCursor(val lastSmsId: Long = 0, val lastMmsId: Long = 0)
data class SyncResult(val added: Int, val cursor: SyncCursor)

/** Reads SMS, and the MMS table where Google Messages also stores RCS chats, into the local database. */
class SmsSync(private val resolver: ContentResolver, private val store: MessageStore) {

    suspend fun sync(from: SyncCursor, onProgress: (Int) -> Unit): SyncResult = withContext(Dispatchers.IO) {
        val recipients = HashMap<Long, List<String>>()
        var added = 0
        var scanned = 0
        var lastSms = from.lastSmsId
        var lastMms = from.lastMmsId

        suspend fun flush(pending: MutableMap<List<String>, MutableList<RawMessage>>) {
            pending.forEach { (people, messages) -> added += store.add(RawThread(people, "", imported = false), messages) }
            pending.clear()
            onProgress(scanned)
        }

        val pending = LinkedHashMap<List<String>, MutableList<RawMessage>>()

        resolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf("_id", "thread_id", "address", "body", "date", "type"),
            "_id > ? AND type IN (1, 2)", arrayOf(lastSms.toString()), "_id ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                coroutineContext.ensureActive()
                lastSms = c.getLong(0)
                scanned++
                val address = c.getString(2).orEmpty()
                val body = c.getString(3).orEmpty()
                if (body.isBlank()) continue
                val people = recipients.getOrPut(c.getLong(1)) { threadRecipients(c.getLong(1)) }.ifEmpty { listOf(address) }
                if (people.all { it.isBlank() }) continue
                pending.getOrPut(people) { ArrayList() } += RawMessage(c.getInt(5) == 2, address, body, c.getLong(4))
                if (scanned % 1000 == 0) flush(pending)
            }
        }
        flush(pending)

        resolver.query(
            Telephony.Mms.CONTENT_URI,
            arrayOf("_id", "thread_id", "date", "msg_box"),
            // 128 = sent, 132 = retrieved. Other types are delivery reports and download notices.
            "_id > ? AND msg_box IN (1, 2) AND m_type IN (128, 132)", arrayOf(lastMms.toString()), "_id ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                coroutineContext.ensureActive()
                val id = c.getLong(0)
                lastMms = id
                scanned++
                val body = mmsText(id)
                if (body.isBlank()) continue
                val fromMe = c.getInt(3) == 2
                val people0 = recipients.getOrPut(c.getLong(1)) { threadRecipients(c.getLong(1)) }
                val sender = if (fromMe) "" else mmsAddresses(id, FROM).firstOrNull().orEmpty()
                // Android 17 can hide the conversation row, so fall back to the message's own addresses.
                val people = people0.ifEmpty { if (fromMe) mmsAddresses(id, TO, CC) else listOf(sender).filter { it.isNotBlank() } }
                if (people.isEmpty()) continue
                pending.getOrPut(people) { ArrayList() } +=
                    RawMessage(fromMe, sender.ifBlank { people.first() }, body, c.getLong(2) * 1000)
                if (scanned % 500 == 0) flush(pending)
            }
        }
        flush(pending)
        SyncResult(added, SyncCursor(lastSms, lastMms))
    }

    private fun mmsText(id: Long): String {
        val parts = ArrayList<String>()
        resolver.query(Uri.parse("content://mms/part"), arrayOf("_id", "text", "_data"), "mid = ? AND ct = 'text/plain'", arrayOf("$id"), null)?.use { c ->
            while (c.moveToNext()) {
                val inline = c.getString(1)
                parts += inline ?: if (c.getString(2) != null) {
                    runCatching {
                        resolver.openInputStream(Uri.parse("content://mms/part/${c.getLong(0)}"))?.use { it.reader().readText() }
                    }.getOrNull().orEmpty()
                } else ""
            }
        }
        return parts.filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun mmsAddresses(id: Long, vararg types: Int): List<String> {
        val out = ArrayList<String>()
        resolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address", "type"), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val address = c.getString(0).orEmpty()
                if (c.getInt(1) in types && address.isNotBlank() && address != "insert-address-token") out += address
            }
        }
        return out.distinctBy(::normalizeAddress)
    }

    private fun threadRecipients(threadId: Long): List<String> = runCatching {
        val ids = resolver.query(
            Uri.parse("content://mms-sms/conversations?simple=true"), arrayOf("_id", "recipient_ids"), "_id = ?", arrayOf("$threadId"), null,
        )?.use { c -> if (c.moveToFirst()) c.getString(1).orEmpty() else "" }.orEmpty()
        ids.split(' ').filter { it.isNotBlank() }.mapNotNull { rid ->
            resolver.query(Uri.parse("content://mms-sms/canonical-address/$rid"), null, null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    private companion object {
        const val FROM = 137
        const val TO = 151
        const val CC = 130
    }
}
