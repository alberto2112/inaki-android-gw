package dev.inaki.desktop.voice

import com.sun.jna.Callback
import com.sun.jna.Pointer
import com.sun.jna.platform.mac.CoreFoundation.CFStringRef
import dev.inaki.desktop.mac.ObjectiveC
import dev.inaki.desktop.mac.onMac
import java.util.concurrent.CompletableFuture
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException

/** Where a voice note is heard from, as 16-bit samples of one channel, [SAMPLE_RATE] a second. */
fun interface Microphone {
    /** Starts listening. It blocks, for as long as the person takes when the system asks them. */
    @Throws(MicrophoneException::class)
    fun open(): Listening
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

    override fun open(): Listening {
        // Without it a Mac hands over silence instead of failing.
        if (!MicrophonePermission.ask()) throw MicrophoneException(MicrophoneTrouble.NOT_ALLOWED)
        val line = try {
            // Room for two seconds: the app may be busy.
            AudioSystem.getTargetDataLine(format).apply { open(this@SystemMicrophone.format, SAMPLE_RATE * 2 * 2) }
        } catch (none: LineUnavailableException) {
            throw MicrophoneException(MicrophoneTrouble.UNAVAILABLE, none)
        } catch (none: IllegalArgumentException) {
            throw MicrophoneException(MicrophoneTrouble.UNAVAILABLE, none)
        }
        line.start()
        return object : Listening {
            override fun read(into: ByteArray) = line.read(into, 0, into.size)
            override fun close() = line.close()
        }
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
        fun ask(): Boolean {
            if (now() != NOT_ASKED) return now() == ALLOWED
            val answer = CompletableFuture<Boolean>()
            val block = ObjectiveC.blockOf(object : Answered {
                override fun invoke(block: Pointer, granted: Byte) {
                    answer.complete(granted != 0.toByte())
                }
            })
            withAudio { audio -> ObjectiveC.send(captureDevice, "requestAccessForMediaType:completionHandler:", audio, block) }
            return answer.get()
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
