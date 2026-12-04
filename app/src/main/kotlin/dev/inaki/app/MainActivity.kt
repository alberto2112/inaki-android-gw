package dev.inaki.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.inaki.app.data.share.sharedContent
import dev.inaki.app.ui.InakiApp
import dev.inaki.app.ui.Loading
import dev.inaki.app.ui.settings.LockControl
import dev.inaki.app.ui.settings.LockScreen
import dev.inaki.app.ui.share.SharedContent
import dev.inaki.app.ui.theme.InakiTheme
import kotlinx.coroutines.launch

// A FragmentActivity: BiometricPrompt needs one.
class MainActivity : FragmentActivity() {
    /** What another app shared with this one (S12), until it is handed to a chat or dismissed. */
    private var share by mutableStateOf<SharedContent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Recreated (rotation): the share is read again unless it was already handled.
        if (savedInstanceState?.getBoolean(SHARE_HANDLED) != true) share = sharedContent(intent, contentResolver)
        val app = application as InakiApplication
        val graph = app.graph
        // With the lock on, the recent apps list shows no snapshot of what was on screen.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lifecycleScope.launch {
                app.lockSettings.settings.collect { setRecentsScreenshotEnabled(!it.enabled) }
            }
        }
        // Live events only while the app is visible: there is no push in v1 (S14).
        lifecycleScope.launch {
            val loaded = graph.await()
            repeatOnLifecycle(Lifecycle.State.STARTED) { loaded.live.run() }
        }
        setContent {
            InakiTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val loaded by produceState<AppGraph?>(null) { value = graph.await() }
                    val locked by app.lock.locked.collectAsStateWithLifecycle()
                    // The app stays composed under the lock: where the person was survives it.
                    Box(Modifier.fillMaxSize()) {
                        loaded?.let {
                            InakiApp(
                                graph = it,
                                lock = lockControl,
                                // Not handed over while locked: BACK there must leave the app, not drop the share.
                                share = share.takeUnless { locked },
                                onShareHandled = { share = null },
                                onShareClosed = ::closeShare,
                            )
                        } ?: Loading()
                        if (locked) LockScreen(locked, onUnlock = ::unlock, onLeave = { moveTaskToBack(true) })
                    }
                }
            }
        }
    }

    override fun onStart() {
        // Before the screen resumes, so a lock that is due is never one frame late.
        (application as InakiApplication).lock.started()
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        (application as InakiApplication).lock.stopped()
    }

    private val lockControl = object : LockControl {
        private val app get() = application as InakiApplication
        override val settings get() = app.lockSettings.settings

        override fun enable(onNoDeviceLock: () -> Unit) {
            // Turned on only once it is proven to work here: a lock that cannot be opened is a lockout.
            if (BiometricManager.from(this@MainActivity).canAuthenticate(AUTHENTICATORS) != BiometricManager.BIOMETRIC_SUCCESS) {
                onNoDeviceLock()
                return
            }
            authenticate { app.appScope.launch { app.lockSettings.setEnabled(true) } }
        }

        override fun disable() {
            app.appScope.launch { app.lockSettings.setEnabled(false) }
        }

        override fun setTimeout(minutes: Int) {
            app.appScope.launch { app.lockSettings.setTimeout(minutes) }
        }
    }

    private fun unlock() {
        val lock = (application as InakiApplication).lock
        // A device whose screen lock was removed has nothing to ask for: the lock cannot hold.
        if (BiometricManager.from(this).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) {
            lock.unlocked()
            return
        }
        authenticate(lock::unlocked)
    }

    private fun authenticate(onSuccess: () -> Unit) {
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED && errorCode != BiometricPrompt.ERROR_CANCELED) {
                        Toast.makeText(this@MainActivity, errString, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(R.string.lock_prompt_title))
                .setAllowedAuthenticators(AUTHENTICATORS)
                .build(),
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedContent(intent, contentResolver)?.let { share = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(SHARE_HANDLED, share == null)
    }

    /** Giving up a share goes back to the app it came from. */
    private fun closeShare() {
        share = null
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) finish()
    }

    private companion object {
        const val SHARE_HANDLED = "share_handled"

        /** D-22. Android 10 cannot combine a strong biometric with the device credential. */
        val AUTHENTICATORS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        } else {
            BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        }
    }
}
