package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.inaki.core.devicetools.LocationResult
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.test.assertEquals

/** S5 get_location, S12 permission. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidDeviceLocatorTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val now = 1_700_000_000_000L

    private fun fix(provider: String, lat: Double, time: Long, accuracy: Float = 12f) = Location(provider).apply {
        latitude = lat
        longitude = -3.7
        this.accuracy = accuracy
        this.time = time
    }

    private fun locator(timeoutMs: Long = 200) = AndroidDeviceLocator(app, timeoutMs, 120_000, nowMs = { now })

    @Test
    fun `without location permission the answer is permission denied`() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        assertEquals(LocationResult.PermissionDenied, locator().current())
    }

    @Test
    fun `a fresh fix from the best enabled provider is mapped with accuracy and UTC time`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(manager).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        val gps = fix("gps", 40.4, now, accuracy = 5f)
        val loop = Thread { Thread.sleep(50); shadowOf(manager).simulateLocation(gps); shadowOf(Looper.getMainLooper()).idle() }
        loop.start()

        val result = locator(timeoutMs = 5_000).current()

        loop.join()
        assertEquals(LocationResult.Found(40.4, -3.7, 5.0, Instant.ofEpochMilli(now)), result)
    }

    @Test
    fun `when no fix arrives it falls back to the freshest recent last known location`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(manager).setProviderEnabled(LocationManager.NETWORK_PROVIDER, true)
        shadowOf(manager).setLastKnownLocation(LocationManager.GPS_PROVIDER, fix("gps", 1.0, now - 100_000))
        shadowOf(manager).setLastKnownLocation(LocationManager.NETWORK_PROVIDER, fix("network", 2.0, now - 30_000))

        val result = locator(timeoutMs = 100).current() as LocationResult.Found

        assertEquals(2.0, result.lat)
    }

    @Test
    fun `a last known location older than two minutes is not used`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(manager).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadowOf(manager).setLastKnownLocation(LocationManager.GPS_PROVIDER, fix("gps", 1.0, now - 200_000))

        assertEquals(LocationResult.Unavailable, locator(timeoutMs = 100).current())
    }

    @Test
    fun `no enabled provider and nothing known is unavailable`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        assertEquals(LocationResult.Unavailable, locator(timeoutMs = 100).current())
    }
}
