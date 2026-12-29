package com.threadmind.app

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.threadmind.app.ai.AiException
import com.threadmind.app.ai.NanoStatus
import com.threadmind.app.ai.ProfileService
import com.threadmind.app.ai.ReplyService
import com.threadmind.app.ai.SearchService
import com.threadmind.app.ai.SearchUpdate
import com.threadmind.app.ai.Tone
import com.threadmind.app.data.ContactCard
import com.threadmind.app.data.ContactNote
import com.threadmind.app.data.Importer
import com.threadmind.app.data.MessageEntity
import com.threadmind.app.data.Profile
import com.threadmind.app.data.RawThread
import com.threadmind.app.data.SyncCursor
import com.threadmind.app.data.ThreadEntity
import com.threadmind.app.data.toEntity
import com.threadmind.app.data.toProfile
import com.threadmind.app.overlay.BubbleService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.PushbackReader
import java.time.LocalDate

enum class Tab { THREADS, SEARCH, PROFILES, SETTINGS }
enum class ThreadTab(val label: String) { REPLY("Reply"), SEARCH("Search"), PROFILE("Profile"), MESSAGES("Messages") }

data class ReplyState(val drafts: List<String> = emptyList(), val running: Boolean = false, val error: String? = null, val refining: Int? = null)
data class SearchState(val question: String = "", val deep: Boolean = false, val months: Int = 12, val running: Boolean = false, val result: SearchUpdate? = null)
data class ProfileState(val profile: Profile? = null, val savedAt: Long = 0, val running: Boolean = false, val done: Int = 0, val total: Int = 0, val skipped: Int = 0, val error: String? = null)
data class SaveSheet(val card: ContactCard?, val block: String)
data class PendingTranscript(val transcript: Importer.Transcript)
data class Snack(val text: String, val action: String? = null, val run: () -> Unit = {})

data class QuickState(val text: String = "", val reading: Boolean = false, val error: String? = null)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val a = app as App
    private val dao = a.db.dao()
    private val replies = ReplyService { a.engine() }
    private val searcher = SearchService(dao) { a.engine() }
    private val profiler = ProfileService { a.engine() }

    val threads = dao.threads().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val profiles = dao.profiles().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val snackChannel = Channel<Snack>(Channel.BUFFERED)
    val snacks = snackChannel.receiveAsFlow()
    fun snack(text: String, action: String? = null, run: () -> Unit = {}) { snackChannel.trySend(Snack(text, action, run)) }

    var onboarded by mutableStateOf(a.prefs.onboarded); private set
    var tab by mutableStateOf(Tab.THREADS)
    var thread by mutableStateOf<ThreadEntity?>(null); private set
    var threadTab by mutableStateOf(ThreadTab.REPLY)
    var quick by mutableStateOf<QuickState?>(null); private set

    fun finishOnboarding() { a.prefs.onboarded = true; onboarded = true; sync() }

    // ---- Permissions -------------------------------------------------------------------------------------------

    data class Access(val sms: Boolean, val contacts: Boolean, val overlay: Boolean)

    var access by mutableStateOf(readAccess()); private set
    private fun granted(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private fun readAccess() = Access(
        granted(Manifest.permission.READ_SMS),
        granted(Manifest.permission.READ_CONTACTS) && granted(Manifest.permission.WRITE_CONTACTS),
        Settings.canDrawOverlays(a),
    )

    /** Called whenever the app returns to the screen. */
    fun onResume() {
        val before = access
        access = readAccess()
        if (access.contacts && !before.contacts) { a.contacts.clearCache(); refreshNames() }
        bubbleOn = BubbleService.running
        keyboardOn = readKeyboardOn()
        checkNano()
        if (onboarded) sync()
    }

    private fun refreshNames() = viewModelScope.launch(Dispatchers.IO) {
        dao.allThreads().forEach { t ->
            val people = t.addressList
            if (people.any { a.contacts.nameFor(it) != null }) {
                val title = people.joinToString(", ") { a.contacts.nameFor(it) ?: it }
                if (title != t.title) dao.setTitle(t.id, title)
                dao.senders(t.id).forEach { old ->
                    val new = if (people.size == 1) title else a.contacts.nameFor(old) ?: old
                    if (new != old) dao.renameSender(t.id, old, new)
                }
            }
        }
    }

    var keyboardOn by mutableStateOf(readKeyboardOn()); private set
    private fun readKeyboardOn() = a.getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == a.packageName }

    var bubbleOn by mutableStateOf(BubbleService.running); private set
    fun setBubble(on: Boolean) {
        val intent = Intent(a, BubbleService::class.java)
        if (on) a.startForegroundService(intent) else a.stopService(intent)
        bubbleOn = on
    }

    // ---- AI engine ---------------------------------------------------------------------------------------------

    var nano by mutableStateOf<NanoStatus>(NanoStatus.Checking); private set
    var useCloud by mutableStateOf(a.prefs.useCloud); private set
    var hasKey by mutableStateOf(a.prefs.apiKey.isNotBlank()); private set
    private var nanoJob: Job? = null

    fun checkNano() {
        if (nanoJob?.isActive == true) return
        nanoJob = viewModelScope.launch { nano = withContext(Dispatchers.Default) { a.nano.status() } }
    }

    fun downloadNano() {
        nanoJob?.cancel()
        nanoJob = viewModelScope.launch { a.nano.download().collect { nano = it } }
    }

    fun chooseCloud(on: Boolean) { a.prefs.useCloud = on; useCloud = on }
    fun saveKey(key: String) {
        a.prefs.apiKey = key
        hasKey = key.isNotBlank()
        if (!hasKey) chooseCloud(false)
    }

    // ---- Sync and import ---------------------------------------------------------------------------------------

    var syncing by mutableStateOf(false); private set
    var syncStatus by mutableStateOf(""); private set
    var tipVisible by mutableStateOf(Build.VERSION.SDK_INT >= 37 && !a.prefs.hiddenChatsTipDismissed); private set
    fun dismissTip() { a.prefs.hiddenChatsTipDismissed = true; tipVisible = false }

    fun sync(full: Boolean = false) {
        if (syncing || !access.sms) return
        syncing = true
        viewModelScope.launch {
            try {
                val added = a.syncMessages(full) { syncStatus = "Read %,d messages…".format(it) }
                if (full) snack(if (added == 0) "Everything is already up to date" else "Added %,d messages".format(added))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Couldn't read messages: ${e.message}", "Retry") { sync(full) }
            } finally {
                syncing = false
                syncStatus = ""
            }
        }
    }

    var importing by mutableStateOf(false); private set
    var pendingTranscript by mutableStateOf<PendingTranscript?>(null); private set

    fun importFile(uri: Uri) {
        if (importing) return
        importing = true
        viewModelScope.launch {
            try {
                var added = 0
                withContext(Dispatchers.IO) {
                    val stream = a.contentResolver.openInputStream(uri) ?: error("the file couldn't be opened")
                    PushbackReader(stream.bufferedReader(), 512).use { reader ->
                        val head = CharArray(512)
                        val n = reader.read(head).coerceAtLeast(0)
                        reader.unread(head, 0, n)
                        val start = String(head, 0, n).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
                        if (start.startsWith("<")) {
                            Importer.parseXml(reader) { added += a.store.add(it.thread, it.messages) }
                        } else {
                            val text = reader.readText()
                            val header = start.lineSequence().first().lowercase()
                            val now = System.currentTimeMillis()
                            if (header.count { it == ',' } >= 1 && Regex("body|message|text|content").containsMatchIn(header) && ": " !in header) {
                                Importer.parseCsv(text, now).forEach { added += a.store.add(it.thread, it.messages) }
                            } else {
                                val t = Importer.parseText(text, now)
                                require(t.messages.isNotEmpty()) { "no messages were found. Lines should look like \"Name: message\"" }
                                withContext(Dispatchers.Main) { pendingTranscript = PendingTranscript(t) }
                                return@withContext
                            }
                        }
                    }
                    withContext(Dispatchers.Main) {
                        snack(if (added > 0) "Imported %,d messages".format(added) else "Nothing new in that file")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Import failed: ${e.message}")
            } finally {
                importing = false
            }
        }
    }

    fun cancelTranscript() { pendingTranscript = null }

    /** Finishes a transcript import once we know which name is the phone's owner. */
    fun importTranscript(me: String?) {
        val t = pendingTranscript?.transcript ?: return
        pendingTranscript = null
        viewModelScope.launch {
            val messages = t.messages.map { it.copy(fromMe = it.fromMe || it.sender == me) }
            val others = messages.filterNot { it.fromMe }.map { it.sender }.distinct()
            val numbers = others.filter { o -> o.count { it.isDigit() } >= 7 && o.none { it.isLetter() } }
            val title = others.joinToString(", ").ifBlank { "Imported chat" }
            val added = a.store.add(RawThread(if (numbers.size == others.size) numbers else emptyList(), title, true), messages)
            snack(if (added > 0) "Imported %,d messages".format(added) else "Nothing new in that file")
        }
    }

    fun deleteEverything() {
        cancelWork()
        thread = null
        viewModelScope.launch {
            dao.deleteAllThreads()
            dao.deleteAllProfiles()
            a.prefs.cursor = SyncCursor()
            snack("ThreadMind's copy of your messages was deleted. Your texts are untouched.")
        }
    }

    // ---- Thread workspace --------------------------------------------------------------------------------------

    var contextCount by mutableStateOf(15); private set
    var contextMessages by mutableStateOf<List<MessageEntity>>(emptyList()); private set
    private var contextJob: Job? = null

    fun openThread(id: Long, at: ThreadTab = ThreadTab.REPLY, messageId: Long? = null) {
        viewModelScope.launch {
            val t = dao.thread(id) ?: return@launch
            if (thread?.id != id) {
                resetWork()
                threadTab = at
                val saved = dao.profile(id).first()
                profileState = ProfileState(saved?.toProfile(), saved?.savedToContactAt ?: 0)
            }
            thread = t
            threadTab = at
            loadContext()
            loadMessages(messageId)
        }
    }

    fun closeThread() { resetWork(); thread = null }

    private fun cancelWork() { replyJob?.cancel(); searchJob?.cancel(); profileJob?.cancel() }
    private fun resetWork() {
        cancelWork()
        replyState = ReplyState()
        threadSearch = SearchState()
        profileState = ProfileState()
        saveSheet = null
    }

    fun setContext(n: Int) { contextCount = n; loadContext() }
    private fun loadContext() {
        val id = thread?.id ?: return
        contextJob?.cancel()
        contextJob = viewModelScope.launch { contextMessages = dao.recent(id, contextCount) }
    }

    // Reply studio
    var tone by mutableStateOf(Tone.NATURAL)
    var steer by mutableStateOf("")
    var replyState by mutableStateOf(ReplyState()); private set
    private var replyJob: Job? = null

    fun draftReplies() {
        val pasted = quick
        val id = thread?.id
        replyJob?.cancel()
        replyState = ReplyState(running = true)
        replyJob = viewModelScope.launch {
            try {
                val flow = if (pasted != null) replies.draftsForText(pasted.text, tone, steer)
                else replies.drafts(dao.recent(id ?: return@launch, contextCount), tone, steer)
                flow.collect { replyState = ReplyState(it, running = true) }
                replyState = replyState.copy(running = false)
            } catch (e: AiException) {
                replyState = replyState.copy(running = false, error = e.message)
            }
        }
    }

    fun refine(index: Int, change: String) {
        val draft = replyState.drafts.getOrNull(index) ?: return
        replyJob?.cancel()
        replyState = replyState.copy(refining = index, error = null)
        replyJob = viewModelScope.launch {
            try {
                replies.refine(draft, change).collect { r ->
                    replyState = replyState.copy(drafts = replyState.drafts.toMutableList().also { it[index] = r.first() })
                }
                replyState = replyState.copy(refining = null)
            } catch (e: AiException) {
                // A half-written rewrite must not replace the draft that worked.
                replyState = replyState.copy(drafts = replyState.drafts.toMutableList().also { it[index] = draft }, refining = null, error = e.message)
            }
        }
    }

    // Quick reply from shared text or a screenshot
    fun openQuick(text: String) {
        resetWork()
        thread = null
        quick = QuickState(text)
    }

    fun editQuick(text: String) { quick = quick?.copy(text = text) }
    fun closeQuick() { resetWork(); quick = null }

    fun openScreenshot(uri: Uri) {
        openQuick("")
        quick = QuickState(reading = true)
        replyJob = viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { decode(uri) }
                replies.readScreenshot(bitmap).collect { quick = QuickState(it, reading = true) }
                quick = quick?.copy(reading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                quick = quick?.copy(reading = false, error = if (e is AiException) e.message else "Couldn't open that image.")
            }
        }
    }

    private fun decode(uri: Uri): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(a.contentResolver, uri)) { d, info, _ ->
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > 1600) d.setTargetSize((info.size.width * 1600L / longest).toInt().coerceAtLeast(1), (info.size.height * 1600L / longest).toInt().coerceAtLeast(1))
    }

    // Search
    var threadSearch by mutableStateOf(SearchState())
    var globalSearch by mutableStateOf(SearchState())
    private var searchJob: Job? = null

    fun runSearch(global: Boolean) {
        val s = (if (global) globalSearch else threadSearch)
        val question = s.question.trim()
        if (question.isEmpty()) return
        fun set(change: (SearchState) -> SearchState) { if (global) globalSearch = change(globalSearch) else threadSearch = change(threadSearch) }
        searchJob?.cancel()
        // Only one search runs at a time, so the other tab must not keep showing a spinner.
        globalSearch = globalSearch.copy(running = false)
        threadSearch = threadSearch.copy(running = false)
        set { it.copy(running = true, result = null) }
        val id = if (global) 0L else thread?.id ?: return
        searchJob = viewModelScope.launch {
            val since = if (s.months == 0) 0L else System.currentTimeMillis() - s.months * 30L * 86_400_000
            val flow = if (s.deep) {
                searcher.sweep(question, if (global) dao.allThreads().map { it.id } else listOf(id), since)
            } else searcher.instant(question, id)
            try {
                flow.collect { u -> set { it.copy(result = u) } }
            } catch (e: AiException) {
                set { it.copy(result = (it.result ?: SearchUpdate()).copy(finished = true, status = "", error = e.message)) }
            }
            set { it.copy(running = false) }
        }
    }

    fun stopSearch() {
        searchJob?.cancel()
        fun stopped(s: SearchState) = if (!s.running) s else s.copy(running = false, result = s.result?.copy(finished = true, status = "", error = "Stopped at ${s.result.done} of ${s.result.total}.".takeIf { s.deep }))
        globalSearch = stopped(globalSearch)
        threadSearch = stopped(threadSearch)
    }

    // Messages
    var messages by mutableStateOf<List<MessageEntity>>(emptyList()); private set
    var highlight by mutableStateOf<Long?>(null); private set
    var moreBefore by mutableStateOf(false); private set
    var moreAfter by mutableStateOf(false); private set

    private suspend fun loadMessages(at: Long?) {
        val id = thread?.id ?: return
        val anchor = at?.let { dao.message(it) }
        if (anchor == null) {
            messages = dao.recent(id, PAGE)
            moreBefore = messages.size == PAGE
            moreAfter = false
        } else {
            val before = dao.before(id, anchor.timestamp, anchor.id, PAGE / 2).reversed()
            val after = dao.fromHere(id, anchor.timestamp, anchor.id, PAGE / 2)
            messages = before + after
            moreBefore = before.size == PAGE / 2
            moreAfter = after.size == PAGE / 2
        }
        highlight = anchor?.id
    }

    fun loadOlder() = viewModelScope.launch {
        val first = messages.firstOrNull() ?: return@launch
        val more = dao.before(first.threadId, first.timestamp, first.id, PAGE).reversed()
        moreBefore = more.size == PAGE
        messages = (more + messages).distinctBy { it.id }
    }

    fun loadNewer() = viewModelScope.launch {
        val last = messages.lastOrNull() ?: return@launch
        val more = dao.fromHere(last.threadId, last.timestamp, last.id, PAGE + 1)
        moreAfter = more.size == PAGE + 1
        messages = (messages + more).distinctBy { it.id }
    }

    // Profile
    var profileState by mutableStateOf(ProfileState()); private set
    var saveSheet by mutableStateOf<SaveSheet?>(null); private set
    private var profileJob: Job? = null

    fun buildProfile(months: Int) {
        val t = thread ?: return
        profileJob?.cancel()
        val previous = profileState
        profileState = previous.copy(running = true, error = null, done = 0, total = 0, skipped = 0)
        profileJob = viewModelScope.launch {
            try {
                val since = if (months == 0) 0L else System.currentTimeMillis() - months * 30L * 86_400_000
                val source = dao.since(t.id, since)
                if (source.isEmpty()) throw AiException(AiException.Kind.OTHER, "There are no messages in that time range.")
                profiler.build(t.title, source).collect { u ->
                    if (u.finished) {
                        dao.saveProfile(u.profile.toEntity(t.id, System.currentTimeMillis(), previous.savedAt))
                        profileState = ProfileState(u.profile, previous.savedAt, skipped = u.skipped)
                    } else profileState = profileState.copy(done = u.done, total = u.total, skipped = u.skipped)
                }
            } catch (e: AiException) {
                profileState = previous.copy(running = false, error = e.message)
            }
        }
    }

    fun stopProfile() { profileJob?.cancel(); profileState = profileState.copy(running = false) }

    fun editProfile(p: Profile) {
        val id = thread?.id ?: return
        profileState = profileState.copy(profile = p)
        viewModelScope.launch { dao.saveProfile(p.toEntity(id, System.currentTimeMillis(), profileState.savedAt)) }
    }

    fun openSaveSheet(pickedContact: Uri? = null) {
        val t = thread ?: return
        val p = profileState.profile ?: return
        viewModelScope.launch {
            val card = withContext(Dispatchers.IO) {
                runCatching {
                    if (pickedContact != null) a.contacts.cardFromPicker(pickedContact)
                    else t.addressList.singleOrNull()?.let { a.contacts.card(it) }
                }.getOrNull()
            }
            saveSheet = SaveSheet(card, ContactNote.block(p, LocalDate.now().toString()))
        }
    }

    fun closeSaveSheet() { saveSheet = null }

    fun saveToContact(company: String, birthday: String, view: (Uri) -> Unit) {
        val sheet = saveSheet ?: return
        val card = sheet.card ?: return
        val t = thread ?: return
        val profile = profileState.profile ?: return
        saveSheet = null
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { a.contacts.save(card, ContactNote.merge(card.note, sheet.block), company, birthday) }
                val now = System.currentTimeMillis()
                dao.saveProfile(profile.toEntity(t.id, now, now))
                if (thread?.id == t.id) profileState = profileState.copy(savedAt = now)
                snack("Saved to ${card.name}'s contact", "View") { view(card.uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                snack("Not saved: ${e.message}")
            }
        }
    }

    // ---- Incoming intents --------------------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    fun handle(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.let { openQuick(it.toString()) }
            Intent.ACTION_SEND ->
                if (intent.type?.startsWith("image/") == true) intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { openScreenshot(it) }
                else intent.getStringExtra(Intent.EXTRA_TEXT)?.let { openQuick(it) }
            BubbleService.ACTION_OPEN -> { closeQuick(); closeThread(); tab = Tab.THREADS }
        }
    }

    private companion object { const val PAGE = 100 }
}
