package com.threadmind.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.threadmind.app.ai.AiEngine
import com.threadmind.app.ai.AiException
import com.threadmind.app.ai.AiRequest
import com.threadmind.app.ai.SearchService
import com.threadmind.app.data.RawMessage
import com.threadmind.app.data.RawThread
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Answers like a small model would, and refuses oversized prompts so the shrink-and-split paths run. */
class FakeEngine(private val hardLimit: Int = 9000) : AiEngine {
    val prompts = ArrayList<String>()
    override suspend fun promptBudget(maxOutputTokens: Int) = 9000
    override fun stream(request: AiRequest): Flow<String> = flow {
        prompts += request.prompt
        if (request.prompt.length > hardLimit) throw AiException(AiException.Kind.TOO_LARGE, "too big")
        val p = request.prompt
        val hit = Regex("""\[(\d+)] .*gate code is (\d+)""").find(p)
        emit(
            when {
                "Write 3 different" in p -> "1) On my way!\n2) Leaving now, see you soon\n3) Running 10 min late, sorry"
                "List up to 12" in p -> "gate, code, entry, pin"
                "Findings:" in p -> hit?.let { "- The gate code is ${it.groupValues[2]} [${it.groupValues[1]}]" } ?: "NONE"
                "Answer:" in p -> hit?.let { "The gate code is ${it.groupValues[2]} [${it.groupValues[1]}]." }
                    ?: Regex("""gate code is \d+ \[\d+]""").find(p)?.let { "The ${it.value}." } ?: "I couldn't find it."
                "otes about" in p -> "SUMMARY: A close friend\nSTYLE: Short and jokey\nFACT: Lives in Calgary\nLIKES: Oat milk lattes\nDATE: Birthday May 21\nOPEN: Return the drill"
                else -> "ok"
            },
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as App
    private val fake = FakeEngine()

    private val alex = RawThread(listOf("+14035550100"), "Alex Rivera", true)
    private val start = System.currentTimeMillis() - 200L * 86_400_000

    @Before fun seed() = runBlocking {
        app.engine = { fake }
        val filler = (0 until 3000).map { RawMessage(it % 2 == 0, "+14035550100", "Message number $it about dinner and work", start + it * 60_000L) }
        val code = RawMessage(false, "+14035550100", "The gate code is 4417, don't lose it", start + 1500 * 60_000L + 500)
        assertEquals(3001, app.store.add(alex, filler + code))
    }

    @Test fun `importing the same messages again adds nothing`() = runBlocking {
        val again = RawMessage(false, "4035550100", "The gate code is 4417, don't lose it", (start + 1500 * 60_000L) / 1000 * 1000 + 999)
        assertEquals(0, app.store.add(RawThread(listOf("(403) 555-0100"), "", false), listOf(again.copy(timestamp = start + 1500 * 60_000L + 500))))
        assertEquals(1, app.db.dao().allThreads().size)
        assertEquals(3001, app.db.dao().allThreads().single().messageCount)
    }

    @Test fun `quick search finds and cites the buried message`() = runBlocking {
        val r = SearchService(app.db.dao()) { fake }.instant("What was the gate code?", 1).last()
        assertTrue(r.finished && r.error == null)
        assertTrue("4417" in r.answer)
        assertEquals("The gate code is 4417, don't lose it", r.citations.single().second.body)
    }

    @Test fun `full sweep reads everything and survives an engine smaller than it claimed`() = runBlocking {
        val small = FakeEngine(hardLimit = 4000)
        val r = SearchService(app.db.dao()) { small }.sweep("What was the gate code?", listOf(1), 0).last()
        assertTrue(r.error.orEmpty(), r.finished && r.error == null)
        assertEquals(0, r.skipped)
        assertEquals(r.total, r.done)
        assertEquals("The gate code is 4417, don't lose it", r.citations.single().second.body)
        val sent = small.prompts.filter { it.length <= 4000 }.joinToString("\n")
        assertTrue((0 until 3000).all { "Message number $it about" in sent })
    }

    private fun waitFor(text: String) = ui.waitUntil(20_000) { ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        ui.waitForIdle()
        val view = ui.activity.window.decorView as View
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `whole app walkthrough`() {
        waitFor("Welcome to ThreadMind"); shot("1-welcome")
        ui.onNodeWithText("Continue without messages").performScrollTo().performClick()
        waitFor("Alex Rivera"); shot("2-threads")
        ui.onNodeWithText("Alex Rivera").performClick()
        waitFor("Draft replies")
        ui.onNodeWithText("Draft replies").performScrollTo().performClick()
        waitFor("On my way!"); shot("3-reply")
        ui.onNodeWithText("Search").performClick()
        waitFor("Ask about this conversation")
        ui.onNode(hasSetTextAction()).performTextInput("What was the gate code?")
        ui.onNode(hasText("Search") and hasClickAction() and isEnabled() and !isSelectable()).performClick()
        waitFor("The gate code is 4417 ["); shot("4-search")
        ui.onNodeWithText("The gate code is 4417, don't lose it").performClick()
        waitFor("Message number 1500 about"); shot("5-jump")
        ui.onNodeWithText("The gate code is 4417, don't lose it").assertExists()
        ui.onNodeWithText("Profile").performClick()
        ui.onNodeWithText("Build profile").performClick()
        waitFor("A close friend"); shot("6-profile")
        assertNotNull(runBlocking { app.db.dao().profile(1).first() })
    }
}
