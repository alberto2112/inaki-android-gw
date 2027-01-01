package dev.inaki.desktop

import dev.inaki.app.data.db.RoomEphemeralStore
import dev.inaki.app.data.db.RoomFolderCopies
import dev.inaki.app.data.db.RoomServerRepository
import dev.inaki.app.data.db.RoomSessionFolders
import dev.inaki.app.data.db.RoomSessionStore
import dev.inaki.app.data.folders.FolderItem
import dev.inaki.core.api.User
import dev.inaki.core.ephemeral.Ephemeral
import dev.inaki.core.servers.FolderSync
import dev.inaki.core.servers.Server
import dev.inaki.core.servers.ServerManager
import dev.inaki.core.servers.ServerPairing
import dev.inaki.core.servers.TokenVault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The folders of several devices of a person, each with its database, against the same servers (folder-sync). */
class FolderSyncTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val certificates = HandshakeCertificates.Builder().heldCertificate(certificate).addTrustedCertificate(certificate.certificate).build()
    private val client = OkHttpClient.Builder().sslSocketFactory(certificates.sslSocketFactory(), certificates.trustManager).build()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val home = FolderServer(certificates)
    private val work = FolderServer(certificates)
    private val devices = mutableListOf<Device>()

    private inner class Device(name: String) {
        val database = DesktopDatabase.open(folder.root.resolve("$name.db"))
        val asked = mutableListOf<String>()
        val folders = RoomSessionFolders(database) { asked += it }
        val servers = RoomServerRepository(database)
        private val vault = object : TokenVault {
            override suspend fun get(serverId: String) = "tok"
            override suspend fun put(serverId: String, token: String) = Unit
            override suspend fun remove(serverId: String) = Unit
        }

        // A new one each time: what a server can do is read again, as when the app starts.
        private fun sync() = FolderSync(servers, ServerManager(servers, vault, client) { "x" }, RoomFolderCopies(database), scope)

        suspend fun sync(vararg ids: String = arrayOf("home", "work")) = ids.map { sync().sync(it) }

        suspend fun id(name: String) = folders.observe().first().folders.single { it.name == name }.id

        suspend fun create(name: String, first: FolderItem) = folders.create(name, first)

        suspend fun file(item: FolderItem, name: String?) = folders.move(item, name?.let { id(it) })

        suspend fun rename(from: String, to: String) = folders.rename(id(from), to)

        suspend fun delete(name: String) = folders.delete(id(name))

        suspend fun above(name: String, other: String) = folders.moveAbove(id(name), id(other))

        /** The folders in their order, each with what is in it. */
        suspend fun shown(): List<Pair<String, Set<String>>> {
            val book = folders.observe().first()
            return book.folders.map { f -> f.name to book.filed.filterValues { it == f.id }.keys.map { it.sessionId }.toSet() }
        }

        suspend fun folded(name: String) = folders.observe().first().folders.single { it.name == name }.folded
    }

    private fun device(name: String) = Device(name).also { device ->
        devices += device
        runBlocking {
            for ((id, server) in listOf("home" to home, "work" to work)) {
                device.servers.insert(Server(id, id, server.url, null, ServerPairing("dev", User("marta", "Marta", "usuario"))))
            }
        }
    }

    private val phone by lazy { device("phone") }
    private val laptop by lazy { device("laptop") }
    private val h1 = FolderItem("home", "h1")
    private val h2 = FolderItem("home", "h2")
    private val h3 = FolderItem("home", "h3")
    private val w1 = FolderItem("work", "w1")
    private val temporary = FolderItem("home", "e1", ephemeral = true)

    private suspend fun Device.keepsTemporary() = RoomEphemeralStore(database).create(Ephemeral("home", "e1", "atlas", null, null, 1, 1))

    @After
    fun tearDown() {
        scope.cancel()
        devices.forEach { it.database.close() }
        home.close()
        work.close()
    }

    @Test
    fun `every device shows the same folders, in the same order, with the same sessions`() = runBlocking {
        phone.create("Trip", h1)
        phone.file(w1, "Trip")
        phone.create("Garden", h2)
        assertEquals(listOf("home", "work", "home"), phone.asked)
        phone.sync()
        laptop.sync()

        assertEquals(listOf("Garden" to setOf("h2"), "Trip" to setOf("h1", "w1")), laptop.shown())
        assertEquals(phone.shown(), laptop.shown())
        // Each server knows only its own sessions, and only the folders that have one.
        assertEquals(listOf("Garden" to listOf("h2"), "Trip" to listOf("h1")), home.all().map { it.name to it.sessions })
        assertEquals(listOf("Trip" to listOf("w1")), work.all().map { it.name to it.sessions })

        laptop.above("Trip", "Garden")
        laptop.rename("Garden", "Yard")
        laptop.file(h1, "Yard")
        laptop.sync()
        phone.sync()

        assertEquals(listOf("Trip" to setOf("w1"), "Yard" to setOf("h1", "h2")), phone.shown())

        phone.delete("Yard")
        phone.sync()
        laptop.sync()
        assertEquals(listOf("Trip" to setOf("w1")), laptop.shown())
    }

    @Test
    fun `nothing is sent twice, nor when nothing changed`() = runBlocking {
        phone.create("Trip", h1)
        phone.sync()
        val before = home.changes.size

        phone.sync()
        phone.file(h1, "Trip")
        phone.file(h2, null)
        phone.rename("Trip", "Trip")
        phone.above("Trip", "Trip")
        phone.sync()

        assertEquals(before, home.changes.size)
    }

    @Test
    fun `the same folder made on two devices is one`() = runBlocking {
        phone.create("Trip", h1)
        laptop.create("Trip", h2)
        laptop.file(w1, "Trip")
        phone.sync()
        laptop.sync()
        phone.sync()

        assertEquals(listOf("Trip" to setOf("h1", "h2", "w1")), phone.shown())
        assertEquals(phone.shown(), laptop.shown())
        assertEquals(1, home.all().size)
    }

    @Test
    fun `a name that exists files the session there, and cannot be given to another folder`() = runBlocking {
        phone.create("Trip", h1)
        phone.create("Garden", h2)
        phone.create("Trip", w1)
        phone.rename("Garden", "Trip")

        assertEquals(listOf("Garden" to setOf("h2"), "Trip" to setOf("h1", "w1")), phone.shown())
    }

    @Test
    fun `what is done without connection shows at once and goes later`() = runBlocking {
        phone.create("Trip", h1)
        phone.sync()
        laptop.sync()
        home.down = true
        laptop.rename("Trip", "Lisbon")
        laptop.create("Garden", h2)
        assertEquals(listOf(false, true), laptop.sync())
        assertEquals(listOf("Garden" to setOf("h2"), "Lisbon" to setOf("h1")), laptop.shown())

        home.down = false
        laptop.sync()
        phone.sync()

        assertEquals(laptop.shown(), phone.shown())
        assertEquals(listOf("Garden", "Lisbon"), home.all().map { it.name })
    }

    @Test
    fun `what was deleted on another device does not come back`() = runBlocking {
        phone.create("Trip", h1)
        phone.sync()
        laptop.sync()
        home.down = true
        laptop.rename("Trip", "Lisbon")
        laptop.file(h2, "Lisbon")
        home.down = false
        phone.delete("Trip")
        phone.sync()

        laptop.sync()
        phone.sync()

        assertEquals(emptyList(), home.all())
        assertEquals(emptyList(), laptop.shown())
        assertEquals(emptyList(), phone.shown())
    }

    @Test
    fun `deleting a folder forgets what was on its way into it`() = runBlocking {
        phone.create("Trip", h1)
        phone.create("Garden", h2)
        phone.sync()
        phone.file(h1, "Garden")
        phone.delete("Garden")
        phone.sync()

        // It does not go back to the one it was in before.
        assertEquals(listOf("Trip" to emptySet<String>()), phone.shown())
    }

    @Test
    fun `a folder deleted and made again is a new one`() = runBlocking {
        phone.create("Trip", h1)
        phone.file(h2, "Trip")
        phone.sync()
        laptop.sync()
        phone.delete("Trip")
        phone.create("Trip", h1)
        phone.sync()
        laptop.sync()

        assertEquals(listOf("Trip" to setOf("h1")), phone.shown())
        assertEquals(phone.shown(), laptop.shown())
    }

    @Test
    fun `an answer that was lost does not repeat the folder, nor lose what was done after`() = runBlocking {
        phone.create("Trip", h1)
        home.losesAnswer = true
        phone.sync()
        phone.rename("Trip", "Lisbon")
        // In one go: nothing else would ask again.
        phone.sync()
        laptop.sync()

        assertEquals(listOf("Lisbon" to setOf("h1")), phone.shown())
        assertEquals(phone.shown(), laptop.shown())
        assertEquals(1, home.all().size)
    }

    @Test
    fun `an answer that was lost does not undo what another device did after`() = runBlocking {
        phone.create("Trip", h1)
        home.losesAnswer = true
        phone.sync()
        laptop.sync()
        laptop.rename("Trip", "Lisbon")
        laptop.sync()
        phone.sync()

        assertEquals(listOf("Lisbon" to setOf("h1")), phone.shown())
    }

    @Test
    fun `what is done while a change is on its way is not lost`() = runBlocking {
        laptop.create("Trip", h2)
        laptop.sync()
        phone.create("Trip", h1)
        // The server already had that folder, with another id, and the person renames it meanwhile.
        home.meanwhile = { if (it == "POST /v1/folders") runBlocking { phone.rename("Trip", "Lisbon") }.also { home.meanwhile = {} } }
        phone.sync()
        phone.sync()
        laptop.sync()

        assertEquals(listOf("Lisbon" to setOf("h1", "h2")), phone.shown())
        assertEquals(phone.shown(), laptop.shown())

        home.meanwhile = { if (it == "GET /v1/folders") runBlocking { phone.file(h1, null) }.also { home.meanwhile = {} } }
        phone.sync()
        assertEquals(listOf("Lisbon" to setOf("h2")), phone.shown())
        phone.sync()
        assertEquals(listOf("h2"), home.all().single().sessions)
    }

    @Test
    fun `a folder deleted while it was being made does not stay`() = runBlocking {
        phone.create("Trip", h1)
        home.meanwhile = { if (it == "POST /v1/folders") runBlocking { phone.delete("Trip") }.also { home.meanwhile = {} } }
        phone.sync()
        phone.sync()

        assertEquals(emptyList(), phone.shown())
        assertEquals(emptyList(), home.all())
    }

    @Test
    fun `a folder made while others are being sent keeps its session`() = runBlocking {
        phone.create("A", h1)
        var made = 0
        home.meanwhile = {
            if (it == "POST /v1/folders") {
                made++
                if (made == 1) runBlocking { phone.create("B", h2) }
                if (made == 2) runBlocking { phone.create("C", h3) }
            }
        }
        phone.sync()
        home.meanwhile = {}
        phone.sync()
        laptop.sync()

        assertEquals(listOf("C" to setOf("h3"), "B" to setOf("h2"), "A" to setOf("h1")), phone.shown())
        assertEquals(phone.shown(), laptop.shown())
    }

    @Test
    fun `names that go round are given, also between three folders`() = runBlocking {
        phone.create("A", h1)
        phone.create("B", h2)
        phone.create("C", h3)
        phone.sync()
        laptop.sync()
        phone.rename("A", "T")
        phone.rename("B", "A")
        phone.rename("T", "B")
        phone.sync()
        laptop.sync()
        assertEquals(mapOf("B" to setOf("h1"), "A" to setOf("h2"), "C" to setOf("h3")), laptop.shown().toMap())

        phone.rename("A", "T")
        phone.rename("B", "A")
        phone.rename("C", "B")
        phone.rename("T", "C")
        phone.sync()
        laptop.sync()
        assertEquals(mapOf("A" to setOf("h1"), "C" to setOf("h2"), "B" to setOf("h3")), laptop.shown().toMap())
        assertEquals(phone.shown(), laptop.shown())
        assertEquals(setOf("A", "B", "C"), home.all().map { it.name }.toSet())
    }

    @Test
    fun `a name another device took first is not taken from it`() = runBlocking {
        phone.create("A", h1)
        phone.create("B", h2)
        phone.sync()
        laptop.create("C", h3)
        laptop.sync()
        phone.rename("A", "C")
        phone.rename("B", "A")
        phone.sync()
        laptop.sync()

        // Nor does the one that waited for a name that never got free.
        assertEquals(mapOf("A" to setOf("h1"), "B" to setOf("h2"), "C" to setOf("h3")), phone.shown().toMap())
        assertEquals(phone.shown(), laptop.shown())
    }

    @Test
    fun `a folder made without an answer and deleted elsewhere does not come back`() = runBlocking {
        phone.create("Trip", h1)
        home.losesAnswer = true
        phone.sync()
        laptop.sync()
        laptop.delete("Trip")
        laptop.sync()
        phone.sync()

        assertEquals(emptyList(), home.all())
        assertEquals(emptyList(), phone.shown())
    }

    /** The connection goes with the answer, so nothing tells the phone that the server has the folder. */
    private suspend fun makeUnheard(name: String, item: FolderItem) {
        phone.create(name, item)
        home.losesAnswer = true
        home.meanwhile = { if (it == "POST /v1/folders") home.down = true }
        phone.sync()
        assertEquals(name, home.all().last { it.name == name }.name)
        home.down = false
        home.meanwhile = {}
    }

    @Test
    fun `a folder that takes the name of one made without an answer is another one`() = runBlocking {
        makeUnheard("A", h1)
        phone.create("B", h2)
        phone.rename("A", "C")
        phone.rename("B", "A")
        phone.sync()
        laptop.sync()

        assertEquals(mapOf("C" to setOf("h1"), "A" to setOf("h2")), phone.shown().toMap())
        assertEquals(phone.shown(), laptop.shown())
    }

    @Test
    fun `a folder the server knows takes the name of one made without an answer`() = runBlocking {
        phone.create("B", h2)
        phone.sync()
        makeUnheard("A", h1)
        phone.rename("A", "C")
        phone.rename("B", "A")
        phone.sync()
        laptop.sync()

        assertEquals(mapOf("C" to setOf("h1"), "A" to setOf("h2")), phone.shown().toMap())
        assertEquals(phone.shown(), laptop.shown())
    }

    @Test
    fun `what is filed while its folder turns out to be renamed goes where the folder went`() = runBlocking {
        phone.create("Trip", h1)
        phone.file(w1, "Trip")
        phone.sync()
        laptop.sync()
        work.down = true
        laptop.rename("Trip", "Lisbon")
        laptop.sync()
        work.down = false
        home.meanwhile = { if (it == "GET /v1/folders") runBlocking { phone.file(h2, "Trip") }.also { home.meanwhile = {} } }
        phone.sync("home")
        phone.sync("home")

        assertEquals(mapOf("Lisbon" to setOf("h1", "h2"), "Trip" to setOf("w1")), phone.shown().toMap())
    }

    @Test
    fun `a server that is down gets its part later, and the folder is one again`() = runBlocking {
        laptop.keepsTemporary()
        phone.create("Trip", h1)
        phone.file(w1, "Trip")
        phone.sync()
        laptop.sync()
        laptop.file(temporary, "Trip")
        laptop.folders.setFolded(laptop.id("Trip"), true)

        work.down = true
        phone.rename("Trip", "Lisbon")
        phone.sync()
        assertEquals(listOf("Lisbon" to setOf("h1", "w1")), phone.shown())
        work.down = false
        laptop.sync()
        // The accepted limit: until the phone can tell the other server.
        assertEquals(setOf("Lisbon" to setOf("h1"), "Trip" to setOf("w1", "e1")), laptop.shown().toSet())

        phone.sync()
        laptop.sync()
        assertEquals(listOf("Lisbon" to setOf("h1", "w1", "e1")), laptop.shown())
        assertTrue(laptop.folded("Lisbon"))
    }

    @Test
    fun `folders renamed elsewhere keep their fold and their ephemerals`() = runBlocking {
        laptop.keepsTemporary()
        phone.create("A", h1)
        phone.create("B", h2)
        phone.sync()
        laptop.sync()
        laptop.file(temporary, "B")
        laptop.folders.setFolded(laptop.id("B"), true)

        phone.rename("B", "C")
        phone.rename("A", "B")
        phone.sync()
        laptop.sync()

        assertEquals(listOf("C" to setOf("h2", "e1"), "B" to setOf("h1")), laptop.shown())
        assertEquals(true to false, laptop.folded("C") to laptop.folded("B"))
    }

    @Test
    fun `a folder of ephemerals alone is told to nobody, and a deleted one gives them back`() = runBlocking {
        phone.keepsTemporary()
        phone.create("Loose", temporary)
        phone.sync()
        assertEquals(emptyList(), phone.asked)
        assertEquals(emptyList(), home.all() + work.all())
        assertEquals(listOf("Loose" to setOf("e1")), phone.shown())

        phone.file(h1, "Loose")
        phone.sync()
        laptop.sync()
        laptop.delete("Loose")
        laptop.sync()
        phone.sync()
        assertEquals(emptyList(), phone.shown())
        assertEquals(listOf("e1"), RoomEphemeralStore(phone.database).observe().first().map { it.ephId })
    }

    @Test
    fun `a server that is not updated gets it all the day it is`() = runBlocking {
        home.capable = false
        phone.create("Trip", h1)
        phone.rename("Trip", "Lisbon")
        phone.create("Garden", h2)
        phone.above("Lisbon", "Garden")
        assertEquals(listOf(true, true), phone.sync())
        assertEquals(listOf("Lisbon" to setOf("h1"), "Garden" to setOf("h2")), phone.shown())

        home.capable = true
        phone.sync()
        laptop.sync()
        assertEquals(phone.shown(), laptop.shown())
        assertEquals(listOf("Lisbon", "Garden"), home.all().map { it.name })
    }

    @Test
    fun `many moves to the same place keep the order on every device`() = runBlocking {
        val names = ('A'..'F').map { it.toString() }
        names.forEachIndexed { i, name -> phone.create(name, FolderItem("home", "s$i")) }
        val order = names.reversed().toMutableList()
        // The gap between two folders halves each time, until all of them have to move.
        repeat(30) {
            val moved = order.last()
            phone.above(moved, order[1])
            order.remove(moved)
            order.add(1, moved)
            assertEquals(order, phone.shown().map { it.first })
        }
        phone.sync()
        laptop.sync()
        assertEquals(order, laptop.shown().map { it.first })
    }

    @Test
    fun `another account on a server takes nothing from the one before`() = runBlocking {
        phone.create("Trip", h1)
        phone.servers.clearAccountData("home")
        phone.sync()

        assertEquals(0, home.changes.size)
        assertEquals(listOf("Trip" to emptySet<String>()), phone.shown())
    }

    @Test
    fun `a session that is gone is not filed any more`() = runBlocking {
        phone.create("Trip", h1)
        phone.file(h2, "Trip")
        RoomSessionStore(phone.database).remove("home", "h1")
        phone.sync()

        assertEquals(listOf("h2"), home.all().single().sessions)
    }

    /** Whatever is done, on whichever device and with whichever server down, all end up alike. */
    @Test
    fun `after anything at all, every device ends up the same`() = runBlocking {
        val sessions = listOf("home", "work").flatMap { server -> (1..4).map { FolderItem(server, "$server$it") } }
        val names = listOf("A", "B", "C", "D")
        for (seed in 1..12) {
            val random = Random(seed)
            val done = mutableListOf<String>()
            repeat(40) {
                val device = if (random.nextBoolean()) phone else laptop
                val who = if (device === phone) "phone" else "laptop"
                val there = device.shown().map { it.first }
                val name = names.random(random)
                val one = there.randomOrNull(random)
                val session = sessions.random(random)
                when (random.nextInt(9)) {
                    0, 1 -> device.create(name, session).also { done += "$who create $name ${session.sessionId}" }
                    2 -> if (one != null) device.rename(one, name).also { done += "$who rename $one $name" }
                    3 -> if (one != null) device.delete(one).also { done += "$who delete $one" }
                    4 -> if (one != null) device.file(session, one).also { done += "$who file ${session.sessionId} $one" }
                    5 -> device.file(session, null).also { done += "$who unfile ${session.sessionId}" }
                    6 -> if (one != null) device.above(one, there.random(random)).also { done += "$who raise $one" }
                    7 -> {
                        val server = if (random.nextBoolean()) home else work
                        server.down = !server.down
                        if (random.nextInt(4) == 0) server.losesAnswer = true
                        done += "a server changes"
                    }
                    else -> device.sync().also { done += "$who sync" }
                }
            }
            home.down = false
            work.down = false
            repeat(3) {
                phone.sync()
                laptop.sync()
            }

            val told = "seed $seed: $done"
            assertEquals(phone.shown(), laptop.shown(), told)
            val kept = (home.all() + work.all()).groupBy { it.name }.mapValues { (_, same) -> same.flatMap { it.sessions }.toSet() }
            assertEquals(kept, phone.shown().toMap(), told)
            // No name given meanwhile to let others go round stays.
            assertEquals(emptySet(), kept.keys - names.toSet(), told)
        }
    }
}
