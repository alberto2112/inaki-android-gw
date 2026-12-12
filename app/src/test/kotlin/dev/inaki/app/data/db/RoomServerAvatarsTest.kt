package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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

/** Each server's avatar kept on the device only; version 10 migrates to hold them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomServerAvatarsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "server-avatars-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 10 exactly as Room exported it (`schemas/.../10.json`), with two servers. */
    private fun createVersion10() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/10.json").readText())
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
            db.version = 10
        }
    }

    private fun open() = Room.databaseBuilder(context, InakiDatabase::class.java, name)
        .addMigrations(*InakiDatabase.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `version 10 keeps its servers and gains their avatars`() = runTest {
        createVersion10()
        val db = open()
        try {
            assertEquals(listOf("Casa", "Oficina"), RoomServerRepository(db).all().map { it.alias })

            val avatars = RoomServerAvatars(db)
            val photo = byteArrayOf(1, 2, 3)
            avatars.put(ServerAvatar("srv-1", photo = photo))
            avatars.put(ServerAvatar("srv-2", color = 3))

            assertEquals(ServerAvatar("srv-1", photo = byteArrayOf(1, 2, 3)), avatars.get("srv-1"))
            assertEquals(
                mapOf("srv-1" to ServerAvatar("srv-1", photo = photo), "srv-2" to ServerAvatar("srv-2", color = 3)),
                avatars.observe().first(),
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun `the default look clears the stored avatar`() = runTest {
        createVersion10()
        val db = open()
        try {
            val avatars = RoomServerAvatars(db)
            avatars.put(ServerAvatar("srv-1", color = 2, photo = byteArrayOf(9)))
            avatars.put(ServerAvatar("srv-1", color = 2))
            assertEquals(ServerAvatar("srv-1", color = 2), avatars.get("srv-1"))

            avatars.put(ServerAvatar("srv-1"))
            assertNull(avatars.get("srv-1"))
        } finally {
            db.close()
        }
    }

    @Test
    fun `removing a server removes its avatar`() = runTest {
        createVersion10()
        val db = open()
        try {
            val avatars = RoomServerAvatars(db)
            avatars.put(ServerAvatar("srv-1", color = 1))
            avatars.put(ServerAvatar("srv-2", color = 4))

            RoomServerRepository(db).delete("srv-1")

            assertNull(avatars.get("srv-1"))
            assertEquals(ServerAvatar("srv-2", color = 4), avatars.get("srv-2"))
        } finally {
            db.close()
        }
    }
}
