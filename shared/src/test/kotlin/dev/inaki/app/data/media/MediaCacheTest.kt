package dev.inaki.app.data.media

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** S5: files streamed to disk, keyed by (server, file), least recently used out above the limit. */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private var tick = 0L
    private val limit = MutableStateFlow<Long?>(null)

    // Unconfined: a limit change is acted on as it happens (background tasks are skipped by advanceUntilIdle).
    private fun TestScope.cache(root: File = File(folder.root, "media")): MediaCache {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        return MediaCache(
            root = root,
            scope = CoroutineScope(backgroundScope.coroutineContext + dispatcher),
            limitBytes = limit,
            clock = { tick += 10_000; tick },
            io = dispatcher,
        )
    }

    private fun bytes(size: Int, fill: Int = 1): suspend (File) -> Boolean = { file ->
        file.writeBytes(ByteArray(size) { fill.toByte() })
        true
    }

    private val a = MediaKey("srv", "fileA")
    private val b = MediaKey("srv", "fileB")
    private val c = MediaKey("srv", "fileC")

    @Test
    fun `a file is fetched once and then served from disk`() = runTest {
        val cache = cache()
        var fetches = 0

        val first = cache.obtain(a, "foto.jpg") { f -> fetches++; f.writeText("DATA"); true }
        val second = cache.obtain(a, "foto.jpg") { fetches++; false }

        assertEquals(1, fetches)
        assertEquals("DATA", first!!.readText())
        assertEquals(first, second)
        assertEquals("foto.jpg", first.name)
        assertEquals(4L, cache.usage.value)
    }

    @Test
    fun `the same file id on two servers is two files`() = runTest {
        val cache = cache()

        val one = cache.obtain(MediaKey("srv-1", "f"), "x.txt") { it.writeText("one"); true }!!
        val two = cache.obtain(MediaKey("srv-2", "f"), "x.txt") { it.writeText("two"); true }!!

        assertEquals("one", one.readText())
        assertEquals("two", two.readText())
        assertEquals(6L, cache.usage.value)
    }

    @Test
    fun `a failed fetch caches nothing and leaves no partial file`() = runTest {
        val cache = cache()

        val result = cache.obtain(a, "x.bin") { it.writeText("half"); false }

        assertNull(result)
        assertEquals(0L, cache.usage.value)
        assertEquals(emptyList(), File(folder.root, "media").walkTopDown().filter { it.isFile }.toList())
        // And the next attempt starts over.
        assertNotNull(cache.obtain(a, "x.bin", bytes(3)))
    }

    @Test
    fun `a fetch that throws is a failure, not a crash`() = runTest {
        val cache = cache()

        assertNull(cache.obtain(a, "x.bin") { throw java.io.IOException("boom") })
        assertEquals(0L, cache.usage.value)
    }

    @Test
    fun `simultaneous requests for the same file download it once`() = runTest {
        val cache = cache()
        val gate = CompletableDeferred<Unit>()
        var fetches = 0
        val fetch: suspend (File) -> Boolean = { f ->
            fetches++
            gate.await()
            f.writeText("DATA")
            true
        }

        val first = async { cache.obtain(a, "x.txt", fetch) }
        val second = async { cache.obtain(a, "x.txt", fetch) }
        advanceUntilIdle()
        gate.complete(Unit)

        assertEquals(first.await(), second.await())
        assertEquals(1, fetches)
    }

    @Test
    fun `above the limit the least recently used file goes first`() = runTest {
        val cache = cache()
        limit.value = 100
        cache.obtain(a, "a.bin", bytes(40))
        cache.obtain(b, "b.bin", bytes(40))
        // A is used again: B is now the oldest.
        cache.obtain(a, "a.bin", bytes(40))

        cache.obtain(c, "c.bin", bytes(40))

        assertEquals(80L, cache.usage.value)
        assertNotNull(cache.cached(a))
        assertNull(cache.cached(b))
        assertNotNull(cache.cached(c))
    }

    /** media-library S10: looking at a file (its duration) is not using it: it stays where it was in the LRU order. */
    @Test
    fun `peeking at a file does not count as using it`() = runTest {
        val cache = cache()
        limit.value = 100
        cache.obtain(a, "a.bin", bytes(40))
        cache.obtain(b, "b.bin", bytes(40))

        assertNotNull(cache.peek(a))
        assertNull(cache.peek(c))
        cache.obtain(c, "c.bin", bytes(40))

        // A was only peeked at, so it is still the oldest and goes first.
        assertNull(cache.cached(a))
        assertNotNull(cache.cached(b))
    }

    @Test
    fun `a file in use is never evicted`() = runTest {
        val cache = cache()
        limit.value = 100
        cache.obtain(a, "a.bin", bytes(40))
        cache.obtain(b, "b.bin", bytes(40))
        val pin = cache.pin(a)

        cache.obtain(c, "c.bin", bytes(40))

        // A is the oldest but pinned: B goes instead.
        assertNotNull(cache.cached(a))
        assertNull(cache.cached(b))
        assertNotNull(cache.cached(c))

        // Once released it is fair game again, and the cache trims itself back under the limit.
        pin.close()
        pin.close() // closing twice releases once
        cache.obtain(b, "b.bin", bytes(40))
        assertNull(cache.cached(a))
        assertEquals(80L, cache.usage.value)
    }

    /** The window between obtaining a file and using it: nothing else's download may evict it. */
    @Test
    fun `a file obtained pinned is not evicted until the pin is closed`() = runTest {
        val cache = cache()
        limit.value = 100
        val pinned = cache.obtainPinned(a, "a.bin", bytes(40))!!
        assertEquals(40L, pinned.file.length())

        // Other downloads that would push the oldest file out: A is the oldest, and held.
        cache.obtain(b, "b.bin", bytes(40))
        cache.obtain(c, "c.bin", bytes(40))

        assertTrue(pinned.file.exists())
        assertNull(cache.cached(b), "B went instead")

        pinned.pin.close()
        cache.obtain(b, "b.bin", bytes(40))
        assertNull(cache.cached(a), "released: back under the limit")
    }

    @Test
    fun `a file already on disk comes back pinned too`() = runTest {
        val cache = cache()
        limit.value = 100
        cache.obtain(a, "a.bin", bytes(40))

        val pinned = cache.obtainPinned(a, "a.bin") { false }!!
        cache.obtain(b, "b.bin", bytes(40))
        cache.obtain(c, "c.bin", bytes(40))

        assertTrue(pinned.file.exists())
    }

    @Test
    fun `a failed fetch leaves nothing pinned`() = runTest {
        val cache = cache()
        limit.value = 100

        assertNull(cache.obtainPinned(a, "a.bin") { false })
        cache.obtain(a, "a.bin", bytes(40))
        cache.obtain(b, "b.bin", bytes(40))
        cache.obtain(c, "c.bin", bytes(40))

        assertNull(cache.cached(a), "no pin held it")
    }

    @Test
    fun `the file just obtained stays even when it alone exceeds the limit`() = runTest {
        val cache = cache()
        limit.value = 100
        cache.obtain(a, "a.bin", bytes(40))

        val big = cache.obtain(b, "big.bin", bytes(500))

        assertNotNull(big)
        assertTrue(big.exists())
        assertNull(cache.cached(a))
        assertEquals(500L, cache.usage.value)
    }

    @Test
    fun `lowering the limit trims the cache at once`() = runTest {
        val cache = cache()
        cache.obtain(a, "a.bin", bytes(40))
        cache.obtain(b, "b.bin", bytes(40))
        cache.obtain(c, "c.bin", bytes(40))
        assertEquals(120L, cache.usage.value)

        limit.value = 50
        advanceUntilIdle()

        assertEquals(40L, cache.usage.value)
        assertNull(cache.cached(a))
        assertNull(cache.cached(b))
        assertNotNull(cache.cached(c))
    }

    @Test
    fun `raising the limit evicts nothing`() = runTest {
        val cache = cache()
        limit.value = 100
        cache.obtain(a, "a.bin", bytes(40))
        cache.obtain(b, "b.bin", bytes(40))

        limit.value = 1_000
        advanceUntilIdle()

        assertEquals(80L, cache.usage.value)
    }

    @Test
    fun `unlimited keeps everything`() = runTest {
        val cache = cache()
        limit.value = null
        repeat(5) { cache.obtain(MediaKey("srv", "f$it"), "f.bin", bytes(1_000)) }

        assertEquals(5_000L, cache.usage.value)
    }

    @Test
    fun `clear removes what is not in use and keeps what is`() = runTest {
        val cache = cache()
        cache.obtain(a, "a.bin", bytes(40))
        cache.obtain(b, "b.bin", bytes(30))
        val pin = cache.pin(b)

        cache.clear()

        assertNull(cache.cached(a))
        assertNotNull(cache.cached(b))
        assertEquals(30L, cache.usage.value)

        pin.close()
        cache.clear()
        assertEquals(0L, cache.usage.value)
        assertEquals(emptyList(), File(folder.root, "media").walkTopDown().filter { it.isFile }.toList())
    }

    @Test
    fun `a new cache over the same folder finds the files and their order of use`() = runTest {
        val first = cache()
        first.obtain(a, "a.bin", bytes(40))
        first.obtain(b, "b.bin", bytes(40))
        first.obtain(a, "a.bin", bytes(40))

        val second = cache()
        advanceUntilIdle()
        assertEquals(80L, second.usage.value)
        limit.value = 50
        advanceUntilIdle()

        // B was the least recently used before the restart.
        assertNotNull(second.cached(a))
        assertNull(second.cached(b))
    }

    @Test
    fun `ids and names cannot climb out of the cache folder`() = runTest {
        val cache = cache()

        val file = cache.obtain(MediaKey("../srv", "../../f"), "../../evil.sh", bytes(1))!!

        val root = File(folder.root, "media").canonicalFile
        assertTrue(file.canonicalFile.startsWith(root), file.path)
        assertEquals("evil.sh", file.name)
        assertFalse(File(folder.root, "evil.sh").exists())
    }

    @Test
    fun `a name without a usable leaf still gets a file`() = runTest {
        val cache = cache()

        assertEquals("file", cache.obtain(a, "..", bytes(1))!!.name)
    }
}
