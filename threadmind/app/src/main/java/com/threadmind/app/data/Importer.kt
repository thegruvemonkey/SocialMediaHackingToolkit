package com.threadmind.app.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.FilterReader
import java.io.Reader
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale

data class ParsedThread(val thread: RawThread, val messages: List<RawMessage>)

/** Parsers for SMS Backup & Restore XML, chat transcripts and CSV. */
object Importer {

    /** Streams conversations out in batches, so multi-year backups never have to fit in memory. */
    suspend fun parseXml(input: Reader, emit: suspend (ParsedThread) -> Unit) {
        val parser = Xml.newPullParser()
        parser.setInput(MediaStrippingReader(input))
        val pending = LinkedHashMap<List<String>, Pair<String, MutableList<RawMessage>>>()
        var count = 0
        suspend fun flush() {
            pending.forEach { (people, v) -> emit(ParsedThread(RawThread(people, v.first, true), v.second)) }
            pending.clear()
        }
        suspend fun add(people: List<String>, name: String, m: RawMessage) {
            if (people.isEmpty() || m.body.isBlank()) return
            pending.getOrPut(people) { name to ArrayList() }.second += m
            if (++count % 2000 == 0) flush()
        }
        fun attr(n: String) = parser.getAttributeValue(null, n)?.takeIf { it != "null" }.orEmpty()
        fun name() = attr("contact_name").takeIf { it != "(Unknown)" }.orEmpty()

        var mmsDate = 0L
        var mmsMine = false
        var mmsPeople = emptyList<String>()
        var mmsName = ""
        var mmsFrom = ""
        val mmsText = StringBuilder()
        var sawRoot = false
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG) when (parser.name) {
                "smses" -> sawRoot = true
                "sms" -> {
                    val type = attr("type")
                    val address = attr("address")
                    if ((type == "1" || type == "2") && address.isNotBlank()) {
                        add(listOf(address), name(), RawMessage(type == "2", address, attr("body"), attr("date").toLongOrNull() ?: 0))
                    }
                }
                "mms" -> {
                    mmsDate = attr("date").toLongOrNull() ?: 0
                    mmsMine = attr("msg_box") == "2"
                    mmsPeople = attr("address").split('~').filter { it.isNotBlank() && it != "insert-address-token" }
                    mmsName = name()
                    mmsFrom = ""
                    mmsText.clear()
                }
                "part" -> if (attr("ct") == "text/plain") {
                    if (mmsText.isNotEmpty()) mmsText.append('\n')
                    mmsText.append(attr("text"))
                }
                "addr" -> if (attr("type") == "137") mmsFrom = attr("address")
            } else if (parser.eventType == XmlPullParser.END_TAG && parser.name == "mms") {
                val from = mmsFrom.ifBlank { mmsPeople.firstOrNull().orEmpty() }
                add(mmsPeople, if (mmsPeople.size == 1) mmsName else "", RawMessage(mmsMine, from, mmsText.toString(), mmsDate))
            }
        }
        require(sawRoot) { "This XML file isn't an SMS Backup & Restore backup." }
        flush()
    }

    private val datePatterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd, HH:mm",
        "M/d/yy, h:mm:ss a", "M/d/yy, h:mm a", "M/d/yy h:mm a", "M/d/yy, HH:mm:ss", "M/d/yy, HH:mm", "M/d/yy HH:mm",
        "MMM d, yyyy h:mm:ss a", "MMM d, yyyy, h:mm a", "MMM d, yyyy h:mm a", "d MMM yyyy HH:mm",
    )

    fun parseDate(text: String): Long? {
        val t = text.trim().replace('\u202F', ' ').replace('\u00A0', ' ')
        t.toLongOrNull()?.let { return if (it > 100_000_000_000) it else if (it > 100_000_000) it * 1000 else null }
        for (p in datePatterns) {
            val pos = ParsePosition(0)
            val d = SimpleDateFormat(p, Locale.US).apply { isLenient = false }.parse(t, pos) ?: continue
            // Allow a trailing fraction or zone such as ".123Z", but not leftover date or time text.
            if (t.substring(pos.index).matches(Regex("""(\.\d+)?\s*(Z|[+-]\d{2}:?\d{2})?"""))) return d.time
        }
        return null
    }

    private val bracketed = Regex("""^\[([^\]]{6,40})\]\s*([^:]{1,60}):\s?(.*)$""")
    private val dashed = Regex("""^(.{8,28}?)\s+-\s+([^:]{1,60}):\s?(.*)$""")
    private val plain = Regex("""^([\p{L}+][\p{L}\p{N} .'()+-]{0,39}):\s+(.*)$""")

    data class Transcript(val messages: List<RawMessage>, val senders: List<String>)

    /** Reads "[date] Name: text", "date - Name: text" or "Name: text". Other lines continue the previous message. */
    fun parseText(text: String, now: Long): Transcript {
        class Line(val time: Long?, val sender: String, val body: StringBuilder)
        val lines = ArrayList<Line>()
        for (raw in text.lineSequence()) {
            val line = raw.trim('\u200E', '\uFEFF', ' ', '\r')
            if (line.isBlank()) continue
            val dated = (bracketed.matchEntire(line) ?: dashed.matchEntire(line))
                ?.let { m -> parseDate(m.groupValues[1])?.let { Line(it, m.groupValues[2].trim(), StringBuilder(m.groupValues[3])) } }
            val entry = dated
                ?: if (lines.none { it.time != null }) plain.matchEntire(line)?.let { Line(null, it.groupValues[1].trim(), StringBuilder(it.groupValues[2])) } else null
            if (entry != null) lines += entry else lines.lastOrNull()?.body?.append('\n')?.append(line)
        }
        // Undated transcripts keep their order: one minute apart, ending at the import time.
        val messages = lines.mapIndexed { i, l ->
            RawMessage(isMe(l.sender), l.sender, l.body.toString(), l.time ?: (now - (lines.size - i) * 60_000L))
        }
        return Transcript(messages, messages.map { it.sender }.distinct())
    }

    fun isMe(name: String) = name.trim().lowercase() in setOf("me", "you", "myself")

    fun parseCsv(text: String, now: Long): List<ParsedThread> {
        val rows = csvRows(text)
        require(rows.size > 1) { "This CSV file has no rows." }
        val header = rows.first().map { it.trim().trim('\uFEFF').lowercase() }
        fun col(vararg names: String) = header.indexOfFirst { it in names }
        val body = col("body", "message", "text", "content", "message body")
        require(body >= 0) { "This CSV needs a column named body, message or text." }
        val date = col("date", "timestamp", "time", "datetime", "date time")
        val address = col("address", "phone", "number", "phone number", "contact number")
        val name = col("contact_name", "contact", "contact name", "name")
        val sender = col("sender", "from")
        val type = col("type", "direction", "folder", "message type")
        fun List<String>.at(i: Int) = getOrNull(i)?.trim().orEmpty()
        return rows.drop(1).mapIndexedNotNull { i, r ->
            if (r.at(body).isBlank()) return@mapIndexedNotNull null
            val direction = r.at(type).lowercase()
            val mine = direction in setOf("2", "sent", "outgoing", "outbox", "out") || isMe(r.at(sender))
            val number = r.at(address)
            val who = r.at(name).ifBlank { if (mine) "" else r.at(sender) }
            Triple(number, who, RawMessage(mine, number.ifBlank { r.at(sender) }, r.at(body), parseDate(r.at(date)) ?: (now - (rows.size - i) * 60_000L)))
        }.let { items ->
            // Sent rows in a two-person file often name only "Me", so attach them to the one other person.
            val only = items.filter { it.first.isBlank() }.map { it.second }.filter { it.isNotBlank() }.distinct().singleOrNull()
            items.groupBy { (n, w, _) -> n to if (n.isBlank()) w.ifBlank { only ?: "Imported chat" } else "" }.map { (k, v) ->
                val title = k.second.ifBlank { v.firstOrNull { it.second.isNotBlank() }?.second.orEmpty() }
                ParsedThread(RawThread(listOf(k.first).filter { it.isNotBlank() }, title, true), v.map { it.third })
            }
        }
    }

    private fun csvRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        fun endRow() {
            row += cell.toString(); cell.clear()
            if (row.any { it.isNotBlank() }) rows += row
            row = ArrayList()
        }
        while (i < text.length) {
            val ch = text[i]
            when {
                quoted && ch == '"' && text.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                quoted -> cell.append(ch)
                ch == ',' -> { row += cell.toString(); cell.clear() }
                ch == '\n' -> endRow()
                ch != '\r' -> cell.append(ch)
            }
            i++
        }
        endRow()
        return rows
    }
}

/**
 * Drops the contents of data="..." attributes. Backups embed photos and videos there as base64, and the
 * XML parser would otherwise hold each one in memory.
 */
class MediaStrippingReader(source: Reader) : FilterReader(source.buffered(1 shl 16)) {
    private val marker = " data=\""
    private var matched = 0
    private var skipping = false

    override fun read(): Int {
        while (true) {
            val c = `in`.read()
            if (c == -1) return -1
            if (skipping) {
                if (c != '"'.code) continue
                skipping = false
                return c
            }
            matched = when {
                c == marker[matched].code -> matched + 1
                c == marker[0].code -> 1
                else -> 0
            }
            if (matched == marker.length) { matched = 0; skipping = true }
            return c
        }
    }

    override fun read(buf: CharArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        var n = 0
        while (n < len) {
            val c = read()
            if (c == -1) break
            buf[off + n++] = c.toChar()
        }
        return if (n == 0) -1 else n
    }
}
