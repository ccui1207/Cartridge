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
    fun recentChatsStayWithTheirBaseAndCartridge() = runBlocking {
        val a = "ab".repeat(32)
        val b = "cd".repeat(32)
        fun user(time: Long) = MessageEntity(
            sessionId = 0, role = "user", content = "hello", imagePath = null, createdAt = time,
        )
        val first = store.beginTurn(user(1), a, null)
        val card = store.beginTurn(user(2), a, "notes")
        val other = store.beginTurn(user(3), b, "notes")

        assertEquals(first.sessionId, store.latestForModel(a, null)?.id)
        assertEquals(card.sessionId, store.latestForModel(a.uppercase(), "notes")?.id)
        assertEquals(other.sessionId, store.latestForModel(b, "notes")?.id)
        assertNull(store.latestForModel(b, null))
        val wrong = user(4).copy(sessionId = card.sessionId)
        assertTrue(runCatching { store.beginTurn(wrong, b, "notes") }.isFailure)
        assertTrue(runCatching { store.beginTurn(wrong, a, null) }.isFailure)
        assertEquals(2, store.messages(card.sessionId).size)
        assertEquals(2L, store.session(card.sessionId)?.updatedAt)
        assertEquals(card.sessionId, store.beginTurn(wrong, a, "notes").sessionId)
        assertEquals(4, store.messages(card.sessionId).size)
    }

    @Test
    fun reopeningDatabaseRestoresTheSelectedChatPerModelAndCartridge() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "model-switch-reopen.db"
        context.deleteDatabase(name)
        fun open() = Room.databaseBuilder(context, CartridgeDatabase::class.java, name).build()
        fun user(text: String) = MessageEntity(
            sessionId = 0, role = "user", content = text, imagePath = null, createdAt = 5,
        )
        val a = "11".repeat(32)
        val b = "22".repeat(32)
        val first = open()
        try {
            val dao = first.conversations()
            val older = dao.beginTurn(user("older"), a, "one")
            val newer = dao.beginTurn(user("newer"), a, "one")
            assertEquals(newer.sessionId, dao.latestForModel(a, "one")?.id)
            dao.beginTurn(user("second card"), a, "two")
            dao.beginTurn(user("second base"), b, null)
            dao.touch(older.sessionId, 8)
        } finally {
            first.close()
        }
        val next = open()
        try {
            val dao = next.conversations()
            assertEquals("older", dao.latestForModel(a, "one")?.title)
            assertEquals("second card", dao.latestForModel(a, "two")?.title)
            assertEquals("second base", dao.latestForModel(b, null)?.title)
            assertNull(dao.latestForModel(a, null))
        } finally {
            next.close()
            context.deleteDatabase(name)
        }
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
            .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
            .build()
        try {
            val reply = migrated.conversations().messages(1).single()
            assertEquals("旧回复", reply.content)
            assertEquals("[]", reply.sourcesJson)
            assertNull(reply.trialTaskId)
            assertNull(migrated.conversations().session(1)?.modelSha256)
            val user = MessageEntity(sessionId = 1, role = "user", content = "继续", imagePath = null, createdAt = 3)
            val hash = "ab".repeat(32)
            assertNull(migrated.conversations().latestForModel(hash, null))
            assertTrue(runCatching { migrated.conversations().beginTurn(user, hash, "wrong") }.isFailure)
            assertNull(migrated.conversations().session(1)?.modelSha256)
            migrated.conversations().beginTurn(user, hash, null)
            assertEquals(hash, migrated.conversations().session(1)?.modelSha256)
            assertEquals("旧回复", migrated.conversations().messages(1).first().content)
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
