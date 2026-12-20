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

/** Version 15 → 16: the photo column goes (the photo is the server's now), the color stays (agent-avatar S11). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentAvatarColorMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "avatar-color-migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 15 exactly as Room exported it, with avatars that have a color, a photo, both, and a second server. */
    private fun createVersion15() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/15.json").readText())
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
            db.execSQL("INSERT INTO agent_avatars (serverId, agentId, color, photo) VALUES ('srv-1', 'color-only', 3, NULL)")
            db.execSQL("INSERT INTO agent_avatars (serverId, agentId, color, photo) VALUES ('srv-1', 'both', 5, x'010203')")
            db.execSQL("INSERT INTO agent_avatars (serverId, agentId, color, photo) VALUES ('srv-1', 'photo-only', NULL, x'0405')")
            db.execSQL("INSERT INTO agent_avatars (serverId, agentId, color, photo) VALUES ('srv-2', 'dev', 0, NULL)")
            db.version = 15
        }
    }

    private fun open() = Room.databaseBuilder(context, InakiDatabase::class.java, name)
        .addMigrations(*InakiDatabase.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `colors survive, photos are dropped, and a row that only had a photo reads as the default`() = runTest {
        createVersion15()
        val db = open()
        try {
            val avatars = RoomAgentAvatars(db)
            assertEquals(
                mapOf(
                    AgentKey("srv-1", "color-only") to AgentAvatar(AgentKey("srv-1", "color-only"), 3),
                    AgentKey("srv-1", "both") to AgentAvatar(AgentKey("srv-1", "both"), 5),
                    AgentKey("srv-2", "dev") to AgentAvatar(AgentKey("srv-2", "dev"), 0),
                ),
                avatars.observe().first(),
            )
            val columns = db.openHelper.readableDatabase.query("PRAGMA table_info(agent_avatars)").use { c ->
                buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) }
            }
            assertEquals(listOf("serverId", "agentId", "color"), columns)
        } finally {
            db.close()
        }
    }

    @Test
    fun `the migrated table still cascades with its server and keeps the server index`() = runTest {
        createVersion15()
        val db = open()
        try {
            val avatars = RoomAgentAvatars(db)
            RoomServerRepository(db).delete("srv-1")
            assertEquals(setOf(AgentKey("srv-2", "dev")), avatars.observe().first().keys)
            val indexes = db.openHelper.readableDatabase.query("PRAGMA index_list(agent_avatars)").use { c ->
                buildList { while (c.moveToNext()) add(c.getString(c.getColumnIndexOrThrow("name"))) }
            }
            assertEquals(true, "index_agent_avatars_serverId" in indexes)
        } finally {
            db.close()
        }
    }
}
