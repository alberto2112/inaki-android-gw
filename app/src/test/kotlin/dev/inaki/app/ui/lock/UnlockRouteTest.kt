package dev.inaki.app.ui.lock

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import org.junit.Test
import kotlin.test.assertEquals

class UnlockRouteTest {
    private val strong = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
    private val weak = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    @Test
    fun `with a working biometric it asks for the fingerprint or the screen lock`() {
        assertEquals(
            UnlockRoute.Ask(strong),
            unlockRoute(BiometricManager.BIOMETRIC_SUCCESS, deviceSecure = true, sdk = 35, authenticators = strong),
        )
    }

    @Test
    fun `a biometric that is missing, broken or needs an update falls back to the screen lock`() {
        listOf(
            BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED,
            BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
            BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE,
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE,
            BiometricManager.BIOMETRIC_STATUS_UNKNOWN,
            // Some devices report this with a screen lock set.
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED,
        ).forEach { status ->
            assertEquals(
                UnlockRoute.Ask(DEVICE_CREDENTIAL),
                unlockRoute(status, deviceSecure = true, sdk = 30, authenticators = strong),
                "status $status",
            )
        }
    }

    @Test
    fun `android 10 cannot ask for the screen lock alone, so it keeps asking for both`() {
        assertEquals(
            UnlockRoute.Ask(weak),
            unlockRoute(BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE, deviceSecure = true, sdk = 29, authenticators = weak),
        )
    }

    @Test
    fun `a device with no screen lock has nothing to ask for, so it lets the person in`() {
        listOf(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, BiometricManager.BIOMETRIC_SUCCESS).forEach { status ->
            assertEquals(UnlockRoute.LetIn, unlockRoute(status, deviceSecure = false, sdk = 35, authenticators = strong))
        }
        assertEquals(UnlockRoute.LetIn, unlockRoute(BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, deviceSecure = false, sdk = 29, authenticators = weak))
    }
}
