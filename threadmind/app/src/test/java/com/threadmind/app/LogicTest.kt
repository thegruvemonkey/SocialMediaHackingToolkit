package com.threadmind.app

import com.threadmind.app.ai.ProfileService
import com.threadmind.app.ai.ReplyService
import com.threadmind.app.ai.SearchService
import com.threadmind.app.ai.windows
import com.threadmind.app.data.ContactNote
import com.threadmind.app.data.Importer
import com.threadmind.app.data.MediaStrippingReader
import com.threadmind.app.data.MessageEntity
import com.threadmind.app.data.ParsedThread
import com.threadmind.app.data.Profile
import com.threadmind.app.data.threadKey
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LogicTest {
    // ---- Contact notes: the one place we write to data the user cares about ----

    @Test fun `note merge keeps the person's own text on both sides`() {
        val first = ContactNote.merge("Met at Dave's wedding\n", ContactNote.block(Profile(summary = "Old"), "2026-01-01"))
        val withTail = "$first\nAllergic to nuts"
        val second = ContactNote.merge(withTail, ContactNote.block(Profile(summary = "New"), "2026-02-02"))
        assertTrue(second.startsWith("Met at Dave's wedding"))
        assertTrue(second.endsWith("Allergic to nuts"))
        assertTrue("New" in second)
        assertFalse("Old" in second)
        assertEquals(1, Regex(Regex.escape(ContactNote.START)).findAll(second).count())
    }

    @Test fun `note merge deletes nothing when the end marker was removed`() {
        val broken = "Mine\n${ContactNote.START}\nold\nmy later note"
        val merged = ContactNote.merge(broken, ContactNote.block(Profile(summary = "New"), "2026-02-02"))
        assertTrue(merged.startsWith(broken))
        // Saving again must only replace the complete block.
        val again = ContactNote.merge(merged, ContactNote.block(Profile(summary = "Newer"), "2026-02-03"))
        assertTrue(again.startsWith(broken))
        assertFalse("New\n" in again)
    }

    // ---- Import ----

    private fun xml(s: String): List<ParsedThread> = runBlocking { buildList { Importer.parseXml(s.reader()) { add(it) } } }

    @Test fun `reads sms, group rcs and emoji from a backup and skips media`() {
        val threads = xml(
            """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
            <smses count="3">
              <sms address="+14035550100" date="1700000000123" type="1" body="Gate code is 4417 &#55357;&#56832;" contact_name="Alex" />
              <sms address="+14035550100" date="1700000060000" type="2" body='He said "ok"' contact_name="Alex" />
              <sms address="+14035550100" date="1700000060000" type="3" body="draft" contact_name="Alex" />
              <mms date="1700000120000" msg_box="1" address="+14035550100~+14035550101" contact_name="Alex, Sam">
                <parts><part ct="image/jpeg" text="null" data="${"QUJD".repeat(5000)}" /><part ct="text/plain" text="Dinner at 7" /></parts>
                <addrs><addr address="+14035550101" type="137" /><addr address="+14035550100" type="151" /></addrs>
              </mms>
            </smses>""",
        )
        assertEquals(2, threads.size)
        assertEquals(listOf("Gate code is 4417 \uD83D\uDE00", "He said \"ok\""), threads[0].messages.map { it.body })
        assertEquals(listOf(false, true), threads[0].messages.map { it.fromMe })
        assertEquals("Dinner at 7", threads[1].messages.single().body)
        assertEquals("+14035550101", threads[1].messages.single().sender)
    }

    @Test fun `media stripping keeps every other byte`() {
        assertEquals("""<p a="1" data="" b="  data"/>""", MediaStrippingReader("""<p a="1" data="AAAA" b="  data"/>""".reader()).readText())
    }

    @Test(expected = IllegalArgumentException::class) fun `rejects other xml`() { xml("<html><body/></html>") }

    @Test fun `reads transcripts`() {
        val t = Importer.parseText("[2024-05-01 14:03] Alex: Hi\nsecond line\n[2024-05-01 14:05] Me: Hello: there", 0)
        assertEquals(listOf("Hi\nsecond line", "Hello: there"), t.messages.map { it.body })
        assertEquals(listOf(false, true), t.messages.map { it.fromMe })
        val whatsapp = Importer.parseText("5/1/24, 2:03 PM - Sam Lee: Yo\n5/1/24, 2:04 PM - Bo: Hey", 0)
        assertEquals(listOf("Sam Lee", "Bo"), whatsapp.senders)
        assertEquals(listOf("Alex", "Me"), Importer.parseText("Alex: hi\nMe: hey", 0).senders)
    }

    @Test fun `reads csv with quotes and keeps sent rows in the same chat`() {
        val t = Importer.parseCsv("date,sender,message\n2024-05-01 14:03,Alex,\"Hi, \"\"you\"\"\"\n2024-05-01 14:04,Me,\"two\nlines\"\n", 0)
        assertEquals(1, t.size)
        assertEquals("Alex", t[0].thread.title)
        assertEquals(listOf("Hi, \"you\"", "two\nlines"), t[0].messages.map { it.body })
    }

    @Test fun `dates parse or are refused, never guessed`() {
        assertEquals(1700000000123, Importer.parseDate("1700000000123"))
        assertNotNull(Importer.parseDate("2024-05-01T14:03:00.123Z"))
        assertNull(Importer.parseDate("next Tuesday"))
        assertNull(Importer.parseDate("2024-05-01 14:03 maybe"))
    }

    @Test fun `phone formats match the same conversation`() {
        assertEquals(threadKey(listOf("+1 (403) 555-0100"), ""), threadKey(listOf("4035550100"), ""))
        assertEquals(threadKey(listOf("4035550100", "4035550101"), ""), threadKey(listOf("+14035550101", "+14035550100"), ""))
    }

    // ---- AI output parsing ----

    @Test fun `parses reply drafts while they stream`() {
        assertEquals(listOf("On my w"), ReplyService.parse("Sure!\n1) On my w"))
        assertEquals(listOf("On my way", "Be there at\n2: 30", "Ok"), ReplyService.parse("1) \"On my way\"\n2. Be there at\n2: 30\n3) Me: Ok"))
    }

    @Test fun `search words are safe for fts`() {
        val words = SearchService.keywords("What restaurants did Sarah's \"friend\" recommended? OR NOT * -x")
        assertTrue(words.containsAll(listOf("restaurant", "sarah", "friend", "recommend")))
        assertTrue(words.all { w -> w.all { it.isLetterOrDigit() } })
    }

    @Test fun `citations only point at messages that were supplied`() {
        val refs = mapOf(1 to msg(1), 2 to msg(2))
        assertEquals(listOf(2, 1), SearchService.cited("Code 4417 [2, 9]. Also [1] and [77].", refs).map { it.first })
    }

    @Test fun `profile notes parse and merge without repeats`() {
        val a = ProfileService.parse("**SUMMARY:** A friend\n- FACT: Works at Shell\nLIKES: none\nchatter\nOPEN: Return drill")
        assertEquals("A friend", a.summary)
        assertEquals(listOf("Works at Shell"), a.facts)
        assertTrue(a.preferences.isEmpty())
        assertEquals(listOf("Works at Shell", "Has a dog"), ProfileService.combine(listOf(a, Profile(facts = listOf("works at shell.", "Has a dog")))).facts)
        assertEquals(a, ProfileService.parse(ProfileService.lines(a)))
    }

    @Test fun `windows cover every message once and in order`() {
        val all = (1L..500).map { msg(it, "word ".repeat((it % 40).toInt() + 1)) }
        val w = windows(all, 2000, 50)
        assertEquals(all, w.flatten())
        assertTrue(w.all { it.size <= 50 })
    }

    private fun msg(id: Long, body: String = "b$id") = MessageEntity(id, 1, false, "Alex", body, id * 1000, "$id")
}
