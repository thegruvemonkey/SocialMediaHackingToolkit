package com.threadmind.app.data

import androidx.room.withTransaction
import java.security.MessageDigest

/** A message from any source, before it is stored. */
data class RawMessage(
    val fromMe: Boolean,
    /** Number or name of whoever wrote it. Ignored when [fromMe]. */
    val sender: String,
    val body: String,
    val timestamp: Long,
)

data class RawThread(val addresses: List<String>, val title: String, val imported: Boolean)

/** Last 10 digits, so +1 (403) 555-0100 and 4035550100 are the same person. Short codes and names pass through. */
fun normalizeAddress(address: String): String {
    val digits = address.filter { it.isDigit() }
    val looksLikePhone = digits.length >= 7 && address.none { it.isLetter() }
    return if (looksLikePhone) digits.takeLast(10) else address.trim().lowercase()
}

fun threadKey(addresses: List<String>, title: String): String =
    if (addresses.isEmpty()) "name:" + title.trim().lowercase()
    else addresses.map(::normalizeAddress).distinct().sorted().joinToString(";")

class MessageStore(private val db: AppDb, private val nameOf: (String) -> String?) {
    private val dao = db.dao()

    /** Stores messages into the matching conversation and returns how many were new. */
    suspend fun add(thread: RawThread, messages: List<RawMessage>): Int {
        if (messages.isEmpty()) return 0
        val key = threadKey(thread.addresses, thread.title)
        return db.withTransaction {
            val title = thread.addresses.takeIf { it.isNotEmpty() }
                ?.joinToString(", ") { nameOf(it) ?: if (thread.addresses.size == 1 && thread.title.isNotBlank()) thread.title else it }
                ?: thread.title
            val existing = dao.threadByKey(key)
            val id = existing?.id ?: dao.insertThread(
                ThreadEntity(
                    key = key,
                    title = title,
                    addresses = thread.addresses.distinctBy(::normalizeAddress).joinToString(";"),
                    imported = thread.imported,
                ),
            )
            if (existing != null && existing.title != title && thread.addresses.any { nameOf(it) != null }) dao.setTitle(id, title)
            var added = 0
            messages.chunked(500).forEach { batch ->
                added += dao.insertMessages(
                    batch.map { m ->
                        MessageEntity(
                            threadId = id,
                            fromMe = m.fromMe,
                            sender = if (m.fromMe) "Me" else if (thread.addresses.size == 1) title else nameOf(m.sender) ?: m.sender.ifBlank { title },
                            body = m.body,
                            timestamp = m.timestamp,
                            dedupe = fingerprint(key, m),
                        )
                    },
                ).count { it != -1L }
            }
            if (added > 0) dao.refreshStats(listOf(id))
            added
        }
    }

    private fun fingerprint(key: String, m: RawMessage): String {
        // Whole seconds: MMS and RCS rows drop the milliseconds that some backups keep.
        val text = "$key|${m.fromMe}|${m.timestamp / 1000}|${m.body.trim()}"
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }
}
