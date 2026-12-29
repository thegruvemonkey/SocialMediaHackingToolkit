package com.threadmind.app.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.threadmind.app.MainViewModel
import com.threadmind.app.ai.NanoStatus

@Composable
fun OnboardingScreen(vm: MainViewModel, snackbar: @Composable () -> Unit) {
    Scaffold(snackbarHost = snackbar) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            Text("Welcome to ThreadMind", Modifier.padding(top = 24.dp), style = MaterialTheme.typography.headlineMedium)
            Text("Draft replies, search years of texts and keep notes on the people you talk to. The AI runs on this phone, with no key or account.", style = MaterialTheme.typography.bodyLarge)
            AccessPanel(vm)
            KeyboardPanel(vm)
            NanoPanel(vm)
            Button(vm::finishOnboarding, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (vm.access.sms) "Start" else "Continue without messages") }
        }
    }
}

@Composable
fun SettingsTab(vm: MainViewModel, modifier: Modifier) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
        KeyboardPanel(vm)
        AccessPanel(vm)
        NanoPanel(vm)
        CloudPanel(vm)
        Panel {
            Text("Missing chats?", style = MaterialTheme.typography.titleMedium)
            Text(
                "On Android 17, end-to-end encrypted RCS chats are hidden from every app except your default messaging app. There are two ways to add them.",
                Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium,
            )
            Text("1. Import a backup", style = MaterialTheme.typography.titleSmall)
            Text(
                "In SMS Backup & Restore (Play Store), turn on \"Back up as default SMS app\" in Backup Settings, back up, then import the XML file here with the folder button on Threads. Repeats are skipped, so you can do this again any time.",
                Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium,
            )
            Text("2. Unlock them from a computer", style = MaterialTheme.typography.titleSmall)
            Text("With USB debugging on, run this once, then tap Rescan. It isn't an official setting, so an update could remove it.", style = MaterialTheme.typography.bodyMedium)
            val command = "adb shell appops set ${context.packageName} READ_RESTRICTED_MESSAGES allow"
            SelectionContainer { Text(command, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ copyText(context, command); vm.snack("Command copied") }) { Text("Copy command") }
                FilledTonalButton({ vm.sync(full = true) }, enabled = vm.access.sms && !vm.syncing) { Text(if (vm.syncing) "Scanning…" else "Rescan") }
            }
        }
        Panel {
            Text("Your data", style = MaterialTheme.typography.titleMedium)
            Text("Messages, search index and profiles are stored only in this app on this phone. Profiles reach Google only when you save one to a contact.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            TextButton({ confirmDelete = true }) { Text("Delete ThreadMind's data", color = MaterialTheme.colorScheme.error) }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete ThreadMind's data?") },
        text = { Text("This removes its copy of your messages, imports and unsaved profiles. Your real texts and contacts aren't changed.") },
        confirmButton = { TextButton({ confirmDelete = false; vm.deleteEverything() }) { Text("Delete") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AccessPanel(vm: MainViewModel) {
    val context = LocalContext.current
    var blocked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        blocked = result.any { (p, ok) -> !ok && p != Manifest.permission.POST_NOTIFICATIONS }
        vm.onResume()
    }
    Panel {
        Text("Access", style = MaterialTheme.typography.titleMedium)
        AccessRow("Messages", "Read your SMS, MMS and RCS history", vm.access.sms) { ask.launch(arrayOf(Manifest.permission.READ_SMS)) }
        AccessRow("Contacts", "Show names and save profiles", vm.access.contacts) { ask.launch(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)) }
        if (!vm.access.overlay) AccessRow("Floating bubble (optional)", "Open ThreadMind from inside Google Messages", false) {
            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
        } else Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Floating bubble", style = MaterialTheme.typography.bodyLarge)
                Text("Drag it anywhere; tap to open", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(vm.bubbleOn, { on ->
                if (on && Build.VERSION.SDK_INT >= 33) ask.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                vm.setBubble(on)
            })
        }
        if (!vm.access.sms || !vm.access.contacts || !vm.access.overlay) {
            Text(
                if (blocked) "Android blocked that. Because this app wasn't installed from the Play Store: open App info, tap ⋮ in the top corner, choose \"Allow restricted settings\", then try again."
                else "If Android says a setting is restricted, open App info, tap ⋮ and choose \"Allow restricted settings\".",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = if (blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton({ openAppInfo(context) }) { Text("Open App info") }
        }
    }
}

@Composable
private fun AccessRow(title: String, detail: String, on: Boolean, onAllow: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (on) Icon(Icons.Rounded.CheckCircle, "Allowed", tint = MaterialTheme.colorScheme.primary) else FilledTonalButton(onAllow) { Text("Allow") }
    }
}

@Composable
private fun KeyboardPanel(vm: MainViewModel) {
    val context = LocalContext.current
    Panel {
        Text("ThreadMind Keyboard", style = MaterialTheme.typography.titleMedium)
        Text("Reply, search and rewrite from the keyboard inside Google Messages. The 🌐 key switches back to your usual keyboard.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        if (!vm.keyboardOn) {
            Text("Android warns that any keyboard could collect what you type. This one stores nothing you type, and the AI reads the message box only when you tap Reply or Rewrite.", Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodySmall)
            FilledTonalButton({ context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }) { Text("1. Turn it on") }
        } else FilledTonalButton({ context.getSystemService(InputMethodManager::class.java).showInputMethodPicker() }) { Text("2. Switch to it") }
    }
}

@Composable
private fun NanoPanel(vm: MainViewModel) {
    Panel {
        Text("On-device AI", style = MaterialTheme.typography.titleMedium)
        val text = when (val s = vm.nano) {
            NanoStatus.Checking -> "Checking Gemini Nano…"
            is NanoStatus.Ready -> "Ready (${s.model}). Message text stays on this phone."
            NanoStatus.Downloadable -> "Gemini Nano needs a one-time download. Use Wi-Fi."
            is NanoStatus.Downloading -> if (s.megabytes > 0) "Downloading Gemini Nano… %,d MB so far".format(s.megabytes) else "Downloading Gemini Nano…"
            is NanoStatus.Unavailable -> s.reason
        }
        Text(text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
        when (vm.nano) {
            NanoStatus.Downloadable -> Button(vm::downloadNano, Modifier.padding(top = 8.dp)) { Text("Download") }
            is NanoStatus.Unavailable -> FilledTonalButton(vm::checkNano, Modifier.padding(top = 8.dp)) { Text("Check again") }
            else -> Unit
        }
    }
}

@Composable
private fun CloudPanel(vm: MainViewModel) {
    var key by remember { mutableStateOf("") }
    Panel {
        Text("Which AI to use", style = MaterialTheme.typography.titleMedium)
        Choice("On this phone (Gemini Nano)", "Private and free. Best for replies and quick searches.", !vm.useCloud, true) { vm.chooseCloud(false) }
        Choice("Gemini online (your own key)", "Stronger and faster on long histories. Sends the messages it reads to Google.", vm.useCloud, vm.hasKey) { vm.chooseCloud(true) }
        if (vm.hasKey) TextButton({ vm.saveKey("") }) { Text("Remove key") }
        else {
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Gemini API key (optional)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            FilledTonalButton({ vm.saveKey(key); key = "" }, Modifier.padding(top = 8.dp), enabled = key.isNotBlank()) { Text("Save key") }
        }
    }
}

@Composable
private fun Choice(title: String, detail: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
