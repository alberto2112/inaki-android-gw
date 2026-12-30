package dev.inaki.desktop.audio

import dev.inaki.app.playback.AudioPlayback
import dev.inaki.app.playback.AudioPlayer
import dev.inaki.app.playback.AudioProgress
import dev.inaki.app.playback.AudioTrack
import dev.inaki.app.playback.TrackInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Which of its neighbours the audio playing can go to. */
data class Neighbours(val previous: Boolean = false, val next: Boolean = false)

/**
 * The one player of the app: a short queue of audios, one after another. Everything runs on the
 * main thread, which is the one of [scope]. It holds the audio before the current one, to go back
 * to it, and the ones after it.
 */
class QueuePlayer(private val open: (File) -> Sound, private val scope: CoroutineScope) : AudioPlayer {
    private val tracks = mutableListOf<AudioTrack>()

    /** Where the current one is in [tracks]. */
    private var at = 0

    /** Null with tracks loaded: the last of a cascade ended, and waits for the next one. */
    private var sound: Sound? = null

    private val mutableCurrent = MutableStateFlow<AudioPlayback?>(null)
    override val current: StateFlow<AudioPlayback?> = mutableCurrent

    private val mutableNeighbours = MutableStateFlow(Neighbours())

    /** Only in a cascade: anything else is played alone. */
    val neighbours: StateFlow<Neighbours> = mutableNeighbours

    private val mutableBroken = MutableStateFlow(false)

    /**
     * One could not go on, or did not even open when its turn came, and nobody was waiting for its
     * answer. Until [brokenShown], or until something else plays.
     */
    val broken: StateFlow<Boolean> = mutableBroken

    fun brokenShown() {
        mutableBroken.value = false
    }

    /** Returns once it is known whether the file can be played. One replaced meanwhile did not fail. */
    override suspend fun play(track: AudioTrack): Boolean {
        val before = tracks.toList()
        tracks.clear()
        tracks += track
        at = 0
        val started = start(asked = true)
        before.forEach { it.pin.close() }
        try {
            val opened = withTimeoutOrNull(OPEN_MS) { started.state.first { it != SoundState.OPENING } }
            if (opened != null && opened != SoundState.FAILED) return true
            if (sound === started) stop()
            return false
        } catch (cancelled: CancellationException) {
            // The caller keeps the pin, so it cannot go on playing.
            if (sound === started) stop()
            throw cancelled
        }
    }

    override suspend fun append(track: AudioTrack): Boolean {
        if (tracks.isEmpty()) {
            track.pin.close()
            return false
        }
        tracks += track
        if (sound == null) goTo(tracks.lastIndex) else publish()
        return true
    }

    override fun resume() {
        sound?.play()
    }

    override fun pause() {
        sound?.pause()
    }

    override fun seekTo(positionMs: Long) {
        sound?.seekTo(positionMs)
    }

    override fun progress(): AudioProgress? = sound?.progress()

    override fun stop() {
        val playing = sound
        sound = null
        playing?.close()
        tracks.forEach { it.pin.close() }
        tracks.clear()
        at = 0
        publish()
    }

    /** The one before, or the start of this one when it is further than its first moments. */
    fun previous() {
        val here = sound?.progress() ?: return
        if (at == 0 || here.positionMs > RESTART_MS) seekTo(0) else goTo(at - 1)
    }

    fun next() {
        if (sound != null && at < tracks.lastIndex) goTo(at + 1)
    }

    private fun goTo(index: Int) {
        at = index
        // Only the one before the current is gone back to.
        while (at > 1) {
            tracks.removeAt(0).pin.close()
            at--
        }
        val next = start(asked = false)
        scope.launch {
            val opened = withTimeoutOrNull(OPEN_MS) { next.state.first { it != SoundState.OPENING } }
            if (opened == null && sound === next) breakDown()
        }
    }

    /** Plays the current track in place of what sounds. Whoever [asked] for it hears that it does not open. */
    private fun start(asked: Boolean): Sound {
        val before = sound
        val next = open(tracks[at].file)
        sound = next
        before?.close()
        mutableBroken.value = false
        publish()
        var told = asked
        scope.launch {
            next.state.onEach {
                if (it != SoundState.OPENING && it != SoundState.FAILED) told = false
                if (sound === next) if (it == SoundState.FAILED && !told) breakDown() else follow(it)
            }.first { it.over }
        }
        return next
    }

    private fun breakDown() {
        stop()
        mutableBroken.value = true
    }

    private fun follow(state: SoundState) {
        when (state) {
            SoundState.FAILED -> stop()
            SoundState.ENDED -> when {
                at < tracks.lastIndex -> goTo(at + 1)
                // The next one may still be on its way: whoever runs the cascade adds it or stops this.
                tracks[at].cascade -> {
                    sound = null
                    publish()
                }
                else -> stop()
            }
            else -> publish()
        }
    }

    private fun publish() {
        val playing = sound
        val track = tracks.getOrNull(at)?.takeIf { playing != null }
        mutableNeighbours.value = if (track?.cascade == true) Neighbours(previous = true, next = at < tracks.lastIndex) else Neighbours()
        mutableCurrent.value = track?.let {
            AudioPlayback(
                it.id,
                playing = playing?.state?.value != SoundState.PAUSED,
                info = TrackInfo(it.title, it.subtitle, it.chat, it.voice, it.messageId),
            )
        }
    }

    private companion object {
        /** A file of this computer opens in an instant or not at all. */
        const val OPEN_MS = 10_000L
        const val RESTART_MS = 3_000L
    }
}
