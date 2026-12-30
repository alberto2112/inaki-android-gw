package dev.inaki.desktop.voice

import com.sun.jna.Callback
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import dev.inaki.desktop.mac.ObjectiveC
import dev.inaki.desktop.mac.onMac
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.TargetDataLine

/** Where a voice note is heard from, as 16-bit samples of one channel, [SAMPLE_RATE] a second. */
fun interface Microphone {
    /** Starts listening, once the person answers when the system asks them. It throws a [MicrophoneException] when it cannot. */
    suspend fun open(): Listening
}

interface Listening {
    /** Waits until [into] is full and says how much it got; nothing once this is closed. */
    fun read(into: ByteArray): Int

    /** From any thread, as many times as needed. */
    fun close()
}

enum class MicrophoneTrouble {
    /** The person, or whoever manages the computer, does not let the app listen. */
    NOT_ALLOWED,

    /** There is none, or it stopped answering. */
    UNAVAILABLE,
}

class MicrophoneException(val trouble: MicrophoneTrouble, cause: Throwable? = null) : Exception("Microphone: $trouble", cause)

/** Enough for speech, and what the transcription works with. */
const val SAMPLE_RATE = 16_000

/** The microphone chosen in the system. */
object SystemMicrophone : Microphone {
    private val format = AudioFormat(SAMPLE_RATE.toFloat(), 16, 1, true, false)

    override suspend fun open(): Listening = try {
        // Without it a Mac hands over silence instead of failing.
        if (!MicrophonePermission.ask()) throw MicrophoneException(MicrophoneTrouble.NOT_ALLOWED)
        LineListening(openLine())
    } catch (told: MicrophoneException) {
        throw told
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        throw MicrophoneException(MicrophoneTrouble.UNAVAILABLE, failure)
    } catch (failure: LinkageError) {
        // The frameworks of macOS are called without anyone checking that they are as expected.
        throw MicrophoneException(MicrophoneTrouble.UNAVAILABLE, failure)
    }

    private fun openLine(): TargetDataLine {
        val line = AudioSystem.getTargetDataLine(format)
        try {
            // Room for two seconds: the app may be busy.
            line.open(format, SAMPLE_RATE * 2 * 2)
            line.start()
            return line
        } catch (failure: Throwable) {
            line.close()
            throw failure
        }
    }
}

private class LineListening(private val line: TargetDataLine) : Listening {
    override fun read(into: ByteArray): Int {
        // Its own wait is a quarter of the room it has, half a second: what was said last would be lost.
        while (line.isOpen && line.available() < into.size) Thread.sleep(POLL_MS)
        return line.read(into, 0, into.size)
    }

    override fun close() = line.close()

    private companion object {
        const val POLL_MS = 5L
    }
}

/** What the person answered when macOS asked about the microphone; other systems do not ask. */
internal enum class MicrophonePermission {
    NOT_ASKED,
    DENIED,
    ALLOWED,
    ;

    companion object {
        /** What was answered, asking nothing. */
        fun now(): MicrophonePermission {
            if (!onMac) return ALLOWED
            return withAudio { audio ->
                when (ObjectiveC.function("objc_msgSend").invokeLong(ObjectiveC.message(captureDevice, "authorizationStatusForMediaType:", audio))) {
                    0L -> NOT_ASKED
                    3L -> ALLOWED
                    else -> DENIED
                }
            }
        }

        /**
         * Whether the app may listen. The first time macOS asks the person, and this waits for them. It has
         * to be asked this way: when it is opening the microphone that makes macOS ask, [now] never
         * hears the answer.
         */
        suspend fun ask(): Boolean = when (now()) {
            NOT_ASKED -> question.answer()
            DENIED -> false
            ALLOWED -> true
        }

        private val question = Question { answered ->
            val block = ObjectiveC.blockOf(object : Answered {
                override fun invoke(block: Pointer, granted: Byte) = answered(granted != 0.toByte())
            })
            withAudio { audio -> ObjectiveC.send(captureDevice, "requestAccessForMediaType:completionHandler:", audio, block) }
        }

        private val captureDevice by lazy { ObjectiveC.type("AVFoundation", "AVCaptureDevice") }

        /** `AVMediaTypeAudio`. */
        private inline fun <T> withAudio(block: (Pointer) -> T): T {
            val audio = CFStringRef.createCFString("soun")
            try {
                return block(audio.pointer)
            } finally {
                audio.release()
            }
        }
    }

    private interface Answered : Callback {
        fun invoke(block: Pointer, granted: Byte)
    }
}

/** Something asked to the person, once at a time however many wait for the answer. [put] asks it. */
internal class Question(private val put: (answered: (Boolean) -> Unit) -> Unit) {
    private var asked: CompletableDeferred<Boolean>? = null

    suspend fun answer(): Boolean = asked().await()

    @Synchronized
    private fun asked() = asked?.takeIf { it.isActive } ?: CompletableDeferred<Boolean>().also { answer ->
        put { answer.complete(it) }
        asked = answer
    }
}
