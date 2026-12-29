package com.threadmind.app

import android.app.Application
import android.content.Context
import com.threadmind.app.ai.AiEngine
import com.threadmind.app.ai.CloudEngine
import com.threadmind.app.ai.NanoEngine
import com.threadmind.app.data.AppDb
import com.threadmind.app.data.ContactsRepo
import com.threadmind.app.data.MessageStore
import com.threadmind.app.data.SmsSync
import com.threadmind.app.data.SyncCursor
import com.threadmind.app.keyboard.KeyboardController
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class App : Application() {
    val prefs by lazy { Prefs(this) }
    val db by lazy { AppDb.open(this) }
    val contacts by lazy { ContactsRepo(this) }
    val store by lazy { MessageStore(db, contacts::nameFor) }
    val sms by lazy { SmsSync(contentResolver, store) }
    val nano by lazy { NanoEngine() }
    val cloud by lazy { CloudEngine({ prefs.apiKey }) }

    val keyboard by lazy { KeyboardController(this) }
    private val syncLock = Mutex()

    /** The app and the keyboard share one saved position, so only one of them syncs at a time. */
    suspend fun syncMessages(full: Boolean = false, onProgress: (Int) -> Unit = {}): Int = syncLock.withLock {
        val result = sms.sync(if (full) SyncCursor() else prefs.cursor, onProgress)
        prefs.cursor = result.cursor
        result.added
    }

    /** Replaced in tests. */
    var engine: () -> AiEngine = { if (prefs.useCloud) cloud else nano }
}

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var onboarded: Boolean
        get() = p.getBoolean("onboarded", false)
        set(v) = p.edit().putBoolean("onboarded", v).apply()
    var useCloud: Boolean
        get() = p.getBoolean("useCloud", false)
        set(v) = p.edit().putBoolean("useCloud", v).apply()
    var apiKey: String
        get() = p.getString("apiKey", "").orEmpty()
        set(v) = p.edit().putString("apiKey", v.trim()).apply()
    var hiddenChatsTipDismissed: Boolean
        get() = p.getBoolean("tip", false)
        set(v) = p.edit().putBoolean("tip", v).apply()
    var cursor: SyncCursor
        get() = SyncCursor(p.getLong("sms", 0), p.getLong("mms", 0))
        set(v) = p.edit().putLong("sms", v.lastSmsId).putLong("mms", v.lastMmsId).apply()
}
