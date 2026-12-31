package dev.inaki.desktop.audio

import dev.inaki.app.playback.AudioPlayback
import dev.nucleusframework.media.control.MediaControlEvent
import dev.nucleusframework.media.control.MediaControlService
import dev.nucleusframework.media.control.MediaMetadata
import dev.nucleusframework.media.control.MediaPlaybackState
import dev.nucleusframework.media.control.MediaPlaybackStatus
import kotlin.math.abs
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Where the system says what sounds, and the media keys of the keyboard and the headphones arrive. */
interface MediaCenter {
    /** From now on the keys are for the app, and not for any other: [on] is called on the main thread. */
    fun take(on: (MediaControlEvent) -> Unit)

    fun show(what: MediaMetadata)
    fun show(state: MediaPlaybackState)

    /** The keys are for whichever other app wants them. */
    fun leave()
}

object SystemMediaCenter : MediaCenter {
    init {
        // The name it has on Linux, where without one it is not listed. The Mac knows whose it is.
        MediaControlService.configure(dbusName = "org.mpris.MediaPlayer2.inaki", displayName = "Iñaki")
    }

    override fun take(on: (MediaControlEvent) -> Unit) = MediaControlService.attach(on)
    override fun show(what: MediaMetadata) = MediaControlService.setMetadata(what)
    override fun show(state: MediaPlaybackState) = MediaControlService.setPlaybackState(state)
    override fun leave() = MediaControlService.detach()
}

/** For where nobody is told. */
object NoMediaCenter : MediaCenter {
    override fun take(on: (MediaControlEvent) -> Unit) = Unit
    override fun show(what: MediaMetadata) = Unit
    override fun show(state: MediaPlaybackState) = Unit
    override fun leave() = Unit
}

/**
 * Tells a [MediaCenter] what [player] plays and does what its keys ask, only while there is
 * something loaded: without it they belong to the music of another app.
 */
class MediaKeys(private val player: QueuePlayer, private val center: MediaCenter, private val time: TimeSource = TimeSource.Monotonic) {
    private var taken = false

    /** Until cancelled, on the main thread. [voiceNote] is what a voice note is called. */
    suspend fun run(voiceNote: String) {
        try {
            player.current.collectLatest { playing ->
                if (playing != null) {
                    if (!taken) center.take(::obey)
                    taken = true
                    follow(playing, voiceNote)
                } else if (taken) {
                    // Between two of a cascade there is a moment without any.
                    delay(LEAVES_MS)
                    leave()
                }
            }
        } finally {
            if (taken) leave()
        }
    }

    private fun leave() {
        center.show(MediaPlaybackState(MediaPlaybackStatus.STOPPED))
        center.leave()
        taken = false
    }

    /** The system counts the time by itself: it is told again only when it would be wrong. */
    private suspend fun follow(playing: AudioPlayback, voiceNote: String) {
        val info = playing.info
        val status = if (playing.playing) MediaPlaybackStatus.PLAYING else MediaPlaybackStatus.PAUSED
        var shown: MediaMetadata? = null
        var said = 0L
        var saidAt = time.markNow()
        while (true) {
            val here = player.progress()
            val what = MediaMetadata(
                title = if (info?.voice == true) voiceNote else info?.title,
                artist = info?.let { it.chat.title ?: it.subtitle },
                duration = here?.durationMs,
            )
            val position = here?.positionMs ?: 0
            val expected = if (playing.playing) said + saidAt.elapsedNow().inWholeMilliseconds else said
            if (what != shown || abs(position - expected) > WRONG_MS) {
                if (what != shown) center.show(what)
                center.show(MediaPlaybackState(status, position))
                shown = what
                said = position
                saidAt = time.markNow()
            }
            delay(LOOKS_MS)
        }
    }

    private fun obey(event: MediaControlEvent) {
        when (event) {
            MediaControlEvent.Play -> player.resume()
            MediaControlEvent.Pause -> player.pause()
            MediaControlEvent.Toggle -> if (player.current.value?.playing == true) player.pause() else player.resume()
            MediaControlEvent.Previous -> player.previous()
            MediaControlEvent.Next -> player.next()
            MediaControlEvent.Stop -> player.stop()
            is MediaControlEvent.SeekBy -> player.skip(event.offsetMs)
            is MediaControlEvent.SetPosition -> player.seekTo(event.positionMs)
            is MediaControlEvent.SetVolume, is MediaControlEvent.OpenUri, MediaControlEvent.Raise, MediaControlEvent.Quit -> Unit
        }
    }

    private companion object {
        const val LEAVES_MS = 2_000L
        const val LOOKS_MS = 1_000L

        /** What a person would notice. */
        const val WRONG_MS = 1_500L
    }
}
