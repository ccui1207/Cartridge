package dev.cartridge.data

import android.content.Context
import androidx.room.Room
import java.io.File

internal const val CHAT_IMAGES = "chat_images"

internal fun resolveChatImage(filesDir: File, relative: String?): File? {
    if (relative.isNullOrBlank()) return null
    val root = File(filesDir, CHAT_IMAGES).canonicalFile
    val file = File(filesDir, relative).canonicalFile
    if (!file.toPath().startsWith(root.toPath())) return null
    return file
}

internal class ConversationStore(
    private val dao: ConversationDao,
    private val filesDir: File,
) {
    suspend fun listSessions(): List<SessionEntity> = dao.listSessions()

    suspend fun latestSession(): SessionEntity? = dao.latestSession()

    suspend fun latestForModel(modelSha256: String, cartridgeId: String?): SessionEntity? =
        dao.latestForModel(modelSha256, cartridgeId)

    suspend fun session(id: Long): SessionEntity? = dao.session(id)

    suspend fun messages(sessionId: Long): List<MessageEntity> = dao.messages(sessionId)

    suspend fun insertSession(session: SessionEntity): Long = dao.insertSession(session)

    suspend fun touch(id: Long, updatedAt: Long) = dao.touch(id, updatedAt)

    suspend fun beginTurn(user: MessageEntity, modelSha256: String, cartridgeId: String?): TurnIds =
        dao.beginTurn(user, modelSha256, cartridgeId)

    suspend fun insertMessage(message: MessageEntity): Long = dao.insertMessage(message)

    suspend fun updateContent(id: Long, content: String, sourcesJson: String?) =
        dao.updateContent(id, content, sourcesJson)

    suspend fun deleteSession(id: Long) {
        val images = dao.imagePaths(id)
        dao.deleteSession(id)
        for (relative in images) {
            resolveChatImage(filesDir, relative)?.delete()
        }
    }
}

@Volatile
private var database: CartridgeDatabase? = null

internal fun cartridgeDatabase(context: Context): CartridgeDatabase {
    database?.let { return it }
    return synchronized(CartridgeDatabase::class.java) {
        database ?: Room.databaseBuilder(
            context.applicationContext,
            CartridgeDatabase::class.java,
            "cartridge.db",
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build().also { database = it }
    }
}
