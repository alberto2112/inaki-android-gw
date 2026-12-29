package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import dev.inaki.app.devicetools.ScreenshotService
import dev.inaki.core.devicetools.CameraSide
import dev.inaki.core.devicetools.CaptureResult
import dev.inaki.core.devicetools.DeviceToolErrors
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** What the capture adapters refuse on their own; the capture itself needs a real phone. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CaptureAdaptersTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun size(jpeg: ByteArray): Pair<Int, Int> = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).let { it.width to it.height }

    @Test
    fun `an image is shrunk to the upload size and turned upright`() {
        val source: Bitmap = createBitmap(4800, 3600)

        assertEquals(2400 to 1800, size(CaptureImage.encode(source)))
        assertEquals(1800 to 2400, size(CaptureImage.encode(source, rotationDegrees = 90)))
        assertEquals(100 to 50, size(CaptureImage.encode(createBitmap(100, 50))))
    }

    @Test
    fun `without the camera permission a photo is permission denied`() = runTest {
        assertEquals(CaptureResult.PermissionDenied, AndroidPhotoTaker(app, cameraAllowed = { true }).take(CameraSide.BACK))
    }

    @Test
    fun `with the camera blocked in the background the user is told to open the app`() = runTest {
        shadowOf(app).grantPermissions(Manifest.permission.CAMERA)

        val result = assertIs<CaptureResult.Failed>(AndroidPhotoTaker(app, cameraAllowed = { false }).take(CameraSide.BACK))

        assertEquals(DeviceToolErrors.CAMERA_UNAVAILABLE, result.error)
    }

    @Test
    fun `without the accessibility service a screenshot says so`() = runTest {
        assertEquals(DeviceToolErrors.ACCESSIBILITY_DISABLED, assertIs<CaptureResult.Failed>(ScreenshotService.take(confirmed = false)).error)
    }

    @Test
    @Config(sdk = [29])
    fun `before Android 11 screenshots are not supported`() = runTest {
        assertEquals(DeviceToolErrors.NOT_SUPPORTED, assertIs<CaptureResult.Failed>(ScreenshotService.take(confirmed = false)).error)
    }
}
