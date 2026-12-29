package dev.inaki.app.data.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MediaCacheSettingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the limit is 2 GB until the person chooses`() = runTest {
        val file = folder.newFile("media.preferences_pb").also { it.delete() }
        val settings = DataStoreMediaCacheSettings.create(
            CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        ) { file }

        assertEquals(MediaCacheLimit.GB2, settings.limit.first())
        assertEquals(2L * 1024 * 1024 * 1024, MediaCacheLimit.GB2.bytes)
    }

    @Test
    fun `a chosen limit is kept, unlimited included`() = runTest {
        val file = folder.newFile("media.preferences_pb").also { it.delete() }
        val settings = DataStoreMediaCacheSettings.create(
            CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        ) { file }

        settings.setLimit(MediaCacheLimit.GB10)
        assertEquals(MediaCacheLimit.GB10, settings.limit.first())
        assertEquals(10L * 1024 * 1024 * 1024, MediaCacheLimit.GB10.bytes)

        settings.setLimit(MediaCacheLimit.UNLIMITED)
        assertEquals(MediaCacheLimit.UNLIMITED, settings.limit.first())
        assertNull(MediaCacheLimit.UNLIMITED.bytes)
    }

    @Test
    fun `an unknown stored value falls back to the default`() {
        assertEquals(MediaCacheLimit.DEFAULT, MediaCacheLimit.fromWire("7gb"))
        assertEquals(MediaCacheLimit.DEFAULT, MediaCacheLimit.fromWire(null))
    }
}
