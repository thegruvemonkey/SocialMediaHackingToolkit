package com.threadmind.app.keyboard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.threadmind.app.App
import com.threadmind.app.ReplyState
import com.threadmind.app.ai.AiException
import com.threadmind.app.ai.ReplyService
import com.threadmind.app.ai.SearchService
import com.threadmind.app.ai.SearchUpdate
import com.threadmind.app.ai.Tone
import com.threadmind.app.data.Profile
import com.threadmind.app.data.ThreadEntity
import com.threadmind.app.data.toProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Panel { NONE, REPLY, REWRITE, SEARCH, PROFILE, PEOPLE, EMOJI }

/** What the keyboard shows. It outlives the keyboard window, which Android recreates often. */
class KeyboardController(private val app: App) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val dao get() = app.db.dao()
    private val replies = ReplyService { app.engine() }
    private val searcher = SearchService(dao) { app.engine() }

    var panel by mutableStateOf(Panel.NONE); private set
    var people by mutableStateOf<List<ThreadEntity>>(emptyList()); private set
    var person by mutableStateOf<ThreadEntity?>(null); private set
    var tone by mutableStateOf(Tone.NATURAL); private set
    var drafts by mutableStateOf(ReplyState()); private set
    var question by mutableStateOf("")
    var found by mutableStateOf<SearchUpdate?>(null); private set
    var profile by mutableStateOf<Profile?>(null); private set
    var needsSetup by mutableStateOf(false); private set
    var predictor by mutableStateOf<Predictor?>(null); private set

    /** Letters go to the question box instead of the app while a question is being written. */
    val askingQuestion get() = panel == Panel.SEARCH && found == null

    private var chosenByHand = false
    private var job: Job? = null
    private var refreshJob: Job? = null
    private var retry: (() -> Unit)? = null

    /** The keyboard appeared: pick up new texts and point at the latest conversation. */
    fun onShown(newField: Boolean) {
        if (newField) chosenByHand = false
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            loadPeople()
            if (app.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
                try { app.syncMessages() } catch (e: CancellationException) { throw e } catch (_: Exception) { /* The last synced copy still works. */ }
                loadPeople()
            }
            needsSetup = people.isEmpty()
            if (predictor == null) {
                val sent = dao.sentBodies(8000)
                if (sent.isNotEmpty()) predictor = withContext(Dispatchers.Default) { Predictor(sent) }
            }
        }
    }

    private suspend fun loadPeople() {
        people = dao.recentThreads(12)
        val keep = person?.takeIf { chosenByHand || panel != Panel.NONE }
        person = keep?.let { k -> people.firstOrNull { it.id == k.id } ?: k } ?: people.firstOrNull()
    }

    fun choose(t: ThreadEntity) {
        person = t
        chosenByHand = true
        close()
    }

    fun open(p: Panel) {
        job?.cancel()
        drafts = ReplyState()
        found = null
        question = ""
        panel = if (panel == p) Panel.NONE else p
        if (panel == Panel.PROFILE) job = scope.launch { profile = person?.let { dao.profile(it.id).first()?.toProfile() } }
    }

    fun close() {
        job?.cancel()
        panel = Panel.NONE
        drafts = ReplyState()
        found = null
        question = ""
    }

    fun draft(tone: Tone, typed: String) {
        this.tone = tone
        val id = person?.id ?: return
        write { replies.drafts(dao.recent(id, 15), tone, typed) }
    }

    fun rewrite(change: String, typed: String) {
        if (typed.isBlank()) { drafts = ReplyState(error = "Type a message first, then choose how to change it."); return }
        write { replies.refine(typed, change) }
    }

    private fun write(source: suspend () -> Flow<List<String>>) {
        job?.cancel()
        drafts = ReplyState(running = true)
        job = scope.launch {
            try {
                source().collect { drafts = ReplyState(it, running = true) }
                drafts = drafts.copy(running = false)
                finished()
            } catch (e: AiException) {
                if (e.kind == AiException.Kind.BACKGROUND && runInWindow { write(source) }) return@launch
                drafts = drafts.copy(running = false, error = e.message)
                finished()
            }
        }
    }

    fun ask() {
        val q = question.trim()
        val id = person?.id ?: return
        if (q.isEmpty()) return
        job?.cancel()
        found = SearchUpdate(status = "Searching…")
        job = scope.launch {
            searcher.instant(q, id).collect { u ->
                if (u.blockedInBackground && runInWindow { ask() }) return@collect
                found = u
                if (u.finished) finished()
            }
        }
    }

    // ---- Android may refuse on-device AI unless one of our windows is in front ----------------------------------

    var window: AiWindowActivity? = null
        set(value) {
            field = value
            if (value != null) retry?.let { r -> retry = null; r() }
        }

    /** Repeats the request behind a see-through window. False if that was already tried. */
    private fun runInWindow(again: () -> Unit): Boolean {
        if (window != null) return false
        retry = again
        app.startActivity(Intent(app, AiWindowActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        return true
    }

    private fun finished() { window?.finish() }
}
