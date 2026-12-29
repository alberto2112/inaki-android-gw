package dev.inaki.app.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.inaki.app.data.crypto.AesGcmCipher
import dev.inaki.app.data.crypto.KeystoreKey
import dev.inaki.app.data.db.DatabaseKey
import dev.inaki.app.data.db.InakiDatabase
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.SessionEntity
import dev.inaki.core.api.Agent
import dev.inaki.core.servers.Server
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real Android Keystore and SQLCipher: what the JVM tests cannot cover. */
@RunWith(AndroidJUnit4::class)
class EncryptedStorageTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alias = "inaki.instrumented-test"
    private val keyFile get() = context.filesDir.resolve("test-db.key")

    @Before
    fun clean() {
        context.deleteDatabase(InakiDatabase.FILE_NAME)
        keyFile.delete()
    }

    @After
    fun tidy() {
        clean()
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }

    @Test
    fun keystoreKeyIsNotExportableAndRoundTrips() {
        val key = KeystoreKey.getOrCreate(alias)
        val cipher = AesGcmCipher { key }

        assertNull(key.encoded)
        assertContentEquals("tok".toByteArray(), cipher.decrypt(cipher.encrypt("tok".toByteArray(), "a".toByteArray()), "a".toByteArray()))
        assertEquals(key, KeystoreKey.getOrCreate(alias))
    }

    @Test
    fun databaseFileIsEncryptedAndReopensWithTheWrappedKey() = runTest {
        val cipher = AesGcmCipher { KeystoreKey.getOrCreate(alias) }
        val first = InakiDatabase.key(context, keyFile, cipher).load()
        assertIs<DatabaseKey.Loaded.Created>(first)
        InakiDatabase.open(context, first).let { db ->
            RoomServerRepository(db).insert(Server("srv-1", "Casa", "https://inaki.example.com", null, null))
            db.close()
        }

        val header = context.getDatabasePath(InakiDatabase.FILE_NAME).inputStream().use { it.readNBytes(16) }
        assertFalse(String(header, Charsets.US_ASCII).startsWith("SQLite format 3"))

        val second = InakiDatabase.key(context, keyFile, cipher).load()
        assertIs<DatabaseKey.Loaded.Existing>(second)
        InakiDatabase.open(context, second).let { db ->
            assertEquals("Casa", RoomServerRepository(db).get("srv-1")!!.alias)
            db.close()
        }
    }

    @Test
    fun aWrongPassphraseCannotReadTheDatabase() = runTest {
        val cipher = AesGcmCipher { KeystoreKey.getOrCreate(alias) }
        InakiDatabase.open(context, InakiDatabase.key(context, keyFile, cipher).load()).let { db ->
            RoomServerRepository(db).insert(Server("srv-1", "Casa", "https://h", null, null))
            db.close()
        }

        val wrong = DatabaseKey.Loaded.Existing(ByteArray(32) { 7 })
        val db = InakiDatabase.open(context, wrong)
        assertFailsWith<Exception> { RoomServerRepository(db).all() }
        db.close()
    }

    @Test
    fun aLostKeyDropsTheOldDatabaseAndStartsAnEmptyOne() = runTest {
        val cipher = AesGcmCipher { KeystoreKey.getOrCreate(alias) }
        InakiDatabase.open(context, InakiDatabase.key(context, keyFile, cipher).load()).let { db ->
            RoomServerRepository(db).insert(Server("srv-1", "Casa", "https://h", null, null))
            db.close()
        }
        java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

        val reloaded = InakiDatabase.key(context, keyFile, cipher).load()

        assertTrue(assertIs<DatabaseKey.Loaded.Created>(reloaded).previousLost)
        InakiDatabase.open(context, reloaded).let { db ->
            assertEquals(emptyList(), RoomServerRepository(db).all())
            db.close()
        }
    }

    @Test
    fun deletingAServerCascadesUnderSqlCipher() = runTest {
        val cipher = AesGcmCipher { KeystoreKey.getOrCreate(alias) }
        val db = InakiDatabase.open(context, InakiDatabase.key(context, keyFile, cipher).load())
        val repo = RoomServerRepository(db)
        repo.insert(Server("srv-1", "Casa", "https://h", null, null))
        repo.replaceAgents("srv-1", listOf(Agent("a", "A", null)))
        db.sessionDao().upsert(
            listOf(SessionEntity("srv-1", "s1", "a", "persistente", null, "2026-12-02T10:00:00+00:00", "2026-12-02T10:00:00+00:00", 0, false)),
        )

        repo.delete("srv-1")

        assertEquals(emptyList(), repo.agents("srv-1"))
        assertEquals(emptyList(), db.sessionDao().forServer("srv-1"))
        db.close()
    }
}
