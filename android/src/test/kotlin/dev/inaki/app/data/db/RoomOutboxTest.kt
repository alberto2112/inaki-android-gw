package dev.inaki.app.data.db

import android.content.Context
import androidx.room.Room
import dev.inaki.app.data.outbox.AttachmentVault
import dev.inaki.core.api.Message
import dev.inaki.core.api.Upload
import dev.inaki.core.outbox.QueuedFile
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSink
import java.io.File
import java.io.IOException
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.servers.Server
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomOutboxTest {
    private lateinit var db: InakiDatabase
    private lateinit var repo: RoomServerRepository
    private lateinit var outbox: RoomOutbox
    private lateinit var vaultDir: File

    @Before
    fun setUp() = runTest {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), InakiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = RoomServerRepository(db)
        vaultDir = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "vault").also { it.deleteRecursively() }
        outbox = RoomOutbox(db, AttachmentVault(vaultDir))
        repo.insert(Server("srv-1", "Casa", "https://a", null, null))
        repo.insert(Server("srv-2", "Oficina", "https://b", null, null))
    }

    @After
    fun tearDown() = db.close()

    /** S10: a queued message is shown in its own session, and waits to be sent oldest first. */
    @Test
    fun `queued messages are kept per session, oldest first`() = runTest {
        outbox.add("srv-1", "s1", "uno", now = 1)
        outbox.add("srv-2", "s9", "otro", now = 2)
        outbox.add("srv-1", "s1", "dos", now = 3)

        assertEquals(listOf("uno", "dos"), outbox.observe("srv-1", "s1").first().map { it.text })
        assertEquals(listOf("uno", "otro", "dos"), outbox.waiting().map { it.text })
    }

    /** chat-sync S6: the server's copy arrived, so the message and its files leave the device; the rest stay. */
    @Test
    fun `a confirmed message leaves the queue with its files`() = runTest {
        val photo = Upload("a.jpg", "image/jpeg", byteArrayOf(1, 2).toRequestBody())
        outbox.add("srv-1", "s1", "foto", now = 1, files = listOf(photo), clientMessageId = "c-1")
        outbox.add("srv-1", "s2", "otra sesión", now = 2, clientMessageId = "c-1")
        outbox.add("srv-1", "s1", "dos", now = 3, clientMessageId = "c-2")

        RoomMessageCache(db, confirm = outbox::confirm)
            .keep("srv-1", "s1", listOf(dev.inaki.core.api.Message(9, "user", "foto", clientMessageId = "c-1")))

        assertEquals(listOf("otra sesión", "dos"), outbox.waiting().map { it.text })
        assertEquals(0, vaultDir.listFiles()?.size ?: 0)
    }

    /** S10: a message the server refused for good is shown as failed and no longer sent. */
    @Test
    fun `a failed message is kept but no longer waiting`() = runTest {
        val first = outbox.add("srv-1", "s1", "uno", now = 1)
        outbox.add("srv-1", "s1", "dos", now = 2)

        outbox.fail(first.id, "sesion_no_encontrada")

        assertEquals(listOf("dos"), outbox.waiting().map { it.text })
        assertEquals(listOf("sesion_no_encontrada", null), outbox.observe("srv-1", "s1").first().map { it.failure })
    }

    /** S10: a refused message the person tries again waits to be sent, in its place. */
    @Test
    fun `a failed message tried again waits to be sent`() = runTest {
        val first = outbox.add("srv-1", "s1", "uno", now = 1)
        outbox.add("srv-1", "s1", "dos", now = 2)
        outbox.fail(first.id, "no_autenticado")

        outbox.retry(first.id)

        assertEquals(listOf("uno", "dos"), outbox.waiting().map { it.text })
        assertEquals(listOf(null, null), outbox.observe("srv-1", "s1").first().map { it.failure })
    }

    /** S10: cancelling (or sending) takes it out of the queue. */
    @Test
    fun `a removed message is gone`() = runTest {
        val queued = outbox.add("srv-1", "s1", "uno", now = 1)

        outbox.remove(queued.id)

        assertEquals(emptyList(), outbox.waiting())
    }

    /** S7: removing or unpairing a server drops its queue with the rest of its data. */
    @Test
    fun `a server's queue goes with its account data`() = runTest {
        outbox.add("srv-1", "s1", "uno", now = 1)
        outbox.add("srv-2", "s9", "otro", now = 2)

        repo.clearAccountData("srv-1")
        repo.delete("srv-2")

        assertEquals(emptyList(), outbox.waiting())
    }

    // --- files kept with a queued message (S16) ----------------------------------------

    private fun upload(name: String, mime: String, bytes: String) = Upload(name, mime, bytes.toByteArray().toRequestBody())

    private fun RequestBody.text() = Buffer().also(::writeTo).readUtf8()

    private fun blobs() = vaultDir.listFiles().orEmpty().map { it.name }.toSet()

    @Test
    fun `a share is kept with its files, shown in order, and read back for sending`() = runTest {
        val queued = outbox.add(
            "srv-1", "s1", "mirá esto", now = 1,
            files = listOf(upload("a.jpg", "image/jpeg", "foto"), upload("b.pdf", "application/pdf", "doc")),
        )

        val expected = listOf(QueuedFile("a.jpg", "image/jpeg"), QueuedFile("b.pdf", "application/pdf"))
        assertEquals(expected, queued.files)
        assertEquals(expected, outbox.observe("srv-1", "s1").first().single().files)
        assertEquals(expected, outbox.waiting().single().files)
        val parts = assertNotNull(outbox.parts(queued.id))
        assertEquals(listOf("foto", "doc"), parts.files.map { it.body.text() })
        assertEquals(listOf("a.jpg", "b.pdf"), parts.files.map { it.fileName })
        assertNull(parts.voice)
        assertEquals(2, blobs().size)
    }

    @Test
    fun `a voice note is kept as the voice part`() = runTest {
        val queued = outbox.add("srv-1", "s1", "", now = 1, voice = upload("voice.m4a", "audio/mp4", "aac"))

        assertEquals(listOf(QueuedFile("voice.m4a", "audio/mp4", voice = true)), queued.files)
        val parts = assertNotNull(outbox.parts(queued.id))
        assertEquals(emptyList(), parts.files)
        assertEquals("aac", parts.voice?.body?.text())
        assertEquals("audio/mp4", parts.voice?.mimeType)
    }

    @Test
    fun `sent or cancelled, a message's files leave the device`() = runTest {
        val queued = outbox.add("srv-1", "s1", "", now = 1, voice = upload("voice.m4a", "audio/mp4", "aac"))
        val other = outbox.add("srv-1", "s1", "", now = 2, files = listOf(upload("a.jpg", "image/jpeg", "foto")))

        outbox.remove(queued.id)

        assertEquals(1, blobs().size)
        assertNotNull(outbox.parts(other.id))
    }

    @Test
    fun `a file that cannot be read keeps nothing`() = runTest {
        val unreadable = Upload(
            "b.pdf", "application/pdf",
            object : RequestBody() {
                override fun contentType() = null

                override fun writeTo(sink: BufferedSink) = throw IOException("grant gone")
            },
        )

        assertFailsWith<IOException> {
            outbox.add("srv-1", "s1", "x", now = 1, files = listOf(upload("a.jpg", "image/jpeg", "foto"), unreadable))
        }

        assertEquals(emptyList(), outbox.waiting())
        assertEquals(emptySet(), blobs())
    }

    @Test
    fun `a message whose file is gone has no parts to send`() = runTest {
        val queued = outbox.add("srv-1", "s1", "", now = 1, voice = upload("voice.m4a", "audio/mp4", "aac"))
        vaultDir.listFiles()!!.forEach { it.delete() }

        assertNull(outbox.parts(queued.id))
    }

    @Test
    fun `files of a removed server are swept, those still queued stay`() = runTest {
        outbox.add("srv-1", "s1", "", now = 1, voice = upload("voice.m4a", "audio/mp4", "aac"))
        val kept = outbox.add("srv-2", "s9", "", now = 2, voice = upload("voice.m4a", "audio/mp4", "otro"))

        repo.clearAccountData("srv-1")
        outbox.sweep(since = Long.MAX_VALUE)

        assertEquals(1, blobs().size)
        assertEquals("otro", outbox.parts(kept.id)?.voice?.body?.text())
    }

    /** message-queue: on the server and not read yet, it stays whole here but there is nothing to send. */
    @Test
    fun `a message on the server keeps its files and does not wait to be sent`() = runTest {
        val photo = Upload("a.jpg", "image/jpeg", byteArrayOf(1, 2).toRequestBody())
        outbox.add("srv-1", "s1", "foto", now = 1, files = listOf(photo), clientMessageId = "c-1")
        outbox.add("srv-1", "s2", "otra sesión", now = 2, clientMessageId = "c-1")
        val cache = RoomMessageCache(db, confirm = outbox::confirm, delivered = outbox::delivered)

        cache.keep("srv-1", "s1", listOf(Message(9, "user", "foto", clientMessageId = "c-1", delivery = Message.QUEUED)))

        assertEquals(listOf("otra sesión"), outbox.waiting().map { it.text })
        val kept = outbox.observe("srv-1", "s1").first().single()
        assertEquals(true, kept.onServer)
        assertNotNull(outbox.parts(kept.id))

        cache.keep("srv-1", "s1", listOf(Message(9, "user", "foto", clientMessageId = "c-1")))

        assertEquals(emptyList(), outbox.observe("srv-1", "s1").first())
        assertEquals(0, vaultDir.listFiles()?.size ?: 0)
    }

    @Test
    fun `messages taken back wait again, and only those that were on the server count`() = runTest {
        outbox.add("srv-1", "s1", "uno", now = 1, clientMessageId = "c-1")
        outbox.add("srv-1", "s1", "dos", now = 2, clientMessageId = "c-2")
        outbox.delivered("srv-1", "s1", listOf("c-1"))

        assertEquals(false, outbox.returned("srv-1", "s1", listOf("c-2", "ajeno")))
        assertEquals(true, outbox.returned("srv-1", "s1", listOf("c-1", "c-2")))
        assertEquals(listOf("uno", "dos"), outbox.waiting().map { it.text })

        outbox.delivered("srv-1", "s1", listOf("c-1"))
        assertEquals(false, outbox.returnAll("srv-2"))
        assertEquals(true, outbox.returnAll("srv-1"))
        assertEquals(listOf("uno", "dos"), outbox.waiting().map { it.text })
    }

    @Test
    fun `an edited message keeps its place, and the original that was sent to take back`() = runTest {
        val id = outbox.add("srv-1", "s1", "uno", now = 1, clientMessageId = "c-1").id
        outbox.add("srv-1", "s1", "dos", now = 2, clientMessageId = "c-2")

        assertEquals(true, outbox.rewrite(id, "uno bis", "c-3"))
        assertEquals(true, outbox.rewrite(id, "uno ter", "c-4"))

        assertEquals(
            listOf(Triple("uno ter", "c-4", "c-1"), Triple("dos", "c-2", null)),
            outbox.waiting().map { Triple(it.text, it.clientMessageId, it.replaces) },
        )
        outbox.replaced(id)
        assertNull(outbox.waiting().first().replaces)
        outbox.remove(id)
        assertEquals(false, outbox.rewrite(id, "tarde", "c-5"))
    }

    @Test
    fun `a deleted session forgets only what was on the server`() = runTest {
        outbox.add("srv-1", "s1", "uno", now = 1, clientMessageId = "c-1")
        outbox.add("srv-1", "s1", "dos", now = 2, clientMessageId = "c-2")
        outbox.delivered("srv-1", "s1", listOf("c-1"))

        outbox.forget("srv-1", "s1")

        assertEquals(listOf("dos"), outbox.observe("srv-1", "s1").first().map { it.text })
    }
}
