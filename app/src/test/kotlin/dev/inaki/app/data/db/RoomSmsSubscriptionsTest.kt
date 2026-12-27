package dev.inaki.app.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.core.devicetools.SmsSubscription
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
import java.time.Instant
import kotlin.test.assertEquals

/** The SMS subscriptions on this device (listen-sms S1, S6, S12); version 19 migrates to hold them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomSmsSubscriptionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "sms-subscriptions-test.db"
    private val at = Instant.ofEpochMilli(1_000_000_000)
    private val sub = SmsSubscription("srv-1", "s1", "inaki", "Inaki", "+34600", "Isabelle", "dinner", 24, at.plusSeconds(86_400))

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    /** Version 19 exactly as Room exported it, with a server and a session. */
    private fun createVersion19() {
        val schema = Json.parseToJsonElement(File("schemas/dev.inaki.app.data.db.InakiDatabase/19.json").readText())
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
            db.version = 19
        }
    }

    private fun withStore(block: suspend (InakiDatabase, RoomOutbox, RoomSmsSubscriptions) -> Unit) = runTest {
        createVersion19()
        val db = Room.databaseBuilder(context, InakiDatabase::class.java, name)
            .addMigrations(*InakiDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val outbox = RoomOutbox(db, AttachmentVault(File(context.cacheDir, "vault")))
            block(db, outbox, RoomSmsSubscriptions(db, outbox))
        } finally {
            db.close()
        }
    }

    @Test
    fun `version 19 keeps its sessions and gains subscriptions`() = withStore { db, _, store ->
        assertEquals(listOf("Charla"), db.sessionDao().forServer("srv-1").map { it.title })
        store.put(sub)
        store.put(sub.copy(name = null, until = at))
        assertEquals(listOf(sub.copy(name = null, until = at)), store.observe().first())
    }

    @Test
    fun `renewing keeps what waits`() = withStore { _, _, store ->
        store.put(sub)
        store.hold(sub, "hola", at)
        store.put(sub.copy(until = at.plusSeconds(5)))
        assertEquals(listOf("hola"), store.waiting(sub).map { it.text })
    }

    @Test
    fun `delivering moves the SMS to the outbox and counts a turn`() = withStore { _, outbox, store ->
        store.put(sub)
        store.hold(sub, "uno", at)
        store.hold(sub, "dos", at.plusSeconds(1))
        val first = store.waiting(sub).first()
        store.deliver(sub, listOf(first.id), "[SMS] uno", at.plusSeconds(20))

        assertEquals(listOf("dos"), store.waiting(sub).map { it.text })
        assertEquals(listOf("s1" to "[SMS] uno"), outbox.waiting().map { it.sessionId to it.text })
        assertEquals(listOf(at.plusSeconds(20)), store.turns(sub, since = at))
        assertEquals(emptyList(), store.turns(sub, since = at.plusSeconds(20)))
        store.dropWaiting(sub)
        assertEquals(emptyList(), store.waiting(sub))
    }

    @Test
    fun `deleting the session, the account or the server ends it, with what waited`() = withStore { db, _, store ->
        suspend fun start() { store.put(sub); store.hold(sub, "hola", at) }
        start()
        RoomSessionStore(db).remove("srv-1", "s1")
        assertEquals(emptyList(), store.all())
        assertEquals(emptyList(), store.waiting(sub))
        start()
        RoomServerRepository(db).clearAccountData("srv-1")
        assertEquals(emptyList(), store.all())
        start()
        RoomServerRepository(db).delete("srv-1")
        assertEquals(emptyList(), store.all())
    }
}
