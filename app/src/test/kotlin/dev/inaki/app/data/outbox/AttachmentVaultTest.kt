package dev.inaki.app.data.outbox

import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSink
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S16: the files of queued messages, kept sealed until they are sent. */
class AttachmentVaultTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dir by lazy { File(folder.root, "outbox") }
    private val vault by lazy { AttachmentVault(dir) }

    private fun RequestBody.bytes(): ByteArray = Buffer().also(::writeTo).readByteArray()

    @Test
    fun `a kept file is sealed on disk and reads back whole, with its size`() {
        val plain = "una foto de la cena".toByteArray()

        val sealed = vault.seal(plain.toRequestBody())

        assertEquals(plain.size.toLong(), sealed.size)
        val onDisk = File(dir, sealed.blob).readBytes()
        assertTrue(!String(onDisk, Charsets.ISO_8859_1).contains("cena"))
        val body = assertNotNull(vault.open(sealed.blob, sealed.key, "image/jpeg", sealed.size))
        assertEquals(plain.size.toLong(), body.contentLength())
        assertEquals("image/jpeg", body.contentType().toString())
        assertContentEquals(plain, body.bytes())
        assertContentEquals(plain, body.bytes(), "it can be sent again after a failed try")
    }

    @Test
    fun `a file that is gone or damaged does not open`() {
        val sealed = vault.seal("hola".toByteArray().toRequestBody())
        val other = vault.seal("chau".toByteArray().toRequestBody())
        File(dir, other.blob).appendBytes(byteArrayOf(0))
        vault.delete(sealed.blob)

        assertNull(vault.open(sealed.blob, sealed.key, "audio/mp4", sealed.size))
        assertNull(vault.open(other.blob, other.key, "audio/mp4", other.size))
    }

    /** A file that is there but cannot be read right now is not lost: the send is tried again later. */
    @Test
    fun `a file that cannot be read right now is an error, not a lost file`() {
        val sealed = vault.seal("hola".toByteArray().toRequestBody())
        val file = File(dir, sealed.blob)
        file.delete()
        file.mkdir() // Still there, but opening it to read fails with an IOException.

        assertFailsWith<IOException> { vault.open(sealed.blob, sealed.key, "audio/mp4", sealed.size) }
    }

    @Test
    fun `a file that cannot be read leaves nothing behind`() {
        val unreadable = object : RequestBody() {
            override fun contentType() = null

            override fun writeTo(sink: BufferedSink) {
                sink.write(ByteArray(70_000))
                throw SecurityException("grant gone")
            }
        }

        assertFailsWith<IOException> { vault.seal(unreadable) }

        assertEquals(emptyList(), dir.listFiles().orEmpty().toList())
    }

    @Test
    fun `sweeping removes only old files no message keeps`() {
        val kept = vault.seal("a".toByteArray().toRequestBody())
        val orphan = vault.seal("b".toByteArray().toRequestBody())
        val fresh = vault.seal("c".toByteArray().toRequestBody())
        File(dir, kept.blob).setLastModified(1_000)
        File(dir, orphan.blob).setLastModified(1_000)
        File(dir, fresh.blob).setLastModified(5_000)

        vault.sweep(keep = setOf(kept.blob), since = 2_000)

        assertEquals(setOf(kept.blob, fresh.blob), dir.listFiles()!!.map { it.name }.toSet())
    }
}
