package dev.inaki.app.ui.chat

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.data.db.InakiDatabase
import dev.inaki.app.data.db.RoomEphemeralStore
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.core.api.ApiResult
import dev.inaki.core.api.Message
import dev.inaki.core.api.TurnState
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.ephemeral.EphemeralEvent
import dev.inaki.core.ephemeral.EphemeralTurn
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.TokenVault
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveEphemeralSourceTest {
    private lateinit var db: InakiDatabase
    private lateinit var repo: RoomServerRepository
    private lateinit var store: RoomEphemeralStore

    private object NoTokens : TokenVault {
        override suspend fun get(serverId: String): String? = null
        override suspend fun put(serverId: String, token: String) = Unit
        override suspend fun remove(serverId: String) = Unit
    }

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = RoomServerRepository(db)
        store = RoomEphemeralStore(db)
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))
        store.create(Ephemeral("srv-1", "aaaaaaaa", "inaki", null, null, 1, 1))
    }

    @After
    fun tearDown() = db.close()

    private fun source() = LiveEphemeralSource(
        serverId = "srv-1",
        ephId = "aaaaaaaa",
        servers = repo,
        manager = ServerManager(repo, NoTokens, OkHttpClient()) { "x" },
        store = store,
        online = kotlinx.coroutines.flow.flowOf(true),
        clock = { 77 },
    )

    /** S9: what a final returns is kept in the encrypted database, stamped with now. */
    @Test
    fun `a final is kept in the store`() = runTest {
        source().appendTurn(listOf(Message(role = "user", content = "hola")), TurnState(), "T")

        assertEquals(listOf("hola"), source().history().map { it.content })
        assertEquals("T", source().ephemeral()?.title)
        assertEquals(77, source().ephemeral()?.updatedAt)
    }

    /** S9: closing forgets the ephemeral here even when the server cannot be told. */
    @Test
    fun `closing an ephemeral of an unpaired server still forgets it here`() = runTest {
        val result = source().close()

        assertIs<ApiResult.HttpError>(result)
        assertNull(store.get("srv-1", "aaaaaaaa"))
    }

    /** S3: a server with no device token refuses the turn before anything runs. */
    @Test
    fun `a turn on an unpaired server is refused`() = runTest {
        val events = source().send(EphemeralTurn("inaki", "aaaaaaaa", emptyList(), null, "hola")).toList()

        val refused = assertIs<EphemeralEvent.Rejected>(events.single())
        assertEquals(ApiResult.NOT_AUTHENTICATED, (refused.error as ApiResult.HttpError).error)
    }
}
