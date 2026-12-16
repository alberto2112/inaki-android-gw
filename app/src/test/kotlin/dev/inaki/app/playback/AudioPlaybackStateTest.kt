package dev.inaki.app.playback

import androidx.media3.common.Player
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** S7: the in-chat play/stop state mirrors what the player holds. */
class AudioPlaybackStateTest {
    @Test
    fun `nothing loaded is no playback`() {
        assertNull(audioPlaybackOf(null, playWhenReady = true, playbackState = Player.STATE_READY))
    }

    @Test
    fun `a ready track that should play is playing`() {
        assertEquals(AudioPlayback("a", playing = true), audioPlaybackOf("a", true, Player.STATE_READY))
    }

    @Test
    fun `a paused track is loaded but not playing`() {
        assertEquals(AudioPlayback("a", playing = false), audioPlaybackOf("a", false, Player.STATE_READY))
    }

    @Test
    fun `a track that is buffering counts as playing, a paused one buffering does not`() {
        assertEquals(AudioPlayback("a", playing = true), audioPlaybackOf("a", true, Player.STATE_BUFFERING))
        assertEquals(AudioPlayback("a", playing = false), audioPlaybackOf("a", false, Player.STATE_BUFFERING))
    }

    @Test
    fun `a track that is being prepared is already shown as playing`() {
        assertEquals(AudioPlayback("a", playing = true), audioPlaybackOf("a", true, Player.STATE_IDLE))
    }

    @Test
    fun `an ended track is no playback`() {
        assertNull(audioPlaybackOf("a", true, Player.STATE_ENDED))
        assertNull(audioPlaybackOf("a", false, Player.STATE_ENDED))
    }

    /** audio-cascade: the playlist keeps the one before the current (the notification's previous), no more. */
    @Test
    fun `the playlist drops what comes before the previous one`() {
        assertEquals(0, staleBefore(0))
        assertEquals(0, staleBefore(1))
        assertEquals(1, staleBefore(2))
        assertEquals(3, staleBefore(4))
    }
}
