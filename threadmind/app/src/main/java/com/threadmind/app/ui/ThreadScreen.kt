package com.threadmind.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.threadmind.app.MainViewModel
import com.threadmind.app.SearchState
import com.threadmind.app.ThreadTab
import com.threadmind.app.ai.Tone
import com.threadmind.app.ai.formatStamp
import com.threadmind.app.data.MessageEntity

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadScreen(vm: MainViewModel, snackbar: @Composable () -> Unit) {
    val t = vm.thread ?: return
    Scaffold(
        snackbarHost = snackbar,
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { IconButton(vm::closeThread) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                )
                PrimaryTabRow(vm.threadTab.ordinal) {
                    ThreadTab.entries.forEach { tab -> Tab(vm.threadTab == tab, { vm.threadTab = tab }, text = { Text(tab.label, maxLines = 1) }) }
                }
            }
        },
    ) { pad ->
        val m = Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()
        when (vm.threadTab) {
            ThreadTab.REPLY -> Column(m.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
                Text("Reply to the last", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5, 15, 30).forEach { n -> FilterChip(vm.contextCount == n, { vm.setContext(n) }, { Text("$n messages") }, Modifier.heightIn(min = 48.dp)) }
                }
                Column { vm.contextMessages.takeLast(3).forEach { Bubble(it, showSender = t.isGroup) } }
                ReplyStudio(vm, t.addressList, enabled = vm.contextMessages.isNotEmpty())
            }
            ThreadTab.SEARCH -> SearchPanel(vm, global = false, m)
            ThreadTab.PROFILE -> ProfilePanel(vm, m)
            ThreadTab.MESSAGES -> MessagesPanel(vm, t.isGroup, m)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickReplyScreen(vm: MainViewModel, snackbar: @Composable () -> Unit) {
    val q = vm.quick ?: return
    Scaffold(
        snackbarHost = snackbar,
        topBar = { TopAppBar(title = { Text("Quick reply") }, navigationIcon = { IconButton(vm::closeQuick) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } }) },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            if (q.reading) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Reading the screenshot…", style = MaterialTheme.typography.bodySmall) }
            q.error?.let { ErrorPanel(it, null) }
            OutlinedTextField(q.text, vm::editQuick, Modifier.fillMaxWidth(), label = { Text("Conversation") }, minLines = 4, maxLines = 12, readOnly = q.reading)
            ReplyStudio(vm, emptyList(), enabled = q.text.isNotBlank() && !q.reading)
        }
    }
}

@Composable
private fun ReplyStudio(vm: MainViewModel, addresses: List<String>, enabled: Boolean) {
    val context = LocalContext.current
    val s = vm.replyState
    var refining by remember { mutableStateOf<Int?>(null) }
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
        Tone.entries.forEach { t -> FilterChip(vm.tone == t, { vm.tone = t }, { Text(t.label) }, Modifier.heightIn(min = 48.dp)) }
    }
    OutlinedTextField(vm.steer, { vm.steer = it }, Modifier.fillMaxWidth(), label = { Text("What should it say? (optional)") }, placeholder = { Text("say I'm 10 min late") }, singleLine = true)
    Button(vm::draftReplies, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = enabled && !s.running) {
        Icon(Icons.Rounded.AutoAwesome, null); Text(if (s.running) "Writing…" else if (s.drafts.isEmpty()) "Draft replies" else "Draft again", Modifier.padding(start = 8.dp))
    }
    if (s.running && s.drafts.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
    s.error?.let { ErrorPanel(it, vm::draftReplies) }
    s.drafts.forEachIndexed { i, draft ->
        Panel {
            SelectionContainer { Text(draft, style = MaterialTheme.typography.bodyLarge) }
            if (s.refining == i) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            val ready = !s.running && s.refining == null
            Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                if (addresses.isNotEmpty()) FilledTonalButton({ if (!openInMessages(context, addresses, draft)) vm.snack("No messaging app found") }, enabled = ready) { Text("Open in Messages") }
                TextButton({ copyText(context, draft); vm.snack("Copied") }, enabled = ready) { Text("Copy") }
                TextButton({ refining = i }, enabled = ready) { Text("Refine") }
            }
        }
    }
    refining?.let { i ->
        var change by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { refining = null },
            title = { Text("Change this draft") },
            text = { OutlinedTextField(change, { change = it }, placeholder = { Text("shorter, add a question…") }) },
            confirmButton = { TextButton({ vm.refine(i, change); refining = null }, enabled = change.isNotBlank()) { Text("Rewrite") } },
            dismissButton = { TextButton({ refining = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun SearchPanel(vm: MainViewModel, global: Boolean, modifier: Modifier) {
    val s = if (global) vm.globalSearch else vm.threadSearch
    fun set(new: SearchState) { if (global) vm.globalSearch = new else vm.threadSearch = new }
    val open = { m: MessageEntity -> vm.openThread(m.threadId, ThreadTab.MESSAGES, m.id) }
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            OutlinedTextField(
                s.question, { set(s.copy(question = it)) }, Modifier.fillMaxWidth(),
                label = { Text(if (global) "Ask about any conversation" else "Ask about this conversation") }, placeholder = { Text("What was the gate code?") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { vm.runSearch(global) }), singleLine = true,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!s.deep, { set(s.copy(deep = false)) }, { Text("Quick search") }, Modifier.heightIn(min = 48.dp), enabled = !s.running)
                FilterChip(s.deep, { set(s.copy(deep = true)) }, { Text("Read everything") }, Modifier.heightIn(min = 48.dp), enabled = !s.running)
            }
            if (s.deep) {
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    RANGES.forEach { (label, months) -> FilterChip(s.months == months, { set(s.copy(months = months)) }, { Text(label) }, Modifier.heightIn(min = 48.dp), enabled = !s.running) }
                }
                Text("Reads every message in order, so long histories can take many minutes. Keep ThreadMind open.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            if (s.running) FilledTonalButton(vm::stopSearch, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Stop") }
            else Button({ vm.runSearch(global) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = s.question.isNotBlank()) { Text("Search") }
        }
        val r = s.result ?: return@LazyColumn
        if (s.running) item {
            if (s.deep) KeepScreenOn()
            if (r.total > 0) LinearProgressIndicator({ r.done.toFloat() / r.total }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(r.status, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
        }
        r.error?.let { e -> item { ErrorPanel(e) { vm.runSearch(global) } } }
        if (r.answer.isNotBlank()) item {
            Panel {
                if (s.running && s.deep) Text("Found so far", style = MaterialTheme.typography.titleSmall)
                SelectionContainer { Text(r.answer.replace("**", ""), style = MaterialTheme.typography.bodyLarge) }
            }
        }
        if (r.skipped > 0) item { Text("The AI couldn't read ${r.skipped} part(s), so this may be incomplete.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (r.citations.isNotEmpty()) {
            item { Text("From your messages", style = MaterialTheme.typography.titleSmall) }
            items(r.citations, key = { "c${it.first}" }) { (n, m) -> Quote("[$n] ", m) { open(m) } }
        } else if (r.finished && r.related.isNotEmpty()) {
            item { Text("Closest matches", style = MaterialTheme.typography.titleSmall) }
            items(r.related, key = { "r${it.id}" }) { m -> Quote("", m) { open(m) } }
        }
    }
}

@Composable
private fun Quote(prefix: String, m: MessageEntity, onClick: () -> Unit) {
    Panel(Modifier.clickable(onClickLabel = "Show in conversation", onClick = onClick)) {
        Text("$prefix${m.sender} · ${formatStamp(m.timestamp)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(m.body, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 5, overflow = TextOverflow.Ellipsis)
    }
}

val RANGES = listOf("3 months" to 3, "1 year" to 12, "3 years" to 36, "All" to 0)

@Composable
private fun MessagesPanel(vm: MainViewModel, group: Boolean, modifier: Modifier) {
    val state = rememberLazyListState()
    LaunchedEffect(vm.thread?.id, vm.highlight) {
        val list = vm.messages
        if (list.isEmpty()) return@LaunchedEffect
        val at = vm.highlight?.let { h -> list.indexOfFirst { it.id == h } } ?: list.size
        state.scrollToItem((at - 1).coerceAtLeast(0))
    }
    LazyColumn(modifier, state, PaddingValues(16.dp)) {
        item(key = "older") { if (vm.moreBefore) TextButton({ vm.loadOlder() }, Modifier.fillMaxWidth()) { Text("Load older") } }
        items(vm.messages, key = { it.id }) { Bubble(it, it.id == vm.highlight, group) }
        item(key = "newer") { if (vm.moreAfter) TextButton({ vm.loadNewer() }, Modifier.fillMaxWidth()) { Text("Load newer") } }
    }
}
