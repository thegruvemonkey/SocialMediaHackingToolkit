package com.threadmind.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.threadmind.app.MainViewModel
import com.threadmind.app.Tab
import com.threadmind.app.ThreadTab
import com.threadmind.app.data.ThreadEntity

private val Tab.label get() = when (this) { Tab.THREADS -> "Threads"; Tab.SEARCH -> "Search"; Tab.PROFILES -> "Profiles"; Tab.SETTINGS -> "Settings" }
private val Tab.icon: ImageVector get() = when (this) {
    Tab.THREADS -> Icons.Rounded.Forum; Tab.SEARCH -> Icons.Rounded.Search; Tab.PROFILES -> Icons.Rounded.Contacts; Tab.SETTINGS -> Icons.Rounded.Settings
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(vm: MainViewModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) {
        vm.snacks.collect { s ->
            if (snackbar.showSnackbar(s.text, s.action, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) s.run()
        }
    }
    val host = @Composable { SnackbarHost(snackbar) }
    when {
        vm.quick != null -> { BackHandler { vm.closeQuick() }; QuickReplyScreen(vm, host) }
        !vm.onboarded -> OnboardingScreen(vm, host)
        vm.thread != null -> { BackHandler { vm.closeThread() }; ThreadScreen(vm, host) }
        else -> {
            BackHandler(vm.tab != Tab.THREADS) { vm.tab = Tab.THREADS }
            Scaffold(
                snackbarHost = host,
                topBar = {
                    TopAppBar(
                        title = { Text(if (vm.tab == Tab.THREADS) "ThreadMind" else vm.tab.label) },
                        actions = { if (vm.tab == Tab.THREADS) ImportActions(vm) },
                    )
                },
                bottomBar = {
                    NavigationBar {
                        Tab.entries.forEach { t ->
                            NavigationBarItem(vm.tab == t, { vm.tab = t }, { Icon(t.icon, null) }, label = { Text(t.label) })
                        }
                    }
                },
            ) { pad ->
                val m = Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()
                when (vm.tab) {
                    Tab.THREADS -> ThreadsTab(vm, m)
                    Tab.SEARCH -> SearchPanel(vm, global = true, m)
                    Tab.PROFILES -> ProfilesTab(vm, m)
                    Tab.SETTINGS -> SettingsTab(vm, m)
                }
            }
        }
    }
    TranscriptDialog(vm)
}

@Composable
private fun ImportActions(vm: MainViewModel) {
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importFile) }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::openScreenshot) }
    IconButton({ photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Icon(Icons.Rounded.Image, "Reply to a screenshot") }
    IconButton({ file.launch(arrayOf("*/*")) }) { Icon(Icons.Rounded.FileOpen, "Import a backup or transcript") }
    IconButton({ vm.sync() }, enabled = !vm.syncing && vm.access.sms) { Icon(Icons.Rounded.Refresh, "Check for new messages") }
}

@Composable
private fun ThreadsTab(vm: MainViewModel, modifier: Modifier) {
    val threads by vm.threads.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf("") }
    val shown = threads.orEmpty().filter { it.title.contains(filter, true) || it.addresses.contains(filter) }
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 24.dp)) {
        if (vm.syncing || vm.importing) item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if (vm.importing) "Importing…" else vm.syncStatus.ifEmpty { "Checking for messages…" }, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (vm.tipVisible && vm.access.sms && !vm.syncing) item {
            Panel(Modifier.padding(16.dp)) {
                Text("Some chats may be missing", style = MaterialTheme.typography.titleMedium)
                Text("Android 17 hides end-to-end encrypted RCS chats from every app except your default messaging app.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
                Row { TextButton({ vm.tab = Tab.SETTINGS }) { Text("How to add them") }; TextButton(vm::dismissTip) { Text("Dismiss") } }
            }
        }
        if (threads?.isNotEmpty() == true) item {
            OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), placeholder = { Text("Find a person or number") }, singleLine = true, shape = MaterialTheme.shapes.extraLarge, leadingIcon = { Icon(Icons.Rounded.Search, null) })
        }
        items(shown, key = { it.id }) { ThreadRow(it) { vm.openThread(it.id) } }
        if (threads?.isEmpty() == true && !vm.syncing && !vm.importing) item {
            if (vm.access.sms) EmptyState("No messages yet", "Import an SMS Backup & Restore file, a text transcript or a CSV with the folder button above.")
            else EmptyState("Connect your messages", "Allow message access to load your conversations, or import a backup with the folder button above.") {
                Button({ vm.tab = Tab.SETTINGS }) { Text("Open setup") }
            }
        }
    }
}

@Composable
private fun ThreadRow(t: ThreadEntity, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
    ) {
        Avatar(t.title)
        Column(Modifier.weight(1f)) {
            Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.snippet, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(shortTime(t.lastTimestamp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("%,d".format(t.messageCount), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
private fun ProfilesTab(vm: MainViewModel, modifier: Modifier) {
    val profiles by vm.profiles.collectAsStateWithLifecycle()
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (profiles.isEmpty()) item { EmptyState("No profiles yet", "Open a conversation and use its Profile tab to build one from your message history.") }
        items(profiles, key = { it.threadId }) { p ->
            Panel(Modifier.clickable { vm.openThread(p.threadId, ThreadTab.PROFILE) }) {
                Text(p.title, style = MaterialTheme.typography.titleMedium)
                if (p.summary.isNotBlank()) Text(p.summary, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(if (p.savedToContactAt > 0) "Saved to contact ${shortTime(p.savedToContactAt)}" else "Not saved to a contact yet", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TranscriptDialog(vm: MainViewModel) {
    val t = vm.pendingTranscript?.transcript ?: return
    val known = t.messages.any { it.fromMe }
    AlertDialog(
        onDismissRequest = vm::cancelTranscript,
        title = { Text(if (known) "Import ${t.messages.size} messages?" else "Which one is you?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Found ${t.messages.size} messages from ${t.senders.take(6).joinToString(", ")}.")
                if (!known) t.senders.take(6).forEach { s -> OutlinedButton({ vm.importTranscript(s) }, Modifier.fillMaxWidth()) { Text(s) } }
            }
        },
        confirmButton = { TextButton({ vm.importTranscript(null) }) { Text(if (known) "Import" else "None of these") } },
        dismissButton = { TextButton(vm::cancelTranscript) { Text("Cancel") } },
    )
}
