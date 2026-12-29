package com.threadmind.app.keyboard

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.emoji2.emojipicker.EmojiPickerView
import com.threadmind.app.ai.Tone
import com.threadmind.app.ai.formatStamp

private val LETTERS = listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm")
private val SYMBOLS = listOf("1234567890", "@#$%&-+()/", "*\"':;!?=_", "~`|{}[]")
private val MORE = listOf("1234567890", "€£¥¢^°©®™§", "\\<>•√π÷×¶", "…–—¿¡«»")
private val PANEL_HEIGHT = 250.dp

@Composable
fun KeyboardScreen(k: KeyboardService) {
    val c = k.controller
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainer).navigationBarsPadding()) {
        if (!k.isPrivate) Toolbar(k)
        when (c.panel) {
            Panel.NONE -> { if (!k.isPrivate) Suggestions(k); Keys(k) }
            Panel.SEARCH -> if (c.found == null) { QuestionBox(c); Keys(k) } else Scrolling { Found(k) }
            Panel.REPLY -> Scrolling { Reply(k) }
            Panel.REWRITE -> Scrolling { Rewrite(k) }
            Panel.PROFILE -> Scrolling { Profile(k) }
            Panel.PEOPLE -> Scrolling { People(k) }
            Panel.EMOJI -> AndroidView(
                { ctx -> EmojiPickerView(ctx).apply { emojiGridColumns = 9; setOnEmojiPickedListener { k.insert(it.emoji) } } },
                Modifier.fillMaxWidth().height(PANEL_HEIGHT),
            )
        }
    }
}

@Composable
private fun Toolbar(k: KeyboardService) {
    val c = k.controller
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) { Tools(k) }
        FilterChip(c.panel == Panel.EMOJI, { c.open(Panel.EMOJI) }, { Text("🙂") }, Modifier.semantics { contentDescription = "Emoji" })
    }
}

@Composable
private fun Tools(k: KeyboardService) {
    val c = k.controller
    if (c.panel != Panel.NONE) TextButton(c::close) { Text("⌨ Keys") }
    if (c.needsSetup) AssistChip(k::openApp, { Text("Set up ThreadMind") })
    else c.person?.let { p -> AssistChip({ c.open(Panel.PEOPLE) }, { Text("${p.title.take(16)} ▾") }) }
    fun has(p: Panel) = c.panel == p
    if (c.person != null) {
        FilterChip(has(Panel.REPLY), { c.open(Panel.REPLY); if (c.panel == Panel.REPLY) c.draft(c.tone, k.typedText()) }, { Text("✦ Reply") })
        FilterChip(has(Panel.SEARCH), { c.open(Panel.SEARCH) }, { Text("Search") })
    }
    FilterChip(has(Panel.REWRITE), { c.open(Panel.REWRITE) }, { Text("Rewrite") })
    if (c.person != null) FilterChip(has(Panel.PROFILE), { c.open(Panel.PROFILE) }, { Text("Profile") })
}

@Composable
private fun Scrolling(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().height(PANEL_HEIGHT).verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Drafts(k: KeyboardService, onRetry: () -> Unit) {
    val d = k.controller.drafts
    if (d.running) LinearProgressIndicator(Modifier.fillMaxWidth())
    d.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium); TextButton(onRetry) { Text("Retry") } }
    d.drafts.forEach { text -> Item(text, enabled = !d.running, label = "Put in message box") { k.useDraft(text) } }
}

@Composable
private fun Item(text: String, caption: String? = null, enabled: Boolean = true, label: String? = null, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(enabled, label, onClick = onClick)) {
        Column(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 12.dp)) {
            caption?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary) }
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Reply(k: KeyboardService) {
    val c = k.controller
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        Tone.entries.forEach { t -> FilterChip(c.tone == t, { c.draft(t, k.typedText()) }, { Text(t.label) }) }
    }
    Drafts(k) { c.draft(c.tone, k.typedText()) }
    Text("Tip: type a hint first, like \"running late\", and drafts will say that.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val CHANGES = listOf(
    "Fix mistakes" to "Fix spelling, grammar and punctuation only", "Shorter" to "Make it shorter", "Friendlier" to "Make it warmer and friendlier",
    "Professional" to "Make it polite and professional", "Funnier" to "Make it playful and funny",
)

@Composable
private fun Rewrite(k: KeyboardService) {
    var last by remember { mutableStateOf(CHANGES.first().second) }
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        CHANGES.forEach { (label, change) -> AssistChip({ last = change; k.controller.rewrite(change, k.typedText()) }, { Text(label) }) }
    }
    Drafts(k) { k.controller.rewrite(last, k.typedText()) }
}

@Composable
private fun QuestionBox(c: KeyboardController) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(
            if (c.question.isEmpty()) "Ask about ${c.person?.title.orEmpty()}, then press enter" else c.question + "|",
            Modifier.padding(14.dp, 10.dp), maxLines = 2, overflow = TextOverflow.StartEllipsis,
            color = if (c.question.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun Found(k: KeyboardService) {
    val f = k.controller.found ?: return
    if (!f.finished) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(f.status, style = MaterialTheme.typography.bodySmall) }
    f.error?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(k.controller::ask) { Text("Retry") } }
    if (f.answer.isNotBlank()) Text(f.answer.replace("**", ""), style = MaterialTheme.typography.bodyLarge)
    if (f.finished) {
        val quotes = f.citations.map { it.second }.ifEmpty { f.related.take(5) }
        if (quotes.isNotEmpty()) Text("Tap a message to insert its text", style = MaterialTheme.typography.bodySmall)
        quotes.forEach { m -> Item(m.body, "${m.sender} · ${formatStamp(m.timestamp)}", label = "Insert") { k.insert(m.body); k.controller.close() } }
        TextButton({ k.controller.open(Panel.SEARCH); k.controller.open(Panel.SEARCH) }) { Text("Ask something else") }
    }
}

@Composable
private fun Profile(k: KeyboardService) {
    val p = k.controller.profile
    if (p == null) Text("No profile for ${k.controller.person?.title} yet. Build one in the ThreadMind app.") else {
        if (p.summary.isNotBlank()) Text(p.summary, style = MaterialTheme.typography.bodyLarge)
        listOf("Open loops" to p.openLoops, "Important dates" to p.dates, "Key facts" to p.facts, "Preferences" to p.preferences).forEach { (title, items) ->
            if (items.isNotEmpty()) { Text(title, style = MaterialTheme.typography.titleSmall); items.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) } }
        }
    }
    TextButton(k::openApp) { Text("Open ThreadMind") }
}

@Composable
private fun People(k: KeyboardService) {
    Text("Who are you texting?", style = MaterialTheme.typography.titleSmall)
    k.controller.people.forEach { t -> Item(t.title, t.snippet.take(60)) { k.controller.choose(t) } }
}

@Composable
private fun Suggestions(k: KeyboardService) {
    Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
        k.suggestions.forEach { w ->
            Box(Modifier.weight(1f).fillMaxHeight().clickable { k.pickSuggestion(w) }, Alignment.Center) { Text(w, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

// ---- Keys --------------------------------------------------------------------------------------------------------

@Composable
private fun Keys(k: KeyboardService) {
    var page by remember { mutableStateOf(0) }
    var lastShift by remember { mutableStateOf(0L) }
    val rows = listOf(LETTERS, SYMBOLS, MORE)[page]
    val upper = k.shift != Shift.OFF && page == 0
    val special = MaterialTheme.colorScheme.secondaryContainer
    Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp).padding(bottom = 4.dp)) {
        rows.take(3).forEachIndexed { i, row ->
            Row(Modifier.fillMaxWidth().height(if (i == 0) 44.dp else 52.dp)) {
                if (row.length == 9) Box(Modifier.weight(0.5f))
                row.forEach { ch -> Key(if (upper) ch.uppercase() else ch.toString()) { k.type(ch.toString()) } }
                if (row.length == 9) Box(Modifier.weight(0.5f))
            }
        }
        Row(Modifier.fillMaxWidth().height(52.dp)) {
            if (page == 0) Key(if (k.shift == Shift.LOCKED) "⇪" else "⇧", 1.5f, if (k.shift != Shift.OFF) MaterialTheme.colorScheme.primaryContainer else special, "Shift") {
                val now = System.currentTimeMillis()
                k.toggleShift(now - lastShift < 350)
                lastShift = now
            } else Key(if (page == 1) "=\\<" else "?123", 1.5f, special, "More symbols") { page = 3 - page }
            rows[3].forEach { ch -> Key(if (upper) ch.uppercase() else ch.toString()) { k.type(ch.toString()) } }
            Key("⌫", 1.5f, special, "Delete", repeats = true) { k.backspace() }
        }
        Row(Modifier.fillMaxWidth().height(52.dp)) {
            Key(if (page == 0) "?123" else "ABC", 1.5f, special, "Letters and symbols") { page = if (page == 0) 1 else 0 }
            Key("🌐", 1f, special, "Switch keyboard", onLong = k::pickKeyboard) { k.nextKeyboard() }
            Key(",") { k.type(",") }
            Key("ThreadMind", 4f, label = "Space", onDrag = k::moveCursor, faint = true) { k.space() }
            Key(".") { k.type(".") }
            Key(if (k.controller.askingQuestion) "Ask" else k.enterLabel, 1.5f, MaterialTheme.colorScheme.primaryContainer, "Enter") { k.enter() }
        }
    }
}

/**
 * One key. Letters act on touch-down so fast, overlapping taps all count. The touch area reaches the neighbouring keys,
 * leaving no dead gaps. Keys with a long-press or drag act on release instead.
 */
@Composable
private fun RowScope.Key(
    text: String, weight: Float = 1f, color: Color = MaterialTheme.colorScheme.surfaceBright, label: String = text,
    repeats: Boolean = false, faint: Boolean = false, onLong: (() -> Unit)? = null, onDrag: ((Int) -> Unit)? = null, onPress: () -> Unit,
) {
    val view = LocalView.current
    val press by rememberUpdatedState(onPress)
    var down by remember { mutableStateOf(false) }
    Box(
        Modifier.weight(weight).fillMaxHeight()
            .clearAndSetSemantics { contentDescription = label; role = Role.Button; onClick { press(); true } }
            .pointerInput(Unit) {
                val step = 12.dp.toPx()
                awaitEachGesture {
                    val start = awaitFirstDown()
                    start.consume()
                    down = true
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    val onRelease = onLong != null || onDrag != null
                    if (!onRelease) press()
                    var used = false
                    var moved = 0
                    // A deadline, not a pause: a finger is never quite still, and movement must not restart the wait.
                    var due = SystemClock.uptimeMillis() + 400
                    try {
                        while (true) {
                            val event = if (repeats || (onLong != null && !used)) withTimeoutOrNull((due - SystemClock.uptimeMillis()).coerceAtLeast(1)) { awaitPointerEvent() } else awaitPointerEvent()
                            if (event == null) {
                                if (repeats) { press(); due = SystemClock.uptimeMillis() + 50 } else { used = true; onLong?.invoke() }
                                continue
                            }
                            val change = event.changes.firstOrNull { it.id == start.id } ?: break
                            if (onDrag != null) {
                                val now = ((change.position.x - start.position.x) / step).toInt()
                                if (now != moved) { onDrag(now - moved); moved = now; used = true }
                            }
                            if (change.changedToUp()) { change.consume(); if (onRelease && !used) press(); break }
                            if (!change.pressed) break
                        }
                    } finally { down = false }
                }
            }
            .padding(2.5.dp),
        Alignment.Center,
    ) {
        val fill = if (down) MaterialTheme.colorScheme.primaryContainer else color
        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(fill), Alignment.Center) {
            Text(text, fontSize = if (faint) 13.sp else if (text.length > 1) 14.sp else 22.sp, maxLines = 1, color = if (faint && !down) MaterialTheme.colorScheme.onSurfaceVariant else contentColorFor(fill))
        }
    }
}
