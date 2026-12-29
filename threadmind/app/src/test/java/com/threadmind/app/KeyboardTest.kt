package com.threadmind.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.threadmind.app.ai.AiEngine
import com.threadmind.app.ai.AiException
import com.threadmind.app.ai.AiRequest
import com.threadmind.app.ai.Tone
import com.threadmind.app.data.RawMessage
import com.threadmind.app.data.RawThread
import com.threadmind.app.keyboard.AiWindowActivity
import com.threadmind.app.keyboard.KeyboardController
import com.threadmind.app.keyboard.Panel
import com.threadmind.app.keyboard.Predictor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeyboardTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as App
    private val fake = FakeEngine()
    private lateinit var keys: KeyboardController

    /** Gemini Nano refuses to run unless one of the app's windows is in front. */
    private val needsWindow = object : AiEngine by fake {
        override fun stream(request: AiRequest): Flow<String> =
            if (keys.window == null) flow { throw AiException(AiException.Kind.BACKGROUND, "not in front") } else fake.stream(request)
    }

    @Before fun seed() = runBlocking<Unit> {
        app.engine = { fake }
        keys = KeyboardController(app)
        val now = System.currentTimeMillis()
        app.store.add(RawThread(listOf("+14035550100"), "Alex", true), listOf(RawMessage(false, "+14035550100", "The gate code is 4417", now - 5000)))
        app.store.add(RawThread(listOf("+14035550101"), "Sam", true), listOf(RawMessage(false, "+14035550101", "Lunch?", now)))
        keys.onShown(true)
        waitFor { keys.person != null }
    }

    private fun waitFor(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            assertTrue("timed out", System.currentTimeMillis() < end)
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test fun `starts on the latest conversation and keeps a chosen one until the next text box`() {
        assertEquals("Sam", keys.person?.title)
        keys.choose(keys.people.first { it.title == "Alex" })
        keys.onShown(false)
        waitFor { keys.people.size == 2 }
        assertEquals("Alex", keys.person?.title)
    }

    @Test fun `drafts retry behind a window when the AI refuses to run in the background`() {
        app.engine = { needsWindow }
        keys.open(Panel.REPLY)
        keys.draft(Tone.NATURAL, "")
        var intent = shadowOf(app).nextStartedActivity
        waitFor { intent = intent ?: shadowOf(app).nextStartedActivity; intent != null }
        assertEquals(AiWindowActivity::class.java.name, intent!!.component!!.className)
        val window = Robolectric.buildActivity(AiWindowActivity::class.java).create().get()
        keys.window = window
        waitFor { !keys.drafts.running }
        assertEquals("On my way!", keys.drafts.drafts.first())
        assertNull(keys.drafts.error)
        assertTrue(window.isFinishing)
    }

    @Test fun `search from the keyboard retries the same way`() {
        app.engine = { needsWindow }
        keys.choose(keys.people.first { it.title == "Alex" })
        keys.open(Panel.SEARCH)
        assertTrue(keys.askingQuestion)
        keys.question = "gate code"
        keys.ask()
        waitFor { shadowOf(app).nextStartedActivity != null }
        keys.window = Robolectric.buildActivity(AiWindowActivity::class.java).create().get()
        waitFor { keys.found?.finished == true }
        assertTrue(keys.found!!.answer, "4417" in keys.found!!.answer)
    }

    @Test fun `rewrites what was typed even if the AI forgets the number`() {
        keys.open(Panel.REWRITE)
        keys.rewrite("Make it shorter", "I am going to be a bit late")
        waitFor { !keys.drafts.running }
        assertEquals(listOf("ok"), keys.drafts.drafts)
        assertTrue("I am going to be a bit late" in fake.prompts.last())
    }

    @Test fun `suggests words the way this person writes them`() {
        val p = Predictor(List(5) { "See you at Costco tonight. Sounds good to me" } + List(3) { "See you soon" })
        assertEquals(listOf("at", "soon"), p.suggest("see you "))
        assertEquals("Costco", p.suggest("going to cos").first())
        assertEquals("tonight", p.suggest("dinner tonigth").first())
        assertEquals("Sounds", p.suggest("Yes. So").first { it.startsWith("Sou") })
        assertTrue(Predictor(emptyList()).suggest("hel").isEmpty())
    }
}
