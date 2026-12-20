package dev.inaki.app.data.devicetools.android

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import dev.inaki.core.devicetools.DeviceLocator
import dev.inaki.core.devicetools.LocationResult
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.coroutines.resume

/** `get_location` (S5) without Play Services: `LocationManager`, then the freshest last known fix (S12 for permissions). */
class AndroidDeviceLocator(
    private val context: Context,
    private val fixTimeoutMs: Long = 20_000,
    private val maxLastKnownAgeMs: Long = 2 * 60_000,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : DeviceLocator {
    override suspend fun current(): LocationResult {
        if (!hasPermission()) return LocationResult.PermissionDenied
        val manager = context.getSystemService(LocationManager::class.java) ?: return LocationResult.Unavailable
        return try {
            val provider = LocationChoice.bestProvider(manager.getProviders(true))
            val fresh = provider?.let { withTimeoutOrNull(fixTimeoutMs) { requestFix(manager, it) } }
            val location = fresh ?: lastKnown(manager)
            location?.let(::toResult) ?: LocationResult.Unavailable
        } catch (_: SecurityException) {
            LocationResult.PermissionDenied
        }
    }

    private fun hasPermission(): Boolean =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    // current() checks the permission first and maps a SecurityException to PermissionDenied.
    @SuppressLint("MissingPermission")
    private suspend fun requestFix(manager: LocationManager, provider: String): Location? =
        suspendCancellableCoroutine { cont ->
            if (Build.VERSION.SDK_INT >= 30) {
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                manager.getCurrentLocation(provider, signal, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
            } else {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        if (cont.isActive) cont.resume(location)
                    }

                    @Deprecated("Kept for API 29")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                }
                cont.invokeOnCancellation { manager.removeUpdates(listener) }
                @Suppress("DEPRECATION")
                manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            }
        }

    @SuppressLint("MissingPermission") // Same guard as requestFix: current() checks and catches.
    private fun lastKnown(manager: LocationManager): Location? {
        val candidates = manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) }
        return LocationChoice.freshest(candidates.map { it.time to it }, nowMs(), maxLastKnownAgeMs)
    }

    private fun toResult(l: Location) =
        LocationResult.Found(l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy.toDouble() else 0.0, Instant.ofEpochMilli(l.time))
}

/** Pure choices of the locator, unit-tested without Android. */
internal object LocationChoice {
    private val order = listOf("gps", "network", "fused")

    /** gps, then network, then fused, among the enabled providers. */
    fun bestProvider(enabled: List<String>): String? = order.firstOrNull { it in enabled }

    /** The most recent entry not older than [maxAgeMs]; future timestamps count as fresh. */
    fun <T> freshest(entries: List<Pair<Long, T>>, nowMs: Long, maxAgeMs: Long): T? =
        entries.filter { nowMs - it.first <= maxAgeMs }.maxByOrNull { it.first }?.second
}
