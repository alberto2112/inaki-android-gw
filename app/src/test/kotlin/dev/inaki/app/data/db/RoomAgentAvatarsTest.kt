package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.devicetools.AgentKey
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
import kotlin.test.assertNull

/**
 * Each agent's avatar kept on the device only (per-agent-device-tools S13); version 14's server
 * avatars are dropped on the way to 15 (S12).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomAgentAvatarsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "agent-avatars-test.db"
    private val dev = AgentKey("srv-1", "dev")
    private val ops = AgentKey("srv-1", "ops")
    private val other = AgentKey("srv-2", "dev")

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 14 exactly as Room exported it (`schemas/.../14.json`), with two servers and a server avatar. */
    private fun createVersion14() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/14.json").readText())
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
            db.execSQL("INSERT INTO servers (id, alias, url) VALUES ('srv-2', 'Oficina', 'https://b')")
            db.execSQL("INSERT INTO server_avatars (serverId, color) VALUES ('srv-1', 3)")
            db.version = 14
        }
    }

    private fun open() = Room.databaseBuilder(context, InakiDatabase::class.java, name)
        .addMigrations(*InakiDatabase.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `version 14 keeps its servers, drops the server avatars and stores one avatar per agent`() = runTest {
        createVersion14()
        val db = open()
        try {
            assertEquals(listOf("Casa", "Oficina"), RoomServerRepository(db).all().map { it.alias })
            val avatars = RoomAgentAvatars(db)
            assertEquals(emptyMap(), avatars.observe().first())

            val photo = byteArrayOf(1, 2, 3)
            avatars.put(AgentAvatar(dev, photo = photo))
            avatars.put(AgentAvatar(ops, color = 3))
            avatars.put(AgentAvatar(other, color = 5))

            assertEquals(AgentAvatar(dev, photo = byteArrayOf(1, 2, 3)), avatars.get(dev))
            assertEquals(
                mapOf(dev to AgentAvatar(dev, photo = photo), ops to AgentAvatar(ops, color = 3), other to AgentAvatar(other, color = 5)),
                avatars.observe().first(),
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun `the default look clears the row, and removing a server removes its agents' avatars`() = runTest {
        createVersion14()
        val db = open()
        try {
            val avatars = RoomAgentAvatars(db)
            avatars.put(AgentAvatar(dev, color = 2, photo = byteArrayOf(9)))
            avatars.put(AgentAvatar(dev, color = 2))
            assertEquals(AgentAvatar(dev, color = 2), avatars.get(dev))

            avatars.put(AgentAvatar(dev))
            assertNull(avatars.get(dev))

            avatars.put(AgentAvatar(ops, color = 1))
            avatars.put(AgentAvatar(other, color = 4))
            RoomServerRepository(db).delete("srv-1")

            assertNull(avatars.get(ops))
            assertEquals(AgentAvatar(other, color = 4), avatars.get(other))
        } finally {
            db.close()
        }
    }
}
