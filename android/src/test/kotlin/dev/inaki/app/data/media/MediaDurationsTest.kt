package dev.inaki.app.data.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** media-library S10: the length of a cached file is probed once and remembered by file id. */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaDurationsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val key = MediaKey("srv", "f1")
    private val probed = mutableListOf<String>()
    private var answer: Long? = 4_000

    private fun TestScope.cache(): MediaCache {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        return MediaCache(File(folder.root, "media"), CoroutineScope(backgroundScope.coroutineContext + dispatcher), MutableStateFlow(null), io = dispatcher)
    }

    private fun durations(cache: MediaCache) = MediaDurations(cache) { file ->
        probed += file.name
        answer
    }

    @Test
    fun `a file that is not cached has no duration and is not probed`() = runTest {
        val durations = durations(cache())

        assertNull(durations.of(key))
        assertEquals(emptyList(), probed)
    }

    @Test
    fun `a cached file is probed once and its duration remembered`() = runTest {
        val cache = cache()
        cache.obtain(key, "nota.mp3") { it.writeText("x"); true }
        val durations = durations(cache)

        assertEquals(4_000L, durations.of(key))
        assertEquals(4_000L, durations.of(key))
        assertEquals(4_000L, durations.known(key))
        assertEquals(listOf("nota.mp3"), probed)
    }

    @Test
    fun `a file that cannot be probed is not probed again`() = runTest {
        val cache = cache()
        cache.obtain(key, "raro.bin") { it.writeText("x"); true }
        answer = null
        val durations = durations(cache)

        assertNull(durations.of(key))
        assertNull(durations.of(key))

        assertEquals(1, probed.size)
    }

    @Test
    fun `a file cached later is probed then, not when it was missing`() = runTest {
        val cache = cache()
        val durations = durations(cache)
        assertNull(durations.of(key))

        cache.obtain(key, "nota.mp3") { it.writeText("x"); true }

        assertEquals(4_000L, durations.of(key))
    }

    @Test
    fun `the same file id on another server is another file`() = runTest {
        val cache = cache()
        cache.obtain(key, "nota.mp3") { it.writeText("x"); true }
        val durations = durations(cache)
        durations.of(key)

        assertNull(durations.known(MediaKey("other", "f1")))
    }
}
