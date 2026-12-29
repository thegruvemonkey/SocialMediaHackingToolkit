package com.threadmind.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.threadmind.app.data.RawMessage
import com.threadmind.app.data.RawThread
import com.threadmind.app.keyboard.KeyboardScreen
import com.threadmind.app.keyboard.KeyboardService
import com.threadmind.app.ui.ThreadMindTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyboardLookTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        ui.waitForIdle()
        val view = ui.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        ui.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun walk(name: String) {
        val app = ApplicationProvider.getApplicationContext<Application>() as App
        app.engine = { FakeEngine() }
        runBlocking { app.store.add(RawThread(listOf("+14035550100"), "Alex Rivera", true), listOf(RawMessage(false, "+14035550100", "Are you close?", System.currentTimeMillis()))) }
        val service = Robolectric.buildService(KeyboardService::class.java).get()
        app.keyboard.onShown(true)
        ui.runOnUiThread { ui.activity.setContent { ThreadMindTheme { KeyboardScreen(service) } } }
        // waitUntil doesn't always run Android's own message queue, which this first load needs.
        val end = System.currentTimeMillis() + 10_000
        while (app.keyboard.person == null && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        listOf("q", "p", "Space", "Delete", "Shift", "Enter", "Switch keyboard").forEach { ui.onNodeWithContentDescription(it).assertHasClickAction() }
        shot("$name-keys")
        ui.onNodeWithContentDescription("Letters and symbols").performClick()
        ui.onNodeWithContentDescription("@").assertExists()
        ui.onNodeWithText("✦ Reply").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("On my way!").fetchSemanticsNodes().isNotEmpty() }
        shot("$name-reply")
        app.keyboard.close()
    }

    @Test @Config(sdk = [35], qualifiers = "w412dp-h360dp-420dpi") fun `keys and drafts in light`() = walk("kb-light")
    @Test @Config(sdk = [35], qualifiers = "w412dp-h360dp-night-420dpi") fun `keys and drafts in dark`() = walk("kb-dark")
}
