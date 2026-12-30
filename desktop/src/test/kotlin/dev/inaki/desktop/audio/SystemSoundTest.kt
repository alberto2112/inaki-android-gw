package dev.inaki.desktop.audio

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.test.assertEquals

/** The player of the system, with silence. */
class SystemSoundTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun onlyOnTheMac() = assumeTrue(System.getProperty("os.name").startsWith("Mac"))

    private fun silence(seconds: Int): File {
        val format = AudioFormat(8_000f, 16, 1, true, false)
        val frames = 8_000L * seconds
        val stream = AudioInputStream(ByteArrayInputStream(ByteArray((frames * 2).toInt())), format, frames)
        // As a file of the chat may be called.
        return folder.newFile("note #1 100% ñ.wav").also { AudioSystem.write(stream, AudioFileFormat.Type.WAVE, it) }
    }

    private fun Sound.reaches(wanted: SoundState) = runBlocking { withTimeout(10_000) { state.first { it == wanted } } }

    private fun until(condition: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!condition()) delay(20) } }

    @Test
    fun `a file plays, pauses, moves and ends`() {
        val sound = SystemSound(silence(seconds = 20))
        sound.reaches(SoundState.PLAYING)
        assertEquals(20_000, sound.progress().durationMs)
        until { sound.progress().positionMs > 0 }
        sound.pause()
        assertEquals(SoundState.PAUSED, sound.state.value)
        // It takes a moment to stop, and then it does not move.
        until {
            val still = sound.progress().positionMs
            Thread.sleep(300)
            still == sound.progress().positionMs
        }
        assertEquals(SoundState.PAUSED, sound.state.value)
        sound.seekTo(19_000)
        sound.play()
        sound.reaches(SoundState.ENDED)
    }

    @Test
    fun `paused as soon as it opens it stays so`() {
        val sound = SystemSound(silence(seconds = 5))
        sound.reaches(SoundState.PLAYING)
        sound.pause()
        Thread.sleep(300)
        assertEquals(SoundState.PAUSED, sound.state.value)
        sound.close()
        assertEquals(SoundState.ENDED, sound.state.value)
    }

    @Test
    fun `a pause while it opens is kept`() {
        val sound = SystemSound(silence(seconds = 5))
        sound.pause()
        sound.reaches(SoundState.PAUSED)
        Thread.sleep(500)
        assertEquals(SoundState.PAUSED, sound.state.value)
        sound.play()
        sound.reaches(SoundState.PLAYING)
        sound.close()
    }

    @Test
    fun `moved to its end while paused it ends only when it goes on`() {
        val sound = SystemSound(silence(seconds = 5))
        sound.reaches(SoundState.PLAYING)
        sound.pause()
        sound.seekTo(5_000)
        until { sound.progress().positionMs >= 4_900 }
        // Time for it to end by mistake.
        Thread.sleep(200)
        assertEquals(SoundState.PAUSED, sound.state.value)
        sound.play()
        sound.reaches(SoundState.ENDED)
    }

    @Test
    fun `what is not audio fails`() {
        SystemSound(folder.newFile("broken.mp3").apply { writeText("not audio") }).reaches(SoundState.FAILED)
        SystemSound(File(folder.root, "missing.mp3")).reaches(SoundState.FAILED)
    }
}
