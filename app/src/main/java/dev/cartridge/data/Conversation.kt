package dev.cartridge.data

import dev.cartridge.localized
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
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    @ColumnInfo(name = "cartridge_id") val cartridgeId: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "model_sha256") val modelSha256: String? = null,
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
    @Query("SELECT * FROM sessions ORDER BY updated_at DESC, id DESC")
    suspend fun listSessions(): List<SessionEntity>

    @Query("SELECT * FROM sessions ORDER BY updated_at DESC, id DESC LIMIT 1")
    suspend fun latestSession(): SessionEntity?

    @Query("""
        SELECT * FROM sessions
        WHERE model_sha256 = :modelSha256 COLLATE NOCASE AND cartridge_id IS :cartridgeId
        ORDER BY updated_at DESC, id DESC LIMIT 1
    """)
    suspend fun latestForModel(modelSha256: String, cartridgeId: String?): SessionEntity?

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

    // Pre-v4 conversations have no reliable base identity. Bind them only on the first new turn.
    @Query("""
        UPDATE sessions SET model_sha256 = :modelSha256, updated_at = :updatedAt
        WHERE id = :id AND (model_sha256 IS NULL OR model_sha256 = :modelSha256 COLLATE NOCASE)
        AND cartridge_id IS :cartridgeId
    """)
    suspend fun bindAndTouch(id: Long, modelSha256: String, cartridgeId: String?, updatedAt: Long): Int

    @Transaction
    suspend fun beginTurn(user: MessageEntity, modelSha256: String, cartridgeId: String?): TurnIds {
        val now = user.createdAt
        val sessionId = if (user.sessionId == 0L) {
            insertSession(SessionEntity(
                title = user.content.trim().take(20).ifEmpty { localized("图片", "Image") },
                cartridgeId = cartridgeId,
                updatedAt = now,
                modelSha256 = modelSha256,
            ))
        } else {
            check(bindAndTouch(user.sessionId, modelSha256, cartridgeId, now) == 1) { localized("会话与当前模型或卡带不匹配", "Conversation belongs to a different model or cartridge") }
            user.sessionId
        }
        insertMessage(user.copy(sessionId = sessionId))
        val assistantId = insertMessage(MessageEntity(
            sessionId = sessionId, role = "assistant", content = "", imagePath = null, createdAt = now + 1,
        ))
        return TurnIds(sessionId, assistantId)
    }

    @Query("UPDATE messages SET content = :content, sources_json = :sourcesJson WHERE id = :id")
    suspend fun updateContent(id: Long, content: String, sourcesJson: String?)
}

data class TurnIds(val sessionId: Long, val assistantId: Long)

@Database(entities = [SessionEntity::class, MessageEntity::class], version = 4, exportSchema = false)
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

internal val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sessions ADD COLUMN model_sha256 TEXT")
    }
}
