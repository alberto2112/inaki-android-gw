package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.core.api.Upload
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.api.TurnState
import dev.inaki.core.ephemeral.Ephemeral
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** The database of a device that already ran version 1 keeps its data when it gains ephemerals and the offline queue. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InakiDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 1 as Room created it (`schemas/.../1.json`), with one paired server and one session. */
    private fun createVersion1() {
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            V1_SCHEMA.forEach(db::execSQL)
            db.execSQL(
                "INSERT INTO servers VALUES ('srv-1', 'Casa', 'https://a', 8443, 'dev1', 'marta', 'Marta', 'usuario', 'pin', 41)",
            )
            db.execSQL(
                "INSERT INTO sessions VALUES ('srv-1', 's1', 'inaki', 'persistente', 'Compras', '2026-12-01', '2026-12-02', 1, 0)",
            )
            db.version = 1
        }
    }

    @Test
    fun `version 1 keeps its servers and sessions and gains ephemerals and the outbox`() = runTest {
        createVersion1()

        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val servers = RoomServerRepository(db)
            assertEquals(41L, servers.lastEventId("srv-1"))
            assertEquals("Marta", servers.get("srv-1")?.pairing?.user?.name)
            assertEquals(listOf("s1"), RoomSessionStore(db).observe().first().map { it.session.id })

            val ephemerals = RoomEphemeralStore(db)
            ephemerals.create(Ephemeral("srv-1", "aaaaaaaa", "inaki", null, null, 1, 1))
            ephemerals.appendTurn("srv-1", "aaaaaaaa", emptyList(), TurnState(), "T", now = 2)
            assertEquals("T", ephemerals.get("srv-1", "aaaaaaaa")?.title)

            val outbox = RoomOutbox(db, dev.inaki.app.data.outbox.AttachmentVault(java.io.File(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "vault")))
            outbox.add("srv-1", "s1", "hola", now = 3)
            assertEquals(listOf("hola"), outbox.waiting().map { it.text })
        } finally {
            db.close()
        }
    }

    /** Version 3 exactly as Room exported it (`schemas/.../3.json`), with one message waiting. */
    private fun createVersion3() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/3.json").readText())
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
            db.execSQL("INSERT INTO outbox (serverId, sessionId, text, createdAt) VALUES ('srv-1', 's1', 'escrito sin red', 5)")
            db.version = 3
        }
    }

    /** S16: a device on version 3 keeps its queued messages and can now queue files with them. */
    @Test
    fun `version 3 keeps its queue and gains files for queued messages`() = runTest {
        createVersion3()

        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val outbox = RoomOutbox(db, AttachmentVault(File(context.cacheDir, "vault")))
            val waiting = outbox.waiting().single()
            assertEquals("escrito sin red", waiting.text)
            assertEquals(emptyList(), waiting.files)

            val voice = Upload("voice.m4a", "audio/mp4", "aac".toByteArray().toRequestBody())
            val queued = outbox.add("srv-1", "s1", "", now = 6, voice = voice)
            assertEquals("voice.m4a", outbox.parts(queued.id)?.voice?.fileName)
        } finally {
            db.close()
        }
    }

    private companion object {
        val V1_SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS `servers` (`id` TEXT NOT NULL, `alias` TEXT NOT NULL, `url` TEXT NOT NULL, `port` INTEGER, `deviceId` TEXT, `userId` TEXT, `userName` TEXT, `userRole` TEXT, `certPin` TEXT, `lastEventId` INTEGER, PRIMARY KEY(`id`))",
            "CREATE TABLE IF NOT EXISTS `agents` (`serverId` TEXT NOT NULL, `agentId` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT, `position` INTEGER NOT NULL, PRIMARY KEY(`serverId`, `agentId`), FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_agents_serverId` ON `agents` (`serverId`)",
            "CREATE TABLE IF NOT EXISTS `sessions` (`serverId` TEXT NOT NULL, `sessionId` TEXT NOT NULL, `agentId` TEXT NOT NULL, `kind` TEXT NOT NULL, `title` TEXT, `createdAt` TEXT NOT NULL, `updatedAt` TEXT NOT NULL, `unread` INTEGER NOT NULL, `working` INTEGER NOT NULL, PRIMARY KEY(`serverId`, `sessionId`), FOREIGN KEY(`serverId`) REFERENCES `servers`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            "CREATE INDEX IF NOT EXISTS `index_sessions_serverId` ON `sessions` (`serverId`)",
            "CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)",
            "INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, 'b5951717a72d9beb2e18e207ee3ecd76')",
        )
    }
}
