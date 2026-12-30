package dev.inaki.app.playback

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.inaki.app.data.media.MediaPin
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * [AudioPlayer] over a `MediaController` of [PlaybackService]: the service plays, this follows it.
 * Everything runs on the main thread, where controllers live. The controller connects on first use
 * and stays for the life of the process.
 */
class ControllerAudioPlayer(context: Context) : AudioPlayer {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val mutableCurrent = MutableStateFlow<AudioPlayback?>(null)
    override val current: StateFlow<AudioPlayback?> = mutableCurrent.asStateFlow()

    private var controller: MediaController? = null
    private var connecting: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null

    /**
     * Keeps the file of each track in the playlist in the cache, by track id; a pin is closed when
     * its track leaves the playlist (audio-cascade: previous + current + next).
     */
    private val held = LinkedHashMap<String, MediaPin>()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = publish(player)

        override fun onPlayerError(error: PlaybackException) {
            // A file that cannot be played: nothing stays loaded.
            controller?.let {
                it.stop()
                it.clearMediaItems()
            }
        }
    }

    override suspend fun play(track: AudioTrack): Boolean {
        val connected = connect()
        if (connected == null) {
            track.pin.close()
            return false
        }
        releaseAll()
        held[track.id] = track.pin
        connected.setMediaItem(track.toMediaItem())
        connected.prepare()
        connected.play()
        publish(connected)
        return true
    }

    override suspend fun append(track: AudioTrack): Boolean {
        val connected = controller?.takeIf { it.isConnected && it.mediaItemCount > 0 }
        if (connected == null) {
            track.pin.close()
            return false
        }
        held.remove(track.id)?.close()
        held[track.id] = track.pin
        connected.addMediaItem(track.toMediaItem())
        // A cascade's last one ended and waited loaded for this one (B1): it plays now.
        if (connected.playbackState == Player.STATE_ENDED) {
            connected.seekTo(connected.mediaItemCount - 1, 0)
            connected.play()
        }
        publish(connected)
        return true
    }

    override fun resume() {
        controller?.play()
    }

    override fun pause() {
        controller?.pause()
    }

    override fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs)
    }

    override fun progress(): AudioProgress? = controller?.takeIf { it.currentMediaItem != null }?.let {
        AudioProgress(it.currentPosition.coerceAtLeast(0), it.duration.takeIf { length -> length != C.TIME_UNSET && length > 0 })
    }

    override fun stop() {
        controller?.let {
            it.stop()
            it.clearMediaItems()
        }
    }

    private fun publish(player: Player) {
        // A cascade keeps the one before the current (the notification's previous), no more.
        val stale = staleBefore(player.currentMediaItemIndex)
        if (stale > 0) player.removeMediaItems(0, stale)
        val state = audioPlaybackOf(player.currentMediaItem?.mediaId, player.playWhenReady, player.playbackState)
        mutableCurrent.value = state?.copy(info = player.currentMediaItem?.trackInfo())
        // The file of a track no longer in the playlist can be evicted again. A cascade's track that
        // ended stays in it, waiting for the next one, until it is unloaded.
        val loaded = (0 until player.mediaItemCount).mapTo(HashSet()) { player.getMediaItemAt(it).mediaId }
        held.entries.removeAll { (id, pin) -> (id !in loaded).also { gone -> if (gone) pin.close() } }
    }

    private fun releaseAll() {
        held.values.forEach(MediaPin::close)
        held.clear()
    }

    /** The connected controller, connecting if needed; null when the service cannot be reached. */
    private suspend fun connect(): MediaController? {
        controller?.takeIf { it.isConnected }?.let { return it }
        val future = connecting ?: MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(controller: MediaController) {
                    // The service went away: what it held is gone, and the next play connects again.
                    this@ControllerAudioPlayer.controller = null
                    connecting = null
                    releaseAll()
                    mutableCurrent.value = null
                }
            })
            .buildAsync()
            .also { connecting = it }
        return suspendCancellableCoroutine { continuation: CancellableContinuation<MediaController?> ->
            future.addListener(
                {
                    val connected = runCatching { future.get() }.getOrNull()
                    if (connected != null) {
                        if (controller !== connected) {
                            controller = connected
                            connected.addListener(listener)
                        }
                    } else {
                        connecting = null
                    }
                    if (continuation.isActive) continuation.resume(connected)
                },
                ContextCompat.getMainExecutor(context),
            )
        }
    }
}

/** How many items of the playlist come before the one previous to [currentIndex]: they are dropped. */
internal fun staleBefore(currentIndex: Int): Int = (currentIndex - 1).coerceAtLeast(0)
