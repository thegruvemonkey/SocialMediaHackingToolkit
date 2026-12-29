package com.threadmind.app.keyboard

import android.content.Intent
import android.icu.text.BreakIterator
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.threadmind.app.App
import com.threadmind.app.MainActivity
import com.threadmind.app.ui.ThreadMindTheme

enum class Shift { OFF, ONCE, LOCKED }

/** The keyboard. What is typed goes to the current app and is never stored; AI sees it only when a button is tapped. */
class KeyboardService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry

    val controller by lazy { (application as App).keyboard }

    var shift by mutableStateOf(Shift.OFF); private set
    var suggestions by mutableStateOf<List<String>>(emptyList()); private set
    var enterLabel by mutableStateOf("⏎"); private set
    /** Passwords and fields that ask for no learning get plain keys only. */
    var isPrivate by mutableStateOf(false); private set
    private var rawKeys = false
    private var lastSpace = 0L

    override fun onCreate() {
        super.onCreate()
        saved.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    override fun onCreateInputView(): View {
        // Compose looks for its owners at the top of the window.
        window.window!!.decorView.let {
            it.setViewTreeLifecycleOwner(this)
            it.setViewTreeSavedStateRegistryOwner(this)
        }
        return ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent { ThreadMindTheme { KeyboardScreen(this@KeyboardService) } }
        }
    }

    override fun onEvaluateFullscreenMode() = false

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        val kind = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        rawKeys = info.inputType == InputType.TYPE_NULL
        isPrivate = info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0 ||
            (kind == InputType.TYPE_CLASS_TEXT && variation in setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            )) || (kind == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        enterLabel = when (action(info)) {
            EditorInfo.IME_ACTION_SEARCH -> "Search"
            EditorInfo.IME_ACTION_SEND -> "Send"
            EditorInfo.IME_ACTION_GO -> "Go"
            EditorInfo.IME_ACTION_NEXT -> "Next"
            EditorInfo.IME_ACTION_DONE -> "Done"
            else -> "⏎"
        }
        if (isPrivate) controller.close() else controller.onShown(!restarting)
        shift = Shift.OFF
        refresh()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    override fun onDestroy() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        super.onDestroy()
    }

    override fun onUpdateSelection(a: Int, b: Int, c: Int, d: Int, e: Int, f: Int) {
        super.onUpdateSelection(a, b, c, d, e, f)
        refresh()
    }

    private fun refresh() {
        val ic = currentInputConnection
        if (ic == null || controller.askingQuestion) { suggestions = emptyList(); return }
        if (shift != Shift.LOCKED) {
            shift = if (!isPrivate && ic.getCursorCapsMode(currentInputEditorInfo.inputType) != 0) Shift.ONCE else Shift.OFF
        }
        suggestions = if (isPrivate) emptyList() else controller.predictor?.suggest(ic.getTextBeforeCursor(80, 0)?.toString().orEmpty()).orEmpty()
    }

    // ---- Typing ------------------------------------------------------------------------------------------------

    fun type(text: String) {
        val out = if (shift != Shift.OFF) text.uppercase() else text
        if (controller.askingQuestion) controller.question += out
        else if (rawKeys && out.length == 1 && out[0].isDigit()) sendDownUpKeyEvents(KeyEvent.KEYCODE_0 + (out[0] - '0'))
        else currentInputConnection?.commitText(out, 1)
        if (shift == Shift.ONCE) shift = Shift.OFF
    }

    fun space() {
        if (controller.askingQuestion) { controller.question += " "; return }
        val ic = currentInputConnection ?: return
        val now = System.currentTimeMillis()
        val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
        // Two quick spaces end the sentence.
        if (!isPrivate && now - lastSpace < 500 && before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()) {
            ic.beginBatchEdit(); ic.deleteSurroundingText(1, 0); ic.commitText(". ", 1); ic.endBatchEdit()
            lastSpace = 0
        } else { ic.commitText(" ", 1); lastSpace = now }
    }

    fun backspace() {
        if (controller.askingQuestion) { controller.question = controller.question.dropLast(lastCharLength(controller.question)); return }
        val ic = currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) { ic.commitText("", 1); return }
        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        if (rawKeys || before.isEmpty()) sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) else ic.deleteSurroundingText(lastCharLength(before), 0)
    }

    /** Length of the last visible character, so a family emoji goes in one press. */
    private fun lastCharLength(s: String): Int {
        if (s.isEmpty()) return 0
        val it = BreakIterator.getCharacterInstance().apply { setText(s) }
        val end = it.last()
        return end - it.previous().coerceAtLeast(0)
    }

    private fun action(info: EditorInfo) =
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) EditorInfo.IME_ACTION_NONE else info.imeOptions and EditorInfo.IME_MASK_ACTION

    fun enter() {
        if (controller.askingQuestion) { controller.ask(); return }
        val action = action(currentInputEditorInfo)
        if (rawKeys) sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        else if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) currentInputConnection?.performEditorAction(action)
        else currentInputConnection?.commitText("\n", 1)
    }

    fun toggleShift(doubleTap: Boolean) {
        shift = if (doubleTap) Shift.LOCKED else if (shift == Shift.OFF) Shift.ONCE else Shift.OFF
    }

    fun moveCursor(steps: Int) {
        if (controller.askingQuestion) return
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }
    }

    fun pickSuggestion(word: String) {
        val ic = currentInputConnection ?: return
        val part = ic.getTextBeforeCursor(48, 0)?.toString().orEmpty().takeLastWhile { it.isLetter() || it == '\'' }
        ic.beginBatchEdit(); ic.deleteSurroundingText(part.length, 0); ic.commitText("$word ", 1); ic.endBatchEdit()
    }

    // ---- AI ----------------------------------------------------------------------------------------------------

    /** What is in the text box now. It guides drafts and is what gets rewritten. */
    fun typedText(): String = currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString().orEmpty()

    /** Puts a draft in the box in place of what was there. The person still presses send. */
    fun useDraft(text: String) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit()
        ic.performContextMenuAction(android.R.id.selectAll)
        ic.commitText(text, 1)
        ic.endBatchEdit()
        controller.close()
    }

    fun insert(text: String) { currentInputConnection?.commitText(text, 1) }

    fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun nextKeyboard() { if (!switchToPreviousInputMethod() && !switchToNextInputMethod(false)) pickKeyboard() }
    fun pickKeyboard() = getSystemService(InputMethodManager::class.java).showInputMethodPicker()
}
