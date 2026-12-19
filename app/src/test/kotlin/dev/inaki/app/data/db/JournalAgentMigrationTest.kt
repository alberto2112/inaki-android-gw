package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.journal.JournalEntry
import dev.inaki.core.journal.JournalOutcome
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
import java.time.Instant
import kotlin.test.assertEquals

/** A device on version 13 keeps its journal and gains which agent made each entry (per-agent-device-tools S14). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JournalAgentMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "journal-agent-migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 13 exactly as Room exported it (`schemas/.../13.json`), with one journal entry. */
    private fun createVersion13() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/13.json").readText())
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
            db.execSQL(
                "INSERT INTO journal (at, server, tool, outcome, summary, detail) " +
                    "VALUES (1000, 'Casa', 'notify', 'DONE', 'Notification', 'Requested by: you')",
            )
            db.version = 13
        }
    }

    @Test
    fun `version 13 keeps its journal, old rows without an agent, new rows with one`() = runTest {
        createVersion13()

        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val store = RoomJournalStore(db)
            store.insert(
                JournalEntry(
                    at = Instant.ofEpochMilli(2000), server = "Casa", tool = "get_location", outcome = JournalOutcome.REFUSED,
                    summary = "Location: tool_disabled", detail = "x", agentId = "dev", agentName = "Dev",
                ),
            )

            val rows = store.entriesSince(Instant.EPOCH).sortedBy { it.at }
            assertEquals(listOf("notify", "get_location"), rows.map { it.tool })
            assertEquals(listOf(null to null, "dev" to "Dev"), rows.map { it.agentId to it.agentName })
        } finally {
            db.close()
        }
    }
}
