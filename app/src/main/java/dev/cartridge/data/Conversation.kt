package dev.cartridge.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "cartridge_id") val cartridgeId: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = SessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("session_id")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    val role: String,
    val content: String,
    @ColumnInfo(name = "image_path") val imagePath: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "sources_json") val sourcesJson: String? = null,
    @ColumnInfo(name = "trial_task_id") val trialTaskId: String? = null,
)

@Dao
interface ConversationDao {
    @Query("SELECT * FROM sessions ORDER BY updated_at DESC")
    suspend fun listSessions(): List<SessionEntity>

    @Query("SELECT * FROM sessions ORDER BY updated_at DESC LIMIT 1")
    suspend fun latestSession(): SessionEntity?

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun session(id: Long): SessionEntity?

    @Insert
    suspend fun insertSession(session: SessionEntity): Long

    @Query("UPDATE sessions SET updated_at = :updatedAt WHERE id = :id")
    suspend fun touch(id: Long, updatedAt: Long)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteSession(id: Long)

    @Query("SELECT * FROM messages WHERE session_id = :sessionId ORDER BY created_at ASC, id ASC")
    suspend fun messages(sessionId: Long): List<MessageEntity>

    @Query("SELECT image_path FROM messages WHERE session_id = :sessionId AND image_path IS NOT NULL")
    suspend fun imagePaths(sessionId: Long): List<String>

    @Insert
    suspend fun insertMessage(message: MessageEntity): Long

    @androidx.room.Transaction
    suspend fun beginTurn(user: MessageEntity): Long {
        insertMessage(user)
        val assistantId = insertMessage(user.copy(role = "assistant", content = "", imagePath = null, createdAt = user.createdAt + 1))
        touch(user.sessionId, user.createdAt)
        return assistantId
    }

    @Query("UPDATE messages SET content = :content, sources_json = :sourcesJson WHERE id = :id")
    suspend fun updateContent(id: Long, content: String, sourcesJson: String?)
}

@Database(entities = [SessionEntity::class, MessageEntity::class], version = 3, exportSchema = false)
abstract class CartridgeDatabase : RoomDatabase() {
    abstract fun conversations(): ConversationDao
}

internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN sources_json TEXT")
    }
}

internal val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE messages ADD COLUMN trial_task_id TEXT")
    }
}
