package dev.inaki.app.data.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals

class AudioSettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun TestScope.store(file: java.io.File = folder.newFile("audio.preferences_pb").also { it.delete() }): AudioSettingsStore =
        DataStoreAudioSettingsStore.create(
            scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
            produceFile = { file },
        )

    /** audio-cascade S1: off until turned on, and it stays as set. */
    @Test
    fun `the cascade is off by default and round trips`() = runTest {
        val store = store()
        assertEquals(false, store.cascade.first())

        store.setCascade(true)
        assertEquals(true, store.cascade.first())

        store.setCascade(false)
        assertEquals(false, store.cascade.first())
    }

    /** The mini player is the strip until the side tab is chosen, and it stays as set. */
    @Test
    fun `the side player is off by default and round trips`() = runTest {
        val store = store()
        assertEquals(false, store.sidePlayer.first())

        store.setSidePlayer(true)
        assertEquals(true, store.sidePlayer.first())

        store.setSidePlayer(false)
        assertEquals(false, store.sidePlayer.first())
    }

    /** The side tab stays at the height it was dragged to; whatever is stored is a place on the screen. */
    @Test
    fun `the side player's height round trips and is always within the screen`() = runTest {
        val store = store()
        assertEquals(DEFAULT_SIDE_PLAYER_HEIGHT, store.sidePlayerHeight.first())

        store.setSidePlayerHeight(0.8f)
        assertEquals(0.8f, store.sidePlayerHeight.first())

        store.setSidePlayerHeight(7f)
        assertEquals(1f, store.sidePlayerHeight.first())

        store.setSidePlayerHeight(-3f)
        assertEquals(0f, store.sidePlayerHeight.first())

        store.setSidePlayerHeight(Float.NaN)
        assertEquals(DEFAULT_SIDE_PLAYER_HEIGHT, store.sidePlayerHeight.first())
    }

    /** audio-autoplay S6: discreet auto-play is on until turned off, and it stays as set. */
    @Test
    fun `discreet auto-play is on by default and round trips`() = runTest {
        val store = store()
        assertEquals(true, store.discreetAutoPlay.first())

        store.setDiscreetAutoPlay(false)
        assertEquals(false, store.discreetAutoPlay.first())

        store.setDiscreetAutoPlay(true)
        assertEquals(true, store.discreetAutoPlay.first())
    }
}
