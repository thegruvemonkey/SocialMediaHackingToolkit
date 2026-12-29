package com.threadmind.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** One conversation. [key] identifies the people in it, so device messages and imported backups land together. */
@Entity(tableName = "threads", indices = [Index("key", unique = true)])
data class ThreadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    val title: String,
    /** Phone numbers separated by ';'. Empty for transcripts that carry no number. */
    val addresses: String,
    val snippet: String = "",
    val lastTimestamp: Long = 0,
    val messageCount: Int = 0,
    val imported: Boolean = false,
) {
    val addressList get() = addresses.split(';').filter { it.isNotBlank() }
    val isGroup get() = addressList.size > 1
}

@Entity(
    tableName = "messages",
    indices = [Index("dedupe", unique = true), Index("threadId", "timestamp")],
    foreignKeys = [ForeignKey(ThreadEntity::class, ["id"], ["threadId"], onDelete = ForeignKey.CASCADE)],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val threadId: Long,
    val fromMe: Boolean,
    val sender: String,
    val body: String,
    val timestamp: Long,
    /** Stable fingerprint, so re-syncing or importing the same backup twice adds nothing. */
    val dedupe: String,
)

@Fts4(contentEntity = MessageEntity::class)
@Entity(tableName = "messages_fts")
data class MessageFts(val body: String)

@Entity(tableName = "profiles")
data class ProfileEntity(
    @PrimaryKey val threadId: Long,
    val summary: String,
    val style: String,
    /** The four lists are stored one item per line. */
    val facts: String,
    val preferences: String,
    val dates: String,
    val openLoops: String,
    val updatedAt: Long,
    val savedToContactAt: Long = 0,
)

data class ProfileRow(val threadId: Long, val title: String, val summary: String, val updatedAt: Long, val savedToContactAt: Long)

@Dao
interface AppDao {
    @Query("SELECT * FROM threads WHERE messageCount > 0 ORDER BY lastTimestamp DESC")
    fun threads(): Flow<List<ThreadEntity>>

    @Query("SELECT * FROM threads")
    suspend fun allThreads(): List<ThreadEntity>

    @Query("SELECT * FROM threads WHERE id = :id")
    suspend fun thread(id: Long): ThreadEntity?

    @Query("SELECT * FROM threads WHERE `key` = :key")
    suspend fun threadByKey(key: String): ThreadEntity?

    @Insert
    suspend fun insertThread(thread: ThreadEntity): Long

    @Query("UPDATE threads SET title = :title WHERE id = :id")
    suspend fun setTitle(id: Long, title: String)

    @Query("SELECT DISTINCT sender FROM messages WHERE threadId = :threadId AND fromMe = 0")
    suspend fun senders(threadId: Long): List<String>

    @Query("UPDATE messages SET sender = :new WHERE threadId = :threadId AND fromMe = 0 AND sender = :old")
    suspend fun renameSender(threadId: Long, old: String, new: String)

    @Query(
        """UPDATE threads SET
           messageCount = (SELECT COUNT(*) FROM messages WHERE threadId = threads.id),
           lastTimestamp = COALESCE((SELECT MAX(timestamp) FROM messages WHERE threadId = threads.id), 0),
           snippet = COALESCE((SELECT substr(body, 1, 160) FROM messages WHERE threadId = threads.id ORDER BY timestamp DESC, id DESC LIMIT 1), '')
           WHERE id IN (:ids)""",
    )
    suspend fun refreshStats(ids: List<Long>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessages(messages: List<MessageEntity>): List<Long>

    @Query("SELECT * FROM (SELECT * FROM messages WHERE threadId = :threadId ORDER BY timestamp DESC, id DESC LIMIT :n) ORDER BY timestamp, id")
    suspend fun recent(threadId: Long, n: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE threadId = :threadId AND timestamp >= :since ORDER BY timestamp, id")
    suspend fun since(threadId: Long, since: Long): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE threadId = :threadId AND (timestamp < :ts OR (timestamp = :ts AND id < :id)) ORDER BY timestamp DESC, id DESC LIMIT :n")
    suspend fun before(threadId: Long, ts: Long, id: Long, n: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE threadId = :threadId AND (timestamp > :ts OR (timestamp = :ts AND id >= :id)) ORDER BY timestamp, id LIMIT :n")
    suspend fun fromHere(threadId: Long, ts: Long, id: Long, n: Int): List<MessageEntity>

    @Query("SELECT body FROM messages WHERE fromMe = 1 ORDER BY timestamp DESC LIMIT :n")
    suspend fun sentBodies(n: Int): List<String>

    @Query("SELECT * FROM threads WHERE messageCount > 0 ORDER BY lastTimestamp DESC LIMIT :n")
    suspend fun recentThreads(n: Int): List<ThreadEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun message(id: Long): MessageEntity?

    /** [threadId] 0 searches every conversation. */
    @Query(
        """SELECT m.* FROM messages_fts JOIN messages m ON m.id = messages_fts.rowid
           WHERE messages_fts MATCH :match AND (:threadId = 0 OR m.threadId = :threadId)
           ORDER BY m.timestamp DESC LIMIT :limit""",
    )
    suspend fun search(match: String, threadId: Long, limit: Int): List<MessageEntity>

    @Upsert
    suspend fun saveProfile(profile: ProfileEntity)

    @Query("SELECT * FROM profiles WHERE threadId = :threadId")
    fun profile(threadId: Long): Flow<ProfileEntity?>

    @Query("SELECT p.threadId, t.title, p.summary, p.updatedAt, p.savedToContactAt FROM profiles p JOIN threads t ON t.id = p.threadId ORDER BY p.updatedAt DESC")
    fun profiles(): Flow<List<ProfileRow>>

    @Query("DELETE FROM threads")
    suspend fun deleteAllThreads()

    @Query("DELETE FROM profiles")
    suspend fun deleteAllProfiles()
}

@Database(
    entities = [ThreadEntity::class, MessageEntity::class, MessageFts::class, ProfileEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, AppDb::class.java, "threadmind.db").build()
    }
}
