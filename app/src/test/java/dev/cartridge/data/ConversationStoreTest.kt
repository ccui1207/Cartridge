package dev.cartridge.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ConversationStoreTest {
    private lateinit var database: CartridgeDatabase
    private lateinit var files: File
    private lateinit var store: ConversationStore

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        files = context.filesDir
        database = Room.inMemoryDatabaseBuilder(context, CartridgeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = ConversationStore(database.conversations(), files)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun listsNewestSessionFirstAndCascadesMessagesWhenDeleted() = runBlocking {
        val older = store.insertSession(SessionEntity(title = "older", cartridgeId = null, updatedAt = 10))
        val newer = store.insertSession(SessionEntity(title = "newer", cartridgeId = "json", updatedAt = 20))
        store.insertMessage(MessageEntity(sessionId = newer, role = "user", content = "hi", imagePath = null, createdAt = 21))
        store.insertMessage(MessageEntity(sessionId = newer, role = "assistant", content = "yo", imagePath = null, createdAt = 22))

        val listed = store.listSessions()
        assertEquals(listOf(newer, older), listed.map { it.id })
        assertEquals("newer", store.latestSession()?.title)
        assertEquals(listOf("hi", "yo"), store.messages(newer).map { it.content })

        store.deleteSession(newer)

        assertNull(store.session(newer))
        assertTrue(store.messages(newer).isEmpty())
        assertEquals(listOf(older), store.listSessions().map { it.id })
    }

    @Test
    fun migratingVersionTwoPreservesExistingReplyAndSources() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "trial-migration.db"
        context.deleteDatabase(name)
        val path = context.getDatabasePath(name)
        path.parentFile!!.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            old.execSQL("CREATE TABLE sessions (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL, cartridge_id TEXT, updated_at INTEGER NOT NULL)")
            old.execSQL("""
                CREATE TABLE messages (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    session_id INTEGER NOT NULL,
                    role TEXT NOT NULL,
                    content TEXT NOT NULL,
                    image_path TEXT,
                    created_at INTEGER NOT NULL,
                    sources_json TEXT,
                    FOREIGN KEY(session_id) REFERENCES sessions(id) ON UPDATE NO ACTION ON DELETE CASCADE
                )
            """.trimIndent())
            old.execSQL("CREATE INDEX index_messages_session_id ON messages (session_id)")
            old.execSQL("INSERT INTO sessions (id, title, updated_at) VALUES (1, '旧会话', 1)")
            old.execSQL("INSERT INTO messages (session_id, role, content, created_at, sources_json) VALUES (1, 'assistant', '旧回复', 2, '[]')")
            old.version = 2
        }

        val migrated = Room.databaseBuilder(context, CartridgeDatabase::class.java, name)
            .addMigrations(MIGRATION_2_3)
            .build()
        try {
            val reply = migrated.conversations().messages(1).single()
            assertEquals("旧回复", reply.content)
            assertEquals("[]", reply.sourcesJson)
            assertNull(reply.trialTaskId)
        } finally {
            migrated.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun updatingReplyContentKeepsTheRecordedTrialTask() = runBlocking {
        val session = store.insertSession(SessionEntity(title = "trial", cartridgeId = null, updatedAt = 1))
        val reply = store.insertMessage(
            MessageEntity(
                sessionId = session,
                role = "assistant",
                content = "",
                imagePath = null,
                createdAt = 2,
                trialTaskId = "inspection",
            ),
        )
        store.updateContent(reply, "生成中断", null)

        val stored = store.messages(session).single()
        assertEquals("生成中断", stored.content)
        assertEquals("inspection", stored.trialTaskId)
    }

    @Test
    fun deletingASessionRemovesItsImageFiles() = runBlocking {
        val session = store.insertSession(SessionEntity(title = "photo", cartridgeId = "vision", updatedAt = 5))
        val image = File(files, "chat_images/one.jpg")
        image.parentFile!!.mkdirs()
        image.writeText("jpeg")
        val outside = File(files, "models/keep.gguf")
        outside.parentFile!!.mkdirs()
        outside.writeText("base")
        store.insertMessage(
            MessageEntity(
                sessionId = session,
                role = "user",
                content = "",
                imagePath = "chat_images/one.jpg",
                createdAt = 6,
            ),
        )
        store.insertMessage(
            MessageEntity(
                sessionId = session,
                role = "user",
                content = "keep",
                imagePath = "../models/keep.gguf",
                createdAt = 7,
            ),
        )

        store.deleteSession(session)

        assertTrue(!image.exists())
        assertTrue(outside.exists())
        assertTrue(store.messages(session).isEmpty())
    }
}
