package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.data.folders.FolderBook
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.core.api.Session
import dev.inaki.core.ephemeral.Ephemeral
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals

/** The folders of the sessions list on this device (folder-sync); versions 18 and 21 migrate to hold them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomSessionFoldersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "session-folders-test.db"
    private val s1 = FolderItem("srv-1", "s1")
    private val s2 = FolderItem("srv-1", "s2")

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** A version exactly as Room exported it, with a server, a session and what [more] puts. */
    private fun createVersion(version: Int, more: (SQLiteDatabase) -> Unit = {}) {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/$version.json").readText())
            .jsonObject.getValue("database").jsonObject
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            schema.getValue("entities").jsonArray.forEach { entity ->
                val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
                db.execSQL(entity.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    db.execSQL(index.jsonObject.getValue("createSql").jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            schema.getValue("setupQueries").jsonArray.forEach { db.execSQL(it.jsonPrimitive.content) }
            db.execSQL("INSERT INTO servers (id, alias, url) VALUES ('srv-1', 'Casa', 'https://a')")
            db.execSQL(
                "INSERT INTO sessions (serverId, sessionId, agentId, kind, title, createdAt, updatedAt, unread, working) " +
                    "VALUES ('srv-1', 's1', 'inaki', 'persistente', 'Charla', 't0', 't1', 2, 0)",
            )
            more(db)
            db.version = version
        }
    }

    private fun withFolders(
        create: () -> Unit = { createVersion(18) },
        block: suspend (InakiDatabase, RoomSessionFolders) -> Unit,
    ) = runTest {
        create()
        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            block(db, RoomSessionFolders(db) {})
        } finally {
            db.close()
        }
    }

    private suspend fun RoomSessionFolders.names() = observe().first().folders.map { it.name }

    private suspend fun RoomSessionFolders.idOf(name: String) = observe().first().folders.single { it.name == name }.id

    @Test
    fun `version 18 keeps its sessions and gains folders`() = withFolders { db, folders ->
        assertEquals(listOf("Charla"), db.sessionDao().forServer("srv-1").map { it.title })
        folders.create("Viaje", s1)

        val book = folders.observe().first()
        assertEquals("Viaje", book.folderOf(s1)?.name)
        assertEquals(false, book.folders.single().folded)
    }

    /** folder-sync S6. */
    @Test
    fun `version 21 loses its folders and nothing else`() = withFolders(
        create = {
            createVersion(21) { db ->
                db.execSQL("INSERT INTO ephemerals (serverId, ephId, agentId, title, createdAt, updatedAt) VALUES ('srv-1', 'e1', 'inaki', 'Suelta', 1, 1)")
                db.execSQL("INSERT INTO folders VALUES (1, 'Viaje', 0, 1)")
                db.execSQL("INSERT INTO folder_items VALUES ('srv-1', 's1', 0, 1), ('srv-1', 'e1', 1, 1)")
            }
        },
    ) { db, folders ->
        assertEquals(FolderBook(), folders.observe().first())
        assertEquals(listOf("Charla" to 2), db.sessionDao().forServer("srv-1").map { it.title to it.unread })
        assertEquals(listOf("Suelta"), RoomEphemeralStore(db).observe().first().map { it.title })

        folders.create("Viaje", s1)
        assertEquals("Viaje", folders.observe().first().folderOf(s1)?.name)
    }

    @Test
    fun `a sync that rewrites the sessions keeps them filed`() = withFolders { db, folders ->
        folders.create("Viaje", s1)
        RoomSessionStore(db).replace("srv-1", listOf(Session("s1", "inaki", Session.KIND_PERSISTENT, "Otra", "t0", "t2")))

        assertEquals("Viaje", folders.observe().first().folderOf(s1)?.name)
    }

    @Test
    fun `a session is in one folder at most, and can leave it`() = withFolders { _, folders ->
        folders.create("Viaje", s1)
        folders.create("Casa", s1)
        assertEquals(mapOf(s1 to folders.idOf("Casa")), folders.observe().first().filed)

        folders.move(s1, folders.idOf("Viaje"))
        assertEquals("Viaje", folders.observe().first().folderOf(s1)?.name)
        folders.move(s1, null)
        assertEquals(emptyMap(), folders.observe().first().filed)
        folders.move(s1, 999)
        assertEquals(emptyMap(), folders.observe().first().filed)
    }

    @Test
    fun `a new folder goes on top, and a folder can go right above another`() = withFolders { _, folders ->
        listOf("A", "B", "C", "D").forEach { folders.create(it, s1) }
        assertEquals(listOf("D", "C", "B", "A"), folders.names())
        folders.moveAbove(folders.idOf("A"), folders.idOf("B"))
        assertEquals(listOf("D", "C", "A", "B"), folders.names())
        folders.moveAbove(folders.idOf("B"), folders.idOf("D"))
        assertEquals(listOf("B", "D", "C", "A"), folders.names())
        folders.moveAbove(folders.idOf("B"), 999)
        folders.create("E", s1)
        assertEquals(listOf("E", "B", "D", "C", "A"), folders.names())
    }

    @Test
    fun `a folder keeps its new name and its fold, and deleting it leaves its sessions`() = withFolders { db, folders ->
        folders.create("Viaje", s1)
        val id = folders.idOf("Viaje")
        folders.rename(id, "Lisboa")
        folders.setFolded(id, true)
        assertEquals("Lisboa" to true, folders.observe().first().folders.single().let { it.name to it.folded })

        folders.delete(id)
        assertEquals(emptyList(), folders.names())
        assertEquals(emptyMap(), folders.observe().first().filed)
        assertEquals(listOf("s1"), db.sessionDao().forServer("srv-1").map { it.sessionId })
    }

    @Test
    fun `deleting a session, an ephemeral or their server forgets where they were filed`() = withFolders { db, folders ->
        // An ephemeral with the id of a session is still another thing.
        val eph = FolderItem("srv-1", "s1", ephemeral = true)
        RoomEphemeralStore(db).create(Ephemeral("srv-1", "s1", "inaki", null, null, 1, 1))
        folders.create("Viaje", s1)
        val id = folders.idOf("Viaje")
        folders.move(eph, id)
        folders.move(s2, id)

        RoomSessionStore(db).remove("srv-1", "s1")
        assertEquals(setOf(eph, s2), folders.observe().first().filed.keys)
        RoomEphemeralStore(db).delete("srv-1", "s1")
        assertEquals(setOf(s2), folders.observe().first().filed.keys)
        RoomServerRepository(db).delete("srv-1")
        assertEquals(emptySet(), folders.observe().first().filed.keys)
        assertEquals(listOf("Viaje"), folders.names())
    }

    @Test
    fun `another account on the server starts with nothing filed`() = withFolders { db, folders ->
        folders.create("Viaje", s1)
        RoomServerRepository(db).clearAccountData("srv-1")
        assertEquals(emptyMap(), folders.observe().first().filed)
        assertEquals(listOf("Viaje"), folders.names())
    }

    @Test
    fun `filing a session of a server just forgotten does nothing`() = withFolders { db, folders ->
        folders.create("Viaje", s1)
        RoomServerRepository(db).delete("srv-1")
        folders.move(s1, folders.idOf("Viaje"))
        folders.create("Casa", s1)
        assertEquals(listOf("Viaje"), folders.names())
        assertEquals(emptyMap(), folders.observe().first().filed)
    }
}
