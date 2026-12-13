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

    /** Keeps the file of the track loaded in the cache; closed when that track is no longer current. */
    private var held: Pair<String, MediaPin>? = null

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
        held?.second?.close()
        held = track.id to track.pin
        connected.setMediaItem(track.toMediaItem())
        connected.prepare()
        connected.play()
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
        val state = audioPlaybackOf(player.currentMediaItem?.mediaId, player.playWhenReady, player.playbackState)
        mutableCurrent.value = state
        // The file of a track that is no longer the loaded one can be evicted again.
        held?.let { (id, pin) ->
            if (state?.trackId != id) {
                pin.close()
                held = null
            }
        }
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
                    held?.second?.close()
                    held = null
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
