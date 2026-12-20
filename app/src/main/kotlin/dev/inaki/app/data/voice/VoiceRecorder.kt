package dev.inaki.app.data.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import dev.inaki.core.api.Upload
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/** What the voice controls need from a recorder. */
interface NoteRecorder {
    /** False when the microphone could not be opened. */
    fun start(): Boolean

    /** The note, or null when the press was too short to be one or the recording failed. */
    fun stop(): Upload?

    fun cancel()

    /** Stops taking sound until [resume]; the gap is left out of the note. */
    fun pause() {}

    fun resume() {}

    /** How long the note is so far, paused spans left out. */
    fun recordedMillis(): Long = 0

    /** The loudest sound since the last call, from 0 to 1. */
    fun level(): Float = 0f
}

/**
 * The time a note holds. MediaRecorder leaves paused spans out of the file, so this leaves them
 * out too: it is what the timer shows and what decides whether a note is long enough.
 */
class RecordingClock(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var banked = 0L
    private var runningSince: Long? = null

    fun start() {
        banked = 0
        runningSince = now()
    }

    fun pause() {
        val since = runningSince ?: return
        banked += now() - since
        runningSince = null
    }

    fun resume() {
        if (runningSince == null) runningSince = now()
    }

    val paused: Boolean get() = runningSince == null

    fun recorded(): Long = banked + (runningSince?.let { now() - it } ?: 0)
}

/**
 * Records one voice note at a time (S11) as AAC in an MPEG-4 container, which the server's
 * transcription accepts. The recording only lives in the app's cache while it is being made:
 * once handed over as an [Upload] (or cancelled) the file is gone.
 */
class VoiceRecorder(private val context: Context) : NoteRecorder {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private val clock = RecordingClock()

    override fun start(): Boolean {
        cancel()
        return runCatching {
            val out = File.createTempFile("voice", ".m4a", context.cacheDir)
            file = out
            val created = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            recorder = created
            created.setAudioSource(MediaRecorder.AudioSource.MIC)
            created.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            created.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            created.setAudioSamplingRate(SAMPLE_RATE)
            created.setAudioEncodingBitRate(BIT_RATE)
            created.setOutputFile(out.path)
            created.prepare()
            created.start()
            clock.start()
            true
        }.getOrElse {
            cancel()
            false
        }
    }

    override fun pause() {
        val active = recorder ?: return
        if (clock.paused) return
        runCatching { active.pause() }.onSuccess { clock.pause() }
    }

    override fun resume() {
        val active = recorder ?: return
        if (!clock.paused) return
        runCatching { active.resume() }.onSuccess { clock.resume() }
    }

    override fun recordedMillis(): Long = if (recorder == null) 0 else clock.recorded()

    override fun level(): Float {
        val active = recorder ?: return 0f
        if (clock.paused) return 0f
        return (runCatching { active.maxAmplitude }.getOrDefault(0) / MAX_AMPLITUDE).coerceIn(0f, 1f)
    }

    override fun stop(): Upload? {
        val active = recorder ?: return null
        val long = clock.recorded() >= MIN_MILLIS
        // The docs only say stop() follows start(): resuming first keeps a paused note safe to close.
        if (clock.paused) runCatching { active.resume() }
        val stopped = runCatching { active.stop() }.isSuccess
        active.release()
        recorder = null
        val out = file ?: return null
        file = null
        val bytes = if (stopped && long) out.readBytes() else null
        out.delete()
        return bytes?.let { Upload(FILE_NAME, MIME, it.toRequestBody(MIME.toMediaType())) }
    }

    override fun cancel() {
        recorder?.let { active ->
            runCatching { active.stop() }
            active.release()
        }
        recorder = null
        file?.delete()
        file = null
    }

    private companion object {
        const val FILE_NAME = "voice.m4a"
        const val MIME = "audio/mp4"
        const val SAMPLE_RATE = 44_100
        const val BIT_RATE = 64_000
        const val MAX_AMPLITUDE = 32_767f

        /** Shorter than this is a tap, not a note. */
        const val MIN_MILLIS = 600L
    }
}
