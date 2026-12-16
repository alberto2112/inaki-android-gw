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

/** Each session's auto-play switch, kept on the device only (audio-autoplay S1); version 12 migrates to hold them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomAutoPlayTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "auto-play-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 12 exactly as Room exported it (`schemas/.../12.json`), with two servers, a draft and a read mark. */
    private fun createVersion12() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/12.json").readText())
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
            db.execSQL("INSERT INTO drafts (chatKey, text) VALUES ('session:srv-1:s1', 'a medias')")
            db.execSQL("INSERT INTO read_marks (serverId, sessionId, messageId) VALUES ('srv-1', 's1', 42)")
            db.version = 12
        }
    }

    private fun open() = Room.databaseBuilder(context, InakiDatabase::class.java, name)
        .addMigrations(*InakiDatabase.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `version 12 keeps its servers, drafts and read marks and gains auto-play, off everywhere`() = runTest {
        createVersion12()
        val db = open()
        try {
            assertEquals(listOf("Casa", "Oficina"), RoomServerRepository(db).all().map { it.alias })
            assertEquals("a medias", RoomDraftStore(db).read("session:srv-1:s1"))
            assertEquals(42L, RoomReadMarks(db).session("srv-1", "s1").read())

            val autoPlay = RoomAutoPlay(db)
            assertNull(autoPlay.opened("srv-1", "s1").first())
            autoPlay.turnOn("srv-1", "s1", at = 1_000)
            assertEquals(1_000L, autoPlay.opened("srv-1", "s1").first())
        } finally {
            db.close()
        }
    }

    @Test
    fun `each session keeps its own switch, and turning it off forgets it`() = runTest {
        createVersion12()
        val db = open()
        try {
            val autoPlay = RoomAutoPlay(db)
            autoPlay.turnOn("srv-1", "s1", at = 1_000)
            autoPlay.turnOn("srv-1", "s2", at = 2_000)
            autoPlay.turnOn("srv-2", "s1", at = 3_000)
            autoPlay.turnOff("srv-1", "s1")

            assertNull(autoPlay.opened("srv-1", "s1").first())
            assertEquals(2_000L, autoPlay.opened("srv-1", "s2").first())
            assertEquals(3_000L, autoPlay.opened("srv-2", "s1").first())
        } finally {
            db.close()
        }
    }

    @Test
    fun `removing a server removes its switches`() = runTest {
        createVersion12()
        val db = open()
        try {
            val autoPlay = RoomAutoPlay(db)
            autoPlay.turnOn("srv-1", "s1", at = 1_000)
            autoPlay.turnOn("srv-2", "s1", at = 3_000)

            RoomServerRepository(db).delete("srv-1")

            assertNull(autoPlay.opened("srv-1", "s1").first())
            assertEquals(3_000L, autoPlay.opened("srv-2", "s1").first())
        } finally {
            db.close()
        }
    }

    @Test
    fun `a message sent opens the window again only where auto-play is on`() = runTest {
        createVersion12()
        val db = open()
        try {
            val autoPlay = RoomAutoPlay(db)
            autoPlay.turnOn("srv-1", "s1", at = 1_000)

            autoPlay.reopen("srv-1", "s1", at = 5_000)
            autoPlay.reopen("srv-1", "s2", at = 5_000)

            assertEquals(5_000L, autoPlay.opened("srv-1", "s1").first())
            assertNull(autoPlay.opened("srv-1", "s2").first())
        } finally {
            db.close()
        }
    }
}
