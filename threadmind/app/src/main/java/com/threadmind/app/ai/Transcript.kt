package com.threadmind.app.ai

import com.threadmind.app.data.MessageEntity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
fun formatStamp(ts: Long): String = stamp.format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()))

fun MessageEntity.promptLine(ref: Int? = null, threadTitle: String? = null): String {
    val text = body.replace(Regex("\\s+"), " ").trim().let { if (it.length > 700) it.take(700) + "…" else it }
    val where = threadTitle?.takeIf { it != sender }?.let { " (chat: $it)" }.orEmpty()
    return "${ref?.let { "[$it] " }.orEmpty()}${formatStamp(timestamp)} $sender$where: $text"
}

/** Keeps the newest messages that fit. */
fun newestThatFit(messages: List<MessageEntity>, chars: Int): String {
    val kept = ArrayDeque<String>()
    var used = 0
    for (m in messages.asReversed()) {
        val line = m.promptLine()
        if (used + line.length + 1 > chars && kept.isNotEmpty()) break
        kept.addFirst(line)
        used += line.length + 1
    }
    return kept.joinToString("\n")
}

/** Chronological windows of up to [maxMessages], each small enough for one request. */
fun windows(messages: List<MessageEntity>, chars: Int, maxMessages: Int): List<List<MessageEntity>> {
    val out = ArrayList<List<MessageEntity>>()
    var current = ArrayList<MessageEntity>()
    var used = 0
    for (m in messages) {
        val len = m.promptLine(99_999).length + 1
        if (current.isNotEmpty() && (used + len > chars || current.size >= maxMessages)) {
            out += current
            current = ArrayList()
            used = 0
        }
        current += m
        used += len
    }
    if (current.isNotEmpty()) out += current
    return out
}

/** Groups text blocks into packs that each fit in one request. */
fun packs(blocks: List<String>, chars: Int): List<String> {
    val out = ArrayList<String>()
    val current = StringBuilder()
    for (b in blocks.flatMap { it.chunked(chars) }) {
        if (current.isNotEmpty() && current.length + b.length + 1 > chars) { out += current.toString(); current.clear() }
        if (current.isNotEmpty()) current.append('\n')
        current.append(b)
    }
    if (current.isNotEmpty()) out += current.toString()
    return out
}
