package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.takePicture
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import dev.inaki.core.devicetools.CameraSide
import dev.inaki.core.devicetools.CaptureResult
import dev.inaki.core.devicetools.DeviceToolErrors
import dev.inaki.core.devicetools.PhotoTaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * `take_photo` (capture-tools S1) without the camera app. [cameraAllowed] says whether Android lets
 * this process use the camera now: with the app visible, or with the background service holding the
 * camera type (S6). Asked first, because a blocked camera would only be noticed by the timeout.
 */
class AndroidPhotoTaker(
    private val context: Context,
    private val cameraAllowed: () -> Boolean,
    private val timeoutMs: Long = 15_000,
) : PhotoTaker {
    /** One photo at a time: two calls cannot share the camera. */
    private val turn = Mutex()

    override suspend fun take(camera: CameraSide): CaptureResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            return CaptureResult.PermissionDenied
        }
        if (!cameraAllowed()) return unavailable("Android blocks the camera while Inaki is in the background. The user must open Inaki once.")
        return try {
            withTimeoutOrNull(timeoutMs) { turn.withLock { shoot(camera) } } ?: unavailable("The camera did not answer in time.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("DeviceTools", "take_photo failed", error)
            unavailable("The camera could not take the photo; another app may be using it.")
        }
    }

    private suspend fun shoot(camera: CameraSide): CaptureResult = withContext(Dispatchers.Main) {
        val provider = ProcessCameraProvider.awaitInstance(context)
        val selector = if (camera == CameraSide.BACK) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
        if (!provider.hasCamera(selector)) return@withContext unavailable("This phone has no ${camera.wire} camera.")
        val capture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
        val owner = CaptureLifecycle()
        try {
            provider.bindToLifecycle(owner, selector, capture)
            capture.takePicture().use { image ->
                withContext(Dispatchers.Default) {
                    CaptureResult.Taken(CaptureImage.encode(image.toBitmap(), image.imageInfo.rotationDegrees))
                }
            }
        } finally {
            provider.unbind(capture)
            owner.destroy()
        }
    }

    private fun unavailable(detail: String) = CaptureResult.Failed(DeviceToolErrors.CAMERA_UNAVAILABLE, detail)

    /** The camera is open only while one photo is taken, with or without a screen. */
    private class CaptureLifecycle : LifecycleOwner {
        private val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry

        fun destroy() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}
