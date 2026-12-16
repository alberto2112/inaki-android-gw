package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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

/** The newest message read in each session, kept on the device only (first-unread S1); version 11 migrates to hold them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomReadMarksTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "read-marks-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 11 exactly as Room exported it (`schemas/.../11.json`), with two servers and a draft. */
    private fun createVersion11() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/11.json").readText())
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
            db.version = 11
        }
    }

    private fun open() = Room.databaseBuilder(context, InakiDatabase::class.java, name)
        .addMigrations(*InakiDatabase.MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `version 11 keeps its servers and drafts and gains read marks`() = runTest {
        createVersion11()
        val db = open()
        try {
            assertEquals(listOf("Casa", "Oficina"), RoomServerRepository(db).all().map { it.alias })
            assertEquals("a medias", RoomDraftStore(db).read("session:srv-1:s1"))

            val mark = RoomReadMarks(db).session("srv-1", "s1")
            assertNull(mark.read())
            mark.write(42)
            assertEquals(42L, mark.read())
        } finally {
            db.close()
        }
    }

    @Test
    fun `a new mark replaces the old one, and each session keeps its own`() = runTest {
        createVersion11()
        val db = open()
        try {
            val marks = RoomReadMarks(db)
            marks.session("srv-1", "s1").write(10)
            marks.session("srv-1", "s1").write(7)
            marks.session("srv-1", "s2").write(30)
            marks.session("srv-2", "s1").write(50)

            assertEquals(7L, marks.session("srv-1", "s1").read())
            assertEquals(30L, marks.session("srv-1", "s2").read())
            assertEquals(50L, marks.session("srv-2", "s1").read())
        } finally {
            db.close()
        }
    }

    @Test
    fun `removing a server removes its marks`() = runTest {
        createVersion11()
        val db = open()
        try {
            val marks = RoomReadMarks(db)
            marks.session("srv-1", "s1").write(10)
            marks.session("srv-2", "s1").write(50)

            RoomServerRepository(db).delete("srv-1")

            assertNull(marks.session("srv-1", "s1").read())
            assertEquals(50L, marks.session("srv-2", "s1").read())
        } finally {
            db.close()
        }
    }
}
