package dev.inaki.app.devicetools

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.PowerManager
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.RequiresApi
import dev.inaki.app.data.devicetools.android.CaptureImage
import dev.inaki.core.devicetools.CaptureResult
import dev.inaki.core.devicetools.DeviceToolErrors
import dev.inaki.core.devicetools.ScreenshotTaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Takes the screenshots of `take_screenshot` (capture-tools S2). An accessibility service because
 * it is the only way to capture other apps without asking every time. It listens to no events and
 * cannot read window content.
 */
class ScreenshotService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
        state.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        disconnected()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnected()
        super.onDestroy()
    }

    private fun disconnected() {
        if (instance === this) {
            instance = null
            state.value = false
        }
    }

    // The permission lint asks for exists from Android 12 on; the broadcast is only sent before that.
    @SuppressLint("MissingPermission")
    @RequiresApi(30)
    private suspend fun capture(confirmed: Boolean): CaptureResult {
        if (!getSystemService(PowerManager::class.java).isInteractive) return failed("The phone's screen is off.")
        if (confirmed) {
            // The question was answered on a sheet or in the notification shade: neither belongs in the picture.
            if (Build.VERSION.SDK_INT >= 31) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            } else {
                // Android 11 has no action for it, and still lets an app send this broadcast.
                @Suppress("DEPRECATION")
                sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
            }
            delay(CLEAR_SCREEN_MS)
        }
        return when (val shot = withTimeoutOrNull(SHOT_TIMEOUT_MS) { shoot() }) {
            null -> failed("Android did not answer in time.")
            is Shot.Failed -> when (shot.code) {
                ERROR_TAKE_SCREENSHOT_SECURE_WINDOW ->
                    CaptureResult.Failed(DeviceToolErrors.SECURE_WINDOW, "The app on the screen does not allow screenshots.")
                ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> failed("Another screenshot was taken a moment ago.")
                else -> failed("Android error ${shot.code}.")
            }
            is Shot.Taken -> withContext(Dispatchers.Default) { CaptureResult.Taken(CaptureImage.encode(shot.bitmap)) }
        }
    }

    @RequiresApi(30)
    private suspend fun shoot(): Shot = suspendCancellableCoroutine { waiting ->
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val bitmap = screenshot.hardwareBuffer.use { buffer ->
                        // A copy in memory: a hardware bitmap cannot be scaled or outlive its buffer.
                        Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    }
                    waiting.resume(if (bitmap == null) Shot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR) else Shot.Taken(bitmap))
                }

                override fun onFailure(errorCode: Int) = waiting.resume(Shot.Failed(errorCode))
            },
        )
    }

    private sealed interface Shot {
        class Taken(val bitmap: Bitmap) : Shot
        class Failed(val code: Int) : Shot
    }

    companion object : ScreenshotTaker {
        /** Time for the confirmation to leave the screen. */
        private const val CLEAR_SCREEN_MS = 800L
        private const val SHOT_TIMEOUT_MS = 10_000L

        @Volatile
        private var instance: ScreenshotService? = null
        private val state = MutableStateFlow(false)
        private val busy = MutableStateFlow(false)

        /** Whether the user has it turned on in the system settings. */
        val running: StateFlow<Boolean> = state.asStateFlow()

        /** A screenshot is being taken: the next confirmation waits, or it would be in the picture. */
        val capturing: StateFlow<Boolean> = busy.asStateFlow()

        override suspend fun take(confirmed: Boolean): CaptureResult {
            if (Build.VERSION.SDK_INT < 30) {
                return CaptureResult.Failed(DeviceToolErrors.NOT_SUPPORTED, "Screenshots need Android 11 or later.")
            }
            val service = instance ?: return CaptureResult.Failed(
                DeviceToolErrors.ACCESSIBILITY_DISABLED,
                "The user must turn on the Inaki screenshots service in the phone's accessibility settings.",
            )
            busy.value = true
            return try {
                service.capture(confirmed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed(error::class.java.simpleName)
            } finally {
                busy.value = false
            }
        }

        private fun failed(detail: String) = CaptureResult.Failed(DeviceToolErrors.SCREENSHOT_FAILED, detail)
    }
}
