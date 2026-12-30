package dev.inaki.desktop.voice

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue

/** Hears what the test says. */
class FakeMicrophone : Microphone {
    val opened = CopyOnWriteArrayList<FakeListening>()

    @Volatile
    var trouble: MicrophoneTrouble? = null

    /** The system's question is on screen until this opens. */
    @Volatile
    var question: CountDownLatch? = null

    val last get() = opened.last()
    val inUse get() = opened.any { !it.closed }

    /** Something nobody expects goes wrong when it is opened. */
    @Volatile
    var broken: Exception? = null

    override suspend fun open(): Listening {
        question?.await()
        broken?.let { throw it }
        trouble?.let { throw MicrophoneException(it) }
        return FakeListening().also { opened += it }
    }
}

class FakeListening : Listening {
    private val heard = LinkedBlockingQueue<ByteArray>()

    /** It breaks once everything said is heard. */
    fun fall() {
        heard += BROKEN
    }

    @Volatile
    var closed = false

    /** This many tenths of a second, all of them [sample]. */
    fun hear(tenths: Int, sample: Short = 1000) = hearMillis(tenths * 100, sample)

    /** In pieces of 20 ms. */
    fun hearMillis(millis: Int, sample: Short = 1000) = repeat(millis / 20) {
        heard += ByteArray(VoiceNote.READ_BYTES) { i -> (if (i % 2 == 0) sample.toInt() else sample.toInt() shr 8).toByte() }
    }

    override fun read(into: ByteArray): Int {
        val moment = heard.take()
        check(moment !== BROKEN) { "Broken" }
        moment.copyInto(into)
        return moment.size
    }

    override fun close() {
        closed = true
        heard += ByteArray(0)
    }

    private companion object {
        val BROKEN = ByteArray(1)
    }
}
