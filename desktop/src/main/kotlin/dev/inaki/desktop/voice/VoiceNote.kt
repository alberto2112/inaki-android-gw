package dev.inaki.desktop.voice

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.inaki.core.api.Upload
import dev.inaki.desktop.audio.Quiet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

enum class VoicePhase {
    IDLE,

    /** The microphone is being opened, maybe while the system asks the person. */
    OPENING,
    RECORDING,

    /** The microphone is closed; what was said is kept. */
    PAUSED,
}

/**
 * The voice note being recorded in a conversation, if any. It lives in memory: nothing of it is on
 * disk until it is sent. Everything here is on the main thread, where [scope] runs.
 */
@Stable
class VoiceNote(
    private val microphone: Microphone,
    private val quiet: Quiet,
    private val scope: CoroutineScope,
    private val stallMs: Long = STALL_MS,
) {
    var phase by mutableStateOf(VoicePhase.IDLE)
        private set

    /** How long it is, without what was left out while paused. */
    var millis by mutableLongStateOf(0L)
        private set

    /** Why it is not listening, until [troubleShown]. */
    var trouble by mutableStateOf<MicrophoneTrouble?>(null)
        private set

    /** How loud each moment was, 0 to 1, newest last. */
    val levels = mutableStateListOf<Float>()

    /** Notes of [take] that could not be sent, oldest first. They wait here for [restore]. */
    val returned = mutableStateListOf<Upload>()

    /** The transcription would not take a longer one. */
    val full get() = millis >= LONGEST_MS

    /** Shorter than this it is a slip, not a note. */
    val ready get() = phase != VoicePhase.IDLE && millis >= SHORTEST_MS

    private var samples = ByteArrayOutputStream()

    /** The loudest since the last whole tenth of a second. */
    private var loudest = 0f
    private var recording: Job? = null
    private val listening = AtomicReference<Listening?>()

    /** Starts it, or goes on with the paused one. */
    fun record() {
        if (phase == VoicePhase.OPENING || phase == VoicePhase.RECORDING || full) return
        trouble = null
        phase = VoicePhase.OPENING
        quiet.keep()
        recording = scope.launch {
            try {
                var watch: Job? = null
                moments().collect { moment ->
                    if (moment == null) {
                        phase = VoicePhase.RECORDING
                        watch = launch { failWhenStalled() }
                    } else {
                        hear(moment)
                    }
                }
                watch?.cancel()
                fail(MicrophoneTrouble.UNAVAILABLE)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                fail((failure as? MicrophoneException)?.trouble ?: MicrophoneTrouble.UNAVAILABLE)
            }
        }
    }

    /** Null once the microphone listens, then what it hears. Nothing is lost while the main thread is busy. */
    private fun moments() = flow {
        val open = microphone.open()
        try {
            currentCoroutineContext().ensureActive()
            listening.set(open)
            emit(null)
            while (true) {
                val moment = ByteArray(READ_BYTES)
                val got = open.read(moment)
                currentCoroutineContext().ensureActive()
                if (got <= 0) break
                emit(moment.copyOf(got))
            }
        } finally {
            listening.compareAndSet(open, null)
            open.close()
        }
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    private fun hear(moment: ByteArray) {
        samples.write(moment)
        loudest = maxOf(loudest, loudness(moment))
        // By tenths: the screen has enough with that.
        if (length() == millis) return
        millis = length()
        levels += loudest
        loudest = 0f
        if (levels.size > LEVELS_KEPT) levels.removeAt(0)
        if (full) pause()
    }

    /** Whole tenths of a second. */
    private fun length() = samples.size() / MOMENT_BYTES * 100L

    /** One that was unplugged says nothing: neither sound nor failure. */
    private suspend fun failWhenStalled() {
        while (true) {
            val before = millis
            withContext(Dispatchers.Default) { delay(stallMs) }
            if (millis == before) fail(MicrophoneTrouble.UNAVAILABLE)
        }
    }

    private fun fail(why: MicrophoneTrouble) {
        trouble = why
        if (millis == 0L) discard() else pause()
    }

    fun troubleShown() {
        trouble = null
    }

    /** Lets go of the microphone, keeping what was said. */
    fun pause() {
        if (phase == VoicePhase.IDLE) return
        close()
        quiet.loosen()
        if (millis == 0L) discard() else phase = VoicePhase.PAUSED
    }

    /** The conversation is no longer on screen: what was said waits there, and nobody listens. */
    fun leave() {
        pause()
        quiet.end()
    }

    fun discard() {
        close()
        samples = ByteArrayOutputStream()
        loudest = 0f
        millis = 0
        levels.clear()
        phase = VoicePhase.IDLE
        quiet.end()
    }

    /** The note, to be sent: none is left here. Null when it is not [ready]. */
    fun take(): Upload? {
        if (!ready) return null
        close()
        val file = wavHeader(samples.size()) + samples.toByteArray()
        discard()
        return Upload(FILE_NAME, MIME, file.toRequestBody(MIME.toMediaType()))
    }

    /** Puts back the first of [returned], if any. Only with no other here. */
    fun restore() {
        check(phase == VoicePhase.IDLE) { "There is another note" }
        val note = returned.removeFirstOrNull() ?: return
        val file = Buffer().also(note.body::writeTo).apply { skip(HEADER_BYTES.toLong()) }
        samples.write(file.readByteArray())
        millis = length()
        phase = VoicePhase.PAUSED
    }

    private fun close() {
        recording?.cancel()
        recording = null
        // Also cuts a read that would go on waiting. Closing it may take a moment.
        listening.getAndSet(null)?.let { open -> scope.launch(Dispatchers.IO) { open.close() } }
    }

    companion object {
        const val SHORTEST_MS = 600L

        /** Under the 25 MB the server's transcription takes, unless it was set lower. */
        const val LONGEST_MS = 13 * 60_000L
        private const val STALL_MS = 3_000L
        private const val FILE_NAME = "voice.wav"
        private const val MIME = "audio/wav"
        private const val LEVELS_KEPT = 200
        /** A tenth of a second. */
        internal const val MOMENT_BYTES = SAMPLE_RATE * 2 / 10

        /** What is asked of the microphone each time, 20 ms: the most that can be lost at the end. */
        internal const val READ_BYTES = MOMENT_BYTES / 5
    }
}

/** The loudest sample of [moment], 0 to 1. */
private fun loudness(moment: ByteArray): Float {
    val samples = ByteBuffer.wrap(moment).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    var loudest = 0
    while (samples.hasRemaining()) loudest = maxOf(loudest, abs(samples.get().toInt()))
    return loudest / 32_768f
}

private const val HEADER_BYTES = 44

/** What goes before [size] bytes of samples to make them a WAV file. */
private fun wavHeader(size: Int): ByteArray = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
    put("RIFF".toByteArray()).putInt(HEADER_BYTES - 8 + size).put("WAVE".toByteArray())
    put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16)
    put("data".toByteArray()).putInt(size)
}.array()
