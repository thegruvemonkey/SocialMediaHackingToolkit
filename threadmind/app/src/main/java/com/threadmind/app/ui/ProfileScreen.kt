package com.threadmind.app.ui

import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.threadmind.app.MainViewModel
import com.threadmind.app.data.ContactNote
import com.threadmind.app.data.Profile

@Composable
fun ProfilePanel(vm: MainViewModel, modifier: Modifier) {
    val s = vm.profileState
    var months by remember { mutableIntStateOf(12) }
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(16.dp)) {
        Text("Build from", style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            RANGES.forEach { (label, m) -> FilterChip(months == m, { months = m }, { Text(label) }, Modifier.heightIn(min = 48.dp), enabled = !s.running) }
        }
        if (s.running) {
            KeepScreenOn()
            if (s.total > 0) LinearProgressIndicator({ s.done.toFloat() / s.total }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(if (s.total == 0) "Preparing…" else if (s.done < s.total) "Reading part ${s.done + 1} of ${s.total}. Keep ThreadMind open." else "Combining notes…", style = MaterialTheme.typography.bodySmall)
            FilledTonalButton(vm::stopProfile, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Stop") }
        } else Button({ vm.buildProfile(months) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(if (s.profile == null) "Build profile" else "Rebuild profile (replaces edits)") }
        s.error?.let { ErrorPanel(it) { vm.buildProfile(months) } }
        if (s.skipped > 0 && !s.running) Text("The AI couldn't read ${s.skipped} part(s), so this may be incomplete.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        val p = s.profile
        if (p != null && !s.running) {
            Text("AI can misread messages. Check these notes before saving.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Panel {
                OutlinedTextField(p.summary, { vm.editProfile(p.copy(summary = it)) }, Modifier.fillMaxWidth(), label = { Text("At a glance") })
                OutlinedTextField(p.style, { vm.editProfile(p.copy(style = it)) }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Communication style") })
            }
            ListEditor("Key facts", p.facts) { vm.editProfile(p.copy(facts = it)) }
            ListEditor("Preferences", p.preferences) { vm.editProfile(p.copy(preferences = it)) }
            ListEditor("Important dates", p.dates) { vm.editProfile(p.copy(dates = it)) }
            ListEditor("Open loops", p.openLoops) { vm.editProfile(p.copy(openLoops = it)) }
            Button({ vm.openSaveSheet() }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !p.isEmpty && vm.access.contacts) { Text("Save to contact…") }
            Text(
                if (!vm.access.contacts) "Allow Contacts in Settings to save this." else if (s.savedAt > 0) "Last saved ${shortTime(s.savedAt)}" else "Not saved to a contact yet",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    SaveSheetView(vm, p = s.profile)
}

@Composable
private fun ListEditor(title: String, items: List<String>, onChange: (List<String>) -> Unit) {
    Panel {
        Text(title, style = MaterialTheme.typography.titleMedium)
        items.forEachIndexed { i, item ->
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(item, { new -> onChange(items.toMutableList().also { it[i] = new }) }, Modifier.weight(1f))
                IconButton({ onChange(items.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Rounded.Close, "Remove") }
            }
        }
        TextButton({ onChange(items + "") }) { Text("Add") }
    }
}

private val birthdayFormat = Regex("""(\d{4}|-)-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])""")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SaveSheetView(vm: MainViewModel, p: Profile?) {
    val sheet = vm.saveSheet ?: return
    if (p == null) return
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { it?.let { uri -> vm.openSaveSheet(uri) } }
    var company by remember(sheet) { mutableStateOf("") }
    var birthday by remember(sheet) { mutableStateOf("") }
    ModalBottomSheet(vm::closeSaveSheet, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
            val card = sheet.card
            if (card == null) {
                Text("Choose a contact", style = MaterialTheme.typography.titleLarge)
                Text("No single contact matches this conversation.", style = MaterialTheme.typography.bodyMedium)
                Button({ pick.launch(null) }, Modifier.fillMaxWidth()) { Text("Pick a contact") }
                FilledTonalButton({
                    val t = vm.thread
                    context.startActivity(
                        Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI)
                            .putExtra(ContactsContract.Intents.Insert.PHONE, t?.addressList?.singleOrNull())
                            .putExtra(ContactsContract.Intents.Insert.NOTES, sheet.block),
                    )
                    vm.closeSaveSheet()
                }, Modifier.fillMaxWidth()) { Text("Create a new contact") }
                return@Column
            }
            Text("Save to ${card.name}", style = MaterialTheme.typography.titleLarge)
            Text(
                if (card.isGoogle) "Syncs to Google Contacts (${card.accountName})." else "This contact isn't stored in a Google account, so the note stays where the contact is saved.",
                style = MaterialTheme.typography.bodyMedium, color = if (card.isGoogle) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            Text("Note now", style = MaterialTheme.typography.titleSmall)
            Panel { Text(card.note.ifBlank { "(empty)" }, style = MaterialTheme.typography.bodySmall) }
            Text("Note after saving", style = MaterialTheme.typography.titleSmall)
            Panel { Text(ContactNote.merge(card.note, sheet.block), style = MaterialTheme.typography.bodySmall) }
            if (!card.hasCompany) OutlinedTextField(company, { company = it }, Modifier.fillMaxWidth(), label = { Text("Also add company (optional)") }, singleLine = true)
            val birthdayOk = birthday.isBlank() || birthdayFormat.matches(birthday.trim())
            if (!card.hasBirthday) OutlinedTextField(
                birthday, { birthday = it }, Modifier.fillMaxWidth(), label = { Text("Also add birthday (optional)") }, singleLine = true, isError = !birthdayOk,
                supportingText = { Text("1990-05-21, or --05-21 without the year") },
            )
            Button({ vm.saveToContact(company, birthday) { uri -> context.startActivity(Intent(Intent.ACTION_VIEW, uri)) } }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = birthdayOk) { Text("Save") }
            TextButton({ pick.launch(null) }, Modifier.fillMaxWidth()) { Text("Use a different contact") }
        }
    }
}
