package dev.inaki.desktop.voice

import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.playback.ChatTarget
import dev.inaki.app.data.media.MediaPin
import dev.inaki.core.api.Upload
import dev.inaki.desktop.audio.FakeSounds
import dev.inaki.desktop.audio.Quiet
import dev.inaki.desktop.audio.QueuePlayer
import dev.inaki.desktop.audio.SoundState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okio.Buffer
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import javax.sound.sampled.AudioSystem
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceNoteTest {
    private val microphone = FakeMicrophone()
    private val sounds = FakeSounds()

    private class Desk(val note: VoiceNote, val player: QueuePlayer)

    private fun recording(stallMs: Long = 60_000, test: suspend Desk.() -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val player = QueuePlayer(sounds, scope)
        try {
            Desk(VoiceNote(microphone, Quiet(player, scope), scope, stallMs), player).test()
        } finally {
            scope.cancel()
        }
    }

    private suspend fun until(what: String, condition: () -> Boolean) {
        assertNotNull(withTimeoutOrNull(5_000) { while (!condition()) delay(5) }, what)
    }

    private suspend fun Desk.record() {
        note.record()
        until("not recording") { note.phase == VoicePhase.RECORDING }
    }

    private suspend fun Desk.hear(tenths: Int, sample: Short = 1000) {
        val before = note.millis
        microphone.last.hear(tenths, sample)
        until("not heard") { note.millis == before + tenths * 100 }
    }

    private fun Upload.bytes() = Buffer().also(body::writeTo).readByteArray()

    private fun track(id: String) = AudioTrack(id, File("$id.mp3"), id, null, ChatTarget("srv", "s1", null), pin = MediaPin {})

    @Test
    fun `what is said becomes a wav file`() = recording {
        record()
        hear(7, sample = 0x1234)
        assertEquals(listOf(0x1234 / 32_768f), note.levels.distinct())

        val sent = assertNotNull(note.take())

        assertEquals("voice.wav" to "audio/wav", sent.fileName to sent.mimeType)
        AudioSystem.getAudioInputStream(ByteArrayInputStream(sent.bytes())).use { audio ->
            assertEquals(listOf(16_000, 16, 1), audio.format.run { listOf(sampleRate.toInt(), sampleSizeInBits, channels) })
            assertEquals(11_200, audio.frameLength)
            assertEquals(listOf<Byte>(0x34, 0x12), audio.readNBytes(2).toList())
        }
        assertEquals(VoicePhase.IDLE, note.phase)
        until("still listening") { !microphone.inUse }
    }

    @Test
    fun `a slip is not a note`() = recording {
        record()
        hear(5)
        assertFalse(note.ready)
        assertNull(note.take())
        assertEquals(VoicePhase.RECORDING, note.phase)
        hear(1)
        assertTrue(note.ready)
    }

    @Test
    fun `what is said while paused is left out`() = recording {
        record()
        hear(6)
        note.pause()
        until("still listening") { !microphone.inUse }
        assertEquals(VoicePhase.PAUSED, note.phase)
        record()
        hear(2)
        assertEquals(800, note.millis)
        assertEquals(44 + 25_600, note.take()!!.bytes().size)
    }

    @Test
    fun `a discarded note leaves nothing for the next one`() = recording {
        record()
        hear(6)
        note.discard()
        until("still listening") { !microphone.inUse }
        assertEquals(0, note.millis)
        assertEquals(VoicePhase.IDLE, note.phase)
        record()
        assertEquals(0, note.levels.size)
    }

    /** The person takes their time to answer the system, and changes their mind. */
    @Test
    fun `a note discarded while the system asks does not record when it is allowed`() = recording {
        val question = CountDownLatch(1).also { microphone.question = it }
        note.record()
        assertEquals(VoicePhase.OPENING, note.phase)
        delay(50)
        note.discard()
        question.countDown()
        until("never opened") { microphone.opened.isNotEmpty() }
        until("still listening") { !microphone.inUse }
        assertEquals(VoicePhase.IDLE, note.phase)
    }

    @Test
    fun `without permission there is no note and it says why`() = recording {
        microphone.trouble = MicrophoneTrouble.NOT_ALLOWED
        note.record()
        until("silent") { note.trouble == MicrophoneTrouble.NOT_ALLOWED }
        assertEquals(VoicePhase.IDLE, note.phase)
        microphone.trouble = null
        record()
        assertNull(note.trouble)
    }

    @Test
    fun `a microphone that goes away keeps what was said`() = recording(stallMs = 100) {
        record()
        microphone.last.hear(6)
        until("still waiting") { note.trouble == MicrophoneTrouble.UNAVAILABLE }
        assertEquals(VoicePhase.PAUSED to 600L, note.phase to note.millis)
        until("still listening") { !microphone.inUse }
    }

    @Test
    fun `whatever goes wrong with the microphone is told and frees what sounded`() = recording {
        player.play(track("a"))
        microphone.broken = SecurityException("no")
        note.record()
        until("silent") { note.trouble == MicrophoneTrouble.UNAVAILABLE }
        assertEquals(VoicePhase.IDLE, note.phase)
        assertEquals(SoundState.PLAYING, sounds.last.state.value)
        microphone.broken = null
        record()
        hear(6)
        microphone.last.fall()
        until("silent halfway") { note.trouble == MicrophoneTrouble.UNAVAILABLE }
        assertEquals(VoicePhase.PAUSED to 600L, note.phase to note.millis)
        until("still listening") { !microphone.inUse }
    }

    @Test
    fun `the end of a note is not cut to the tenth`() = recording {
        record()
        hear(6)
        microphone.last.hearMillis(80)
        // Nothing on screen says it came: the wave goes by tenths.
        delay(200)
        assertEquals(600, note.millis)
        assertEquals(44 + 680 * 32, note.take()!!.bytes().size)
    }

    @Test
    fun `macOS is asked once however many wait for the answer`() = runBlocking {
        val asked = mutableListOf<(Boolean) -> Unit>()
        val question = Question { asked += it }
        val first = async { question.answer() }
        val second = async { question.answer() }
        delay(50)
        // Who gives up stops waiting at once.
        first.cancelAndJoin()
        asked.single()(true)
        assertTrue(second.await())
        assertEquals(1, asked.size)
    }

    @Test
    fun `it stops at the longest the transcription takes`() = recording {
        record()
        hear(13 * 600)
        assertEquals(VoicePhase.PAUSED, note.phase)
        assertTrue(note.full)
        note.record()
        assertEquals(VoicePhase.PAUSED, note.phase)
        assertTrue(note.take()!!.bytes().size < 25_000_000)
    }

    @Test
    fun `a note that comes back can go on`() = recording {
        record()
        hear(6)
        val sent = note.take()!!
        note.returned += listOf(sent, sent)
        note.restore()
        assertEquals(VoicePhase.PAUSED to 600L, note.phase to note.millis)
        assertTrue(sent.bytes().contentEquals(note.take()!!.bytes()))
        note.restore()
        assertEquals(0, note.returned.size)
        record()
        hear(1)
        assertEquals(700, note.millis)
    }

    @Test
    fun `what sounds is silent while recording and goes on after it`() = recording {
        player.play(track("a"))
        record()
        assertEquals(SoundState.PAUSED, sounds.last.state.value)
        hear(6)
        // While it is paused the person may listen to it.
        note.pause()
        player.resume()
        assertEquals(SoundState.PLAYING, sounds.last.state.value)
        record()
        until("it sounds in the note") { sounds.last.state.value == SoundState.PAUSED }
        note.take()
        assertEquals(SoundState.PLAYING, sounds.last.state.value)
    }

    /** A reply that plays by itself. */
    @Test
    fun `what starts while recording waits for the end of it`() = recording {
        record()
        player.play(track("a"))
        until("it sounds in the note") { sounds.last.state.value == SoundState.PAUSED }
        note.discard()
        assertEquals(SoundState.PLAYING, sounds.last.state.value)
    }

    @Test
    fun `what the person had paused stays paused`() = recording {
        player.play(track("a"))
        player.pause()
        record()
        note.discard()
        assertEquals(SoundState.PAUSED, sounds.last.state.value)
    }

    @Test
    fun `what the person listened to and stopped meanwhile stays paused`() = recording {
        player.play(track("a"))
        record()
        hear(6)
        note.pause()
        player.resume()
        delay(50)
        player.pause()
        note.discard()
        assertEquals(SoundState.PAUSED, sounds.last.state.value)
    }

    @Test
    fun `asking for the permission does not ask the person`() {
        assertTrue(MicrophonePermission.now() in MicrophonePermission.entries)
    }
}
