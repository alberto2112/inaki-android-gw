package dev.inaki.desktop.audio

import dev.inaki.app.playback.AudioProgress
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Stands for the speaker: the sounds that were opened, which go where the test says. */
class FakeSounds : (File) -> Sound {
    val opened = CopyOnWriteArrayList<FakeSound>()

    /** What a file does when it is opened. */
    var start: (File) -> SoundState = { SoundState.PLAYING }

    val last get() = opened.last()

    override fun invoke(file: File) = FakeSound(file, start(file)).also { opened += it }
}

class FakeSound(val file: File, start: SoundState) : Sound {
    override val state = MutableStateFlow(start)
    var position = 0L
    var closed = false

    override fun progress() = AudioProgress(position, LENGTH)

    override fun play() {
        state.value = SoundState.PLAYING
    }

    override fun pause() {
        state.value = SoundState.PAUSED
    }

    override fun seekTo(positionMs: Long) {
        position = positionMs
    }

    override fun close() {
        closed = true
        if (!state.value.over) state.value = SoundState.ENDED
    }

    fun end() {
        state.value = SoundState.ENDED
    }

    companion object {
        const val LENGTH = 65_000L
    }
}
