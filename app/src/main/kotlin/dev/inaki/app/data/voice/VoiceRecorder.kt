package dev.inaki.app.data.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import dev.inaki.core.api.Upload
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/**
 * Records one voice note at a time (S11) as AAC in an MPEG-4 container, which the server's
 * transcription accepts. The recording only lives in the app's cache while it is being made:
 * once handed over as an [Upload] (or cancelled) the file is gone.
 */
/** What the voice button needs from a recorder. */
interface NoteRecorder {
    /** False when the microphone could not be opened. */
    fun start(): Boolean

    /** The note, or null when the press was too short to be one or the recording failed. */
    fun stop(): Upload?

    fun cancel()
}

class VoiceRecorder(private val context: Context) : NoteRecorder {
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L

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
            startedAt = SystemClock.elapsedRealtime()
            true
        }.getOrElse {
            cancel()
            false
        }
    }

    override fun stop(): Upload? {
        val active = recorder ?: return null
        val long = SystemClock.elapsedRealtime() - startedAt >= MIN_MILLIS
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

        /** Shorter than this is a tap, not a note. */
        const val MIN_MILLIS = 600L
    }
}
